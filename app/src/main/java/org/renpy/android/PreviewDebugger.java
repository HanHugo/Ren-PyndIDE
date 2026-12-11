package org.renpy.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.PixelCopy;
import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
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
 * 预览进程调试器面板（全功能版，Material Design 3 亮色主题）。
 *
 * 以纯 Android View 叠加在 SDLActivity 的 Surface 之上——不使用 Compose，
 * 避免与 SDL 的 setContentView 冲突；但配色/圆角/层级/按钮层级遵循 MD3 亮色规范：
 *  - 底部 sheet + 28dp 顶部圆角 + 拖拽条
 *  - 分区采用 surfaceContainerLowest 卡片 + outlineVariant 描边 + 16dp 圆角
 *  - 分区标题：强调色圆点 + titleMedium + 状态徽章（chip）
 *  - 按钮分层：filled（主操作）/ tonal（次操作）/ text（轻操作）
 *  - 性能区大号数字（displaySmall）+ 说明文本，视觉锚点清晰
 *  - 全局 8dp 网格间距，正文对比度满足 WCAG AA
 *
 * 功能（一项不删）：实时日志、环境诊断、截图、强制重启、清档重启、
 * FPS/内存/CPU、Ren'Py 控制台、分享日志（绕开 Android/data 访问限制）、复制/清空日志。
 * 仅在 :game 进程、debug_enabled=true 时由 PythonSDLActivity 挂载。
 */
public final class PreviewDebugger {

    private static final String TAG = "RenPyPreview";

    // ── MD3 亮色配色（Material 3 Light color scheme + surface tonal 层级） ──
    private static final int PRIMARY               = 0xFF6750A4;
    private static final int ON_PRIMARY            = 0xFFFFFFFF;
    private static final int PRIMARY_CONTAINER     = 0xFFEADDFF;
    private static final int ON_PRIMARY_CONTAINER  = 0xFF21005D;
    private static final int TERTIARY              = 0xFF7D5260;
    private static final int SURFACE               = 0xFFFFFBFE;
    private static final int SURFACE_LOW           = 0xFFF7F2FA;   // 面板底
    private static final int SURFACE_CARD          = 0xFFFFFFFF;   // 分区卡片
    private static final int SURFACE_CONTAINER     = 0xFFF3EDF7;   // 日志/诊断底
    private static final int SURFACE_HIGH          = 0xFFE7E0EC;   // tonal 按钮底
    private static final int ON_SURFACE            = 0xFF1D1B20;
    private static final int ON_SURFACE_VAR        = 0xFF49454F;   // 次要文字
    private static final int OUTLINE               = 0xFFCAC4D0;
    private static final int OUTLINE_VAR           = 0xFFE7E0EC;   // 卡片描边
    private static final int LOG_TEXT              = 0xFF2B2830;
    private static final int OK_GREEN              = 0xFF1B6E3C;
    private static final int OK_GREEN_BG           = 0xFFD8F3E2;

    private final Activity activity;
    private final PreviewLogger logger;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 子开关（Intent extra 传入）
    private final boolean onLogcat, onDiag, onPerf, onConsole, onControl, onScreenshot;

    private FrameLayout root;
    private LinearLayout panel;
    private TextView logView, diagView, perfView, consoleOut, fpsBig;
    private LinearLayout consoleBox;
    private android.widget.EditText consoleInput;
    private boolean shown = false;

