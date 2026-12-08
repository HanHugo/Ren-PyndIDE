package org.renpy.android;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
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
 * 主 App 进程（com.renpy.mobile，非 :game）的全局异常 + 日志捕捉中心。
 *
 * 与 PreviewLogger（只服务 :game 预览进程）互补：本类捕捉软件本体界面 /
 * 编译调度 / 插件 / AI 等主进程崩溃，Java 未捕获异常写栈 + logcat 抓取落盘，
 * 避免主界面闪退无迹可寻。
 *
 * 日志落盘目录：/storage/emulated/0/Android/data/<包名>/files/app-logs/
 * 纯 Java 实现，可在 MainActivity.onCreate 最早期安装。
 */
public final class AppLogger {

    private static final String TAG = "RenPyApp";
    private static final int MAX_LINES = 1200;
    private static volatile AppLogger instance;

    private final File logFile;
    private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    private Process logcatProc;
    private Thread logcatThread;
    private volatile boolean running = false;

    private AppLogger(Context ctx) {
        File dir = new File(ctx.getExternalFilesDir(null), "app-logs");
        if (!dir.exists()) dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        logFile = new File(dir, "app-" + stamp + ".log");
        log("I", TAG, "=== App 会话开始 " + stamp + " ===");
        log("I", TAG, "设备: " + Build.MANUFACTURER + " " + Build.MODEL +
                " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        String abis = Build.SUPPORTED_ABIS.length > 0 ? String.join(", ", Build.SUPPORTED_ABIS) : "?";
        log("I", TAG, "ABI: " + abis);
    }

    public static AppLogger get(Context ctx) {
        if (instance == null) {
            synchronized (AppLogger.class) {
                if (instance == null) instance = new AppLogger(ctx.getApplicationContext());
            }
        }
        return instance;
    }

    /** 安装全局异常钩子 + logcat 抓取。在 MainActivity.onCreate 尽早调用。 */
    public void install() {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                log("F", "CRASH", "主进程未捕获异常 @ " + thread.getName());
                log("F", "CRASH", stackToString(ex));
                flush();
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, ex);
            else android.os.Process.killProcess(android.os.Process.myPid());
        });
        startLogcat();
        log("I", TAG, "主进程全局异常钩子已安装");
    }

    /** 抓取本进程 logcat（native abort / ANR / 系统 kill 原因等）。 */
    public void startLogcat() {
        if (running) return;
        running = true;
        final int pid = android.os.Process.myPid();
        logcatThread = new Thread(() -> {
            Process proc = null;
            try {
                String[] cmd = {"logcat", "-v", "threadtime", "--pid=" + pid};
                proc = Runtime.getRuntime().exec(cmd);
                logcatProc = proc;
                BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    if (line.length() > 2) {
                        char lvl = line.charAt(0);
                        if (lvl == 'E' || lvl == 'F' || lvl == 'W' || line.contains(TAG)) {
                            append(line);
                        }
                    }
                }
            } catch (Exception e) {
                log("W", TAG, "logcat 抓取失败: " + e.getMessage());
            } finally {
                if (proc != null) proc.destroy();
            }
        }, "app-logcat");
        logcatThread.setDaemon(true);
        logcatThread.start();
        log("I", TAG, "主进程 logcat 抓取已启动 pid=" + pid);
    }

    public void stopLogcat() {
        running = false;
        if (logcatProc != null) {
            try { logcatProc.destroy(); } catch (Exception ignored) { }
        }
    }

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
        // 每条 append 已实时落盘，保留语义。
    }

    public List<String> snapshot() {
        synchronized (lines) { return new ArrayList<>(lines); }
    }

    public String snapshotText() {
        return String.join("\n", snapshot());
    }

    public File getLogFile() {
        return logFile;
    }

    public static String stackToString(Throwable ex) {
        StringWriter sw = new StringWriter();
        ex.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
