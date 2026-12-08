package org.renpy.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.PixelCopy;
import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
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
 * 预览进程调试器面板（全功能版，Material Design 3 视觉）。
 *
 * 以纯 Android View 叠加在 SDLActivity 的 Surface 之上——不使用 Compose，
 * 避免与 SDL 的 setContentView 冲突；但配色/圆角/药丸按钮/排版层级严格遵循 MD3。
 * 所有子功能通过开关独立启用。
 *
 * 功能：实时日志、环境诊断、截图、强制重启、清档重启、FPS/内存/CPU、Ren'Py 控制台。
 * 仅在 :game 进程、debug_enabled=true 时由 PythonSDLActivity 挂载。
 */
public final class PreviewDebugger {

    private static final String TAG = "RenPyPreview";

    // ── MD3 深色配色（dynamic-color 近似基线） ──
    private static final int PRIMARY              = 0xFF6750A4;
    private static final int ON_PRIMARY           = 0xFFFFFFFF;
    private static final int PRIMARY_CONTAINER    = 0xFFEADDFF;
    private static final int ON_PRIMARY_CONTAINER = 0xFF21005D;
    private static final int SURFACE              = 0xFF141218;
    private static final int SURFACE_CONTAINER     = 0xFF211F26;
    private static final int SURFACE_CONTAINER_HI  = 0xFF2B2930;
    private static final int ON_SURFACE            = 0xFFE6E1E5;
    private static final int ON_SURFACE_VAR        = 0xFFCAC4D0;
    private static final int OUTLINE               = 0xFF49454F;
    private static final int TERTIARY              = 0xFF4DB6AC;
    private static final int ERROR_TINT            = 0xFFFFB4AB;

    private final Activity activity;
    private final PreviewLogger logger;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 子开关（Intent extra 传入）
    private final boolean onLogcat, onDiag, onPerf, onConsole, onControl, onScreenshot;

    private FrameLayout root;
    private LinearLayout panel;
    private TextView logView, diagView, perfView, consoleOut;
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
        android.content.Intent i = activity.getIntent();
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

        // ── MD3 FAB：primaryContainer 底 + onPrimaryContainer 字，16dp 圆角 ──
        TextView fab = new TextView(activity);
        fab.setText("调 试");
        fab.setTextColor(ON_PRIMARY_CONTAINER);
        fab.setTextSize(14);
        fab.setTypeface(null, Typeface.BOLD);
        fab.setGravity(Gravity.CENTER);
        fab.setBackground(rounded(PRIMARY_CONTAINER, 16));
        fab.setPadding(dp(28), dp(20), dp(28), dp(20));
        fab.setElevation(dp(6));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.gravity = Gravity.BOTTOM | Gravity.END;
        fp.setMargins(0, 0, dp(20), dp(110));
        fab.setLayoutParams(fp);
        fab.setOnClickListener(v -> toggle());
        root.addView(fab);

