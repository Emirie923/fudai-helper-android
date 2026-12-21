package com.fudai.helper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPInputStream;

/**
 * 福袋互助工具核心逻辑（Android 原生实现）。
 *
 * 协议与原 Node 版完全一致：
 *  - get_token  → 新会话（全新 device_uid + 一次性 token）
 *  - add        → 提交互助码
 *  - onekey     → 一键抢码
 *  - get        → 队列列表
 *  - mycode     → 查询某个码
 *  - report     → 举报干扰码
 *
 * 每次新会话随机挑一个代理出口（配置了代理池时），出口被封自动换下一条重试。
 */
public class HelperApi {

    public static final String HOST = "bz.5138zhuan.com";
    public static final int PORT = 80;
    public static final String REFERER = "http://bz.5138zhuan.com/index-new.html";
    public static final String ORIGIN = "http://bz.5138zhuan.com";

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;

    private static final int[] IP_FIRST = {
            1, 5, 14, 27, 36, 42, 58, 61, 78, 88, 101, 103, 112, 116, 119, 123, 125,
            139, 143, 153, 163, 171, 182, 193, 202, 211, 218, 221, 223
    };

    private static final String[] UA_POOL = {
            "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 12; Redmi Note 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (Linux; Android 11; V2036A) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0.0.0 Mobile Safari/537.36"
    };

    public interface Logger {
        void log(String msg);
    }

    public static class IpResult {
        public String ipInfo = "";
        public String exitLabel = "本机";
        public boolean banned = false;
        public String error = null;
        public boolean grabOk = false;
        public String grabMsg = "";
    }

    private static class SubmitResult {
        boolean ok;
        boolean blocked;
        String msg;

        static SubmitResult ok(String msg) {
            SubmitResult r = new SubmitResult();
            r.ok = true;
            r.msg = msg;
            return r;
        }

        static SubmitResult fail(String msg) {
            SubmitResult r = new SubmitResult();
            r.msg = msg;
            return r;
        }

        static SubmitResult blocked(String msg) {
            SubmitResult r = new SubmitResult();
            r.blocked = true;
            r.msg = msg;
            return r;
        }
    }

    private static class Session {
        String cookie;
        String token;
        String proxy;
    }

    private static class Response {
        int status;
        String text = "";
        List<String> setCookies = new ArrayList<>();
    }

    private static class ProxyAddr {
        String host;
        int port;
        String user;
        String pass;
    }

    // ---------------- 可配置参数（UI 线程写入，工作线程读取） ----------------

    private final Object cfgLock = new Object();
    private volatile List<String> proxies = new ArrayList<>();
    private volatile int minIntervalMs = 1500;
    private volatile int maxIntervalMs = 3000;
    private volatile long cooldownMs = 62000L;
    private volatile int maxRetry = 3;

    private final Random random = new Random();
    private final AtomicInteger proxyCursor = new AtomicInteger(0);

    public void applySettings(List<String> proxyList, int minInterval, int maxInterval, long cooldownMs, int maxRetry) {
        synchronized (cfgLock) {
            this.proxies = new ArrayList<>(proxyList);
            this.minIntervalMs = minInterval;
            this.maxIntervalMs = maxInterval;
            this.cooldownMs = cooldownMs;
            this.maxRetry = maxRetry;
        }
    }

    private List<String> snapshotProxies() {
        synchronized (cfgLock) {
            return new ArrayList<>(proxies);
        }
    }

    private int getMinInterval() {
        return minIntervalMs;
    }

    private int getMaxInterval() {
        return maxIntervalMs;
    }

    private long getCooldownMs() {
        return cooldownMs;
    }

    private int getMaxRetry() {
        return maxRetry;
    }

    /** 轮换取一个代理；未配置时返回 null（直连）。 */
    private String pickProxy() {
        List<String> ps = snapshotProxies();
        if (ps.isEmpty()) return null;
        int i = proxyCursor.getAndIncrement() % ps.size();
        if (i < 0) i += ps.size();
        return ps.get(i);
    }

    // ---------------- 对外业务入口 ----------------

    /** 提交多个互助码。 */
    public void submitCodes(List<String> codes, BooleanSupplier stop, Logger log) {
        submitCodes(codes, stop, log, false);
    }

