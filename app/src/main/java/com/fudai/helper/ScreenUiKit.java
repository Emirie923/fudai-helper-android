package com.fudai.helper;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 识屏功能的悬浮 UI（可拖动悬浮球 + 底部结果提示条），按窗口类型复用：
 * - 无障碍方案：TYPE_ACCESSIBILITY_OVERLAY（AccessibilityService 内创建）
 * - 悬浮窗 + MediaProjection 方案：TYPE_APPLICATION_OVERLAY（需要「显示在其他应用上层」权限）
 * 同时集中管理识屏相关偏好键：识屏方案、结果提示时长（毫秒）。
 */
final class ScreenUiKit {

    static final String PREF_NAME = "fudai_prefs";
    static final String KEY_SHOW_SCREEN_BALL = "show_screen_ball";
    static final String KEY_SCREEN_MODE = "screen_capture_mode_v2";
    static final String MODE_ACCESSIBILITY = "accessibility";
    static final String MODE_PROJECTION = "projection";
    static final String KEY_RESULT_DURATION_MS = "screen_result_duration_ms";
    static final int DEFAULT_RESULT_DURATION_MS = 3200;
    static final int MIN_RESULT_DURATION_MS = 500;
    static final int MAX_RESULT_DURATION_MS = 60000;

    interface BallClickListener {
        void onBallClick();
    }

    /** 悬浮面板三个按钮的回调：识屏、抢码直达、退出应用。 */
    interface BallActions {
        void onOcr();
        void onGrab();
        void onExit();
    }

    private final Context context;
    private final int windowType;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DisplayMetrics dm;

    private View ball;
    private float ballDownRawX;
    private float ballDownRawY;
    private int ballStartX;
    private int ballStartY;
    private boolean ballMoved;

    private TextView resultView;
    private Runnable resultHide;

    ScreenUiKit(Context context, int windowType) {
        this.context = context;
        this.windowType = windowType;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.dm = context.getResources().getDisplayMetrics();
    }

    static String screenMode(Context ctx) {
        try {
            String m = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_SCREEN_MODE, MODE_PROJECTION);
            return MODE_ACCESSIBILITY.equals(m) ? MODE_ACCESSIBILITY : MODE_PROJECTION;
        } catch (Exception e) {
            return MODE_PROJECTION;
        }
    }

    static int resultDurationMs(Context ctx) {
        try {
            int v = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getInt(KEY_RESULT_DURATION_MS, DEFAULT_RESULT_DURATION_MS);
            return Math.max(MIN_RESULT_DURATION_MS, Math.min(MAX_RESULT_DURATION_MS, v));
        } catch (Exception e) {
            return DEFAULT_RESULT_DURATION_MS;
        }
    }

    private int dp(int v) {
        return Math.round(context.getResources().getDisplayMetrics().density * v);
    }

    boolean isBallShown() {
        return ball != null;
    }

    void showBall(final BallClickListener listener) {
        showBall(new BallActions() {
            @Override public void onOcr() { if (listener != null) listener.onBallClick(); }
            @Override public void onGrab() { }
            @Override public void onExit() { }
        });
    }

    /** 显示可拖动的悬浮面板：识屏（红）、抢码直达（蓝）、退出（黑）。 */
    void showBall(final BallActions actions) {
        if (ball != null || windowManager == null) return;
        try {
            final LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setGravity(Gravity.CENTER_HORIZONTAL);

            final TextView ocr = makeBallButton("识屏", 0xE6E0584A);
            final TextView grab = makeBallButton("抢码", 0xE61E88E5);
            final TextView exit = makeBallButton("退出", 0xE6212121);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bp.topMargin = dp(7);
            panel.addView(ocr);
            panel.addView(grab, bp);
            panel.addView(exit, bp);

            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, dm.widthPixels - dp(66));
            lp.y = Math.max(0, (int) (dm.heightPixels * 0.42f));

            panel.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        ballDownRawX = ev.getRawX();
                        ballDownRawY = ev.getRawY();
                        ballStartX = lp.x;
                        ballStartY = lp.y;
                        ballMoved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - ballDownRawX;
                        float dy = ev.getRawY() - ballDownRawY;
                        if (!ballMoved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) ballMoved = true;
                        if (ballMoved) {
                            int maxX = Math.max(0, dm.widthPixels - v.getWidth());
                            int maxY = Math.max(0, dm.heightPixels - v.getHeight());
                            lp.x = Math.min(maxX, Math.max(0, ballStartX + (int) dx));
                            lp.y = Math.min(maxY, Math.max(0, ballStartY + (int) dy));
                            try {
                                windowManager.updateViewLayout(v, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!ballMoved && actions != null) {
                            float x = ev.getX();
                            float y = ev.getY();
                            try {
                                if (hit(ocr, x, y)) actions.onOcr();
                                else if (hit(grab, x, y)) actions.onGrab();
                                else if (hit(exit, x, y)) actions.onExit();
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return false;
                }
            });
            windowManager.addView(panel, lp);
            ball = panel;
        } catch (Exception ignored) {
            ball = null;
        }
    }

    private boolean hit(View v, float x, float y) {
        return x >= v.getLeft() && x <= v.getRight() && y >= v.getTop() && y <= v.getBottom();
    }

    private TextView makeBallButton(String text, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTypeface(view.getTypeface(), Typeface.BOLD);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(6), dp(6), dp(6), dp(6));
        view.setMinWidth(dp(50));
        view.setMinHeight(dp(50));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        bg.setStroke(dp(1), 0x66FFFFFF);
        view.setBackground(bg);
        view.setElevation(dp(4));
        return view;
    }

    void hideBall() {
        if (ball != null) {
            try {
                if (windowManager != null) windowManager.removeViewImmediate(ball);
            } catch (Exception ignored) {
            }
        }
        ball = null;
    }

    void showResult(String msg) {
        showResult(msg, resultDurationMs(context));
    }

    void showResult(String msg, long durationMs) {
        if (windowManager == null) return;
        try {
            hideResult();
            final TextView tv = new TextView(context);
            tv.setText(msg);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(18), dp(12), dp(18), dp(12));
            tv.setMaxWidth((int) (dm.widthPixels * 0.86f));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(0xE6333333);
            bg.setStroke(dp(1), 0x33FFFFFF);
            tv.setBackground(bg);
            tv.setElevation(dp(6));

            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            // 提示条放在屏幕偏下方（底部往上 150dp），不挡屏幕中间的操作区
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(150);
            tv.setAlpha(0f);
            windowManager.addView(tv, lp);
            tv.animate().alpha(1f).setDuration(150).start();
            resultView = tv;
            final Runnable remover = () -> {
                if (resultView == tv) {
                    try {
                        if (windowManager != null) windowManager.removeViewImmediate(tv);
                    } catch (Exception ignored) {
                    }
                    resultView = null;
                }
                resultHide = null;
            };
            resultHide = remover;
            handler.postDelayed(remover, Math.max(100, Math.min(durationMs, MAX_RESULT_DURATION_MS)));
        } catch (Exception ignored) {
        }
    }

    void hideResult() {
        if (resultHide != null) {
            try {
                handler.removeCallbacks(resultHide);
            } catch (Exception ignored) {
            }
            resultHide = null;
        }
        if (resultView != null) {
            try {
                if (windowManager != null) windowManager.removeViewImmediate(resultView);
            } catch (Exception ignored) {
            }
            resultView = null;
        }
    }

    void destroy() {
        hideBall();
        hideResult();
    }
}