        // ── MD3 底部面板：表面容器 + 顶部 28dp 圆角 ──
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(topRounded(SURFACE_CONTAINER, 28));
        panel.setElevation(dp(12));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.72));
        pp.gravity = Gravity.BOTTOM;
        panel.setLayoutParams(pp);
        panel.setVisibility(View.GONE);
        root.addView(panel);

        panel.addView(buildDragHandle());
        panel.addView(buildHeader());
        panel.addView(buildContentArea(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(root);
        Choreographer.getInstance().postFrameCallback(fpsCallback);
        ui.post(perfTick);
        ui.post(logTick);
        logger.log("I", TAG, "调试器面板已挂载（MD3 风格，子开关 logcat/diag/perf/console/control/screenshot）");
    }

    /** MD3 底部弹层顶部的拖拽指示条。 */
    private View buildDragHandle() {
        View handle = new View(activity);
        handle.setBackground(rounded(OUTLINE, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(12);
        handle.setLayoutParams(lp);
        return handle;
    }

    private View buildHeader() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(24), dp(12), dp(16), dp(12));

        TextView title = new TextView(activity);
        title.setText("调试器");
        title.setTextColor(ON_SURFACE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(null, Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(title);

        TextView subtitle = new TextView(activity);
        subtitle.setText("Ren'PyndIDE · :game");
        subtitle.setTextColor(ON_SURFACE_VAR);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bar.addView(subtitle);

        Button hide = tonalButton("收起");
        hide.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        hp.setMargins(dp(12), 0, 0, 0);
        hide.setLayoutParams(hp);
        bar.addView(hide);
        return bar;
    }

    private View buildContentArea() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), dp(28));
        scroll.addView(box);

        // ── 环境诊断 ──
        if (onDiag) {
            box.addView(sectionTitle("环境诊断"));
            diagView = monoTextView();
            box.addView(cardWrap(diagView));
            Button refresh = tonalButton("重新检测");
            refresh.setOnClickListener(v -> refreshDiag());
            box.addView(refresh);
        }

        // ── 运行控制 ──
        if (onControl || onScreenshot) {
            box.addView(sectionTitle("运行控制"));
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            if (onScreenshot) {
                Button shot = tonalButton("截图");
                shot.setOnClickListener(v -> screenshot());
                row.addView(shot);
            }
            if (onControl) {
                Button restart = tonalButton("重启预览");
                restart.setOnClickListener(v -> restart(false));
                row.addView(restart);
                Button clear = tonalButton("清档重启");
                clear.setOnClickListener(v -> restart(true));
                row.addView(clear);
            }
            box.addView(row);
        }

        // ── 性能监控 ──
        if (onPerf) {
            box.addView(sectionTitle("性能监控"));
            perfView = monoTextView();
            box.addView(cardWrap(perfView));
        }

        // ── Ren'Py 控制台 ──
        if (onConsole) {
            box.addView(sectionTitle("Ren'Py 控制台"));
            consoleBox = new LinearLayout(activity);
            consoleBox.setOrientation(LinearLayout.VERTICAL);
            consoleInput = new android.widget.EditText(activity);
            consoleInput.setHint("输入 Ren'Py 表达式，如 renpy.get_screen('say')");
            consoleInput.setTextColor(ON_SURFACE);
            consoleInput.setHintTextColor(ON_SURFACE_VAR);
            consoleInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            consoleInput.setBackground(rounded(SURFACE_CONTAINER_HI, 12));
            consoleInput.setPadding(dp(16), dp(14), dp(16), dp(14));
            consoleBox.addView(consoleInput);
            Button run = filledButton("执行");
            run.setOnClickListener(v -> runConsole());
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            rp.topMargin = dp(10);
            run.setLayoutParams(rp);
            consoleBox.addView(run);
            consoleOut = monoTextView();
            consoleOut.setText("（写入 game/debug_cmd.txt，由 debug.rpy 钩子读取执行）");
            consoleBox.addView(cardWrap(consoleOut));
            box.addView(consoleBox);
        }

        // ── 日志窗口 ──
        if (onLogcat) {
            box.addView(sectionTitle("实时日志"));
            logView = monoTextView();
            box.addView(cardWrap(logView));
            LinearLayout logRow = new LinearLayout(activity);
            logRow.setOrientation(LinearLayout.HORIZONTAL);
            Button copy = tonalButton("复制日志");
            copy.setOnClickListener(v -> copyLog());
            Button clear = tonalButton("清空内存日志");
            clear.setOnClickListener(v -> { logger.clear(); refreshLog(); });
            logRow.addView(copy);
            logRow.addView(clear);
            box.addView(logRow);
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

    /** MD3 tonal button：surfaceContainerHigh 底、onSurface 字、20dp 药丸圆角。 */
    private Button tonalButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setTextColor(ON_SURFACE);
        b.setBackground(rounded(SURFACE_CONTAINER_HI, 20));
        b.setPadding(dp(20), dp(6), dp(20), dp(6));
        b.setMinHeight(dp(40));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(0, dp(8), dp(8), 0);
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
        b.setPadding(dp(24), dp(6), dp(24), dp(6));
        b.setMinHeight(dp(40));
        return b;
    }

    /** 等值宽字体日志/诊断文本框，包一层 MD3 表面容器卡片。 */
    private TextView monoTextView() {
        TextView tv = new TextView(activity);
        tv.setTextColor(0xFFC8E6C9);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        return tv;
    }

    private View cardWrap(TextView tv) {
        FrameLayout card = new FrameLayout(activity);
        card.setBackground(rounded(SURFACE, 16));
        tv.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView sectionTitle(String s) {
        TextView tv = new TextView(activity);
        tv.setText(s);
        tv.setTextColor(PRIMARY_CONTAINER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(18), 0, dp(2));
        return tv;
    }

    private void toggle() {
        shown = !shown;
        panel.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (shown) { refreshLog(); updatePerf(); }
    }

    // ── 环境诊断 ──
    private void refreshDiag() {
        if (diagView == null) return;
        StringBuilder sb = new StringBuilder();
        try {
            String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?";
            sb.append("ABI: ").append(abi).append("\n");
            sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            String so = new File(activity.getApplicationInfo().nativeLibraryDir, "librenpython.so").getAbsolutePath();
            sb.append("引擎 so: ").append(new File(so).exists() ? "存在" : "缺失").append("\n");
            sb.append("  ").append(so).append("\n");

            try {
                String v = SDLActivity.nativeGetVersion();
                sb.append("SDL 版本(native): ").append(v).append("\n");
            } catch (Throwable e) {
                sb.append("SDL 版本: 读取失败 ").append(e.getMessage()).append("\n");
            }

            String project = activity.getIntent().getStringExtra("project_path");
            String sdk = activity.getIntent().getStringExtra("sdk_path");
            sb.append("项目目录: ").append(project).append(" ").append(exists(project) ? "[OK]" : "[缺失]").append("\n");
            sb.append("  game/: ").append(exists(project + "/game") ? "存在" : "缺失").append("\n");
            sb.append("SDK 目录: ").append(sdk).append(" ").append(exists(sdk) ? "[OK]" : "[缺失]").append("\n");
            sb.append("  renpy.py: ").append(exists(sdk + "/renpy.py") ? "存在" : "缺失").append("\n");

            for (String k : new String[]{"ANDROID_PRIVATE", "ANDROID_PUBLIC", "PYTHONHOME", "PYTHONPATH", "RENPY_PLATFORM"}) {
                String val = getenv(k);
                sb.append(k).append(" = ").append(val == null ? "(未设置)" : val).append("\n");
            }
            sb.append("日志目录: ").append(logger.getLogFile().getParentFile().getAbsolutePath()).append("\n");
            sb.append("日志文件: ").append(logger.getLogFile().getName()).append("\n");
        } catch (Throwable e) {
            sb.append("诊断异常: ").append(e.getMessage()).append("\n");
        }
        diagView.setText(sb.toString());
    }

    private boolean exists(String p) { return p != null && new File(p).exists(); }

    private String getenv(String key) {
        try {
            BufferedReader r = new BufferedReader(new FileReader("/proc/self/environ"));
            StringBuilder all = new StringBuilder();
            int c;
            while ((c = r.read()) != -1) all.append((char) c);
            r.close();
            for (String part : all.toString().split("\0")) {
                if (part.startsWith(key + "=")) return part.substring(key.length() + 1);
            }
            return null;
        } catch (Throwable e) { return null; }
    }

    // ── 性能 ──
    private void updatePerf() {
        if (perfView == null) return;
        long javaHeap = Debug.getNativeHeapAllocatedSize() / 1024;
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / 1024;
        android.app.ActivityManager am = (android.app.ActivityManager)
                activity.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        perfView.setText(
                String.format(Locale.US, "FPS(UI)~ %.1f\nJava 堆占用: %d KB\nNative 堆: %d KB\n系统可用内存: %d MB\n低内存状态: %b",
                        fps, used, javaHeap, mi.availMem / (1024 * 1024), mi.lowMemory));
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
            toast("日志已复制，文件: " + logger.getLogFile().getAbsolutePath());
        } catch (Throwable e) { toast("复制失败: " + e.getMessage()); }
    }

    // ── 截图 ──
    private void screenshot() {
        android.view.SurfaceView surface = findSurfaceView(
                activity.findViewById(android.R.id.content));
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
        android.content.Intent i = activity.getIntent();
        android.content.Intent next = new android.content.Intent(activity, activity.getClass());
        next.putExtras(i);
        next.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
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
            if (!out.exists()) { consoleOut.setText("（尚无结果，确认 game/debug.rpy 钩子已启用并已重新编译）"); return; }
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
