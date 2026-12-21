package com.fudai.helper;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;

import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 识屏公共流程：内存位图 → ML Kit 离线中文 OCR → 提取 9 位数字码 → 自动提交 → 生成结果提示文案。
 * 无障碍方案（NetworkToggleService）与悬浮窗 + MediaProjection 方案（ScreenProjectionService）共用。
 * 单线程队列执行（避免重复点击并发占用 OCR）；结果/进度回调都在主线程执行；位图在本方法内部负责回收。
 */
final class ScreenOcrTask {

    interface Callback {
        /** 中间进度（主线程）：识别中 / 已识别到码、正在提交。 */
        void onProgress(String message);

        /** 最终结果（主线程）。 */
        void onDone(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService OCR_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "screen-ocr");
        t.setPriority(Thread.NORM_PRIORITY + 1);
        return t;
    });

    private ScreenOcrTask() {
    }

    static void recognizeAndSubmit(final Bitmap bitmap, final Callback cb) {
        OCR_EXECUTOR.execute(() -> {
            final String msg = run(bitmap, cb);
            MAIN.post(() -> {
                if (cb != null) cb.onDone(msg);
            });
        });
    }

    /** 在主线程（或任意线程）投递一条进度提示。 */
    private static void progress(Callback cb, String message) {
        MAIN.post(() -> {
            if (cb != null) cb.onProgress(message);
        });
    }

    private static String run(Bitmap bitmap, Callback cb) {
        String code = null;
        String ocrText = null;
        String error = null;
        try {
            PhotoCodeReader.OcrOutcome outcome = PhotoCodeReader.recognizeBitmapOutcome(bitmap);
            code = outcome.code;
            ocrText = outcome.text;
        } catch (Exception e) {
            error = describe(e);
        } finally {
            try {
                bitmap.recycle();
            } catch (Exception ignored) {
            }
        }
        if (code == null) {
            if (ocrText != null && !ocrText.trim().isEmpty()) {
                String snippet = ocrText.replace('\n', ' ');
                if (snippet.length() > 300) snippet = snippet.substring(0, 300) + "…";
                MainActivity.relayLog("【识屏】未识别到 9 位码，屏幕 OCR 文本：" + snippet);
            }
            if (error != null) MainActivity.relayLog("【识屏】识别失败：" + error);
            return "识别失败";
        }
        final String found = code;
        MainActivity.relayLog("【识屏】✓ 识别到 9 位码 " + found + "，开始自动提交…");
        // 识屏场景：最耗时的 OCR 已结束，马上告诉用户「正在提交」，不用再等网络回包才知道识别到了
        progress(cb, "识别到 " + found + "，正在提交…");
        StringBuilder submitLine = new StringBuilder();
        try {
            HelperApi api = new HelperApi();
            // failFastRateLimit=true：触发提交频率限制时不再按冷却时间死等重试，而是立刻把限频结果返回并提示
            api.submitCodes(Collections.singletonList(found), () -> false, line -> {
                MainActivity.relayLog("【识屏】" + line);
                if (line.startsWith("✓ ") || line.startsWith("✗ ")) {
                    submitLine.setLength(0);
                    submitLine.append(line);
                }
            }, true);
        } catch (Exception e) {
            submitLine.setLength(0);
            submitLine.append("✗ ").append(describe(e));
        }
        String line = submitLine.toString();
        if (line.startsWith("✓ ")) return "识别" + found + "成功，已提交";
        if (line.startsWith("✗ ")) {
            String reason = line.substring(2).trim();
            if (isRateLimitReason(reason)) {
                MainActivity.relayLog("【识屏】⚠ 提交被限频：" + reason);
                return "识别" + found + "成功，提交被限频：" + reason;
            }
            return "识别" + found + "成功，提交失败：" + reason;
        }
        return "识别" + found + "成功，提交失败：没有返回结果";
    }

    /** 判断服务端/网络层返回的失败原因是否属于频率限制（限流）。 */
    static boolean isRateLimitReason(String reason) {
        if (reason == null) return false;
        return reason.contains("频繁") || reason.contains("限频") || reason.contains("频率")
                || reason.contains("限流") || reason.contains("稍后再试") || reason.contains("休息");
    }

    private static String describe(Exception e) {
        String m = e == null ? null : e.getMessage();
        return (m == null || m.isEmpty()) ? (e == null ? "未知错误" : e.getClass().getSimpleName()) : m;
    }
}
