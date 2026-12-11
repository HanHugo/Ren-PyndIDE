package org.renpy.android;

import android.app.Activity;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.PixelCopy;
import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.libsdl.app.SDLActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 预览进程调试器（MD3 亮色 · 舒适版）。
 *
 * 交互：右上角悬浮球（可拖动贴边 / 图标可自定义 / 闲置自动贴边半透明 / 呼吸动效）→
 *       点击展开【屏幕居中】悬浮面板（左分类菜单 + 右内容区）。
 *
 * 以纯 Android View 叠加在 SDLActivity 的 Surface 之上（不用 Compose，避免与
 * setContentView 冲突）。外观偏好经 com.renpy.mobile.ui.DebuggerPrefs 从共享
 * SharedPreferences 读取，与「设置→外观→调试器外观」实时一致。
 *
 * 功能（一项不删）：实时日志、环境诊断、截图、强制重启、清档重启、
 * FPS/内存/CPU、Ren'Py 控制台、分享日志、复制/清空日志，以及退出预览。
 */
public final class PreviewDebugger {

    private static final String TAG = "RenPyPreview";

    // ── MD3 亮色配色 ──
    private static final int PRIMARY               = 0xFF6750A4;
    private static final int ON_PRIMARY            = 0xFFFFFFFF;
    private static final int PRIMARY_CONTAINER     = 0xFFEADDFF;
    private static final int ON_PRIMARY_CONTAINER  = 0xFF21005D;
    private static final int SECONDARY_CONTAINER   = 0xFFE8DEF8;
    private static final int TERTIARY              = 0xFF7D5260;
    private static final int SURFACE               = 0xFFFDF7FF;
    private static final int SURFACE_LOW           = 0xFFF7F2FA;
    private static final int SURFACE_CARD          = 0xFFFFFFFF;
    private static final int SURFACE_CONTAINER     = 0xFFF3EDF7;
    private static final int SURFACE_HIGH          = 0xFFE7E0EC;
    private static final int ON_SURFACE            = 0xFF1D1B20;
    private static final int ON_SURFACE_VAR        = 0xFF49454F;
    private static final int OUTLINE               = 0xFFCAC4D0;
    private static final int OUTLINE_VAR           = 0xFFE7E0EC;
    private static final int LOG_TEXT              = 0xFF2B2830;
    private static final int OK_GREEN              = 0xFF1B6E3C;
    private static final int OK_GREEN_BG           = 0xFFD8F3E2;
    private static final int WARN                  = 0xFF9A6700;
    private static final int ERROR                 = 0xFFB3261E;

    private final Activity activity;
    private final PreviewLogger logger;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 子开关（Intent extra）
    private final boolean onLogcat, onDiag, onPerf, onConsole, onControl, onScreenshot;

    // 外观偏好（来自共享 SP）
    private final int fabDp;
    private final long idleHideMs;
    private final float fontFactor;
    private final int panelBgOrdinal;
    private final int bgAlpha;
    private final boolean followTheme;
    private final String iconPath, bgPath;

    private FrameLayout root;
    private FrameLayout fab;              // 悬浮球容器（可拖动）
    private ImageView fabIcon;
    private FrameLayout panel;            // 悬浮面板（屏幕居中）
    private LinearLayout rail;            // 左分类菜单
    private FrameLayout content;          // 右内容区
    private final LinearLayout[] panes = new LinearLayout[5];
    private final TextView[] railLabels = new TextView[5];
    private final View[] railItems = new View[5];
    private int activeTab = 0;

    private TextView logView, diagView, perfView, consoleOut, fpsBig;
    private LinearLayout consoleBox;
    private android.widget.EditText consoleInput;

    private boolean panelShown = false;
    private boolean dragging = false;

    // 悬浮球位置（屏幕坐标，FrameLayout 内）
    private int fabX = -1, fabY = -1;

    // 呼吸动效（作用在图标上，避免与 fab 本体的展开/缩回 scale 冲突）
    private ValueAnimator breathe;

    // 闲置隐藏
    private final Runnable idleHide = new Runnable() {
        @Override public void run() {
            if (idleHideMs > 0 && !panelShown && !dragging) {
                stickToEdge(true);
            }
        }
    };