    private final Choreographer.FrameCallback fpsCallback;
    private long fpsLast = 0, fpsFrames = 0;
    private volatile float fps = 0f;
    private final Runnable perfTick = new Runnable() {
        @Override public void run() {
            if (shown && perfView != null) updatePerf();
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable logTick = new Runnable() {
        @Override public void run() {
            if (shown && logView != null) refreshLog();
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

        // ── MD3 FAB：primary 药丸 + 前置圆点状态灯 ──
        LinearLayout fab = new LinearLayout(activity);
        fab.setOrientation(LinearLayout.HORIZONTAL);
        fab.setGravity(Gravity.CENTER);
        fab.setBackground(rounded(PRIMARY, 20));
        fab.setPadding(dp(20), dp(12), dp(20), dp(12));
        fab.setElevation(dp(8));
        View lamp = new View(activity);
        lamp.setBackground(rounded(ON_PRIMARY, 4));
        LinearLayout.LayoutParams lampLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        lampLp.setMargins(0, 0, dp(8), 0);
        lamp.setLayoutParams(lampLp);
        fab.addView(lamp);
        TextView fabText = new TextView(activity);
        fabText.setText("调试面板");
        fabText.setTextColor(ON_PRIMARY);
        fabText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        fabText.setTypeface(null, Typeface.BOLD);
        fab.addView(fabText);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.gravity = Gravity.BOTTOM | Gravity.END;
        fp.setMargins(0, 0, dp(20), dp(20));
        fab.setLayoutParams(fp);
        fab.setOnClickListener(v -> toggle());
        root.addView(fab);

        // ── MD3 亮色底部 sheet：surfaceLow + 顶部 28dp 圆角 ──
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(topRounded(SURFACE_LOW, 28));
        panel.setElevation(dp(16));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.82));
        pp.gravity = Gravity.BOTTOM;
        panel.setLayoutParams(pp);
        panel.setVisibility(View.GONE);
        root.addView(panel);

        panel.addView(buildDragHandle());
        panel.addView(buildHeader());
        panel.addView(buildDivider());
        panel.addView(buildContentArea(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(root);
        Choreographer.getInstance().postFrameCallback(fpsCallback);
        ui.post(perfTick);
        ui.post(logTick);
        logger.log("I", TAG, "调试器面板已挂载（MD3 亮色卡片式，功能完整）");
    }

    private View buildDragHandle() {
        View handle = new View(activity);
        handle.setBackground(rounded(OUTLINE, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(12);
        lp.bottomMargin = dp(4);
        handle.setLayoutParams(lp);
        return handle;
    }

    private View buildHeader() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(24), dp(8), dp(20), dp(12));

        // 主色圆角徽章
        TextView badge = new TextView(activity);
        badge.setText("R");
        badge.setTextColor(ON_PRIMARY);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(PRIMARY, 12));
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        bar.addView(badge);

        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(14), 0, dp(8), 0);
        titles.setLayoutParams(tp);

        TextView title = new TextView(activity);
        title.setText("调试控制台");
        title.setTextColor(ON_SURFACE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(null, Typeface.BOLD);
        titles.addView(title);

        TextView subtitle = new TextView(activity);
        subtitle.setText("Ren'PyndIDE · :game 预览进程");
        subtitle.setTextColor(ON_SURFACE_VAR);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titles.addView(subtitle);
        bar.addView(titles);

        TextView status = statusChip("引擎就绪", OK_GREEN_BG, OK_GREEN);
        bar.addView(status);

        TextView hide = textButton("收起");
        hide.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        hp.setMargins(dp(8), 0, 0, 0);
        hide.setLayoutParams(hp);
        bar.addView(hide);
        return bar;
    }

    private View buildDivider() {
        View d = new View(activity);
        d.setBackground(rounded(OUTLINE_VAR, 1));
        d.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return d;
    }

    private View buildContentArea() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(28));
        scroll.addView(box);

        // ── 日志导出（置顶，最重要，绕开 Android/data 访问限制）──
        LinearLayout shareCard = addSection(box, "日志导出", PRIMARY);
        Button share = filledButton("分享日志给开发者排查");
        share.setOnClickListener(v -> shareLogs());
        shareCard.addView(share);
        TextView hint = new TextView(activity);
        hint.setText("崩溃后请把日志发给开发者，可精确还原闪退原因");
        hint.setTextColor(ON_SURFACE_VAR);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(0, dp(8), 0, dp(2));
        shareCard.addView(hint);

        // ── 运行控制 ──
        if (onControl || onScreenshot) {
            LinearLayout ctrlCard = addSection(box, "运行控制", TERTIARY);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            if (onScreenshot) {
                Button shot = tonalButton("截图");
                shot.setOnClickListener(v -> screenshot());
                row.addView(equal(shot));
            }
            if (onControl) {
                Button restart = tonalButton("重启预览");
                restart.setOnClickListener(v -> restart(false));
                row.addView(equal(restart));
                Button clear = tonalButton("清档重启");
                clear.setOnClickListener(v -> restart(true));
                row.addView(equal(clear));
            }
            ctrlCard.addView(row);
        }

        // ── 性能监控（大号 FPS 作为视觉锚点）──
        if (onPerf) {
            LinearLayout perfCard = addSection(box, "性能监控", OK_GREEN);
            LinearLayout perfRow = new LinearLayout(activity);
            perfRow.setOrientation(LinearLayout.HORIZONTAL);
            perfRow.setGravity(Gravity.CENTER_VERTICAL);
            fpsBig = new TextView(activity);
            fpsBig.setText("--");
            fpsBig.setTextColor(OK_GREEN);
            fpsBig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
            fpsBig.setTypeface(null, Typeface.BOLD);
            perfRow.addView(fpsBig);
            TextView fpsUnit = new TextView(activity);
            fpsUnit.setText("  FPS\n  (UI)");
            fpsUnit.setTextColor(ON_SURFACE_VAR);
            fpsUnit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            fpsUnit.setPadding(dp(8), 0, 0, 0);
            perfRow.addView(fpsUnit);
            perfCard.addView(perfRow);
            perfView = monoTextView();
            perfView.setPadding(0, dp(10), 0, 0);
            perfCard.addView(perfView);
        }

        // ── 环境诊断 ──
        if (onDiag) {
            LinearLayout diagCard = addSection(box, "环境诊断", PRIMARY);
            diagView = monoTextView();
            diagCard.addView(cardWrap(diagView));
            Button refresh = tonalButton("重新检测");
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            rp.topMargin = dp(10);
            refresh.setLayoutParams(rp);
            refresh.setOnClickListener(v -> refreshDiag());
            diagCard.addView(refresh);
        }

        // ── Ren'Py 控制台 ──
        if (onConsole) {
            LinearLayout consCard = addSection(box, "Ren'Py 控制台", TERTIARY);
            consoleBox = new LinearLayout(activity);
            consoleBox.setOrientation(LinearLayout.VERTICAL);
            consoleInput = new android.widget.EditText(activity);
            consoleInput.setHint("表达式，如 renpy.get_screen('say')");
            consoleInput.setTextColor(ON_SURFACE);
            consoleInput.setHintTextColor(ON_SURFACE_VAR);
            consoleInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            consoleInput.setBackground(rounded(SURFACE_CONTAINER, 12));
            consoleInput.setPadding(dp(14), dp(12), dp(14), dp(12));
            consoleBox.addView(consoleInput);
            Button run = filledButton("执行");
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            rp.topMargin = dp(10);
            run.setLayoutParams(rp);
            run.setOnClickListener(v -> runConsole());
            consoleBox.addView(run);
            consoleOut = monoTextView();
            consoleOut.setText("（写入 game/debug_cmd.txt，由 debug_console.rpy 钩子读取执行）");
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            op.topMargin = dp(10);
            consoleOut.setLayoutParams(op);
            consoleBox.addView(cardWrap(consoleOut));
            consCard.addView(consoleBox);
        }

        // ── 实时日志 ──
        if (onLogcat) {
            LinearLayout logCard = addSection(box, "实时日志", PRIMARY);
            logView = monoTextView();
            logCard.addView(logCardWrap(logView));
            LinearLayout logRow = new LinearLayout(activity);
            logRow.setOrientation(LinearLayout.HORIZONTAL);
            Button copy = tonalButton("复制日志");
            copy.setOnClickListener(v -> copyLog());
            Button clear = tonalButton("清空内存日志");
            clear.setOnClickListener(v -> { logger.clear(); refreshLog(); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            clp.setMargins(dp(8), 0, 0, 0);
            clear.setLayoutParams(clp);
            logRow.addView(equal(copy));
            logRow.addView(equal(clear));
            logCard.addView(logRow);
        }

        refreshDiag();
        return scroll;
    }

    // ── MD3 视觉 helper ──
    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp((int) radiusDp));
        return gd;
    }

