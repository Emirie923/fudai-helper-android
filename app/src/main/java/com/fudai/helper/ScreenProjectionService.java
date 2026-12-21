package com.fudai.helper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import java.nio.ByteBuffer;

/**
 * 识屏方案二：悬浮窗权限（SYSTEM_ALERT_WINDOW，TYPE_APPLICATION_OVERLAY）+ MediaProjection 录屏授权。
 *
 * 工作方式：
 *  - MainActivity 先让用户授予「显示在其他应用上层」权限，再通过系统录屏授权弹窗拿到 resultCode/data；
 *  - 把授权数据交给本前台服务（foregroundServiceType=mediaProjection），用 MediaProjection 创建镜像虚拟屏，
 *    通过 ImageReader 持续获取最新画面；
 *  - 用户点击悬浮球时隐藏球 → 取最新一帧 → ScreenOcrTask（ML Kit 离线 OCR + 自动提交）→ 结果提示条（复用 ScreenUiKit）；
 *  - 识屏悬浮球、提示条都用 TYPE_APPLICATION_OVERLAY，结果提示时长读取设置项 screen_result_duration_ms。
 * 与无障碍方案互斥：切换方案时由设置页停止本服务 / 隐藏无障碍悬浮球。
 */
public class ScreenProjectionService extends Service {

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String ACTION_STOP = "com.fudai.helper.action.STOP_SCREEN_PROJECTION";

    private static final int NOTIF_ID = 1001;
    private static final String CHANNEL_ID = "screen_projection";
    private static final long FRAME_MIN_INTERVAL_MS = 120;
    private static final long RESULT_HIDE_WAIT_MS = 80;
    private static final long FRESH_FRAME_RETRY_MS = 40;
    private static final int FRESH_FRAME_MAX_RETRIES = 3;

    private static ScreenProjectionService instance;
    private static volatile boolean running;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScreenUiKit ui;
    private MediaProjection mediaProjection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private HandlerThread captureThread;
    private Handler captureHandler;

    private final Object frameLock = new Object();
    private Bitmap latestFrame;
    private long lastFrameAt;
    private boolean busy;

    /** 录屏识屏服务是否在运行。 */
    public static boolean isRunning() {
        return instance != null && running;
    }

    /** 设置页拨动「识屏悬浮球」开关后调用。 */
    public static void refreshBall() {
        ScreenProjectionService s = instance;
        if (s != null) s.mainHandler.post(s::syncBall);
    }

    /** 停止正在运行的录屏识屏服务（切换回无障碍方案 / 重新授权前调用）。 */
    public static void stopIfRunning(Context ctx) {
        if (isRunning()) {
            try {
                ctx.stopService(new Intent(ctx, ScreenProjectionService.class));
            } catch (Exception ignored) {
            }
        }
    }