    private final Choreographer.FrameCallback fpsCallback;
    private long fpsLast = 0, fpsFrames = 0;
    private volatile float fps = 0f;
    private final Runnable perfTick = new Runnable() {
        @Override public void run() {
            if (panelShown && perfView != null) updatePerf();
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable logTick = new Runnable() {
        @Override public void run() {
            if (panelShown && activeTab == 0 && logView != null) refreshLog();
            ui.postDelayed(this, 500);
        }
    };

    public PreviewDebugger(Activity activity, PreviewLogger logger) {
        this.activity = activity;
        this.logger = logger;
        Intent i = activity.getIntent();
        this.onLogcat = i == null || i.getBooleanExtra("dbg_logcat", true);
        this.onDiag = i == null || i.getBooleanExtra("dbg_diag", true);
        this.onPerf = i == null || i.getBooleanExtra("dbg_perf", true);
        this.onConsole = i == null || i.getBooleanExtra("dbg_console", true);
        this.onControl = i == null || i.getBooleanExtra("dbg_control", true);
        this.onScreenshot = i == null || i.getBooleanExtra("dbg_screenshot", true);

        // 读取共享外观偏好
        com.renpy.mobile.ui.DebuggerPrefs dp = com.renpy.mobile.ui.DebuggerPrefs.INSTANCE;
        this.fabDp = dp.getFabSizeDp(activity);
        this.idleHideMs = dp.getIdleHideMs(activity);
        this.fontFactor = dp.getFontFactor(activity);
        this.panelBgOrdinal = dp.getPanelBgOrdinal(activity);
        this.bgAlpha = dp.getBgAlpha(activity);
        this.followTheme = dp.isFollowTheme(activity);
        this.iconPath = dp.getIconPath(activity);
        this.bgPath = dp.getBgPath(activity);

        this.fpsCallback = new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNanos) {
                fpsFrames++;
                if (fpsLast == 0) fpsLast = frameTimeNanos;
                if (frameTimeNanos - fpsLast >= 1_000_000_000L) {
                    fps = fpsFrames * 1_000_000_000f / (frameTimeNanos - fpsLast);
                    fpsFrames = 0;
                    fpsLast = frameTimeNanos;
                }
                Choreographer.getInstance().postFrameCallback(this);
            }
        };
    }

    /** 把调试器 UI 叠加到 Activity 根视图。 */
    public void attach() {
        if (root != null) return;
        root = new FrameLayout(activity);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // root 不吃事件，只让 fab / panel 各自响应
        root.setClickable(false);

        buildFab();
        buildPanel();

        root.addView(panel);
        root.addView(fab);
        activity.addContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Choreographer.getInstance().postFrameCallback(fpsCallback);
        ui.post(perfTick);
        ui.post(logTick);
        scheduleIdle();
    }

