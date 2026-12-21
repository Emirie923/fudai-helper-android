package com.fudai.helper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 无障碍服务：用于一键切换 WLAN / 飞行模式。
 *
 * 普通第三方应用在 Android 10+ 无法直接开关 WLAN，也没有公开 API 切换飞行模式，
 * 因此这里通过无障碍能力展开系统控制中心（通知栏）并点击对应的磁贴来完成切换。
 * 只读取 com.android.systemui 的控制中心界面节点，不采集、不上传任何屏幕内容。
 */
public class NetworkToggleService extends AccessibilityService {

    public static final String KIND_WIFI = "wifi";
    public static final String KIND_AIRPLANE = "airplane";

    public interface Listener {
        /**
         * @param finished false = 进度提示；true = 本次切换结束（成功或失败）
         * @param success  仅 finished=true 时有效
         * @param nowOn    当前实际状态（WLAN 是否开启 / 飞行模式是否开启）
         * @param message  给用户看的提示
         */
        void onNetworkToggle(String kind, boolean finished, boolean success, boolean nowOn, String message);
    }

    private static final long TILE_TIMEOUT_MS = 4500;
    private static final long CLICK_TIMEOUT_MS = 1800;
    private static final long RESULT_TIMEOUT_MS = 5500;
    private static final long POLL_MS = 120;

    private static final String PREF_NAME = "fudai_prefs";
    private static final String KEY_SHOW_SCREEN_BALL = "show_screen_ball";

    private WindowManager windowManager;
    private ScreenUiKit ui;
    private View screenBall;
    private View resultToastView;
    private Runnable resultToastHide;
    private float ballDownRawX;
    private float ballDownRawY;
    private int ballStartX;
    private int ballStartY;
    private boolean ballMoved;
    private boolean screenCaptureBusy;

    private static NetworkToggleService instance;
    private static Listener listener;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean busy;
    private String pendingKind;
    private boolean pendingTarget;
    private Rect pendingTileRect;
    private boolean gestureTried;
    private long toggleStartedAt;

    public static void setListener(Listener l) {
        listener = l;
    }

    /** 服务是否已连接（无障碍开关已打开且系统已绑定）。 */
    public static boolean isReady() {
        return instance != null;
    }

    public static NetworkToggleService get() {
        return instance;
    }