    /** 是否已授予「显示在其他应用上层」权限。 */
    public static boolean isOverlayAllowed(Context ctx) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ui = new ScreenUiKit(this, overlayWindowType());
        ensureNotificationChannel();
        PhotoCodeReader.warmUpAsync();
    }

    private int overlayWindowType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundCompat();
        running = true;
        Intent data = null;
        int resultCode = 0;
        if (intent != null) {
            resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            try {
                data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            } catch (Exception ignored) {
            }
        }
        if (data == null) {
            MainActivity.relayLog("【识屏】录屏服务已启动，但没有拿到录屏授权数据，请重新授权");
            syncBall();
            return START_NOT_STICKY;
        }
        startProjection(resultCode, data);
        return START_NOT_STICKY;
    }

    private void startProjection(int resultCode, Intent data) {
        releaseProjection();
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                MainActivity.relayLog("【识屏】系统不支持 MediaProjection");
                stopSelf();
                return;
            }
            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) {
                MainActivity.relayLog("【识屏】获取录屏会话失败（授权可能已失效），请重新点「启动 / 重新授权」");
                stopSelf();
                return;
            }
            final HandlerThread thread = new HandlerThread("screen-projection");
            thread.start();
            captureThread = thread;
            captureHandler = new Handler(thread.getLooper());
            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    MainActivity.relayLog("【识屏】录屏授权已结束（或屏幕共享被系统停止），识屏悬浮球已移除");
                    mainHandler.post(ScreenProjectionService.this::stopSelf);
                }
            };
            // Android 14 要求先 registerCallback 再 createVirtualDisplay
            mediaProjection.registerCallback(projectionCallback, mainHandler);

            DisplayMetrics dm = realMetrics();
            int w = Math.max(1, dm.widthPixels);
            int h = Math.max(1, dm.heightPixels);
            int dpi = Math.max(1, dm.densityDpi);
            imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            imageReader.setOnImageAvailableListener(this::onFrameAvailable, captureHandler);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "fudai-screen-projection", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(), null, captureHandler);
            MainActivity.relayLog("【识屏】录屏识屏已启动（悬浮窗 + MediaProjection 方案，虚拟屏 "
                    + w + "x" + h + "），点悬浮球即可识别屏幕上的 9 位码");
            syncBall();
        } catch (Exception e) {
            MainActivity.relayLog("【识屏】启动录屏识屏失败：" + describe(e));
            stopSelf();
        }
    }

    // ---------------- 悬浮球 / 结果提示条 ----------------

    private void syncBall() {
        boolean show;
        try {
            SharedPreferences sp = getSharedPreferences(ScreenUiKit.PREF_NAME, MODE_PRIVATE);
            show = sp.getBoolean(ScreenUiKit.KEY_SHOW_SCREEN_BALL, true)
                    && ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this));
        } catch (Exception e) {
            show = false;
        }
        if (!show) {
            if (ui != null) ui.hideBall();
            return;
        }
        if (!isOverlayAllowed(this)) {
            MainActivity.relayLog("【识屏】缺少悬浮窗权限（显示在其他应用上层），无法显示识屏悬浮球");
            return;
        }
        if (ui != null && !ui.isBallShown()) {
            ui.showBall(new ScreenUiKit.BallActions() {
                @Override public void onOcr() { onBallClicked(); }
                @Override public void onGrab() { MainActivity.triggerQuickGrab(); }
                @Override public void onExit() { MainActivity.exitApp(ScreenProjectionService.this); }
            });
        }
    }

    private void onBallClicked() {
        if (busy) {
            if (ui != null) ui.showResult("正在识别中，请稍候…");
            return;
        }
        if (mediaProjection == null || imageReader == null) {
            if (ui != null) ui.showResult("识别失败");
            MainActivity.relayLog("【识屏】录屏会话尚未就绪，请重新授权启动录屏识屏");
            return;
        }
        busy = true;
        // 只隐藏旧的结果提示条（避免旧提示条里的数字被 OCR 误识别），保留悬浮球，等屏幕刷新出新一帧再取图
        if (ui != null) ui.hideResult();
        final long hideAt = SystemClock.uptimeMillis();
        mainHandler.postDelayed(new Runnable() {
            private int attempts = 0;

            @Override
            public void run() {
                Bitmap frame = takeFreshFrame(hideAt);
                if (frame == null && attempts < FRESH_FRAME_MAX_RETRIES) {
                    attempts++;
                    mainHandler.postDelayed(this, FRESH_FRAME_RETRY_MS);
                    return;
                }
                if (frame == null) frame = takeLatestFrame();
                if (frame == null) {
                    MainActivity.relayLog("【识屏】尚未获取到屏幕画面");
                    finishScreenRecognize("识别失败");
                    return;
                }
                if (ui != null) ui.showResult("识别中…");
                ScreenOcrTask.recognizeAndSubmit(frame, new ScreenOcrTask.Callback() {
                    @Override
                    public void onProgress(String message) {
                        if (ui != null) ui.showResult(message);
                        MainActivity.relayLog("【识屏】" + message);
                    }

                    @Override
                    public void onDone(String message) {
                        finishScreenRecognize(message);
                    }
                });
            }
        }, RESULT_HIDE_WAIT_MS);
    }

    private void finishScreenRecognize(String msg) {
        busy = false;
        if (ui != null) ui.showResult(msg);
        MainActivity.relayLog("【识屏】" + msg);
        syncBall();
    }

    private Bitmap takeLatestFrame() {
        synchronized (frameLock) {
            Bitmap f = latestFrame;
            latestFrame = null; // 所有权转移给 OCR（识别完成后由 ScreenOcrTask 回收），省一次全屏拷贝
            return f;
        }
    }

    /** 只接受隐藏旧提示条之后采集到的新帧，确保画面里没有旧提示条的残留。 */
    private Bitmap takeFreshFrame(long sinceUptime) {
        synchronized (frameLock) {
            if (latestFrame == null || lastFrameAt < sinceUptime) return null;
            Bitmap f = latestFrame;
            latestFrame = null; // 所有权转移给 OCR，省一次全屏拷贝
            return f;
        }
    }

    // ---------------- 录屏帧读取 ----------------

    private void onFrameAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastFrameAt < FRAME_MIN_INTERVAL_MS) return;
            lastFrameAt = now;

            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowPadding = rowStride - pixelStride * width;
            int paddedWidth = width + Math.max(0, rowPadding / pixelStride);
            Bitmap padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(buffer);
            Bitmap frame = padded;
            if (paddedWidth != width) {
                frame = Bitmap.createBitmap(padded, 0, 0, width, height);
                padded.recycle();
            }
            // 存帧前先缩小到 OCR 需要的尺寸：持续内存从约 8MB 降到约 2MB，OCR 也更快
            int longest = Math.max(width, height);
            if (longest > 1600) {
                float ratio = 1600f / longest;
                Bitmap small = Bitmap.createScaledBitmap(frame,
                        Math.max(1, Math.round(width * ratio)), Math.max(1, Math.round(height * ratio)), true);
                if (small != frame) {
                    frame.recycle();
                    frame = small;
                }
            }
            synchronized (frameLock) {
                if (latestFrame != null && latestFrame != frame) {
                    try {
                        latestFrame.recycle();
                    } catch (Exception ignored) {
                    }
                }
                latestFrame = frame;
            }
        } catch (Exception ignored) {
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private DisplayMetrics realMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display d = wm.getDefaultDisplay();
                if (d != null) {
                    d.getRealMetrics(dm);
                    return dm;
                }
            }
        } catch (Exception ignored) {
        }
        dm.setTo(getResources().getDisplayMetrics());
        return dm;
    }

    // ---------------- 通知（前台服务） ----------------

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "识屏录屏服务", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("悬浮窗 + 录屏授权识屏方案运行时显示的前台服务通知");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, piFlags);
        Intent stop = new Intent(this, ScreenProjectionService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, piFlags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_screen)
                .setContentTitle("识屏录屏服务运行中")
                .setContentText("点按屏幕上的「识屏」悬浮球可识别 9 位码并自动提交")
                .setContentIntent(content)
                .addAction(0, "停止识屏", stopPi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
    }

    // ---------------- 释放资源 ----------------

    private void releaseProjection() {
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try {
                imageReader.setOnImageAvailableListener(null, null);
            } catch (Exception ignored) {
            }
            try {
                imageReader.close();
            } catch (Exception ignored) {
            }
            imageReader = null;
        }
        if (mediaProjection != null) {
            try {
                if (projectionCallback != null) mediaProjection.unregisterCallback(projectionCallback);
            } catch (Exception ignored) {
            }
            try {
                mediaProjection.stop();
            } catch (Exception ignored) {
            }
            mediaProjection = null;
        }
        projectionCallback = null;
        if (captureThread != null) {
            try {
                captureThread.quitSafely();
            } catch (Exception ignored) {
            }
            captureThread = null;
            captureHandler = null;
        }
        synchronized (frameLock) {
            if (latestFrame != null) {
                try {
                    latestFrame.recycle();
                } catch (Exception ignored) {
                }
                latestFrame = null;
            }
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        busy = false;
        mainHandler.removeCallbacksAndMessages(null);
        if (ui != null) {
            ui.destroy();
        }
        releaseProjection();
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private static String describe(Exception e) {
        String m = e == null ? null : e.getMessage();
        return (m == null || m.isEmpty()) ? (e == null ? "未知错误" : e.getClass().getSimpleName()) : m;
    }
}
