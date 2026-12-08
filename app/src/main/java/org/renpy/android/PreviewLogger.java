package org.renpy.android;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 预览进程（:game）的日志与异常捕捉中心。
 *
 * 解决的问题：librenpython.so 内的 CPython / SDL_main 崩溃发生在 native 层，
 * Java 的 try/catch 捕获不到，进程直接闪退且没有任何日志。本类提供三路兜底：
 *  1) logcat 实时抓取（子进程 logcat --pid=<self>），native abort / tombstone 全记录；
 *  2) Java 层 Thread.setDefaultUncaughtExceptionHandler，崩溃前把栈写入日志；
 *  3) 日志落盘到公共目录，供主进程 / 用户导出排查。
 *
 * 纯 Java 实现，不依赖 SDL 或 App 的其它类，可在 Activity.onCreate 最早期安装。
 */
public final class PreviewLogger {

    private static final String TAG = "RenPyPreview";
    private static final int MAX_LINES = 800;
    private static volatile PreviewLogger instance;

    private final File logFile;
    private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    private Process logcatProc;
    private Thread logcatThread;
    private volatile boolean running = false;

    private PreviewLogger(Context ctx) {
        File dir = new File(ctx.getExternalFilesDir(null), "preview-logs");
        if (!dir.exists()) dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        logFile = new File(dir, "preview-" + stamp + ".log");
        log("I", TAG, "=== 预览会话开始 " + stamp + " ===");
        log("I", TAG, "日志目录: " + dir.getAbsolutePath());
        log("I", TAG, "日志文件: " + logFile.getAbsolutePath());
        log("I", TAG, "设备: " + Build.MANUFACTURER + " " + Build.MODEL +
                " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        String abis = android.os.Build.SUPPORTED_ABIS.length > 0
                ? String.join(", ", android.os.Build.SUPPORTED_ABIS) : "?";
        log("I", TAG, "ABI: " + abis);
    }

    public static PreviewLogger get(Context ctx) {
        if (instance == null) {
            synchronized (PreviewLogger.class) {
                if (instance == null) instance = new PreviewLogger(ctx.getApplicationContext());
            }
        }
        return instance;
    }

    /** 安装 Java 层全局异常钩子。必须在 super.onCreate 之后尽早调用。 */
    public void installCrashHandler(final Runnable onCrashed) {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                log("F", "CRASH", "Java 未捕获异常 @ " + thread.getName());
                log("F", "CRASH", stackToString(ex));
                flush();
            } catch (Throwable ignored) {
            }
            if (onCrashed != null) {
                try { onCrashed.run(); } catch (Throwable ignored) { }
            }
            if (previous != null) previous.uncaughtException(thread, ex);
            else android.os.Process.killProcess(android.os.Process.myPid());
        });
        log("I", TAG, "Java 崩溃钩子已安装");
    }

    /** 启动 logcat 抓取线程，只抓本进程 PID，记录 native abort / Python traceback。 */
    public void startLogcat() {
        if (running) return;
        running = true;
        final int pid = android.os.Process.myPid();
        logcatThread = new Thread(() -> {
            Process proc = null;
            try {
                // 优先 --pid 精确过滤；Q 以下把 -v threadtime 换成 -v time 兜底
                String[] cmd = {"logcat", "-v", "threadtime", "--pid=" + pid};
                proc = Runtime.getRuntime().exec(cmd);
                logcatProc = proc;
                BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    // 只记录有价值级别，避免刷屏：E/F/W + 我们自己的 tag
                    if (line.length() > 2) {
                        char lvl = line.charAt(0);
                        if (lvl == 'E' || lvl == 'F' || lvl == 'W' ||
                                line.contains(TAG) || line.contains("python") ||
                                line.contains(" renpy") || line.contains("DEBUG")) {
                            append(line);
                        }
                    }
                }
            } catch (Exception e) {
                log("W", TAG, "logcat 抓取失败: " + e.getMessage());
            } finally {
                if (proc != null) proc.destroy();
            }
        }, "preview-logcat");
        logcatThread.setDaemon(true);
        logcatThread.start();
        log("I", TAG, "logcat 抓取已启动 pid=" + pid);
    }

    public void stopLogcat() {
        running = false;
        if (logcatProc != null) { try { logcatProc.destroy(); } catch (Exception ignored) { } }
    }

    /** 写一条结构化日志到内存缓冲 + 文件。 */
    public void log(String level, String tag, String msg) {
        String line = fmt.format(new Date()) + " " + level + "/" + tag + ": " + msg;
        Log.println(level.charAt(0) == 'E' || level.charAt(0) == 'F' ? Log.ERROR : Log.INFO, tag, msg);
        append(line);
    }

    private void append(String line) {
        synchronized (lines) {
            lines.add(line);
            while (lines.size() > MAX_LINES) lines.remove(0);
        }
        writeToFile(line);
    }

    private void writeToFile(String line) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(logFile, true);
            fos.write((line + "\n").getBytes("UTF-8"));
        } catch (IOException ignored) {
        } finally {
            if (fos != null) try { fos.close(); } catch (IOException ignored) { }
        }
    }

    public void flush() {
        // 每次 append 已经落盘，这里保留语义。
    }

    /** 返回当前内存日志快照（调试器面板用）。 */
    public List<String> snapshot() {
        synchronized (lines) { return new ArrayList<>(lines); }
    }

    public String snapshotText() {
        return String.join("\n", snapshot());
    }

    /** 清空内存缓冲（文件保留）。 */
    public void clear() {
        synchronized (lines) { lines.clear(); }
    }

    public File getLogFile() { return logFile; }

    public static String stackToString(Throwable ex) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        ex.printStackTrace(pw);
        return sw.toString();
    }
}