    private GradientDrawable topRounded(int color, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        float r = dp((int) radiusDp);
        gd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return gd;
    }

    /** 分区卡片：白底 + 16dp 圆角 + outlineVariant 描边。 */
    private GradientDrawable cardBg() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(SURFACE_CARD);
        gd.setCornerRadius(dp(16));
        gd.setStroke(dp(1), OUTLINE_VAR);
        return gd;
    }

    /** 增加一个分区卡片，返回其内容容器（供调用方填充控件）。 */
    private LinearLayout addSection(LinearLayout parent, String title, int accent) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg());
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);
        card.setLayoutParams(cardLp);

        // 标题行：强调色圆点 + 标题
        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(activity);
        dot.setBackground(rounded(accent, 5));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.setMargins(0, 0, dp(10), 0);
        dot.setLayoutParams(dotLp);
        titleRow.addView(dot);
        TextView t = new TextView(activity);
        t.setText(title);
        t.setTextColor(ON_SURFACE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(null, Typeface.BOLD);
        titleRow.addView(t);
        card.addView(titleRow);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(12), 0, dp(4));
        card.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        parent.addView(card);
        return content;
    }

    private TextView statusChip(String text, int bg, int fg) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextColor(fg);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setBackground(rounded(bg, 12));
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        return tv;
    }

    /** MD3 tonal button：surfaceHigh 底、onSurface 字、20dp 药丸圆角。 */
    private Button tonalButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setTextColor(ON_SURFACE);
        b.setBackground(rounded(SURFACE_HIGH, 20));
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        b.setMinHeight(dp(40));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(0, dp(4), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** MD3 filled button：primary 底、onPrimary 字。 */
    private Button filledButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setTextColor(ON_PRIMARY);
        b.setBackground(rounded(PRIMARY, 20));
        b.setPadding(dp(20), dp(6), dp(20), dp(6));
        b.setMinHeight(dp(40));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(0, dp(4), 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** MD3 text button：无底、primary 字，用于轻操作。 */
    private TextView textButton(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(PRIMARY);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        return tv;
    }

    private View equal(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.setMargins(dp(4), dp(4), dp(4), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView monoTextView() {
        TextView tv = new TextView(activity);
        tv.setTextColor(LOG_TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        return tv;
    }

    private View cardWrap(TextView tv) {
        FrameLayout card = new FrameLayout(activity);
        card.setBackground(rounded(SURFACE_CONTAINER, 12));
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    /** 日志卡片：固定高度 + 内部可滚动，避免长日志撑爆面板。 */
    private View logCardWrap(TextView tv) {
        FrameLayout card = new FrameLayout(activity);
        card.setBackground(rounded(SURFACE_CONTAINER, 12));
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        ScrollView sv = new ScrollView(activity);
        sv.addView(tv, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    private void toggle() {
        shown = !shown;
        panel.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (shown) { refreshLog(); updatePerf(); }
    }

    // ── 环境诊断（真实值，不读 /proc 假数据）──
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
                String v = SDLActivity.nativeGetVersion();
                sb.append("SDL 版本(native): ").append(v).append("\n");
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

            // ★ 真实环境变量：读 Java 层下发给 native 的缓存值，不再读 /proc/self/environ（那是快照，全是未设置）★
            sb.append("── 环境变量（native setenv 真实值）──\n");
            for (String k : new String[]{"ANDROID_PRIVATE", "ANDROID_PUBLIC", "ANDROID_ARGUMENT",
                    "PYTHONHOME", "PYTHONPATH", "RENPY_PLATFORM"}) {
                String val = PythonSDLActivity.env(k);
                sb.append(k).append(" = ").append(val == null ? "(尚未设置)" : val).append("\n");
            }

            sb.append("── 日志（点上方「分享日志」导出）──\n");
            sb.append("结构化日志: ").append(exists(logger.getLogFile().getAbsolutePath()) ? "已生成" : "未生成").append("\n");
            sb.append("  外部: ").append(logger.getLogFile().getAbsolutePath()).append("\n");
            sb.append("  内部保底: ").append(logger.getInternalLogFile().getAbsolutePath()).append("\n");
            sb.append("logcat 原始流: ").append(exists(logger.getLogcatFile().getAbsolutePath()) ? "已生成" : "未生成").append("\n");
            sb.append("  ").append(logger.getLogcatFile().getAbsolutePath()).append("\n");
        } catch (Throwable e) {
            sb.append("诊断异常: ").append(e.getMessage()).append("\n");
        }
        diagView.setText(sb.toString());
    }

    private boolean exists(String p) { return p != null && new File(p).exists(); }

    // ── 性能 ──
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
        perfView.setText(
                String.format(Locale.US, "Java 堆占用: %d KB\nNative 堆: %d KB\n系统可用内存: %d MB\n低内存状态: %b",
                        used, javaHeap, mi.availMem / (1024 * 1024), mi.lowMemory));
    }

    // ── 日志 ──
    private void refreshLog() {
        if (logView == null) return;
        List<String> lines = logger.snapshot();
        int from = Math.max(0, lines.size() - 120);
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
        } catch (Throwable e) {
            toast("分享失败: " + e.getMessage());
        }
    }

    // ── 截图 ──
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

    // ── 重启 / 清档 ──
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

    // ── Ren'Py 控制台 ──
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
        } catch (Throwable e) {
            toast("写入命令失败: " + e.getMessage());
        }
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