    /**
     * 提交多个互助码。
     * failFastRateLimit=true：遇到频率限制立即结束并返回失败原因，不再等待冷却秒数重试（识屏场景用，避免长时间无反馈）。
     */
    public void submitCodes(List<String> codes, BooleanSupplier stop, Logger log, boolean failFastRateLimit) {
        log.log("开始提交 " + codes.size() + " 个互助码…");
        int ok = 0, fail = 0;
        int total = codes.size();
        for (int idx = 0; idx < total; idx++) {
            if (stop.getAsBoolean()) break;
            String n = codes.get(idx);
            if (n == null) continue;
            n = n.trim();
            if (!n.matches("^\\d{8,9}$")) {
                log.log("✗ 非法码 " + n);
                fail++;
                continue;
            }
            SubmitResult r = submitOne(n, stop, log, failFastRateLimit);
            if (r.ok) {
                log.log("✓ " + n + " — " + cleanMsg(r.msg));
                ok++;
            } else {
                log.log("✗ " + n + " — " + cleanMsg(r.msg));
                fail++;
                if (r.blocked) break;
            }
            // 最后一个码提交完立即返回，不再空等间隔（识屏单码可省 1.5~3 秒反馈延迟）
            if (idx < total - 1 && !sleep(rand(getMinInterval(), getMaxInterval()), stop)) break;
        }
        log.log("完成：成功 " + ok + "，失败 " + fail + (stop.getAsBoolean() ? "（已手动停止）" : ""));
    }

    /**
     * 智能直达：抢 1 个码并返回；失败返回 null。对应网页版 api.php?action=onekey。
     * 调用方负责复制到剪贴板并跳转拼多多。
     */
    public String grabOneCode(BooleanSupplier stop, Logger log) {
        if (stop.getAsBoolean()) return null;
        log.log("智能直达：正在从队列抢码…");
        try {
            JSONObject j = grabOne();
            if (j != null && j.optInt("code", 0) == 200 && !j.optString("number", "").isEmpty()) {
                String num = j.optString("number", "");
                log.log("✓ 抢到 " + num + " (id=" + j.optString("id", "?") + ")，准备直达拼多多");
                return num;
            }
            log.log("✗ " + (j == null ? "无响应或非 JSON 响应" : cleanMsg(messageOf(j, j.toString()))));
        } catch (Exception e) {
            log.log("✗ 网络错误：" + describe(e));
        }
        return null;
    }

    /**
     * 干坏事×1：用「一键领取」接口(api.php?action=onekey)连领最多 target 个码并消耗（不跳转拼多多）。
     * 单次执行不重置网络、不需要无障碍；遇到限流(429)/封禁(403)/连续失败会提前结束并返回已消耗数量。
     */
    public ConsumeResult consumeBatch(int target, BooleanSupplier stop, Logger log) {
        ConsumeResult result = new ConsumeResult();
        int idleFails = 0;
        while (result.consumed < target && !stop.getAsBoolean()) {
            JSONObject j = null;
            String err = null;
            try {
                j = grabOne();
            } catch (Exception e) {
                err = describe(e);
            }
            if (j == null) {
                log.log("✗ 领取失败：" + (err == null ? "无响应或非 JSON 响应" : err));
                idleFails++;
                if (idleFails >= 3) {
                    result.error = "连续多次领取失败";
                    break;
                }
                if (!sleep(1000, stop)) {
                    result.stopped = true;
                    break;
                }
                continue;
            }
            int code = j.optInt("code", 0);
            String msg = cleanMsg(messageOf(j, j.toString()));
            String num = j.optString("number", "");
            if (code == 200 && !num.isEmpty()) {
                result.consumed++;
                idleFails = 0;
                log.log("✓ 已消耗 " + num + "（id=" + j.optString("id", "?") + "）　" + result.consumed + "/" + target);
                if (result.consumed >= target) break;
                if (!sleep(rand(getMinInterval(), getMaxInterval()), stop)) {
                    result.stopped = true;
                    break;
                }
                continue;
            }
            if (code == 429 || msg.contains("频繁") || msg.contains("每分钟")) {
                result.error = "触发了领取限流（" + msg + "），本次已消耗 " + result.consumed + "/" + target + " 条";
                break;
            }
            if (code == 403 || isBanned(j.toString())) {
                result.error = "当前出口 IP 被封禁（" + msg + "）";
                break;
            }
            log.log("✗ 领取失败：" + msg);
            idleFails++;
            if (idleFails >= 3) {
                result.error = "连续多次领取失败：" + msg;
                break;
            }
            if (!sleep(1000, stop)) {
                result.stopped = true;
                break;
            }
        }
        if (stop.getAsBoolean()) result.stopped = true;
        return result;
    }

