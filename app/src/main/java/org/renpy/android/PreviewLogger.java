package org.renpy.android;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.content.FileProvider;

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
 * 预览进程（:game）的日志与异常捕捉中心。
 *
 * 三路兜底，确保 native / Python 闪退也有据可查：
 *  1) logcat -f 直接落盘（★关键★）：不经过 Java BufferedReader 中转，
 *     native abort / Python traceback / debuggerd tombstone 实时写文件，
 *     进程瞬间崩溃也不丢最后几行；不做 --pid 过滤，才能抓到 tombstone。
 *  2) Java 层 Thread.setDefaultUncaughtExceptionHandler，崩溃前把栈写入日志；
 *  3) 双目录落盘：外部 files（用户可见）+ 内部 files（永远可写）各一份，
 *     任一目录不可写时另一个仍保底。
 *
 * 纯 Java 实现，可在 Activity.onCreate 最早期安装。
 */
public final class PreviewLogger {

    private static final String TAG = "RenPyPreview";
    private static final int MAX_LINES = 1200;
    private static volatile PreviewLogger instance;

    private final File logFile;
    private final File internalLogFile;
    private final File logcatFile;
    private final File dir;
    private final List<String> lines = Collections.synchronizedList(new ArrayList<>());
    private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    private Process logcatProc;
    private volatile boolean running = false;

    private PreviewLogger(Context ctx) {
        // 外部 files（用户可见）
        File ext = ctx.getExternalFilesDir(null);
        File extDir = ext != null ? new File(ext, "preview-logs") : null;
        if (extDir != null && !extDir.exists()) extDir.mkdirs();
        // 内部 files（保底，一定可写）
        File intDir = new File(ctx.getFilesDir(), "preview-logs");
        if (!intDir.exists()) intDir.mkdirs();

        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        logFile = new File(extDir != null ? extDir : intDir, "preview-" + stamp + ".log");
        internalLogFile = new File(intDir, "preview-" + stamp + ".log");
        // logcat 原始流独立文件：logcat 进程直接写，不经 Java 中转
        logcatFile = new File(extDir != null ? extDir : intDir, "logcat-" + stamp + ".log");
        this.dir = logFile.getParentFile();

        log("I", TAG, "=== 预览会话开始 " + stamp + " ===");
        log("I", TAG, "日志目录(外部): " + (extDir != null ? extDir.getAbsolutePath() : "(不可用)"));
        log("I", TAG, "日志目录(内部保底): " + intDir.getAbsolutePath());
        log("I", TAG, "日志文件: " + logFile.getAbsolutePath());
        log("I", TAG, "logcat 原始流: " + logcatFile.getAbsolutePath());
        // 写入自检：确保外部目录真能写，否则日志明确提示
        log("I", TAG, "外部日志可写: " + canWrite(logFile));
        log("I", TAG, "内部日志可写: " + canWrite(internalLogFile));
        log("I", TAG, "设备: " + Build.MANUFACTURER + " " + Build.MODEL +
                " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        String abis = Build.SUPPORTED_ABIS.length > 0
                ? String.join(", ", Build.SUPPORTED_ABIS) : "?";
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

    /** 安装 Java 层全局异常钩子。 */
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

    /**
     * 启动 logcat 抓取：logcat 进程用 -f 直接写文件，不经过 Java 缓冲。
     * 不做 --pid 过滤，才能抓到 debuggerd 写的 tombstone（native 崩溃栈）。
     */
    public void startLogcat() {
        if (running) return;
        running = true;
        final int pid = android.os.Process.myPid();
        logcatThread = new Thread(() -> {
            Process proc = null;
            try {
                String[] cmd = {"logcat", "-f", logcatFile.getAbsolutePath(), "-v", "threadtime",
                        "-T", "1"};
                proc = Runtime.getRuntime().exec(cmd);
                logcatProc = proc;
                // 等待进程（logcat -f 会一直跑直到被 destroy）
                proc.waitFor();
            } catch (Exception e) {
                log("W", TAG, "logcat -f 抓取失败: " + e.getMessage());
                // 兜底：退化为读管道写文件
                fallbackLogcat(pid);
            } finally {
                if (proc != null) proc.destroy();
            }
        }, "preview-logcat");
        logcatThread.setDaemon(true);
        logcatThread.start();
        log("I", TAG, "logcat -f 抓取已启动，直接写 " + logcatFile.getAbsolutePath());
    }

    private Thread logcatThread;

    private void fallbackLogcat(int pid) {
        Process proc = null;
        try {
            proc = Runtime.getRuntime().exec(new String[]{"logcat", "-v", "threadtime", "--pid=" + pid});
            BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()));
            String line;
            while (running && (line = reader.readLine()) != null) {
                char lvl = line.length() > 2 ? line.charAt(0) : ' ';
                if (lvl == 'E' || lvl == 'F' || lvl == 'W' || line.contains(TAG) ||
                        line.contains("python") || line.contains(" renpy") || line.contains("DEBUG")) {
                    append(line);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (proc != null) proc.destroy();
        }
    }

    public void stopLogcat() {
        running = false;
        if (logcatProc != null) {
            try { logcatProc.destroy(); } catch (Exception ignored) { }
        }
    }

    /** 写一条结构化日志到内存缓冲 + 双目录文件。 */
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
        writeToFile(logFile, line);
        if (!internalLogFile.getAbsolutePath().equals(logFile.getAbsolutePath())) {
            writeToFile(internalLogFile, line);
        }
    }

    private void writeToFile(File file, String line) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file, true);
            fos.write((line + "\n").getBytes("UTF-8"));
            fos.flush();
        } catch (IOException ignored) {
        } finally {
            if (fos != null) try { fos.close(); } catch (IOException ignored) { }
        }
    }

    private boolean canWrite(File file) {
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(file, true);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            if (fos != null) try { fos.close(); } catch (IOException ignored) { }
        }
    }

    public void flush() {
        // 每条 append 已实时落盘并 flush，保留语义。
    }

    public List<String> snapshot() {
        synchronized (lines) { return new ArrayList<>(lines); }
    }

    public String snapshotText() {
        return String.join("\n", snapshot());
    }

    public void clear() {
        synchronized (lines) { lines.clear(); }
    }

    public File getLogFile() { return logFile; }
    public File getInternalLogFile() { return internalLogFile; }
    public File getLogcatFile() { return logcatFile; }
    public File getDir() { return dir; }

    /** 返回所有存在、可分享的日志文件（结构化 + logcat 原始流 + 内部保底）。 */
    public File[] getShareFiles() {
        List<File> out = new ArrayList<>();
        for (File f : new File[]{logFile, logcatFile, internalLogFile}) {
            if (f != null && f.exists() && f.length() > 0 && !out.contains(f)) {
                out.add(f);
            }
        }
        return out.toArray(new File[0]);
    }

    /** 生成 content:// Uri（FileProvider）。 */
    public static Uri uriFor(Context ctx, File f) {
        return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
    }

    /** 构造「分享日志」Intent（可多选所有日志文件）。 */
    public static Intent shareIntent(Context ctx) {
        PreviewLogger l = get(ctx);
        File[] files = l.getShareFiles();
        if (files.length == 0) return null;
        Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
        send.setType("text/plain");
        ArrayList<Uri> uris = new ArrayList<>();
        for (File f : files) uris.add(uriFor(ctx, f));
        send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(send, "分享预览日志");
    }

    public static String stackToString(Throwable ex) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        ex.printStackTrace(pw);
        return sw.toString();
    }
}
