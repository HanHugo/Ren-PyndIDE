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
     * 启动 logcat 抓取（双路，互为补充）：
     *  A) logcat -f 直接写独立原始流文件，不经 Java 缓冲、不过滤 PID，
     *     保证 native abort / debuggerd tombstone 也能实时落盘；
     *  B) 另起一个管道读 logcat，把崩溃关键行（python/Traceback/FATAL/tombstone…）
     *     实时合并进主日志 —— 这样用户只需发 preview-xxx.log 一个文件就能看到
     *     Python traceback，不再依赖他勾选对 logcat-xxx.log。
     */
    public void startLogcat() {
        if (running) return;
        running = true;
        startRawLogcat();
        startMergedLogcat();
        log("I", TAG, "logcat 双路抓取已启动（原始流 + 关键行合并进主日志）");
    }

    private Thread logcatThread, mergeThread;
    private Process mergeProc;

    private void startRawLogcat() {
        logcatThread = new Thread(() -> {
            Process proc = null;
            try {
                String[] cmd = {"logcat", "-f", logcatFile.getAbsolutePath(), "-v", "threadtime",
                        "-T", "1"};
                proc = Runtime.getRuntime().exec(cmd);
                logcatProc = proc;
                proc.waitFor();
            } catch (Exception e) {
                log("W", TAG, "logcat -f 原始流抓取失败: " + e.getMessage());
            } finally {
                if (proc != null) proc.destroy();
            }
        }, "preview-logcat-raw");
        logcatThread.setDaemon(true);
        logcatThread.start();
    }

    /** 管道读 logcat，只把崩溃/Python 关键行合并进主日志。 */
    private void startMergedLogcat() {
        mergeThread = new Thread(() -> {
            Process proc = null;
            BufferedReader reader = null;
            try {
                proc = Runtime.getRuntime().exec(
                        new String[]{"logcat", "-v", "threadtime", "-T", "400"});
                mergeProc = proc;
                reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    if (isCrashLine(line)) appendMerged("[logcat] " + line);
                }
            } catch (Exception e) {
                log("W", TAG, "logcat 关键行合并失败: " + e.getMessage());
            } finally {
                if (reader != null) try { reader.close(); } catch (Exception ignored) { }
                if (proc != null) proc.destroy();
            }
        }, "preview-logcat-merge");
        mergeThread.setDaemon(true);
        mergeThread.start();
    }

    /** 是否为需要合并进主日志的崩溃/Python 关键行。 */
    private boolean isCrashLine(String line) {
        String l = line.toLowerCase(Locale.US);
        return l.contains("python") || l.contains("traceback") || l.contains("error") ||
                l.contains("fatal") || l.contains("crash") || l.contains("tombstone") ||
                l.contains("abort") || l.contains("signal") || l.contains("renpy") ||
                l.contains("sdl") || l.contains("exception") || l.contains("killed") ||
                l.contains("debug");
    }

    /** 只写文件与缓冲，不再 Log.println 回 logcat（避免自我递归放大）。 */
    private void appendMerged(String line) {
        String stamped = fmt.format(new Date()) + " " + line;
        synchronized (lines) {
            lines.add(stamped);
            while (lines.size() > MAX_LINES) lines.remove(0);
        }
        writeToFile(logFile, stamped);
        if (!internalLogFile.getAbsolutePath().equals(logFile.getAbsolutePath())) {
            writeToFile(internalLogFile, stamped);
        }
    }

    /**
     * 退出兜底：Activity onDestroy 时进程通常还活着（脚本层主动 finish），
     * 此时同步执行 logcat -d 把全量 buffer 里的 Python traceback / tombstone
     * 一次性补进主日志。这样用户发 preview-xxx.log 单文件就一定能看到崩溃栈。
     */
    public void dumpLogcatOnExit() {
        Process proc = null;
        BufferedReader reader = null;
        try {
            proc = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "threadtime", "-t", "600"});
            reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
            String line;
            int matched = 0;
            appendMerged("───── 退出前 logcat 全量抓取（后台线程可能漏掉的崩溃栈）─────");
            while ((line = reader.readLine()) != null) {
                if (isCrashLine(line)) {
                    appendMerged("[exit-logcat] " + line);
                    matched++;
                }
            }
            appendMerged("───── 退出抓取完成，匹配 " + matched + " 行 ─────");
        } catch (Exception e) {
            appendMerged("退出 logcat 抓取失败: " + e.getMessage());
        } finally {
            if (reader != null) try { reader.close(); } catch (Exception ignored) { }
            if (proc != null) proc.destroy();
        }
    }

    public void stopLogcat() {
        running = false;
        if (logcatProc != null) {
            try { logcatProc.destroy(); } catch (Exception ignored) { }
        }
        if (mergeProc != null) {
            try { mergeProc.destroy(); } catch (Exception ignored) { }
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

    /** 返回所有存在、可分享的日志文件（结构化 + logcat 原始流 + 内部保底 + Python 崩溃栈）。 */
    public File[] getShareFiles() {
        List<File> out = new ArrayList<>();
        File pyCrash = new File(dir, "crash-traceback.txt");
        for (File f : new File[]{logFile, logcatFile, internalLogFile, pyCrash}) {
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