    /** 一键抢码。返回本次抢到的码。 */
    public List<String> grab(int times, BooleanSupplier stop, Logger log) {
        log.log("一键抢码 " + times + " 次（此接口不受封号影响）…");
        List<String> got = new ArrayList<>();
        for (int i = 0; i < times; i++) {
            if (stop.getAsBoolean()) break;
            try {
                JSONObject j = grabOne();
                if (j != null && j.optInt("code", 0) == 200 && !j.optString("number", "").isEmpty()) {
                    String num = j.optString("number", "");
                    got.add(num);
                    log.log("✓ 抢到 " + num + " (id=" + j.optString("id", "?") + ")");
                } else {
                    log.log("✗ " + (j == null ? "无响应或非 JSON 响应" : cleanMsg(messageOf(j, j.toString()))));
                }
            } catch (Exception e) {
                log.log("✗ 网络错误：" + describe(e));
            }
            if (i < times - 1) {
                if (!sleep(rand(getMinInterval(), getMaxInterval()), stop)) break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < got.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(got.get(i));
        }
        log.log("本次共抢到 " + got.size() + " 个码" + (got.isEmpty() ? "" : "：\n" + sb));
        return got;
    }

    /** 查看队列。 */
    public void list(int count, BooleanSupplier stop, Logger log) {
        try {
            String proxy = pickProxy();
            Response res = request("/api.php?action=get&count=" + count + "&t=" + System.currentTimeMillis(),
                    "GET", null, null, null, proxy);
            if (isBanned(res.text)) {
                log.log("⚠ 当前出口 IP 已被封，列表也读不到。");
                return;
            }
            JSONObject j = parseJson(res.text);
            if (j == null) {
                log.log("队列响应：" + cleanMsg(res.text));
                return;
            }
            Object total = j.opt("total_unused");
            log.log("队列剩余: " + (total == null || total == JSONObject.NULL ? "?" : String.valueOf(total)));
            JSONArray data = j.optJSONArray("data");
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject x = data.optJSONObject(i);
                    if (x == null) continue;
                    log.log("  " + x.optString("number", "?") + "  used=" + x.opt("used") + "  id=" + x.optString("id", "?"));
                }
            }
        } catch (Exception e) {
            log.log("✗ 网络错误：" + describe(e));
        }
    }

    // ---------------- 干坏事：用「一键领取(onekey)」接口消耗队列最前面的码 ----------------

    /** 一键领取接口（api.php?action=onekey）每个出口 IP 每分钟最多领取 5 条，所以每消耗 5 个重置一次网络。 */
    public static final int CONSUME_BATCH = 5;

    /** 干坏事里的网络重置动作：飞行模式 开 → 关，返回 true 表示重置成功。 */
    public interface ResetAction {
        boolean reset(BooleanSupplier stop, Logger log);
    }

    public static class ConsumeResult {
        public int consumed = 0;
        public String error = null;
        public boolean stopped = false;
    }

    /**
     * 干坏事：反复调用「一键领取」接口(api.php?action=onekey)把队列最前面的码领走消耗（不跳转拼多多）。
     * 该接口每个出口 IP 每分钟最多领取 5 条，所以每成功领取 CONSUME_BATCH(5) 个后，
     * 调用 resetAction 做一次网络重置（飞行模式 开→关）换出口 IP 后接着领取；遇到限流/封 IP 也会重置后继续。
     */
    public ConsumeResult consumeQueueByGrab(int target, BooleanSupplier stop, Logger log, ResetAction resetAction) {
        ConsumeResult result = new ConsumeResult();
        int sinceReset = 0;
        int idleFails = 0;
        int banResets = 0;
        while (result.consumed < target && !stop.getAsBoolean()) {
            JSONObject j = null;
            String err = null;
            try {
                j = grabOne();
            } catch (Exception e) {
                err = describe(e);
            }
            if (j == null) {
                log.log("✗ 领取失败：" + (err == null ? "无响应或非 JSON 响应" : err));
                idleFails++;
                if (!sleep(1000, stop)) {
                    result.stopped = true;
                    break;
                }
                if (idleFails >= 6) {
                    result.error = "连续多次领取失败";
                    break;
                }
                continue;
            }
            int code = j.optInt("code", 0);
            String msg = cleanMsg(messageOf(j, j.toString()));
            String num = j.optString("number", "");
            if (code == 200 && !num.isEmpty()) {
                result.consumed++;
                sinceReset++;
                idleFails = 0;
                banResets = 0;
                log.log("✓ 已消耗 " + num + "（id=" + j.optString("id", "?") + "）　" + result.consumed + "/" + target);
                if (result.consumed >= target) break;
                if (sinceReset >= CONSUME_BATCH) {
                    sinceReset = 0;
                    log.log("已连续领取 " + CONSUME_BATCH + " 条（领取接口每 IP 每分钟最多 5 条），准备 ✈️重置 网络后继续…");
                    if (resetAction == null || !resetAction.reset(stop, log)) {
                        result.error = "重置网络失败，已停止";
                        break;
                    }
                    if (!sleep(600, stop)) {
                        result.stopped = true;
                        break;
                    }
                    continue;
                }
                if (!sleep(rand(getMinInterval(), getMaxInterval()), stop)) {
                    result.stopped = true;
                    break;
                }
                continue;
            }
            if (code == 429 || msg.contains("频繁") || msg.contains("每分钟")) {
                idleFails = 0;
                log.log("⚠ 触发了领取限流（" + msg + "），准备 ✈️重置 网络后继续…");
                if (resetAction == null || !resetAction.reset(stop, log)) {
                    result.error = "重置网络失败，已停止";
                    break;
                }
                sinceReset = 0;
                if (!sleep(600, stop)) {
                    result.stopped = true;
                    break;
                }
                continue;
            }
            if (code == 403 || isBanned(j.toString())) {
                banResets++;
                log.log("⚠ 出口 IP 被封禁（" + msg + "），准备 ✈️重置 网络换 IP…");
                if (banResets > 3) {
                    result.error = "重置网络后出口仍被封禁（" + msg + "）";
                    break;
                }
                if (resetAction == null || !resetAction.reset(stop, log)) {
                    result.error = "重置网络失败，已停止";
                    break;
                }
                sinceReset = 0;
                if (!sleep(600, stop)) {
                    result.stopped = true;
                    break;
                }
                continue;
            }
            log.log("✗ 领取失败：" + msg);
            idleFails++;
            if (idleFails >= 6) {
                result.error = "连续多次领取失败：" + msg;
                break;
            }
            if (!sleep(1000, stop)) {
                result.stopped = true;
                break;
            }
        }
        if (stop.getAsBoolean()) result.stopped = true;
        return result;
    }

    /** 举报干扰码：先在前 50 条队列里按码或 ID 定位，再提交举报。 */
    public void report(String target, BooleanSupplier stop, Logger log) {
        try {
            String proxy = pickProxy();
            Response listRes = request("/api.php?action=get&count=50&t=" + System.currentTimeMillis(),
                    "GET", null, null, null, proxy);
            if (isBanned(listRes.text)) {
                log.log("⚠ 当前出口 IP 已被封，读不到队列，没法定位目标。");
                return;
            }
            JSONObject j = parseJson(listRes.text);
            JSONArray data = j == null ? null : j.optJSONArray("data");
            JSONObject item = null;
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject x = data.optJSONObject(i);
                    if (x == null) continue;
                    if (target.equals(x.optString("number", "")) || target.equals(x.optString("id", ""))) {
                        item = x;
                        break;
                    }
                }
            }
            if (item == null) {
                log.log("队列前 50 条没找到 " + target + "。");
                return;
            }
            String id = item.optString("id", "");
            String num = item.optString("number", "");
            Session s = newSession();
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Type", "application/x-www-form-urlencoded");
            h.put("Origin", ORIGIN);
            Response res = request("/api.php?action=report", "POST", s.cookie,
                    "id=" + URLEncoder.encode(id, "UTF-8"), h, s.proxy);
            log.log("举报 " + num + " (id=" + id + ") → " + cleanMsg(res.text));
        } catch (Exception e) {
            log.log("✗ 网络错误：" + describe(e));
        }
    }

    /** 查询某个码是否被用过。 */
    public void check(String number, BooleanSupplier stop, Logger log) {
        try {
            String proxy = pickProxy();
            Response res = request("/api.php?action=mycode&number=" + URLEncoder.encode(number, "UTF-8")
                            + "&t=" + System.currentTimeMillis(),
                    "GET", null, null, null, proxy);
            log.log(cleanMsg(res.text));
        } catch (Exception e) {
            log.log("✗ 网络错误：" + describe(e));
        }
    }

    /** 检测当前出口 IP 是否被封，并探测一键抢码接口是否可用。 */
    public IpResult ipcheck(BooleanSupplier stop, Logger log) {
        IpResult out = new IpResult();
        String proxy = pickProxy();
        out.exitLabel = proxy == null ? "本机" : maskProxy(proxy);

        // 1) 查询出口 IP 归属
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Host", "myip.ipip.net");
            Response r = requestTo("myip.ipip.net", 80, "/", "GET", null, null, h, proxy);
            String info = r.text == null ? "" : r.text.trim();
            if (info.length() > 120) info = info.substring(0, 120);
            out.ipInfo = info.isEmpty() ? "未知" : info;
        } catch (Exception e) {
            out.ipInfo = "查询失败（不影响封号检测）";
        }
        if (stop.getAsBoolean()) return out;

        // 2) 用 number=0 探测 add 接口是否返回封号
        try {
            Session probe = newSession(proxy);
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Origin", ORIGIN);
            JSONObject payload = new JSONObject();
            payload.put("number", "0");
            payload.put("token", probe.token);
            payload.put("honeypot", "");
            Response res = request("/api.php?action=add", "POST", probe.cookie, payload.toString(), h, probe.proxy);
            out.banned = isBanned(res.text);
        } catch (Exception e) {
            out.error = "检测请求失败：" + describe(e);
        }
        if (stop.getAsBoolean()) return out;

        // 3) 探测一键抢码
        try {
            JSONObject one = grabOne();
            out.grabOk = one != null && one.optInt("code", 0) == 200;
            out.grabMsg = one == null ? "无可用响应" : cleanMsg(messageOf(one, ""));
        } catch (Exception e) {
            out.grabOk = false;
            out.grabMsg = describe(e);
        }
        return out;
    }

    // ---------------- 核心业务 ----------------

    private SubmitResult submitOne(String number, BooleanSupplier stop, Logger log) {
        return submitOne(number, stop, log, false);
    }

    private SubmitResult submitOne(String number, BooleanSupplier stop, Logger log, boolean failFastRateLimit) {
        String lastMsg = "";
        for (int attempt = 1; attempt <= getMaxRetry(); attempt++) {
            if (stop.getAsBoolean()) break;
            Session s = null;
            try {
                s = newSession();
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Origin", ORIGIN);
                headers.put("X-Forwarded-For", randomIp());
                JSONObject payload = new JSONObject();
                payload.put("number", number);
                payload.put("token", s.token);
                payload.put("honeypot", "");
                Response res = request("/api.php?action=add", "POST", s.cookie, payload.toString(), headers, s.proxy);
                JSONObject j = parseJson(res.text);
                String msg = messageOf(j, res.text);
                lastMsg = msg;

                if (j != null && (j.optBoolean("success", false) || j.optInt("code", 0) == 200)) {
                    return SubmitResult.ok(msg);
                }
                if (isBanned(res.text) || (j != null && j.optInt("code", 0) == 403)) {
                    boolean hasProxy = !snapshotProxies().isEmpty();
                    if (hasProxy && attempt < getMaxRetry()) {
                        log.log("  ⚠ 出口 [" + (s.proxy == null ? "本机" : maskProxy(s.proxy))
                                + "] 已被封，换下一个真实出口重试…（第 " + attempt + "/" + getMaxRetry() + " 次）");
                        if (!sleep(300, stop)) break;
                        continue;
                    }
                    return SubmitResult.blocked(
                            "当前网络 IP 已被封。必须换真实出口：换手机热点 / 重启光猫 / 开 VPN / 在「设置」里填真实代理。");
                }
                if (msg != null && (msg.contains("太频繁") || msg.contains("休息一分钟") || msg.contains("频繁"))) {
                    if (failFastRateLimit) {
                        String m = cleanMsg(msg);
                        return SubmitResult.fail(m.isEmpty() ? "操作太频繁，请稍后再试" : m);
                    }
                    long cd = getCooldownMs();
                    log.log("  ⏳ 触发频率限制，等待 " + (cd / 1000) + "s…");
                    if (!sleep(cd, stop)) break;
                    continue;
                }
                if (msg != null && (msg.contains("过期") || msg.contains("页面已"))) {
                    if (!sleep(300 + random.nextInt(500), stop)) break;
                    continue;
                }
                return SubmitResult.fail(msg);
            } catch (Exception e) {
                lastMsg = "网络错误：" + describe(e);
                if (attempt < getMaxRetry() && !stop.getAsBoolean()) {
                    log.log("  … 第 " + attempt + " 次请求失败：" + describe(e) + "，重试…");
                    if (!sleep(500, stop)) break;
                }
            }
        }
        return SubmitResult.fail(lastMsg.isEmpty() ? "重试次数耗尽" : lastMsg);
    }

    private JSONObject grabOne() throws IOException {
        String proxy = pickProxy();
        Session s = newSession(proxy);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Origin", ORIGIN);
        Response res = request("/api.php?action=onekey", "POST", s.cookie, "{}", h, s.proxy);
        return parseJson(res.text);
    }

    private Session newSession() throws IOException {
        return newSession(pickProxy());
    }

    /** 新建会话：全新 device_uid + 一次性 token，走指定真实出口。 */
    private Session newSession(String proxy) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Forwarded-For", randomIp());
        Response res = request("/api.php?action=get_token", "GET", null, null, h, proxy);
        Session s = new Session();
        s.cookie = cookieFrom(res.setCookies);
        s.token = parseToken(res.text);
        s.proxy = proxy;
        return s;
    }

    // ---------------- HTTP 层（直连 / HTTP CONNECT / SOCKS5） ----------------

    private Response request(String path, String method, String cookie, String body,
                             Map<String, String> headers, String proxy) throws IOException {
        return requestTo(HOST, PORT, path, method, cookie, body, headers, proxy);
    }

    private Response requestTo(String host, int port, String path, String method, String cookie, String body,
                               Map<String, String> extraHeaders, String proxy) throws IOException {
        Socket socket = connect(host, port, proxy);
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Host", host);
            h.put("User-Agent", pick(UA_POOL));
            h.put("Accept", "application/json, text/plain, */*");
            h.put("Accept-Language", "zh-CN,zh;q=0.9");
            if (HOST.equals(host)) h.put("Referer", REFERER);
            h.put("Connection", "close");
            if (extraHeaders != null) h.putAll(extraHeaders);
            if (cookie != null && !cookie.isEmpty()) h.put("Cookie", cookie);

            byte[] bodyBytes = null;
            if (body != null) {
                bodyBytes = body.getBytes(StandardCharsets.UTF_8);
                if (!h.containsKey("Content-Type")) h.put("Content-Type", "application/json");
                h.put("Content-Length", String.valueOf(bodyBytes.length));
            }

            StringBuilder head = new StringBuilder();
            head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            for (Map.Entry<String, String> e : h.entrySet()) {
                head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
            head.append("\r\n");

            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (bodyBytes != null) out.write(bodyBytes);
            out.flush();

            return readResponse(socket.getInputStream());
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private Socket connect(String targetHost, int targetPort, String proxy) throws IOException {
        if (proxy == null || proxy.trim().isEmpty()) {
            return connectTcp(targetHost, targetPort);
        }
        String p = proxy.trim();
        if (p.startsWith("socks5://")) {
            return connectSocks5(p, targetHost, targetPort);
        }
        if (p.startsWith("http://")) {
            return connectHttpProxy(p, targetHost, targetPort);
        }
        throw new IOException("不支持的代理格式：" + maskProxy(p));
    }

    private Socket connectTcp(String host, int port) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            s.setSoTimeout(READ_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            return s;
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private Socket connectHttpProxy(String proxyUrl, String targetHost, int targetPort) throws IOException {
        ProxyAddr a = parseProxy(proxyUrl, 8080);
        Socket s = connectTcp(a.host, a.port);
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("CONNECT ").append(targetHost).append(':').append(targetPort).append(" HTTP/1.1\r\n");
            sb.append("Host: ").append(targetHost).append(':').append(targetPort).append("\r\n");
            if (a.user != null) {
                String cred = a.user + ":" + (a.pass == null ? "" : a.pass);
                String b64 = android.util.Base64.encodeToString(
                        cred.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                sb.append("Proxy-Authorization: Basic ").append(b64).append("\r\n");
            }
            sb.append("\r\n");
            OutputStream out = s.getOutputStream();
            out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            String headerText = readHeaderBlock(s.getInputStream());
            String first = headerText.split("\r\n", 2)[0].trim();
            if (!first.matches("HTTP/1\\.[01]\\s+200.*")) {
                throw new IOException("代理连接失败: " + first);
            }
            return s;
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private Socket connectSocks5(String proxyUrl, String targetHost, int targetPort) throws IOException {
        ProxyAddr a = parseProxy(proxyUrl, 1080);
        Socket s = connectTcp(a.host, a.port);
        try {
            OutputStream out = s.getOutputStream();
            InputStream in = s.getInputStream();
            boolean needAuth = a.user != null && a.pass != null;

            out.write(new byte[]{0x05, 0x01, (byte) (needAuth ? 0x02 : 0x00)});
            out.flush();
            byte[] reply = readN(in, 2);
            if (reply[0] != 0x05) throw new IOException("SOCKS5 代理响应异常");
            int method = reply[1] & 0xff;

            if (method == 0x02 && needAuth) {
                byte[] un = a.user.getBytes(StandardCharsets.UTF_8);
                byte[] pw = a.pass.getBytes(StandardCharsets.UTF_8);
                if (un.length > 255 || pw.length > 255) throw new IOException("SOCKS5 账号或密码过长");
                byte[] auth = new byte[3 + un.length + pw.length];
                auth[0] = 0x01;
                auth[1] = (byte) un.length;
                System.arraycopy(un, 0, auth, 2, un.length);
                auth[2 + un.length] = (byte) pw.length;
                System.arraycopy(pw, 0, auth, 3 + un.length, pw.length);
                out.write(auth);
                out.flush();
                byte[] ar = readN(in, 2);
                if (ar[0] != 0x01 || (ar[1] & 0xff) != 0x00) throw new IOException("SOCKS5 认证失败");
            } else if (method != 0x00) {
                throw new IOException("SOCKS5 认证方式不支持: " + method);
            }

            byte[] hostBytes = targetHost.getBytes(StandardCharsets.UTF_8);
            if (hostBytes.length > 255) throw new IOException("主机名过长");
            ByteArrayOutputStream req = new ByteArrayOutputStream();
            req.write(0x05);
            req.write(0x01);
            req.write(0x00);
            req.write(0x03);
            req.write(hostBytes.length);
            req.write(hostBytes, 0, hostBytes.length);
            req.write((targetPort >> 8) & 0xff);
            req.write(targetPort & 0xff);
            out.write(req.toByteArray());
            out.flush();

            byte[] head = readN(in, 4);
            if (head[0] != 0x05) throw new IOException("SOCKS5 代理响应异常");
            int rep = head[1] & 0xff;
            if (rep != 0x00) throw new IOException("SOCKS5 连接失败 rep=" + rep);
            int atyp = head[3] & 0xff;
            int addrLen;
            if (atyp == 0x01) addrLen = 4;
            else if (atyp == 0x04) addrLen = 16;
            else if (atyp == 0x03) addrLen = readN(in, 1)[0] & 0xff;
            else throw new IOException("SOCKS5 地址类型不支持: " + atyp);
            readN(in, addrLen + 2);
            return s;
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private ProxyAddr parseProxy(String proxyUrl, int defaultPort) throws IOException {
        try {
            URI u = new URI(proxyUrl);
            String host = u.getHost();
            if (host == null || host.isEmpty()) throw new IOException("代理地址缺少主机名：" + maskProxy(proxyUrl));
            ProxyAddr a = new ProxyAddr();
            a.host = host;
            a.port = u.getPort() > 0 ? u.getPort() : defaultPort;
            String ui = u.getRawUserInfo();
            if (ui != null && !ui.isEmpty()) {
                int idx = ui.indexOf(':');
                if (idx >= 0) {
                    a.user = percentDecode(ui.substring(0, idx));
                    a.pass = percentDecode(ui.substring(idx + 1));
                } else {
                    a.user = percentDecode(ui);
                }
            }
            return a;
        } catch (URISyntaxException e) {
            throw new IOException("代理地址不合法：" + maskProxy(proxyUrl));
        }
    }

    private static String percentDecode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private Response readResponse(InputStream in) throws IOException {
        String headerText = readHeaderBlock(in);
        String[] lines = headerText.split("\r\n");
        int status = 0;
        if (lines.length > 0) {
            String[] sp = lines[0].split(" ");
            if (sp.length >= 2) {
                try {
                    status = Integer.parseInt(sp[1].trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        long contentLength = -1;
        boolean chunked = false;
        boolean gzip = false;
        List<String> setCookies = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int c = line.indexOf(':');
            if (c <= 0) continue;
            String name = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(c + 1).trim();
            if (name.equals("content-length")) {
                try {
                    contentLength = Long.parseLong(value);
                } catch (NumberFormatException ignored) {
                }
            } else if (name.equals("transfer-encoding") && value.toLowerCase(Locale.ROOT).contains("chunked")) {
                chunked = true;
            } else if (name.equals("content-encoding") && value.toLowerCase(Locale.ROOT).contains("gzip")) {
                gzip = true;
            } else if (name.equals("set-cookie")) {
                setCookies.add(value);
            }
        }

        ByteArrayOutputStream bodyBuf = new ByteArrayOutputStream();
        if (chunked) {
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) break;
                int semi = sizeLine.indexOf(';');
                String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
                int size;
                try {
                    size = Integer.parseInt(hex, 16);
                } catch (NumberFormatException e) {
                    break;
                }
                if (size == 0) {
                    while (true) {
                        String trailer = readLine(in);
                        if (trailer == null || trailer.isEmpty()) break;
                    }
                    break;
                }
                byte[] chunk = readN(in, size);
                bodyBuf.write(chunk, 0, chunk.length);
                readLine(in);
            }
        } else if (contentLength >= 0) {
            byte[] buf = new byte[8192];
            long left = contentLength;
            while (left > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (r < 0) break;
                bodyBuf.write(buf, 0, r);
                left -= r;
            }
        } else {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bodyBuf.write(buf, 0, n);
        }

        byte[] data = bodyBuf.toByteArray();
        if (gzip) {
            try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(data));
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
                data = out.toByteArray();
            } catch (IOException ignored) {
            }
        }

        Response res = new Response();
        res.status = status;
        res.text = new String(data, StandardCharsets.UTF_8);
        res.setCookies = setCookies;
        return res;
    }

    /** 读取到响应头结束（\\r\\n\\r\\n）为止，逐字节读，避免多读走隧道后续数据。 */
    private String readHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b == -1) break;
            buf.write(b);
            if (state == 0) {
                state = (b == '\r') ? 1 : 0;
            } else if (state == 1) {
                state = (b == '\n') ? 2 : (b == '\r' ? 1 : 0);
            } else if (state == 2) {
                state = (b == '\r') ? 3 : 0;
            } else {
                state = (b == '\n') ? 4 : (b == '\r' ? 1 : 0);
            }
            if (buf.size() > 65536) throw new IOException("响应头过大");
        }
        if (state < 4) throw new IOException("连接被关闭（响应头不完整）");
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean any = false;
        int b;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') out.write(b);
        }
        if (!any) return null;
        return new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private byte[] readN(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("连接被关闭");
            off += r;
        }
        return buf;
    }

    // ---------------- 工具函数 ----------------

    private String cookieFrom(List<String> setCookies) {
        StringBuilder sb = new StringBuilder();
        for (String c : setCookies) {
            String kv = c.split(";", 2)[0].trim();
            if (kv.isEmpty()) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(kv);
        }
        return sb.toString();
    }

    private String parseToken(String text) {
        JSONObject j = parseJson(text);
        return j == null ? "" : j.optString("token", "");
    }

    private static JSONObject parseJson(String text) {
        if (text == null) return null;
        try {
            return new JSONObject(text);
        } catch (Exception e) {
            return null;
        }
    }

    private static String messageOf(JSONObject j, String raw) {
        if (j != null) {
            String m = j.optString("message", "");
            if (m.isEmpty()) m = j.optString("msg", "");
            if (!m.isEmpty()) return m;
        }
        return raw == null ? "" : raw;
    }

    /** 判断响应是否为封号：先解 JSON，再匹配中文；同时兜底匹配 \\u 转义与 code=403。 */
    private static boolean isBanned(String text) {
        if (text == null || text.isEmpty()) return false;
        String decoded = text;
        int code = 0;
        JSONObject j = parseJson(text);
        if (j != null) {
            code = j.optInt("code", 0);
            String m = j.optString("message", "");
            if (m.isEmpty()) m = j.optString("msg", "");
            if (!m.isEmpty()) decoded = m;
        }
        if (code == 403) return true;
        if (decoded.contains("限制使用") || decoded.contains("滥用系统") || decoded.contains("申诉解")
                || decoded.contains("永久限制") || decoded.contains("已被限制")) return true;
        return text.contains("\\u9650\\u5236") || text.contains("\\u6ee5\\u7528") || text.contains("\\u7533\\u8bc9");
    }

    /** 去掉返回消息里的 HTML 标签，便于在手机上阅读。 */
    private static String cleanMsg(String s) {
        if (s == null) return "";
        String t = s.replaceAll("(?i)<br\\s*/?>", " ").replaceAll("<[^>]*>", " ");
        t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"");
        return t.replaceAll("\\s+", " ").trim();
    }

    private static String describe(Throwable e) {
        if (e == null) return "未知错误";
        String m = e.getMessage();
        return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
    }

    public static String maskProxy(String p) {
        if (p == null) return "本机";
        try {
            URI u = new URI(p);
            String user = u.getUserInfo() != null ? "***@" : "";
            int port = u.getPort();
            return u.getScheme() + "://" + user + u.getHost() + (port > 0 ? ":" + port : "");
        } catch (Exception e) {
            return p;
        }
    }

    private String randomIp() {
        int a = IP_FIRST[random.nextInt(IP_FIRST.length)];
        return a + "." + random.nextInt(256) + "." + random.nextInt(256) + "." + (1 + random.nextInt(255));
    }

    private static <T> T pick(T[] arr) {
        return arr[(int) (Math.random() * arr.length)];
    }

    private static long rand(long a, long b) {
        if (b <= a) return a;
        return a + (long) (Math.random() * (b - a));
    }

    /** 可中断等待。返回 false 表示被手动停止。 */
    private static boolean sleep(long ms, BooleanSupplier stop) {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            if (stop.getAsBoolean()) return false;
            long left = end - System.currentTimeMillis();
            if (left <= 0) return true;
            try {
                Thread.sleep(Math.min(150L, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