    public boolean isBusy() {
        return busy;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                        | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                setServiceInfo(info);
            }
        } catch (Exception ignored) {
        }
        instance = this;
        PhotoCodeReader.warmUpAsync();
        syncScreenBall();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        handler.removeCallbacksAndMessages(null);
        busy = false;
        pendingKind = null;
        pendingTileRect = null;
        if (ui != null) {
            ui.destroy();
            ui = null;
        }
        if (instance == this) instance = null;
    }

    /** 设置页拨动「识屏悬浮球」开关后调用：让当前已连接的服务立即显示/隐藏小圆球。 */
    public static void refreshScreenBall() {
        NetworkToggleService s = instance;
        if (s != null) s.handler.post(s::syncScreenBall);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不需要监听事件，切换时主动轮询控制中心窗口。
    }

    @Override
    public void onInterrupt() {
    }

    // ---------------- 对外入口 ----------------

    /** 切换 WLAN：当前开则关，当前关则开。返回 false 表示没启动（例如上一次还在进行）。 */
    public boolean toggleWifi() {
        return startToggle(KIND_WIFI, !isWifiOn());
    }

    /** 切换飞行模式：当前开则关，当前关则开。 */
    public boolean toggleAirplane() {
        return startToggle(KIND_AIRPLANE, !isAirplaneOn());
    }

    private boolean startToggle(String kind, boolean targetOn) {
        if (busy) {
            notifyResult(kind, true, false, isOn(kind), "上一次切换还在进行中，请稍候");
            return false;
        }
        busy = true;
        pendingKind = kind;
        pendingTarget = targetOn;
        pendingTileRect = null;
        gestureTried = false;
        toggleStartedAt = SystemClock.uptimeMillis();
        notifyResult(kind, false, false, isOn(kind), (targetOn ? "正在开启 " : "正在关闭 ") + label(kind) + "…");
        try {
            performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
        } catch (Exception ignored) {
        }
        handler.postDelayed(this::pollTile, 180);
        return true;
    }

    // ---------------- 轮询：找磁贴 → 点击 → 等状态变化 ----------------

    private void pollTile() {
        long elapsed = SystemClock.uptimeMillis() - toggleStartedAt;
        AccessibilityNodeInfo tile = findTile(pendingKind);
        if (tile != null) {
            clickTile(tile);
            toggleStartedAt = SystemClock.uptimeMillis();
            handler.postDelayed(this::pollState, 200);
            return;
        }
        if (elapsed > TILE_TIMEOUT_MS) {
            finish(false, "未在系统控制中心找到「" + label(pendingKind)
                    + "」磁贴，请确认控制中心里有这个开关后再试");
            return;
        }
        handler.postDelayed(this::pollTile, POLL_MS);
    }

    private void pollState() {
        long elapsed = SystemClock.uptimeMillis() - toggleStartedAt;
        if (isOn(pendingKind) == pendingTarget) {
            finish(true, label(pendingKind) + (pendingTarget ? "已开启" : "已关闭"));
            return;
        }
        if (!gestureTried && elapsed > CLICK_TIMEOUT_MS && pendingTileRect != null) {
            gestureTried = true;
            gestureTap(pendingTileRect);
        }
        if (elapsed > RESULT_TIMEOUT_MS) {
            finish(false, "已点击「" + label(pendingKind)
                    + "」磁贴，但系统开关没有变化；可能被系统弹窗或权限限制拦截");
            return;
        }
        handler.postDelayed(this::pollState, POLL_MS);
    }

    private void clickTile(AccessibilityNodeInfo target) {
        Rect r = new Rect();
        target.getBoundsInScreen(r);
        pendingTileRect = new Rect(r);
        boolean ok = false;
        try {
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } catch (Exception ignored) {
        }
        if (!ok) gestureTap(r);
    }

    private void gestureTap(Rect r) {
        if (r == null || r.isEmpty()) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            Path p = new Path();
            p.moveTo(r.centerX(), r.centerY());
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(p, 0, 60);
            GestureDescription g = new GestureDescription.Builder().addStroke(stroke).build();
            dispatchGesture(g, null, handler);
        } catch (Exception ignored) {
        }
    }

    // ---------------- 界面节点搜索 ----------------

    private AccessibilityNodeInfo findTile(String kind) {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null) continue;
                    CharSequence pkg = root.getPackageName();
                    if (pkg == null || !"com.android.systemui".contentEquals(pkg)) continue;
                    AccessibilityNodeInfo found = searchTree(root, kind, 0);
                    if (found != null) return found;
                }
            }
        } catch (Exception ignored) {
        }
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                CharSequence pkg = root.getPackageName();
                if (pkg != null && "com.android.systemui".contentEquals(pkg)) {
                    return searchTree(root, kind, 26);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 深度优先搜索，返回“可点击的磁贴节点”（自身或父容器）。 */
    private AccessibilityNodeInfo searchTree(AccessibilityNodeInfo node, String kind, int depth) {
        int maxDepth = depth >= 20 ? 30 : 22;
        if (node == null || depth > maxDepth) return null;
        try {
            if (matchesKind(node, kind)) {
                AccessibilityNodeInfo target = clickableSelfOrAncestor(node, 4);
                if (target != null) return target;
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                AccessibilityNodeInfo c = node.getChild(i);
                if (c == null) continue;
                AccessibilityNodeInfo r = searchTree(c, kind, depth + 1);
                if (r != null) return r;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private boolean matchesKind(AccessibilityNodeInfo node, String kind) {
        CharSequence desc = node.getContentDescription();
        CharSequence text = node.getText();
        String s = ((desc != null ? desc : "") + " " + (text != null ? text : "")).trim();
        if (s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (KIND_WIFI.equals(kind)) {
            return lower.contains("wlan") || lower.contains("wi-fi") || lower.contains("wifi")
                    || s.contains("无线局域网");
        }
        return s.contains("飞行模式") || lower.contains("airplane") || lower.contains("aeroplane");
    }

    private AccessibilityNodeInfo clickableSelfOrAncestor(AccessibilityNodeInfo node, int maxUp) {
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i <= maxUp && cur != null; i++) {
            try {
                if (cur.isClickable() && cur.isEnabled()) return cur;
                AccessibilityNodeInfo p = cur.getParent();
                if (p == null || p == cur) break;
                cur = p;
            } catch (Exception e) {
                break;
            }
        }
        return null;
    }

    // ---------------- 关闭控制中心 / 回到 App ----------------

    private void finish(boolean success, String message) {
        final String kind = pendingKind;
        final boolean nowOn = isOn(kind);
        try {
            sendBroadcast(new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
        } catch (Exception ignored) {
        }
        handler.postDelayed(() -> {
            if (isShadeOpen()) {
                try {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } catch (Exception ignored) {
                }
                handler.postDelayed(this::bringAppBack, 400);
            }
            busy = false;
            pendingKind = null;
            pendingTileRect = null;
            notifyResult(kind, true, success, isOn(kind), message);
        }, 450);
    }

    private boolean isShadeOpen() {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return false;
            for (AccessibilityWindowInfo w : windows) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence pkg = root.getPackageName();
                if (pkg == null || !"com.android.systemui".contentEquals(pkg)) continue;
                if (searchTree(root, KIND_AIRPLANE, 0) != null) return true;
                if (searchTree(root, KIND_WIFI, 0) != null) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void bringAppBack() {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void notifyResult(String kind, boolean finished, boolean success, boolean nowOn, String message) {
        Listener l = listener;
        if (l != null && kind != null) {
            l.onNetworkToggle(kind, finished, success, nowOn, message);
        }
    }

    // ---------------- 状态读取 ----------------

    private boolean isWifiOn() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.isWifiEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isAirplaneOn() {
        try {
            return Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isOn(String kind) {
        if (KIND_AIRPLANE.equals(kind)) return isAirplaneOn();
        return isWifiOn();
    }

    private static String label(String kind) {
        return KIND_AIRPLANE.equals(kind) ? "飞行模式" : "WLAN";
    }

    // ---------------- 识屏：可拖动悬浮球 → 截取当前屏幕 → OCR 识别 9 位码 → 自动提交 ----------------

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private ScreenUiKit ui() {
        if (ui == null) ui = new ScreenUiKit(this, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
        return ui;
    }

    private void syncScreenBall() {
        boolean enabled;
        try {
            SharedPreferences sp = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
            String mode = ScreenUiKit.screenMode(this);
            enabled = sp.getBoolean(KEY_SHOW_SCREEN_BALL, true)
                    && !ScreenUiKit.MODE_PROJECTION.equals(mode);
        } catch (Exception e) {
            enabled = false;
        }
        if (enabled) addScreenBall();
        else removeScreenBall();
    }

    private void addScreenBall() {
        try {
            ui().showBall(new ScreenUiKit.BallActions() {
                @Override public void onOcr() { onScreenBallClicked(); }
                @Override public void onGrab() { MainActivity.triggerQuickGrab(); }
                @Override public void onExit() { MainActivity.exitApp(NetworkToggleService.this); }
            });
        } catch (Exception ignored) {
        }
    }

    private void removeScreenBall() {
        if (ui != null) ui.hideBall();
    }

    private void onScreenBallClicked() {
        if (screenCaptureBusy) {
            showResultOverlay("正在识别中，请稍候…");
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            showResultOverlay("识别当前屏幕需要 Android 11 及以上系统");
            return;
        }
        screenCaptureBusy = true;
        // 先隐藏旧的结果提示条（避免旧提示里的数字被 OCR 误识别），留一帧刷新时间后再截屏
        hideResultOverlay();
        handler.postDelayed(this::takeScreenshotNow, 80);
    }

    private void takeScreenshotNow() {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshot) {
                    HardwareBuffer hb = screenshot.getHardwareBuffer();
                    Bitmap bitmap = null;
                    try {
                        Bitmap wrapped = Bitmap.wrapHardwareBuffer(hb, screenshot.getColorSpace());
                        if (wrapped != null) bitmap = wrapped.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (Exception ignored) {
                    } finally {
                        try {
                            hb.close();
                        } catch (Exception ignored) {
                        }
                    }
                    if (bitmap == null) {
                        finishScreenRecognize("识别失败");
                        return;
                    }
                    processScreenshot(bitmap);
                }

                @Override
                public void onFailure(int errorCode) {
                    MainActivity.relayLog("【识屏】截图失败（错误码 " + errorCode + "），该界面可能禁止截屏");
                    finishScreenRecognize("识别失败");
                }
            });
        } catch (Exception e) {
            MainActivity.relayLog("【识屏】截图失败：" + describe(e));
            finishScreenRecognize("识别失败");
        }
    }

    private void processScreenshot(Bitmap bitmap) {
        ScreenOcrTask.recognizeAndSubmit(bitmap, new ScreenOcrTask.Callback() {
            @Override
            public void onProgress(String message) {
                handler.post(() -> showResultOverlay(message));
            }

            @Override
            public void onDone(String message) {
                finishScreenRecognize(message);
            }
        });
    }

    private void finishScreenRecognize(String msg) {
        screenCaptureBusy = false;
        handler.post(() -> {
            showResultOverlay(msg);
            MainActivity.relayLog("【识屏】" + msg);
        });
    }

    private void showResultOverlay(String msg) {
        try {
            ui().showResult(msg);
        } catch (Exception e) {
            toast(msg);
        }
    }

    private void hideResultOverlay() {
        if (ui != null) ui.hideResult();
    }

    private void toast(String msg) {
        try {
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {
        }
    }

    private static String describe(Exception e) {
        String m = e == null ? null : e.getMessage();
        return (m == null || m.isEmpty()) ? (e == null ? "未知错误" : e.getClass().getSimpleName()) : m;
    }
}