    // ─────────────────────────── 悬浮球 ───────────────────────────
    private void buildFab() {
        fab = new FrameLayout(activity);
        int size = dp(fabDp);
        fab.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        fab.setBackground(rounded(PRIMARY, fabDp / 2f));
        fab.setElevation(dp(8));
        fab.setAlpha(0.92f);

        fabIcon = new ImageView(activity);
        applyFabIcon();
        fabIcon.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        fabIcon.setPadding(dp(11), dp(11), dp(11), dp(11));
        fab.addView(fabIcon);

        // 拖动 + 点击区分
        fab.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int baseX, baseY;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        baseX = fabX; baseY = fabY;
                        moved = false;
                        dragging = true;
                        scheduleIdle();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!moved && Math.abs(dx) + Math.abs(dy) > dp(6)) moved = true;
                        if (moved) {
                            fabX = clampX((int) (baseX + dx));
                            fabY = clampY((int) (baseY + dy));
                            layoutFab(fabX, fabY);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        if (moved) {
                            stickToEdge(false);
                        } else {
                            openPanel();
                        }
                        scheduleIdle();
                        return true;
                }
                return false;
            }
        });

        // 初始位置：右上角 + 单次干净的回弹入场动效（修掉两次 animate 互相覆盖）
        ui.post(() -> {
            int w = root.getWidth() > 0 ? root.getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
            fabX = w - size - dp(16);
            fabY = dp(56);
            layoutFab(fabX, fabY);
            fab.setScaleX(0f);
            fab.setScaleY(0f);
            fab.animate().scaleX(1f).scaleY(1f).setDuration(480)
                    .setInterpolator(new OvershootInterpolator(1.8f)).start();
            startBreathe();
        });
    }

    /** 悬浮球呼吸：图标轻微缩放脉动，让"可点"的暗示更明显。 */
    private void startBreathe() {
        if (breathe != null) return;
        breathe = ValueAnimator.ofFloat(1f, 0.9f);
        breathe.setDuration(1100);
        breathe.setRepeatCount(ValueAnimator.INFINITE);
        breathe.setRepeatMode(ValueAnimator.REVERSE);
        breathe.addUpdateListener(a -> {
            float v = (Float) a.getAnimatedValue();
            if (!dragging && fabIcon != null) {
                fabIcon.setScaleX(v);
                fabIcon.setScaleY(v);
            }
        });
        breathe.start();
    }

    private void applyFabIcon() {
        // 自定义图片优先
        if (iconPath != null && !iconPath.isEmpty()) {
            Bitmap b = BitmapFactory.decodeFile(iconPath);
            if (b != null) {
                fabIcon.setImageBitmap(b);
                fabIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                return;
            }
        }
        // 内置图标（用 Material 字符近似，避免额外 drawable 资源）
        int ord = com.renpy.mobile.ui.DebuggerPrefs.INSTANCE.getFabIconOrdinal(activity);
        String glyph;
        switch (ord) {
            case 1: glyph = ">_"; break;   // 终端
            case 2: glyph = "★"; break;    // 星标
            case 3: glyph = "●"; break;    // 圆点
            case 0:
            default: glyph = "✦"; break;   // 虫子（近似）
        }
        TextView tv = new TextView(activity);
        tv.setText(glyph);
        tv.setTextColor(ON_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22 * fontFactor);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        // 用 Canvas 画到 bitmap 交给 ImageView，保持 fabIcon 单一
        Bitmap bmp = Bitmap.createBitmap(dp(fabDp), dp(fabDp), Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(ON_PRIMARY);
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22 * fontFactor,
                activity.getResources().getDisplayMetrics()));
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText(glyph, bmp.getWidth() / 2f, bmp.getHeight() / 2f
                + p.descent() - p.ascent() / 2f, p);
        fabIcon.setImageBitmap(bmp);
    }

    private int clampX(int x) {
        int w = root.getWidth() > 0 ? root.getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
        int size = dp(fabDp);
        return Math.max(0, Math.min(x, w - size));
    }

    private int clampY(int y) {
        int h = root.getHeight() > 0 ? root.getHeight() : activity.getResources().getDisplayMetrics().heightPixels;
        int size = dp(fabDp);
        return Math.max(dp(8), Math.min(y, h - size - dp(8)));
    }

    private void layoutFab(int x, int y) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fab.getLayoutParams();
        lp.leftMargin = x;
        lp.topMargin = y;
        fab.setLayoutParams(lp);
    }

    /** 贴边（左或右，取近者）+ 半透明；带滑动 + 透明度动画。 */
    private void stickToEdge(boolean dim) {
        int w = root.getWidth() > 0 ? root.getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
        int size = dp(fabDp);
        int targetX = (fabX < w / 2) ? dp(8) : (w - size - dp(8));
        int fromX = fabX;
        ValueAnimator va = ValueAnimator.ofInt(fromX, targetX);
        va.setDuration(420);
        va.setInterpolator(new DecelerateInterpolator(1.2f));
        va.addUpdateListener(a -> {
            fabX = (Integer) a.getAnimatedValue();
            layoutFab(fabX, fabY);
        });
        va.start();
        if (dim) {
            fab.animate().alpha(0.45f).setDuration(360).start();
        } else {
            fab.animate().alpha(0.96f).setDuration(240).start();
        }
    }

    private void scheduleIdle() {
        ui.removeCallbacks(idleHide);
        if (idleHideMs > 0) ui.postDelayed(idleHide, idleHideMs);
    }

    // ─────────────────────────── 悬浮面板 ───────────────────────────
    private void buildPanel() {
        panel = new FrameLayout(activity);

        // 屏幕居中 + 大尺寸自适应（横屏预览下尽量铺开，但留出边距）
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int screenW = root.getWidth() > 0 ? root.getWidth() : dm.widthPixels;
        int screenH = root.getHeight() > 0 ? root.getHeight() : dm.heightPixels;
        int pw = Math.min(screenW - dp(48), dp(900));
        int ph = Math.min(screenH - dp(64), dp(660));
        pw = Math.max(pw, dp(360));
        ph = Math.max(ph, dp(420));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(pw, ph);
        pp.gravity = Gravity.CENTER;
        panel.setLayoutParams(pp);
        panel.setBackground(panelBackground());
        panel.setElevation(dp(24));
        panel.setVisibility(View.GONE);
        panel.setAlpha(0f);
        panel.setScaleX(0.72f);
        panel.setScaleY(0.72f);
        panel.setTranslationY(dp(28));
        panel.setClickable(true);

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 顶部条：拖拽条 + 标题 + 徽章 + 退出预览 + 关闭
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(12), dp(12), dp(8));
        View dot = new View(activity);
        dot.setBackground(rounded(PRIMARY, 5f));
        dot.setLayoutParams(new LinearLayout.LayoutParams(dp(10), dp(10)));
        top.addView(dot);
        TextView title = new TextView(activity);
        title.setText("调试面板");
        title.setTextColor(ON_SURFACE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(17));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(9), 0, dp(8), 0);
        title.setLayoutParams(tp);
        top.addView(title);
        TextView badge = new TextView(activity);
        badge.setText("运行中");
        badge.setTextColor(ON_PRIMARY_CONTAINER);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12));
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setBackground(rounded(SECONDARY_CONTAINER, 12f));
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        top.addView(badge);
        TextView exit = new TextView(activity);
        exit.setText("退出预览");
        exit.setTextColor(ERROR);
        exit.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12));
        exit.setTypeface(Typeface.DEFAULT_BOLD);
        exit.setPadding(dp(10), dp(4), dp(6), dp(4));
        exit.setOnClickListener(v -> exitPreview());
        top.addView(exit);
        TextView close = new TextView(activity);
        close.setText("✕");
        close.setTextColor(ON_SURFACE_VAR);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(18));
        close.setPadding(dp(8), dp(2), dp(2), dp(2));
        close.setOnClickListener(v -> closePanel());
        top.addView(close);
        col.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 分隔线
        View divider = new View(activity);
        divider.setBackgroundColor(OUTLINE_VAR);
        col.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // 主体：左菜单 + 右内容
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rail = new LinearLayout(activity);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackgroundColor(SURFACE_LOW);
        rail.setLayoutParams(new LinearLayout.LayoutParams(dp(96),
                ViewGroup.LayoutParams.MATCH_PARENT));

        content = new FrameLayout(activity);
        content.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        String[] labels = {"日志", "诊断", "性能", "控制", "控制台"};
        for (int idx = 0; idx < labels.length; idx++) {
            final int k = idx;
            LinearLayout item = new LinearLayout(activity);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(14), dp(4), dp(14));
            TextView ic = new TextView(activity);
            ic.setText(new String[]{"☰", "ⓘ", "↗", "⚙", ">_"}[idx]);
            ic.setTextColor(ON_SURFACE_VAR);
            ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(21));
            ic.setGravity(Gravity.CENTER);
            ic.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            item.addView(ic);
            TextView lb = new TextView(activity);
            lb.setText(labels[idx]);
            lb.setTextColor(ON_SURFACE_VAR);
            lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12.5f));
            lb.setGravity(Gravity.CENTER);
            item.addView(lb);
            railLabels[idx] = lb;
            railItems[idx] = item;
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ip.setMargins(dp(6), dp(4), dp(6), 0);
            item.setLayoutParams(ip);
            item.setOnClickListener(v -> selectTab(k));
            rail.addView(item);
        }
        body.addView(rail);
        body.addView(content);
        col.addView(body);

        panel.addView(col);
        buildPanes();

        panes[0].removeAllViews();
        buildLogPane(panes[0]);
        buildDiagPane(panes[1]);
        buildPerfPane(panes[2]);
        buildControlPane(panes[3]);
        buildConsolePane(panes[4]);
        selectTab(0);
        refreshDiag();
    }

    private void buildPanes() {
        for (int i = 0; i < panes.length; i++) {
            LinearLayout p = new LinearLayout(activity);
            p.setOrientation(LinearLayout.VERTICAL);
            p.setPadding(dp(16), dp(14), dp(16), dp(16));
            p.setVisibility(View.GONE);
            panes[i] = p;
            content.addView(p, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void selectTab(int idx) {
        activeTab = idx;
        for (int i = 0; i < panes.length; i++) {
            boolean on = i == idx;
            panes[i].setVisibility(on ? View.VISIBLE : View.GONE);
            railItems[i].setBackground(on ? rounded(PRIMARY_CONTAINER, 14f) : null);
            railLabels[i].setTextColor(on ? PRIMARY : ON_SURFACE_VAR);
        }
        // Tab 切换：内容横向淡入滑动
        View cur = panes[idx];
        cur.setAlpha(0f);
        cur.setTranslationX(dp(18));
        cur.animate().alpha(1f).translationX(0f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
        if (idx == 0) refreshLog();
        if (idx == 2) updatePerf();
        if (idx == 1) refreshDiag();
    }

    private void openPanel() {
        panelShown = true;
        panel.setVisibility(View.VISIBLE);
        // 大幅缩放 + 位移 + 回弹：从悬浮球方向"长"到屏幕中央
        panel.setAlpha(0f);
        panel.setScaleX(0.72f);
        panel.setScaleY(0.72f);
        panel.setTranslationY(dp(28));
        panel.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(440)
                .setInterpolator(new OvershootInterpolator(1.15f))
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator a) {
                        panel.setScaleX(1f); panel.setScaleY(1f); panel.setTranslationY(0f);
                    }
                }).start();
        fab.animate().alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(220).start();
        if (activeTab == 0) refreshLog();
        updatePerf();
        scheduleIdle();
    }

    private void closePanel() {
        panelShown = false;
        panel.animate()
                .alpha(0f).scaleX(0.88f).scaleY(0.88f).translationY(dp(16))
                .setDuration(280)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator a) { panel.setVisibility(View.GONE); }
                }).start();
        fab.animate().alpha(0.96f).scaleX(1f).scaleY(1f).setDuration(300)
                .setInterpolator(new OvershootInterpolator(1.6f)).start();
        scheduleIdle();
    }

    // ─────────────────────────── 内容面板 ───────────────────────────
    private void buildLogPane(LinearLayout box) {
        TextView h = paneTitle("实时日志");
        box.addView(h);
        LinearLayout chips = new LinearLayout(activity);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] cs = {"全部", "信息", "警告", "错误"};
        for (int i = 0; i < cs.length; i++) {
            TextView c = chip(cs[i], i == 0);
            chips.addView(c);
        }
        box.addView(chips);
        logView = monoTextView();
        FrameLayout wrap = new FrameLayout(activity);
        wrap.setBackground(rounded(SURFACE_CONTAINER, 12f));
        ScrollView sv = new ScrollView(activity);
        sv.addView(logView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrap.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(230)));
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        box.addView(wrap);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button copy = tonalButton("复制");
        copy.setOnClickListener(v -> copyLog());
        Button clear = tonalButton("清空");
        clear.setOnClickListener(v -> { logger.clear(); refreshLog(); });
        Button share = filledButton("分享日志");
        share.setOnClickListener(v -> shareLogs());
        row.addView(equal(copy));
        row.addView(equal(clear));
        row.addView(equal(share));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        rp.topMargin = dp(10);
        row.setLayoutParams(rp);
        box.addView(row);
    }

    private void buildDiagPane(LinearLayout box) {
        box.addView(paneTitle("环境诊断"));
        TextView sub = new TextView(activity);
        sub.setText("实时读取预览进程真实配置");
        sub.setTextColor(ON_SURFACE_VAR);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12));
        box.addView(sub);
        diagView = monoTextView();
        View wrap = cardWrap(diagView);
        ((LinearLayout.LayoutParams) wrap.getLayoutParams()).weight = 1f;
        ((LinearLayout.LayoutParams) wrap.getLayoutParams()).height = 0;
        box.addView(wrap);
        Button refresh = tonalButton("重新检测");
        refresh.setOnClickListener(v -> refreshDiag());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        rp.topMargin = dp(10);
        refresh.setLayoutParams(rp);
        box.addView(refresh);
    }

    private void buildPerfPane(LinearLayout box) {
        box.addView(paneTitle("性能监视"));
        LinearLayout hero = new LinearLayout(activity);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setBackground(rounded(PRIMARY_CONTAINER, 16f));
        hero.setPadding(dp(18), dp(12), dp(18), dp(12));
        fpsBig = new TextView(activity);
        fpsBig.setText("--");
        fpsBig.setTextColor(ON_PRIMARY_CONTAINER);
        fpsBig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40 * fontFactor);
        fpsBig.setTypeface(Typeface.DEFAULT_BOLD);
        hero.addView(fpsBig);
        TextView unit = new TextView(activity);
        unit.setText("  FPS（UI）");
        unit.setTextColor(ON_PRIMARY_CONTAINER);
        unit.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(13));
        hero.addView(unit);
        box.addView(hero);
        perfView = monoTextView();
        perfView.setPadding(0, dp(12), 0, 0);
        box.addView(perfView);
    }

    private void buildControlPane(LinearLayout box) {
        box.addView(paneTitle("运行控制"));
        if (onScreenshot) {
            Button shot = tonalButton("截图（保存到日志目录）");
            shot.setOnClickListener(v -> screenshot());
            box.addView(shot);
        }
        if (onControl) {
            Button restart = filledButton("重启预览");
            restart.setOnClickListener(v -> restart(false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            lp.topMargin = dp(8);
            restart.setLayoutParams(lp);
            box.addView(restart);
            Button clear = new Button(activity);
            clear.setText("清档并重启");
            clear.setTextColor(ERROR);
            clear.setAllCaps(false);
            clear.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(14));
            clear.setBackground(rounded(0xFFFCE8E6, 22f));
            clear.setOnClickListener(v -> restart(true));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            cp.topMargin = dp(8);
            clear.setLayoutParams(cp);
            box.addView(clear);

            View gap = new View(activity);
            gap.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            box.addView(gap);

            Button exit = new Button(activity);
            exit.setText("退出预览 · 返回 IDE");
            exit.setTextColor(ON_PRIMARY);
            exit.setAllCaps(false);
            exit.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(15));
            exit.setTypeface(Typeface.DEFAULT_BOLD);
            exit.setBackground(rounded(PRIMARY_CONTAINER, 22f));
            exit.setOnClickListener(v -> exitPreview());
            exit.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
            box.addView(exit);
        }
    }

    private void buildConsolePane(LinearLayout box) {
        box.addView(paneTitle("Ren'Py 控制台"));
        consoleInput = new android.widget.EditText(activity);
        consoleInput.setHint("表达式，如 renpy.get_screen('say')");
        consoleInput.setTextColor(ON_SURFACE);
        consoleInput.setHintTextColor(ON_SURFACE_VAR);
        consoleInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(13));
        consoleInput.setBackground(rounded(SURFACE_CONTAINER, 12f));
        consoleInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.addView(consoleInput);
        Button run = filledButton("执行");
        run.setOnClickListener(v -> runConsole());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        rp.topMargin = dp(10);
        run.setLayoutParams(rp);
        box.addView(run);
        consoleOut = monoTextView();
        consoleOut.setText("（写入 game/debug_cmd.txt，由 debug_console.rpy 钩子读取）");
        consoleBox = new LinearLayout(activity);
        consoleBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cb.topMargin = dp(10);
        consoleBox.setLayoutParams(cb);
        consoleBox.addView(cardWrap(consoleOut));
        box.addView(consoleBox);
    }

    // ─────────────────────────── 视觉 helper ───────────────────────────
    private float fs(float sp) { return sp * fontFactor; }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    /** 面板背景：按偏好切换纯色/毛玻璃(半透明)/渐变/自定义图片。 */
    private android.graphics.drawable.Drawable panelBackground() {
        int alphaPct = Math.max(20, Math.min(100, bgAlpha));
        int a = Math.round(255 * alphaPct / 100f);
        switch (panelBgOrdinal) {
            case 0: { // 纯色
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(withAlpha(SURFACE, a));
                gd.setCornerRadius(dp(28));
                gd.setStroke(dp(1), OUTLINE);
                return gd;
            }
            case 2: { // 渐变
                GradientDrawable gd = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{withAlpha(PRIMARY_CONTAINER, a), withAlpha(SURFACE, a)});
                gd.setCornerRadius(dp(28));
                gd.setStroke(dp(1), OUTLINE);
                return gd;
            }
            case 3: { // 自定义图片
                if (bgPath != null && !bgPath.isEmpty()) {
                    Bitmap b = BitmapFactory.decodeFile(bgPath);
                    if (b != null) {
                        android.graphics.drawable.BitmapDrawable bd =
                                new android.graphics.drawable.BitmapDrawable(activity.getResources(), b);
                        bd.setAlpha(a);
                        return bd;
                    }
                }
                // 图片失效 → 回退毛玻璃
            }
            case 1: // 毛玻璃（半透明纯色模拟）
            default: {
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(withAlpha(SURFACE, Math.min(a, 238)));
                gd.setCornerRadius(dp(28));
                gd.setStroke(dp(1), OUTLINE);
                return gd;
            }
        }
    }

    private int withAlpha(int argb, int alpha) {
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }

    private TextView paneTitle(String text) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextColor(ON_SURFACE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(16));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, dp(10));
        return t;
    }

    private TextView chip(String text, boolean on) {
        TextView c = new TextView(activity);
        c.setText(text);
        c.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12));
        c.setTextColor(on ? ON_PRIMARY_CONTAINER : ON_SURFACE_VAR);
        c.setBackground(rounded(on ? PRIMARY_CONTAINER : SURFACE_HIGH, 12f));
        c.setPadding(dp(11), dp(5), dp(11), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        c.setLayoutParams(lp);
        return c;
    }

    private Button tonalButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(13.5f));
        b.setAllCaps(false);
        b.setTextColor(ON_SURFACE);
        b.setBackground(rounded(SURFACE_HIGH, 22f));
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setMinHeight(dp(42));
        return b;
    }

    private Button filledButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(13.5f));
        b.setAllCaps(false);
        b.setTextColor(ON_PRIMARY);
        b.setBackground(rounded(PRIMARY, 22f));
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        b.setMinHeight(dp(42));
        return b;
    }

    private View equal(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView monoTextView() {
        TextView tv = new TextView(activity);
        tv.setTextColor(LOG_TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, fs(12.5f));
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        return tv;
    }

    private View cardWrap(TextView tv) {
        FrameLayout card = new FrameLayout(activity);
        card.setBackground(rounded(SURFACE_CONTAINER, 12f));
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        ScrollView sv = new ScrollView(activity);
        sv.addView(tv, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        card.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(180)));
        return card;
    }

    // ── 环境诊断（真实值）──
    private void refreshDiag() {
        if (diagView == null) return;
        StringBuilder sb = new StringBuilder();
        try {
            String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?";
            sb.append("ABI: ").append(abi).append("\n");
            sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            String so = new File(activity.getApplicationInfo().nativeLibraryDir, "librenpython.so").getAbsolutePath();
            sb.append("引擎 so: ").append(new File(so).exists() ? "存在" : "缺失").append("\n");
            try {
                sb.append("SDL 版本(native): ").append(SDLActivity.nativeGetVersion()).append("\n");
            } catch (Throwable e) {
                sb.append("SDL 版本: 读取失败 ").append(e.getMessage()).append("\n");
            }
            String project = activity.getIntent().getStringExtra("project_path");
            String sdk = activity.getIntent().getStringExtra("sdk_path");
            sb.append("项目目录: ").append(exists(project) ? "存在" : "缺失").append("  ").append(project).append("\n");
            sb.append("  game/: ").append(exists(project + "/game") ? "存在" : "缺失").append("\n");
            sb.append("SDK 目录: ").append(exists(sdk) ? "存在" : "缺失").append("\n");
            sb.append("  renpy.py: ").append(exists(sdk + "/renpy.py") ? "存在" : "缺失").append("\n");
            sb.append("  main.py: ").append(exists(sdk + "/main.py") ? "存在" : "缺失").append("\n");
            sb.append("── 环境变量（native setenv 真实值）──\n");
            for (String k : new String[]{"ANDROID_PRIVATE", "ANDROID_PUBLIC", "ANDROID_ARGUMENT",
                    "PYTHONHOME", "PYTHONPATH", "RENPY_PLATFORM"}) {
                String val = PythonSDLActivity.env(k);
                sb.append(k).append(" = ").append(val == null ? "(尚未设置)" : val).append("\n");
            }
            sb.append("── 日志 ──\n");
            sb.append("结构化日志: ").append(exists(logger.getLogFile().getAbsolutePath()) ? "已生成" : "未生成").append("\n");
            sb.append("  外部: ").append(logger.getLogFile().getAbsolutePath()).append("\n");
            sb.append("  内部保底: ").append(logger.getInternalLogFile().getAbsolutePath()).append("\n");
            sb.append("logcat 原始流: ").append(exists(logger.getLogcatFile().getAbsolutePath()) ? "已生成" : "未生成").append("\n");
        } catch (Throwable e) {
            sb.append("诊断异常: ").append(e.getMessage()).append("\n");
        }
        diagView.setText(sb.toString());
    }

    private boolean exists(String p) { return p != null && new File(p).exists(); }

    private void updatePerf() {
        if (perfView == null) return;
        if (fpsBig != null) fpsBig.setText(String.format(Locale.US, "%.0f", fps));
        long javaHeap = Debug.getNativeHeapAllocatedSize() / 1024;
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / 1024;
        android.app.ActivityManager am = (android.app.ActivityManager)
                activity.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        perfView.setText(String.format(Locale.US,
                "Java 堆: %d KB\nNative 堆: %d KB\n系统可用: %d MB\n低内存: %b",
                used, javaHeap, mi.availMem / (1024 * 1024), mi.lowMemory));
    }

    private void refreshLog() {
        if (logView == null) return;
        List<String> lines = logger.snapshot();
        int from = Math.max(0, lines.size() - 160);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
        logView.setText(sb.toString());
    }

    private void copyLog() {
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("preview-log", logger.snapshotText()));
            toast("日志已复制；文件: " + logger.getLogFile().getAbsolutePath());
        } catch (Throwable e) { toast("复制失败: " + e.getMessage()); }
    }

    private void shareLogs() {
        try {
            Intent send = PreviewLogger.shareIntent(activity);
            if (send == null) { toast("暂无日志文件"); return; }
            activity.startActivity(send);
        } catch (Throwable e) { toast("分享失败: " + e.getMessage()); }
    }

    private void screenshot() {
        android.view.SurfaceView surface = findSurfaceView(activity.findViewById(android.R.id.content));
        if (surface == null || surface.getWidth() <= 0) { toast("Surface 尚未就绪"); return; }
        final Bitmap bmp = Bitmap.createBitmap(surface.getWidth(), surface.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PixelCopy.request(surface, bmp, result -> {
                    if (result == PixelCopy.SUCCESS) saveBitmap(bmp);
                    else toast("截图失败 result=" + result);
                }, ui);
            } else {
                toast("截图需 Android 8.0+");
            }
        } catch (Throwable e) { toast("截图异常: " + e.getMessage()); }
    }

    private android.view.SurfaceView findSurfaceView(View v) {
        if (v instanceof android.view.SurfaceView) return (android.view.SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.view.SurfaceView found = findSurfaceView(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void saveBitmap(Bitmap bmp) {
        try {
            File dir = new File(activity.getExternalFilesDir(null), "preview-shots");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "shot-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".png");
            java.io.OutputStream os = new java.io.FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            logger.log("I", TAG, "截图已保存: " + f.getAbsolutePath());
            toast("截图已保存: " + f.getName());
        } catch (Throwable e) { toast("保存截图失败: " + e.getMessage()); }
    }

    /** 退出预览：结束 :game 进程，回到 IDE 主界面。 */
    private void exitPreview() {
        try { logger.log("I", TAG, "用户从调试器退出预览"); } catch (Throwable ignore) {}
        closePanel();
        activity.finish();
        ui.postDelayed(() -> {
            try { android.os.Process.killProcess(android.os.Process.myPid()); }
            catch (Throwable ignore) {}
        }, 250);
    }

    private void restart(boolean clearSaves) {
        if (clearSaves) {
            String project = activity.getIntent().getStringExtra("project_path");
            if (project != null) {
                deleteRecursively(new File(project, "saves"));
                logger.log("W", TAG, "已清空存档目录: " + project + "/saves");
            }
        }
        Intent i = activity.getIntent();
        Intent next = new Intent(activity, activity.getClass());
        next.putExtras(i);
        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        activity.startActivity(next);
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    private void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteRecursively(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private void runConsole() {
        String expr = consoleInput.getText().toString().trim();
        if (expr.isEmpty()) { toast("请输入表达式"); return; }
        String project = activity.getIntent().getStringExtra("project_path");
        if (project == null) { toast("未找到项目路径"); return; }
        File cmd = new File(project, "game/debug_cmd.txt");
        try {
            FileWriter w = new FileWriter(cmd, false);
            w.write(expr);
            w.close();
            logger.log("I", TAG, "控制台命令已写入: " + expr);
            consoleOut.setText("已提交: " + expr + "\n结果将在 game/debug_out.txt 生成，点下方按钮读取。");
            Button read = tonalButton("读取结果");
            read.setOnClickListener(v -> readConsoleOut(project));
            consoleBox.addView(read);
        } catch (Throwable e) { toast("写入命令失败: " + e.getMessage()); }
    }

    private void readConsoleOut(String project) {
        File out = new File(project, "game/debug_out.txt");
        try {
            if (!out.exists()) { consoleOut.setText("（尚无结果，确认 game/debug_console.rpy 钩子已启用并已重新编译）"); return; }
            BufferedReader r = new BufferedReader(new FileReader(out));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            consoleOut.setText(sb.toString());
        } catch (Throwable e) { consoleOut.setText("读取失败: " + e.getMessage()); }
    }

    private void toast(String s) { Toast.makeText(activity, s, Toast.LENGTH_SHORT).show(); }
}
