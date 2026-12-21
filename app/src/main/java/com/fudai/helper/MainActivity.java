package com.fudai.helper;

import android.Manifest;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.PopupWindow;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public class MainActivity extends AppCompatActivity {

    private static final String PREFS = "fudai_prefs";
    private static final int DEFAULT_MIN = 1500;
    private static final int DEFAULT_MAX = 3000;
    private static final int DEFAULT_COOLDOWN = 62;
    private static final int DEFAULT_RETRY = 3;
    private static final int MAX_LOG_LINES = 800;
    private static final int DEFAULT_BAD_COUNT = 20;
    private static final String KEY_BAD_COUNT = "bad_count";

    private HelperApi api;
    private SharedPreferences prefs;

    private TextView tvIpStatus;
    private TextView tvLog;
    private TextView tvLogTitle;
    private TextView btnStop;
    private TextView btnCopyLog;
    private TextView btnClearLog;
    private ScrollView scrollLog;

    private EditText etCodes;
    private EditText etListCount;
    private EditText etReport;
    private EditText etCheck;
    private EditText etProxies;
    private EditText etMinInterval;
    private EditText etMaxInterval;
    private EditText etCooldown;
    private EditText etRetry;
    private EditText etBadCount;
    private SwitchMaterial swDeleteRecognized;
    private SwitchMaterial swShowNetwork;
    private SwitchMaterial swShowScreenBall;
    private RadioGroup rgScreenMode;
    private RadioButton rbModeAccessibility;
    private RadioButton rbModeProjection;
    private TextView tvProjectionStatus;
    private MaterialButton btnStartProjection;
    private EditText etResultDuration;
    private boolean loadingSettings;
    private boolean pendingProjectionStart;
    private View networkBox;

    private View sectionSubmit;
    private static final String PDD_PACKAGE = "com.xunmeng.pinduoduo";
    private static final int REQ_READ_IMAGES = 31;
    private static final int REQ_DELETE_PHOTO = 32;
    private static final int REQ_TAKE_PHOTO = 33;
    private static final int REQ_SCREEN_PROJECTION = 34;
    private static final int REQ_POST_NOTIFICATIONS = 35;
    private static final String KEY_DELETE_RECOGNIZED = "delete_recognized_photo";
    private static final String KEY_SHOW_NETWORK = "show_network_ui";
    private static final String KEY_SHOW_SCREEN_BALL = "show_screen_ball";
    /** 拍照识别：相机写入的临时文件（cache/camera/），识别后立即清理；不属于相册。 */
    private File pendingPhotoFile;
    private View sectionList;
    private View sectionReport;
    private View sectionCheck;
    private View sectionSettings;
    private MaterialButtonToggleGroup toggleGroup;

    private TextView tvNetStatus;
    private MaterialButton btnWifiToggle;
    private MaterialButton btnAirplaneToggle;
    private boolean netUpdating;
    private View rootContainer;
    private PopupWindow logPopup;
    private View popupLogRoot;
    private int logPopupWidth;
    private static final int LOG_PANEL_HEIGHT_DP = 238; // 日志卡片 230dp + 上下 4dp 内边距
    private MaterialButton btnToggleLog;
    private boolean logVisible = false;
    private boolean screenBallGuideShown = false;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static MainActivity current;
    static final String PREF_SHOW_BALL_BEFORE_EXIT = "show_ball_before_exit";
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile boolean stopRequested = false;
    private final List<String> logLines = new ArrayList<>();
    private final List<String> lastGrabbed = new ArrayList<>();

    private interface Task {
        void run() throws Exception;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            SharedPreferences sp = getSharedPreferences(ScreenUiKit.PREF_NAME, MODE_PRIVATE);
            if (sp.contains(PREF_SHOW_BALL_BEFORE_EXIT)) {
                boolean wasShown = sp.getBoolean(PREF_SHOW_BALL_BEFORE_EXIT, true);
                sp.edit().putBoolean(ScreenUiKit.KEY_SHOW_SCREEN_BALL, wasShown)
                        .remove(PREF_SHOW_BALL_BEFORE_EXIT).apply();
            }
        } catch (Exception ignored) {
        }
        setContentView(R.layout.activity_main);
        current = this;

        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        api = new HelperApi();

        bindViews();
        applyLogVisibility();
        setupTabs();
        setupButtons();
        loadSettings();

        appendLog(formatLine("准备就绪。先点上方「状态检测」，再选择对应功能。"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        NetworkToggleService.setListener(netListener);
        refreshNetUi();
        if (pendingProjectionStart) {
            pendingProjectionStart = false;
            if (ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this))
                    && !ScreenProjectionService.isRunning()
                    && ScreenProjectionService.isOverlayAllowed(this)) {
                mainHandler.postDelayed(() -> ensureProjectionMode(true), 300);
            }
        }
        updateProjectionUi();
        maybeGuideScreenBall();
    }

    /**
     * 识屏默认开启：按当前识屏方案引导一次。
     * 默认「悬浮窗 + 录屏授权」方案：启动后自动走悬浮窗权限 + 录屏授权流程（不弹无障碍引导）；
     * 仅当用户选择「无障碍识屏」方案且无障碍服务未开启时，才弹出无障碍开启引导。
     */
    private void maybeGuideScreenBall() {
        if (screenBallGuideShown) return;
        if (prefs == null || !prefs.getBoolean(KEY_SHOW_SCREEN_BALL, true)) return;
        if (ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this))) {
            if (ScreenProjectionService.isRunning()) return;
            screenBallGuideShown = true;
            mainHandler.postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this))) return;
                if (ScreenProjectionService.isRunning()) return;
                ensureProjectionMode(true);
            }, 500);
            return;
        }
        if (NetworkToggleService.isReady()) return;
        screenBallGuideShown = true;
        new AlertDialog.Builder(this)
                .setTitle("开启「识屏」悬浮球")
                .setMessage("已选择「无障碍识屏」方案。需要在系统无障碍设置里开启本应用的「汐汐工具」服务，屏幕上才会出现「识屏」悬浮球。\n\n开启后回到本应用即可看到悬浮球：在任意界面（例如拼多多邀请码弹窗）点它，即识别当前屏幕上的 9 位数字码并自动提交。\n\n如不需要悬浮球，可在「设置」页关闭「显示「识屏」悬浮球」。")
                .setPositiveButton("去开启", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    @Override
    protected void onPause() {
        NetworkToggleService.setListener(null);
        if (logPopup != null && logPopup.isShowing()) {
            logPopup.dismiss();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopRequested = true;
        if (current == this) current = null;
        if (logPopup != null && logPopup.isShowing()) {
            logPopup.dismiss();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    private void bindViews() {
        rootContainer = findViewById(R.id.rootContainer);
        setupLogPopup();
        tvIpStatus = findViewById(R.id.tvIpStatus);

        etCodes = findViewById(R.id.etCodes);
        etListCount = findViewById(R.id.etListCount);
        etReport = findViewById(R.id.etReport);
        etCheck = findViewById(R.id.etCheck);
        etProxies = findViewById(R.id.etProxies);
        etMinInterval = findViewById(R.id.etMinInterval);
        etMaxInterval = findViewById(R.id.etMaxInterval);
        etCooldown = findViewById(R.id.etCooldown);
        etRetry = findViewById(R.id.etRetry);
        etBadCount = findViewById(R.id.etBadCount);
        swDeleteRecognized = findViewById(R.id.swDeleteRecognized);
        swShowNetwork = findViewById(R.id.swShowNetwork);
        swShowScreenBall = findViewById(R.id.swShowScreenBall);
        rgScreenMode = findViewById(R.id.rgScreenMode);
        rbModeAccessibility = findViewById(R.id.rbModeAccessibility);
        rbModeProjection = findViewById(R.id.rbModeProjection);
        tvProjectionStatus = findViewById(R.id.tvProjectionStatus);
        btnStartProjection = findViewById(R.id.btnStartProjection);
        etResultDuration = findViewById(R.id.etResultDuration);
        networkBox = findViewById(R.id.networkBox);

        sectionSubmit = findViewById(R.id.sectionSubmit);
        sectionList = findViewById(R.id.sectionList);
        sectionReport = findViewById(R.id.sectionReport);
        sectionCheck = findViewById(R.id.sectionCheck);
        sectionSettings = findViewById(R.id.sectionSettings);
        toggleGroup = findViewById(R.id.toggleGroup);

        tvNetStatus = findViewById(R.id.tvNetStatus);
        btnWifiToggle = findViewById(R.id.btnWifiToggle);
        btnAirplaneToggle = findViewById(R.id.btnAirplaneToggle);
        btnToggleLog = findViewById(R.id.btnToggleLog);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 日志面板做成浮层：开关在右下角，点开后日志框浮在开关正上方（不挤压页面内容）、左右与上方卡片对齐，并围绕开关位置缩放展开/收起。 */
    private void setupLogPopup() {
        popupLogRoot = getLayoutInflater().inflate(R.layout.popup_log, null);
        tvLog = popupLogRoot.findViewById(R.id.tvLog);
        tvLogTitle = popupLogRoot.findViewById(R.id.tvLogTitle);
        btnStop = popupLogRoot.findViewById(R.id.btnStop);
        btnCopyLog = popupLogRoot.findViewById(R.id.btnCopyLog);
        btnClearLog = popupLogRoot.findViewById(R.id.btnClearLog);
        scrollLog = popupLogRoot.findViewById(R.id.scrollLog);

        int screenW = getResources().getDisplayMetrics().widthPixels;
        // 左右各留 16dp，和页面里其他卡片/组件对齐
        logPopupWidth = screenW - 2 * dp(16);
        logPopup = new PopupWindow(popupLogRoot, logPopupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        logPopup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        logPopup.setOutsideTouchable(true);
        logPopup.setFocusable(true);
        logPopup.setOnDismissListener(() -> {
            if (logVisible) {
                logVisible = false;
                btnToggleLog.setText("显示日志");
            }
        });
    }

    private void applyLogVisibility() {
        btnToggleLog.setText(logVisible ? "隐藏日志" : "显示日志");
        if (logVisible) {
            showLogPopup();
        } else {
            hideLogPopup();
        }
    }

    /** 日志框底边贴着开关上沿时，距屏幕底部的偏移（px）。 */
    private int logPopupBottomOffset() {
        int[] loc = new int[2];
        btnToggleLog.getLocationOnScreen(loc);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int btnTop = loc[1] > 0 ? loc[1] : screenH - dp(60);
        return Math.max(dp(8), screenH - btnTop + dp(6));
    }

    private void showLogPopup() {
        if (logPopup == null) return;
        popupLogRoot.animate().cancel();
        int bottomOffset = logPopupBottomOffset();
        if (!logPopup.isShowing()) {
            // 以日志框右下角（即开关所在位置）为缩放原点
            popupLogRoot.setPivotX(logPopupWidth);
            popupLogRoot.setPivotY(dp(LOG_PANEL_HEIGHT_DP));
            popupLogRoot.setScaleX(0.2f);
            popupLogRoot.setScaleY(0.2f);
            popupLogRoot.setAlpha(0f);
            logPopup.showAtLocation(rootContainer, Gravity.BOTTOM | Gravity.END, dp(16), bottomOffset);
        }
        popupLogRoot.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void hideLogPopup() {
        if (logPopup == null || !logPopup.isShowing()) return;
        popupLogRoot.animate()
                .scaleX(0.2f).scaleY(0.2f).alpha(0f)
                .setDuration(150)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!logVisible && logPopup != null && logPopup.isShowing()) {
                        logPopup.dismiss();
                    }
                })
                .start();
    }

    /** 设置里的开关决定提交页是否显示 WLAN / 飞行模式相关区域。 */
    private void applyNetworkVisibility() {
        if (networkBox == null || swShowNetwork == null) return;
        networkBox.setVisibility(swShowNetwork.isChecked() ? View.VISIBLE : View.GONE);
    }

    private void toggleLogPanel() {
        logVisible = !logVisible;
        applyLogVisibility();
    }

    private void setupTabs() {
        toggleGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            sectionSubmit.setVisibility(checkedId == R.id.btnTabSubmit ? View.VISIBLE : View.GONE);
            sectionList.setVisibility(checkedId == R.id.btnTabList ? View.VISIBLE : View.GONE);
            sectionReport.setVisibility(checkedId == R.id.btnTabReport ? View.VISIBLE : View.GONE);
            sectionCheck.setVisibility(checkedId == R.id.btnTabCheck ? View.VISIBLE : View.GONE);
            sectionSettings.setVisibility(checkedId == R.id.btnTabSettings ? View.VISIBLE : View.GONE);
        });
        toggleGroup.check(R.id.btnTabSubmit);
    }

    private void setupButtons() {
        findViewById(R.id.btnCheckIp).setOnClickListener(v -> checkIp());
        findViewById(R.id.btnSubmit).setOnClickListener(v -> startSubmit());
        findViewById(R.id.btnClearCodes).setOnClickListener(v -> etCodes.setText(""));
        findViewById(R.id.btnDirectPdd).setOnClickListener(v -> startGrab());
        findViewById(R.id.btnAutoRecognize).setOnClickListener(v -> onAutoRecognizeClick());
        findViewById(R.id.btnCameraRecognize).setOnClickListener(v -> onCameraRecognizeClick());
        findViewById(R.id.btnBadThingOnce).setOnClickListener(v -> startBadThingOnce());
        findViewById(R.id.btnBadThingN).setOnClickListener(v -> startBadThingN());
        findViewById(R.id.btnList).setOnClickListener(v -> refreshList());
        findViewById(R.id.btnReport).setOnClickListener(v -> startReport());
        findViewById(R.id.btnCheck).setOnClickListener(v -> startCheck());
        findViewById(R.id.btnSaveSettings).setOnClickListener(v -> saveSettings());
        findViewById(R.id.btnResetSettings).setOnClickListener(v -> resetSettings());

        btnWifiToggle.setOnClickListener(v -> onWifiToggleClick());
        btnAirplaneToggle.setOnClickListener(v -> onAirplaneToggleClick());
        btnToggleLog.setOnClickListener(v -> toggleLogPanel());
        tvNetStatus.setOnClickListener(v -> {
            if (!NetworkToggleService.isReady()) {
                showAccessibilityGuide();
            } else {
                refreshNetUi();
                toast("网络状态已刷新");
            }
        });

        btnStop.setOnClickListener(v -> {
            if (running.get()) {
                stopRequested = true;
                log("… 已请求停止，当前请求结束后会停下");
            }
        });
        btnCopyLog.setOnClickListener(v -> {
            String text = TextUtils.join("\n", logLines);
            if (text.isEmpty()) {
                toast("日志是空的");
                return;
            }
            copyToClipboard("运行日志", text);
            toast("日志已复制");
        });
        btnClearLog.setOnClickListener(v -> {
            logLines.clear();
            tvLog.setText("");
        });
        // 设置页的「识别后删除照片」开关：拨动即保存，无需再点保存设置
        swDeleteRecognized.setOnCheckedChangeListener((btn, checked) -> {
            if (loadingSettings) return;
            if (prefs != null) prefs.edit().putBoolean(KEY_DELETE_RECOGNIZED, checked).apply();
        });
        // 设置页的「提交页显示 WLAN / 飞行模式功能」开关：拨动即保存并立即生效
        swShowNetwork.setOnCheckedChangeListener((btn, checked) -> {
            if (loadingSettings) return;
            if (prefs != null) prefs.edit().putBoolean(KEY_SHOW_NETWORK, checked).apply();
            applyNetworkVisibility();
        });
        // 设置页的「识屏悬浮球」开关：拨动即保存并立即显示/隐藏小圆球；悬浮窗方案下打开时自动走授权引导
        swShowScreenBall.setOnCheckedChangeListener((btn, checked) -> {
            if (loadingSettings) return;
            if (prefs != null) prefs.edit().putBoolean(KEY_SHOW_SCREEN_BALL, checked).apply();
            NetworkToggleService.refreshScreenBall();
            ScreenProjectionService.refreshBall();
            if (checked && ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this))
                    && !ScreenProjectionService.isRunning()) {
                ensureProjectionMode(true);
            }
        });
        // 设置页的「识屏实现方案」单选：切换即保存并立即切换方案（录屏方案会引导授权）
        rgScreenMode.setOnCheckedChangeListener((group, checkedId) -> {
            onScreenModeChanged(checkedId == R.id.rbModeProjection
                    ? ScreenUiKit.MODE_PROJECTION : ScreenUiKit.MODE_ACCESSIBILITY);
        });
        btnStartProjection.setOnClickListener(v -> ensureProjectionMode(true));
    }

    // ---------------- 识屏方案切换（无障碍 / 悬浮窗 + MediaProjection） ----------------

    private void onScreenModeChanged(String mode) {
        if (loadingSettings || prefs == null) return;
        prefs.edit().putString(ScreenUiKit.KEY_SCREEN_MODE, mode).apply();
        if (ScreenUiKit.MODE_PROJECTION.equals(mode)) {
            NetworkToggleService.refreshScreenBall();
            ensureProjectionMode(true);
        } else {
            ScreenProjectionService.stopIfRunning(this);
            NetworkToggleService.refreshScreenBall();
            if (!NetworkToggleService.isReady()) {
                screenBallGuideShown = false;
                maybeGuideScreenBall();
            }
        }
        updateProjectionUi();
    }

    /** 录屏方案：检查悬浮窗权限 -> 申请录屏授权 -> 启动 ScreenProjectionService。 */
    private void ensureProjectionMode(boolean askWhenMissing) {
        if (!ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this))) return;
        if (ScreenProjectionService.isRunning()) {
            updateProjectionUi();
            return;
        }
        if (!ScreenProjectionService.isOverlayAllowed(this)) {
            if (!askWhenMissing) return;
            pendingProjectionStart = true;
            toast("请先授予「显示在其他应用上层」悬浮窗权限");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                pendingProjectionStart = false;
                toast("无法打开悬浮窗权限设置：" + describe(e));
            }
            return;
        }
        requestProjectionConsent();
    }

    private void requestProjectionConsent() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIFICATIONS);
            return;
        }
        continueProjectionConsent();
    }

    private void continueProjectionConsent() {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) throw new IllegalStateException("系统未提供 MediaProjectionManager");
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_PROJECTION);
        } catch (Exception e) {
            toast("无法发起录屏授权：" + describe(e));
        }
    }

    private void startProjectionService(final int resultCode, final Intent data) {
        final Runnable start = () -> {
            Intent svc = new Intent(this, ScreenProjectionService.class);
            svc.putExtra(ScreenProjectionService.EXTRA_RESULT_CODE, resultCode);
            svc.putExtra(ScreenProjectionService.EXTRA_RESULT_DATA, data);
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    ContextCompat.startForegroundService(this, svc);
                } else {
                    startService(svc);
                }
                toast("录屏识屏已启动");
            } catch (Exception e) {
                toast("启动录屏识屏失败：" + describe(e));
            }
            mainHandler.postDelayed(this::updateProjectionUi, 500);
        };
        if (ScreenProjectionService.isRunning()) {
            ScreenProjectionService.stopIfRunning(this);
            mainHandler.postDelayed(start, 700);
        } else {
            start.run();
        }
    }

    private void updateProjectionUi() {
        if (tvProjectionStatus == null) return;
        boolean projection = ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this));
        if (rgScreenMode != null) {
            loadingSettings = true;
            (projection ? rbModeProjection : rbModeAccessibility).setChecked(true);
            loadingSettings = false;
        }
        if (btnStartProjection != null) {
            btnStartProjection.setVisibility(projection ? View.VISIBLE : View.GONE);
        }
        if (!projection) {
            tvProjectionStatus.setText("当前识屏方案：无障碍识屏（使用系统无障碍截图，需开启无障碍服务）");
        } else if (!ScreenProjectionService.isOverlayAllowed(this)) {
            tvProjectionStatus.setText("当前识屏方案：悬浮窗 + 录屏授权 · 尚未授予悬浮窗权限，点下方按钮授权");
        } else if (ScreenProjectionService.isRunning()) {
            tvProjectionStatus.setText("当前识屏方案：悬浮窗 + 录屏授权 · 录屏识屏运行中");
        } else {
            tvProjectionStatus.setText("当前识屏方案：悬浮窗 + 录屏授权 · 尚未授权录屏，点下方按钮启动");
        }
    }

    private String formatDurationSeconds(int ms) {
        if (ms % 1000 == 0) return String.valueOf(ms / 1000);
        return String.format(Locale.US, "%.1f", ms / 1000.0);
    }

    private int readDurationMs(EditText et, int defMs) {
        String s = et.getText().toString().trim();
        if (s.isEmpty()) return defMs;
        try {
            double v = Double.parseDouble(s);
            if (Double.isNaN(v) || v < ScreenUiKit.MIN_RESULT_DURATION_MS / 1000.0
                    || v > ScreenUiKit.MAX_RESULT_DURATION_MS / 1000.0) return -1;
            return (int) Math.round(v * 1000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---------------- 任务调度 ----------------

    private void runTask(String title, Task task) {
        if (!running.compareAndSet(false, true)) {
            toast("任务进行中，请等待完成或点「停止」");
            return;
        }
        stopRequested = false;
        tvLogTitle.setText("运行日志 · " + title + "中…");
        btnStop.setAlpha(1f);
        executor.execute(() -> {
            try {
                task.run();
            } catch (Exception e) {
                log("✗ 出错：" + describe(e));
                notifyResult("✗ 出错：" + describe(e));
            } finally {
                mainHandler.post(this::finishTask);
            }
        });
    }

    private void finishTask() {
        running.set(false);
        stopRequested = false;
        tvLogTitle.setText("运行日志");
        btnStop.setAlpha(0.4f);
    }

    private boolean isStopRequested() {
        return stopRequested;
    }

    // ---------------- 各功能 ----------------

    private void checkIp() {
        runTask("检测封号", () -> {
            HelperApi.IpResult r = api.ipcheck(this::isStopRequested, this::log);
            log("检测出口：" + r.exitLabel);
            log("当前出口 IP：" + r.ipInfo);
            if (r.error != null) {
                log("⚠ " + r.error);
            } else if (r.banned) {
                log("❌ 当前出口 IP 已被封 —— add 提交接口返回 403。");
            } else {
                log("✅ 当前出口 IP 未被封，可以正常提交。");
            }
            log("一键抢码接口：" + (r.grabOk ? "✅ 可用" : "⚠ " + (r.grabMsg == null || r.grabMsg.isEmpty() ? "不可用" : r.grabMsg)));
            mainHandler.post(() -> updateIpStatus(r));
        });
    }

    private void updateIpStatus(HelperApi.IpResult r) {
        if (r.error != null) {
            tvIpStatus.setText("⚠ 检测失败：" + r.error);
            tvIpStatus.setTextColor(ContextCompat.getColor(this, R.color.warn));
        } else if (r.banned) {
            tvIpStatus.setText("❌ 出口已被封（" + r.exitLabel + "）");
            tvIpStatus.setTextColor(ContextCompat.getColor(this, R.color.err));
        } else {
            tvIpStatus.setText("✅ 出口未被封（" + r.exitLabel + "）");
            tvIpStatus.setTextColor(ContextCompat.getColor(this, R.color.ok));
        }
    }

    private void startSubmit() {
        String raw = etCodes.getText().toString().trim();
        if (raw.isEmpty()) {
            toast("请先输入互助码");
            return;
        }
        final List<String> parts = new ArrayList<>();
        for (String p : raw.split("[\\s,，;；]+")) {
            if (!p.isEmpty()) parts.add(p);
        }
        if (parts.isEmpty()) {
            toast("请先输入互助码");
            return;
        }
        // 点击提交后立即清空输入框
        etCodes.setText("");
        runTask("提交", () -> runSubmitCodes(parts));
    }

    /** 提交一组互助码（须在 runTask 的任务线程里调用）。 */
    private void runSubmitCodes(List<String> parts) {
        final int[] counts = new int[2]; // [0]=成功数 [1]=失败数
        final String[] firstFail = {null};
        api.submitCodes(parts, this::isStopRequested, msg -> {
            log(msg);
            if (msg.startsWith("✓ ")) {
                counts[0]++;
            } else if (msg.startsWith("✗ ")) {
                counts[1]++;
                if (firstFail[0] == null) firstFail[0] = msg.substring(2).trim();
            }
        });
        int ok = counts[0], fail = counts[1];
        if (ok > 0 && fail == 0) {
            // 提交成功务必通知（即使日志面板正展开着）
            notifyResult("✓ 提交成功 " + ok + " 个互助码", true);
        } else if (ok > 0) {
            notifyResult("提交完成：成功 " + ok + "，失败 " + fail, true);
        } else if (fail > 0) {
            notifyResult("✗ 提交失败：" + (firstFail[0] == null ? "未知原因" : firstFail[0]));
        } else if (isStopRequested()) {
            notifyResult("已停止提交");
        }
    }

    // ---------------- 自动识别（最新照片 → 9 位码 → 自动提交） ----------------

    /** Android 13+ 用 READ_MEDIA_IMAGES；Android 14+ 允许用户只选部分照片（VISUAL_USER_SELECTED）；更早版本用 READ_EXTERNAL_STORAGE。 */
    private boolean hasImagePermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) return true;
            return Build.VERSION.SDK_INT >= 34
                    && checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void onAutoRecognizeClick() {
        if (running.get()) {
            toast("任务进行中，请等待完成或点「停止」");
            return;
        }
        if (!hasImagePermission()) {
            if (Build.VERSION.SDK_INT >= 34) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_MEDIA_IMAGES,
                        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                }, REQ_READ_IMAGES);
            } else if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{Manifest.permission.READ_MEDIA_IMAGES}, REQ_READ_IMAGES);
            } else {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_READ_IMAGES);
            }
            return;
        }
        // Android 9 及以下删除相册里别的应用存下的照片还需写存储权限
        if (swDeleteRecognized.isChecked() && Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_READ_IMAGES);
            return;
        }
        recognizeLatestPhotoAndSubmit();
    }

    private boolean canDeleteOnOldAndroid() {
        return Build.VERSION.SDK_INT >= 29 || !swDeleteRecognized.isChecked()
                || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            // 通知权限仅用于录屏前台服务通知，是否授予都继续申请录屏授权
            continueProjectionConsent();
            return;
        }
        if (requestCode != REQ_READ_IMAGES) return;
        if (hasImagePermission() && canDeleteOnOldAndroid()) {
            recognizeLatestPhotoAndSubmit();
        } else if (!hasImagePermission()) {
            toast("未获得相册权限，无法识别最新照片");
        } else {
            toast("未获得存储写权限，无法删除识别照片；可在设置中关闭「识别后删除照片」");
        }
    }

    /** 自动识别相册最新照片里的 9 位邀请码，识别到就直接提交。 */
    private void recognizeLatestPhotoAndSubmit() {
        final boolean deleteAfter = swDeleteRecognized.isChecked();
        toast("正在识别最新照片…");
        runTask("自动识别", () -> {
            log("正在读取相册最新照片并识别文字…");
            PhotoCodeReader.Result result;
            try {
                result = PhotoCodeReader.recognizeLatest(getApplicationContext());
            } catch (Exception e) {
                log("✗ 识别失败：" + describe(e));
                notifyResult("✗ 识别失败：" + describe(e));
                return;
            }
            if (isStopRequested()) {
                notifyResult("已停止识别");
                return;
            }
            String code = result.code;
            if (code == null) {
                log("✗ 最新照片里没有识别到 9 位数字邀请码");
                log("提示：请确认最新一张照片是拼多多邀请码截图，且数字清晰完整。");
                notifyResult("✗ 最新照片里没识别到 9 位数字");
                return;
            }
            // 识别成功 → 按设置删除这张照片（并生成要附加到通知里的删除结果文本）
            String deleteNote = "";
            if (deleteAfter) {
                deleteNote = deleteRecognizedPhoto(result.photoUri);
            }
            log("✓ 已从最新照片识别到邀请码：" + code + "，自动提交" + deleteNote);
            notifyResult("✓ 识别到 " + code + "，开始自动提交" + deleteNote);
            runSubmitCodes(Collections.singletonList(code));
        });
    }

    /** 删除识别成功的相册照片（在任务线程调用）；返回附加到识别成功通知后的提示文本。 */
    private String deleteRecognizedPhoto(Uri uri) {
        if (uri == null) return "（未找到识别照片）";
        try {
            int rows = getContentResolver().delete(uri, null, null);
            if (rows > 0) {
                log("✓ 已删除识别成功的照片");
                return "（已删除识别照片）";
            }
            return "（未删除识别照片：相册中已不存在）";
        } catch (SecurityException se) {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    PendingIntent pi = MediaStore.createDeleteRequest(
                            getContentResolver(), Collections.singletonList(uri));
                    requestDeleteConfirmation(pi.getIntentSender());
                    return "（请在弹窗中确认删除识别照片）";
                } catch (Exception e) {
                    return "（自动删除识别照片失败：" + describe(e) + "）";
                }
            }
            if (Build.VERSION.SDK_INT == 29 && se instanceof RecoverableSecurityException) {
                try {
                    requestDeleteConfirmation(((RecoverableSecurityException) se)
                            .getUserAction().getActionIntent().getIntentSender());
                    return "（请在弹窗中确认删除识别照片）";
                } catch (Exception e) {
                    return "（自动删除识别照片失败：" + describe(e) + "）";
                }
            }
            return "（未删除识别照片：无权限）";
        } catch (Exception e) {
            return "（自动删除识别照片失败：" + describe(e) + "）";
        }
    }

    private void requestDeleteConfirmation(IntentSender sender) {
        mainHandler.post(() -> {
            try {
                startIntentSenderForResult(sender, REQ_DELETE_PHOTO, null, 0, 0, 0);
            } catch (Exception e) {
                toast("发起删除确认失败：" + describe(e));
            }
        });
    }

    // ---------------- 拍照识别（调用系统相机 → 识别 → 自动提交） ----------------

    private void onCameraRecognizeClick() {
        if (running.get()) {
            toast("任务进行中，请等待完成或点「停止」");
            return;
        }
        Intent take = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (take.resolveActivity(getPackageManager()) == null) {
            toast("没有找到可用的相机应用");
            return;
        }
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.exists() && !dir.mkdirs()) {
                toast("创建临时照片目录失败");
                return;
            }
            File file = new File(dir, "capture_" + System.currentTimeMillis() + ".jpg");
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            take.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            take.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            pendingPhotoFile = file;
            startActivityForResult(take, REQ_TAKE_PHOTO);
        } catch (Exception e) {
            toast("打开相机失败：" + describe(e));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SCREEN_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                startProjectionService(resultCode, data);
            } else {
                toast("已取消录屏授权，悬浮窗 + 录屏方案未启动");
            }
            updateProjectionUi();
            return;
        }
        if (requestCode == REQ_DELETE_PHOTO) {
            if (resultCode == RESULT_OK) {
                log("✓ 已删除识别照片");
                toast("✓ 已删除识别照片");
            } else {
                log("未删除识别照片（已取消确认）");
                toast("未删除识别照片");
            }
            return;
        }
        if (requestCode != REQ_TAKE_PHOTO) return;
        File photo = pendingPhotoFile;
        pendingPhotoFile = null;
        if (resultCode != RESULT_OK || photo == null || !photo.exists() || photo.length() == 0) {
            deleteCacheFile(photo);
            toast("已取消拍照");
            return;
        }
        recognizeCapturedPhotoAndSubmit(photo);
    }

    /** 识别相机刚拍的照片（临时文件，不属于相册），识别到 9 位邀请码就自动提交，识别完立即清理临时文件。 */
    private void recognizeCapturedPhotoAndSubmit(File photo) {
        toast("正在识别照片…");
        runTask("拍照识别", () -> {
            try {
                log("正在识别刚拍摄的照片…");
                String code;
                try {
                    code = PhotoCodeReader.recognizeCode(getApplicationContext(), Uri.fromFile(photo));
                } catch (Exception e) {
                    log("✗ 识别失败：" + describe(e));
                    notifyResult("✗ 识别失败：" + describe(e));
                    return;
                }
                if (isStopRequested()) {
                    notifyResult("已停止识别");
                    return;
                }
                if (code == null) {
                    log("✗ 照片里没有识别到 9 位数字邀请码");
                    log("提示：请对准拼多多邀请码截图或屏幕重新拍摄，保证数字清晰完整。");
                    notifyResult("✗ 照片里没识别到 9 位数字");
                    return;
                }
                log("✓ 已从照片识别到邀请码：" + code + "，自动提交");
                notifyResult("✓ 识别到 " + code + "，开始自动提交");
                runSubmitCodes(Collections.singletonList(code));
            } finally {
                deleteCacheFile(photo);
            }
        });
    }

    private static void deleteCacheFile(File f) {
        try {
            if (f != null && f.exists()) f.delete();
        } catch (Exception ignore) {
        }
    }

    /** 悬浮面板「抢码直达」入口：复用主界面的智能直达（抢码 + 跳转拼多多）。 */
    public static void triggerQuickGrab() {
        MainActivity a = current;
        if (a != null) a.startGrab();
    }

    /** 悬浮面板「退出」入口：关闭界面、停止服务、结束进程；下次打开 App 自动恢复悬浮面板。 */
    public static void exitApp(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(ScreenUiKit.PREF_NAME, MODE_PRIVATE);
            sp.edit()
                    .putBoolean(PREF_SHOW_BALL_BEFORE_EXIT, sp.getBoolean(ScreenUiKit.KEY_SHOW_SCREEN_BALL, true))
                    .putBoolean(ScreenUiKit.KEY_SHOW_SCREEN_BALL, false)
                    .apply();
        } catch (Exception ignored) {
        }
        try {
            ctx.stopService(new Intent(ctx, ScreenProjectionService.class));
        } catch (Exception ignored) {
        }
        try {
            ctx.stopService(new Intent(ctx, NetworkToggleService.class));
        } catch (Exception ignored) {
        }
        MainActivity a = current;
        if (a != null) {
            try {
                a.finishAffinity();
            } catch (Exception ignored) {
            }
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                android.os.Process.killProcess(android.os.Process.myPid());
            } catch (Exception ignored) {
            }
            System.exit(0);
        }, 300);
    }

    private void startGrab() {
        runTask("智能直达", () -> {
            final String[] grabError = {null};
            String code = api.grabOneCode(this::isStopRequested, msg -> {
                log(msg);
                if (msg.startsWith("✗ ")) grabError[0] = msg.substring(2).trim();
            });
            if (code == null) {
                if (isStopRequested()) {
                    notifyResult("已停止抢码");
                } else {
                    notifyResult("✗ 抢码失败" + (grabError[0] == null ? "" : "：" + grabError[0]));
                }
                return;
            }
            notifyResult("✓ 抢到 " + code + "，正在直达拼多多");
            mainHandler.post(() -> {
                lastGrabbed.clear();
                lastGrabbed.add(code);
                jumpToPdd(code);
            });
        });
    }

    /**
     * 干坏事×1：用「一键领取（onekey）」接口连领最多 CONSUME_BATCH(5) 个码并消耗（不跳转拼多多）。
     * 只执行一次、不重置网络，不需要无障碍服务。
     */
    private void startBadThingOnce() {
        final int count = HelperApi.CONSUME_BATCH;
        runTask("干坏事×1", () -> {
            log("干坏事×1：用「一键领取」接口从队列最前面连领并消耗最多 " + count + " 条码（不跳转拼多多、不重置网络）…");
            HelperApi.ConsumeResult r = api.consumeBatch(count, this::isStopRequested, this::log);
            if (r.error != null) {
                String msg = "✗ 干坏事×1：已消耗 " + r.consumed + "/" + count + " 条 — " + r.error;
                log(msg);
                notifyResult(msg, true);
            } else if (r.stopped) {
                notifyResult("已停止干坏事×1（已消耗 " + r.consumed + "/" + count + " 条）", true);
            } else {
                notifyResult("✓ 干坏事×1 完成：已消耗 " + r.consumed + "/" + count + " 条码（未使用）", true);
            }
        });
    }

    /**
     * 干坏事×N：用「一键领取（onekey）」接口把队列最前面的码连续领走消耗（不跳转拼多多）。
     * 该接口每个出口 IP 每分钟最多领取 5 条，所以每成功领取 5 个自动 ✈️重置 网络（飞行模式 开→关）后接着领取；
     * 遇到限流（429）/出口被封（403）也会自动重置网络再继续。自动重置网络需要无障碍服务。
     */
    private void startBadThingN() {
        int n = readInt(etBadCount, DEFAULT_BAD_COUNT, 1, 100);
        final int count = n < 0 ? DEFAULT_BAD_COUNT : n;
        if (!NetworkToggleService.isReady()) {
            log("✗ 干坏事×N需要无障碍服务来自动 ✈️重置 网络，请先开启");
            toast("请先开启「福袋互助工具」的无障碍服务（点上方状态文字），干坏事×N才能自动重置网络");
            showAccessibilityGuide();
            return;
        }
        runTask("干坏事×N", () -> {
            log("干坏事×N：用「一键领取」接口从队列最前面连续领取并消耗（不跳转拼多多），目标 " + count
                    + " 条；领取接口每 IP 每分钟最多 5 条，每领满 " + HelperApi.CONSUME_BATCH + " 条自动 ✈️重置 网络后继续…");
            HelperApi.ConsumeResult r = api.consumeQueueByGrab(count, this::isStopRequested, this::log,
                    this::performNetworkReset);
            if (r.error != null) {
                String msg = "✗ 干坏事×N中止（已消耗 " + r.consumed + "/" + count + "）：" + r.error;
                log(msg);
                notifyResult(msg, true);
            } else if (r.stopped) {
                String msg = "已停止干坏事×N（已消耗 " + r.consumed + "/" + count + "）";
                log(msg);
                notifyResult(msg, true);
            } else {
                notifyResult("✓ 干坏事×N完成：已消耗 " + r.consumed + "/" + count + " 条码", true);
            }
        });
    }

    /** 与网页版「智能直达」一致：复制互助码 → 打开拼多多搜索直达该码。 */
    private void jumpToPdd(String code) {
        copyToClipboard("互助码", code);
        String url = "pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key="
                + android.net.Uri.encode(code);
        Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
        intent.setPackage(PDD_PACKAGE);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
            log("✓ 已复制 " + code + "，正在打开拼多多直达…");
        } catch (Exception e) {
            // 没有 activity 能处理该 scheme：尝试只拉起拼多多主界面，用户粘贴使用
            Intent launch = getPackageManager().getLaunchIntentForPackage(PDD_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(launch);
                    log("⚠ 未能直达搜索页，已打开拼多多并复制互助码 " + code + "，请粘贴使用");
                    toast("已复制互助码，请在拼多多粘贴使用");
                    return;
                } catch (Exception ignore) {
                }
            }
            log("✗ 未能打开拼多多（可能未安装或版本不支持直达）：" + describe(e));
            toast("已复制互助码，未能在本机打开拼多多");
        }
    }

    private void copyGrabbed() {
        if (lastGrabbed.isEmpty()) {
            toast("本次运行还没有抢到码");
            return;
        }
        copyToClipboard("抢到的互助码", TextUtils.join("\n", lastGrabbed));
        toast("已复制 " + lastGrabbed.size() + " 个码");
    }

    private void refreshList() {
        final int count = readInt(etListCount, 20, 1, 100);
        if (count < 0) {
            toast("队列条数请填写 1~100 的数字");
            return;
        }
        runTask("队列", () -> api.list(count, this::isStopRequested, this::log));
    }

    private void startReport() {
        final String target = etReport.getText().toString().trim();
        if (target.isEmpty()) {
            toast("请输入要举报的码或队列 ID");
            return;
        }
        runTask("举报", () -> api.report(target, this::isStopRequested, this::log));
    }

    private void startCheck() {
        final String number = etCheck.getText().toString().trim();
        if (!number.matches("^\\d{8,9}$")) {
            toast("请输入 8~9 位数字互助码");
            return;
        }
        runTask("查询", () -> api.check(number, this::isStopRequested, this::log));
    }

    // ---------------- 网络控制（WLAN / 飞行模式） ----------------

    /** 干坏事的自动重置线程等待单次网络切换结果用。 */
    private final Object netWaitLock = new Object();
    private boolean netWaitDone;
    private boolean netWaitOk;

    private final NetworkToggleService.Listener netListener =
            (kind, finished, success, nowOn, message) -> {
                if (!finished) {
                    tvNetStatus.setText(message);
                    return;
                }
                synchronized (netWaitLock) {
                    netWaitDone = true;
                    netWaitOk = success;
                    netWaitLock.notifyAll();
                }
                netUpdating = false;
                setNetButtonsEnabled(true);
                log((success ? "✓ " : "✗ ") + message);
                toast(message);
                refreshNetUi();
            };

    /** 干坏事每 5 个（或遇到限流/封 IP）时调用：飞行模式 开→关，等网络恢复后返回 true。 */
    private boolean performNetworkReset(BooleanSupplier stop, HelperApi.Logger log) {
        NetworkToggleService svc = NetworkToggleService.get();
        if (svc == null) {
            log.log("✗ 无障碍服务未开启，无法自动切换飞行模式");
            return false;
        }
        if (!awaitNetworkServiceIdle(svc, stop, 15000)) {
            log.log("✗ 等待上一次网络切换结束超时");
            return false;
        }
        if (!setAirplaneAndWait(svc, true, stop, log)) return false;
        if (!sleepInterruptible(stop, 1800)) return false;
        if (!setAirplaneAndWait(svc, false, stop, log)) return false;
        if (!waitForNetwork(stop, 25000, log)) return false;
        log.log("✓ 网络重置完成（飞行模式 开→关），继续消耗…");
        return true;
    }

    private boolean awaitNetworkServiceIdle(NetworkToggleService svc, BooleanSupplier stop, long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (svc.isBusy()) {
            if (stop.getAsBoolean()) return false;
            if (SystemClock.uptimeMillis() > deadline) return false;
            if (!sleepInterruptible(stop, 150)) return false;
        }
        return true;
    }

    /** 把飞行模式切到 targetOn 并等待无障碍服务完成点击（最长 18 秒）。 */
    private boolean setAirplaneAndWait(NetworkToggleService svc, boolean targetOn,
                                       BooleanSupplier stop, HelperApi.Logger log) {
        if (isAirplaneOn() == targetOn) return true;
        if (svc.isBusy()) {
            log.log("✗ 网络切换正忙，稍后再试");
            return false;
        }
        synchronized (netWaitLock) {
            netWaitDone = false;
            netWaitOk = false;
        }
        if (isAirplaneOn() == targetOn) return true;
        boolean started = svc.toggleAirplane(); // 当前状态与目标相反时，切换即到达目标状态
        if (!started) {
            log.log("✗ 无法启动自动切换（无障碍服务未就绪）");
            return false;
        }
        long deadline = SystemClock.uptimeMillis() + 18000;
        synchronized (netWaitLock) {
            while (!netWaitDone) {
                if (stop.getAsBoolean()) return false;
                long left = deadline - SystemClock.uptimeMillis();
                if (left <= 0) {
                    log.log("✗ 等待" + (targetOn ? "开启" : "关闭") + "飞行模式超时");
                    return false;
                }
                try {
                    netWaitLock.wait(Math.min(200, left));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            if (!netWaitOk) {
                log.log("✗ 自动切换飞行模式失败");
                return false;
            }
        }
        long stateDeadline = SystemClock.uptimeMillis() + 3000;
        while (isAirplaneOn() != targetOn) {
            if (stop.getAsBoolean()) return false;
            if (SystemClock.uptimeMillis() > stateDeadline) {
                log.log("✗ 飞行模式状态未变为" + (targetOn ? "开启" : "关闭"));
                return false;
            }
            if (!sleepInterruptible(stop, 150)) return false;
        }
        return true;
    }

    /** 等待移动网络/互联网重新可用（飞行模式关闭后）。 */
    private boolean waitForNetwork(BooleanSupplier stop, long timeoutMs, HelperApi.Logger log) {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < deadline) {
            if (stop.getAsBoolean()) return false;
            try {
                if (cm != null) {
                    Network n = cm.getActiveNetwork();
                    if (n != null) {
                        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                        if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                            return true;
                        }
                    }
                }
            } catch (Exception ignore) {
            }
            if (!sleepInterruptible(stop, 300)) return false;
        }
        log.log("✗ 重置后等待网络恢复超时");
        return false;
    }

    /** 可被「停止」中断的等待。返回 false 表示已停止。 */
    private static boolean sleepInterruptible(BooleanSupplier stop, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            if (stop.getAsBoolean()) return false;
            long left = end - System.currentTimeMillis();
            if (left <= 0) return true;
            try {
                Thread.sleep(Math.min(100L, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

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

    private void refreshNetUi() {
        if (tvNetStatus == null) return;
        boolean wifi = isWifiOn();
        boolean airplane = isAirplaneOn();
        boolean svc = NetworkToggleService.isReady();
        if (!netUpdating) {
            btnWifiToggle.setText(wifi ? "关闭 WLAN" : "开启 WLAN");
            btnAirplaneToggle.setText("✈️重置");
            tvNetStatus.setText("WLAN：" + (wifi ? "已开启" : "已关闭")
                    + "　飞行模式：" + (airplane ? "已开启" : "已关闭")
                    + "　辅助服务：" + (svc ? "已开启" : "未开启（点此开启）"));
        }
        tvNetStatus.setTextColor(ContextCompat.getColor(this,
                svc ? R.color.text_secondary : R.color.warn));
    }

    private void setNetButtonsEnabled(boolean enabled) {
        btnWifiToggle.setEnabled(enabled);
        btnAirplaneToggle.setEnabled(enabled);
        btnWifiToggle.setAlpha(enabled ? 1f : 0.5f);
        btnAirplaneToggle.setAlpha(enabled ? 1f : 0.5f);
    }

    private void onWifiToggleClick() {
        if (netUpdating) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            try {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm == null) {
                    toast("系统没有 WLAN 服务");
                    return;
                }
                boolean target = !wm.isWifiEnabled();
                boolean ok = wm.setWifiEnabled(target);
                String msg = ok ? ("WLAN " + (target ? "已开启" : "已关闭")) : "系统拒绝了 WLAN 切换";
                toast(msg);
                log((ok ? "✓ " : "✗ ") + msg);
            } catch (Exception e) {
                toast("切换 WLAN 失败：" + describe(e));
            }
            refreshNetUi();
            return;
        }
        requestToggle(NetworkToggleService.KIND_WIFI);
    }

    private void onAirplaneToggleClick() {
        if (netUpdating) return;
        requestToggle(NetworkToggleService.KIND_AIRPLANE);
    }

    private void requestToggle(String kind) {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if ((pm != null && !pm.isInteractive()) || (km != null && km.isKeyguardLocked())) {
            toast("请先点亮并解锁屏幕，再切换网络开关");
            return;
        }
        NetworkToggleService svc = NetworkToggleService.get();
        if (svc == null) {
            showAccessibilityGuide();
            return;
        }
        boolean started = NetworkToggleService.KIND_AIRPLANE.equals(kind)
                ? svc.toggleAirplane() : svc.toggleWifi();
        if (started) {
            netUpdating = true;
            setNetButtonsEnabled(false);
        }
    }

    private void showAccessibilityGuide() {
        new AlertDialog.Builder(this)
                .setTitle("开启无障碍服务")
                .setMessage("自动切换 WLAN / 飞行模式（以及可选的「无障碍识屏」方案）需要开启本应用的无障碍服务——在系统无障碍列表里显示的名称为「汐汐工具」，用来展开系统控制中心并点击对应磁贴；选择无障碍识屏方案时只在本机离线识别屏幕文字，不会上传屏幕内容。\n\n"
                        + "开启方法：设置 → 更多设置 → 无障碍 → 已下载的应用（或已安装的服务）→ 汐汐工具 → 开启。\n\n"
                        + "小米 / HyperOS 提示：如果开关是灰色或提示受限，请到 系统设置 → 应用设置 → 应用管理 → 福袋互助工具 → 右上角 ⋮ → 允许受限设置，再回来开启。\n\n"
                        + "提示：识屏功能默认使用「悬浮窗 + 录屏授权」方案，不需要开启无障碍服务。")
                .setPositiveButton("去开启", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception e) {
                        toast("无法打开无障碍设置：" + describe(e));
                    }
                })
                .setNeutralButton("已开启，刷新", (d, w) -> {
                    refreshNetUi();
                    toast(NetworkToggleService.isReady() ? "无障碍服务已就绪" : "尚未检测到无障碍服务，请确认已打开开关");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 设置 ----------------

    private void loadSettings() {
        String proxyStr = prefs.getString("proxies", "");
        int min = prefs.getInt("min_interval", DEFAULT_MIN);
        int max = prefs.getInt("max_interval", DEFAULT_MAX);
        int cd = prefs.getInt("cooldown_sec", DEFAULT_COOLDOWN);
        int retry = prefs.getInt("max_retry", DEFAULT_RETRY);
        int badCount = prefs.getInt(KEY_BAD_COUNT, DEFAULT_BAD_COUNT);

        loadingSettings = true;
        etProxies.setText(proxyStr);
        etMinInterval.setText(String.valueOf(min));
        etMaxInterval.setText(String.valueOf(max));
        etCooldown.setText(String.valueOf(cd));
        etRetry.setText(String.valueOf(retry));
        etBadCount.setText(String.valueOf(badCount));
        swDeleteRecognized.setChecked(prefs.getBoolean(KEY_DELETE_RECOGNIZED, true));
        swShowNetwork.setChecked(prefs.getBoolean(KEY_SHOW_NETWORK, true));
        swShowScreenBall.setChecked(prefs.getBoolean(KEY_SHOW_SCREEN_BALL, true));
        boolean projection = ScreenUiKit.MODE_PROJECTION.equals(ScreenUiKit.screenMode(this));
        rbModeProjection.setChecked(projection);
        rbModeAccessibility.setChecked(!projection);
        etResultDuration.setText(formatDurationSeconds(ScreenUiKit.resultDurationMs(this)));
        loadingSettings = false;
        applyNetworkVisibility();
        NetworkToggleService.refreshScreenBall();
        ScreenProjectionService.refreshBall();
        updateProjectionUi();

        api.applySettings(parseProxyLines(proxyStr), min, max, cd * 1000L, retry);
    }

    private List<String> parseProxyLines(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null) return list;
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            if (s.startsWith("http://") || s.startsWith("socks5://")) list.add(s);
        }
        return list;
    }

    private void saveSettings() {
        String proxyRaw = etProxies.getText().toString();
        final List<String> list = new ArrayList<>();
        for (String line : proxyRaw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            if (!s.startsWith("http://") && !s.startsWith("socks5://")) {
                toast("代理格式不正确：" + s + "\n仅支持 http:// 与 socks5:// 开头");
                return;
            }
            int idx = s.indexOf("://");
            if (idx < 0 || s.length() <= idx + 3) {
                toast("代理地址不完整：" + s);
                return;
            }
            list.add(s);
        }

        final int min = readInt(etMinInterval, DEFAULT_MIN, 0, 60000);
        final int max = readInt(etMaxInterval, DEFAULT_MAX, 0, 60000);
        final int cd = readInt(etCooldown, DEFAULT_COOLDOWN, 1, 600);
        final int retry = readInt(etRetry, DEFAULT_RETRY, 1, 10);
        final int badCount = readInt(etBadCount, DEFAULT_BAD_COUNT, 1, 100);
        if (min < 0 || max < 0 || cd < 0 || retry < 0 || badCount < 0) {
            toast("请检查间隔 / 冷却 / 重试次数 / 干坏事数量：须为规定范围内的数字");
            return;
        }
        final int durationMs = readDurationMs(etResultDuration, ScreenUiKit.DEFAULT_RESULT_DURATION_MS);
        if (durationMs < 0) {
            toast("识屏结果提示时长须为 0.5 ~ 60 之间的秒数");
            return;
        }
        final String screenMode = rbModeProjection.isChecked()
                ? ScreenUiKit.MODE_PROJECTION : ScreenUiKit.MODE_ACCESSIBILITY;
        if (max < min) {
            toast("提交间隔上限不能小于下限");
            return;
        }

        prefs.edit()
                .putString("proxies", TextUtils.join("\n", list))
                .putInt("min_interval", min)
                .putInt("max_interval", max)
                .putInt("cooldown_sec", cd)
                .putInt("max_retry", retry)
                .putInt(KEY_BAD_COUNT, badCount)
                .putBoolean(KEY_DELETE_RECOGNIZED, swDeleteRecognized.isChecked())
                .putBoolean(KEY_SHOW_NETWORK, swShowNetwork.isChecked())
                .putBoolean(KEY_SHOW_SCREEN_BALL, swShowScreenBall.isChecked())
                .putString(ScreenUiKit.KEY_SCREEN_MODE, screenMode)
                .putInt(ScreenUiKit.KEY_RESULT_DURATION_MS, durationMs)
                .apply();
        api.applySettings(list, min, max, cd * 1000L, retry);
        if (ScreenUiKit.MODE_PROJECTION.equals(screenMode)) {
            NetworkToggleService.refreshScreenBall();
            ScreenProjectionService.refreshBall();
        } else {
            ScreenProjectionService.stopIfRunning(this);
            NetworkToggleService.refreshScreenBall();
        }
        updateProjectionUi();
        toast("设置已保存");
        log("设置已保存：间隔 " + min + "~" + max + "ms，冷却 " + cd + "秒，重试 " + retry + " 次，"
                + (list.isEmpty() ? "未配置代理（使用本机网络）" : "已配置 " + list.size() + " 条代理")
                + "，干坏事数量：" + badCount + " 条"
                + "，识别后删除照片：" + (swDeleteRecognized.isChecked() ? "开" : "关")
                + "，提交页显示网络功能：" + (swShowNetwork.isChecked() ? "开" : "关")
                + "，识屏悬浮球：" + (swShowScreenBall.isChecked() ? "开" : "关")
                + "，识屏方案：" + (ScreenUiKit.MODE_PROJECTION.equals(screenMode) ? "悬浮窗+录屏授权" : "无障碍识屏")
                + "，识屏结果提示时长：" + formatDurationSeconds(durationMs) + " 秒");
    }

    private void resetSettings() {
        loadingSettings = true;
        etProxies.setText("");
        etMinInterval.setText(String.valueOf(DEFAULT_MIN));
        etMaxInterval.setText(String.valueOf(DEFAULT_MAX));
        etCooldown.setText(String.valueOf(DEFAULT_COOLDOWN));
        etRetry.setText(String.valueOf(DEFAULT_RETRY));
        etBadCount.setText(String.valueOf(DEFAULT_BAD_COUNT));
        swDeleteRecognized.setChecked(true);
        swShowNetwork.setChecked(true);
        swShowScreenBall.setChecked(true);
        rbModeProjection.setChecked(true);
        etResultDuration.setText("3.2");
        loadingSettings = false;
        saveSettings();
    }

    private int readInt(EditText et, int def, int min, int max) {
        String s = et.getText().toString().trim();
        if (s.isEmpty()) return def;
        try {
            int v = Integer.parseInt(s);
            if (v < min || v > max) return -1;
            return v;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---------------- 日志 / 通用 ----------------

    private String formatLine(String msg) {
        return "[" + new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()) + "] " + msg;
    }

    /** 任意线程可调用。 */
    private void log(String msg) {
        mainHandler.post(() -> appendLog(formatLine(msg)));
    }

    /** 供无障碍服务（识屏功能）把运行日志同步到当前打开的本应用日志面板；应用未打开时忽略。 */
    public static void relayLog(String msg) {
        MainActivity a = current;
        if (a == null) return;
        a.mainHandler.post(() -> {
            if (current == a) a.appendLog(a.formatLine(msg));
        });
    }

    private void appendLog(String line) {
        logLines.add(line);
        while (logLines.size() > MAX_LOG_LINES) logLines.remove(0);
        tvLog.setText(TextUtils.join("\n", logLines));
        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private static String describe(Throwable e) {
        if (e == null) return "未知错误";
        String m = e.getMessage();
        return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** 日志面板隐藏时，用短暂的 Toast 小弹窗反馈结果（成功/失败）；日志可见时不重复打扰。 */
    private void notifyResult(String msg) {
        notifyResult(msg, false);
    }

    /** always=true 时无视日志面板是否展开，一律弹出结果提示（如提交成功）。 */
    private void notifyResult(String msg, boolean always) {
        mainHandler.post(() -> {
            if (!isFinishing() && !isDestroyed() && (always || !logVisible)) {
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
