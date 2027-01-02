package org.renpy.android;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import org.libsdl.app.SDLActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ren'Py 游戏预览 Activity（运行在独立进程 :game）。
 *
 * 继承 SDL3 的 SDLActivity：Surface 创建、触摸、键盘、生命周期全部由 SDLActivity
 * 标准管线处理。librenpython.so 内自带的 SDL_main 会通过 JNI 回调本类的
 * preparePython()，我们在那里设置 Ren'Py Android 分支所需的环境变量，
 * 把「已编译的项目」作为游戏加载，从而在主 App 之外真正跑起 Ren'Py 游戏画面。
 *
 * 本类额外集成：
 *  - PreviewLogger：logcat 抓取 + Java 崩溃钩子 + 日志落盘（解决 native 闪退无日志）
 *  - PreviewDebugger：可选开关的全功能调试器面板（日志/诊断/截图/重启/性能/控制台）
 *
 * 启动方式：
 *   Intent(this, PythonSDLActivity.class)
 *       .putExtra("project_path", <项目根目录，含 game/>)
 *       .putExtra("sdk_path", <SDK 根目录，含 renpy.py / renpy/ / lib/>)
 *       .putExtra("debug_enabled", true)   // 可选：挂载调试器
 */
public class PythonSDLActivity extends SDLActivity {
    private PreviewDebugger previewDebugger;

    private static final String TAG = "RenPyPreview";

    /**
     * 真实环境变量缓存：native setenv() 不会写回 /proc/self/environ，
     * 从那里读全是「未设置」（假诊断）。这里记录 Java 层实际下发给 native 的值，
     * 供调试器面板显示真实配置。仅本进程可见。
     */
    public static final Map<String, String> ENV_CACHE = new ConcurrentHashMap<>();

    public static String env(String key) {
        return ENV_CACHE.get(key);
    }

    /**
     * ★ Ren'Py RAPT 契约字段（真凶④）★
     * lib/python3.12/android/__init__.py 第 15 行在 choose_variants() 时 import android，
     * 该模块通过 JNI 直接访问 org.renpy.android.PythonSDLActivity.mActivity / mContext
     * 读取设备信息（ABI、存储、版本）。官方 RAPT 的 PythonSDLActivity 必须声明这两个
     * public static 字段并在 onCreate 赋值；我们之前只继承了 SDLActivity 的 mSingleton，
     * 没有 mActivity，导致 AttributeError → bootstrap 失败 → SystemExit(1) → 1 秒闪退。
     */
    public static PythonSDLActivity mActivity;
    public static android.content.Context mContext;

    private String projectPath;
    private String sdkPath;
    private PreviewLogger logger;

    /**
     * 由 native SDL_main 通过 JNI 调用（无参、实例方法），在 Py_InitializeFromConfig 之前。
     *
     * 严格遵循 Ren'Py 官方 RAPT 的 PythonSDLActivity.preparePython 契约：
     *  - ANDROID_PRIVATE = 含 CPython 标准库(lib/python3.12) 与 renpy.py 的目录
     *  - ANDROID_ARGUMENT = 游戏项目根目录（renpy.py 从这里找 game/）
     *  - main.py = renpy.py 的完整副本：CPython 把它当作 __main__ 源码执行（顶层入口在 renpy.py 末尾）
     *  - PYTHONHOME/PYTHONPATH 必须含 lib/python3.12，否则 CPython 找不到 encodings → 直接 abort 闪退
     */
    public void preparePython() {
        logger.log("I", TAG, "preparePython() 被 native 调用");

        // SDK 根：含 renpy.py / renpy/ / lib/python3.12
        File sdkBase = (sdkPath != null && new File(sdkPath).isDirectory())
                ? new File(sdkPath) : getFilesDir();
        // 游戏项目根：含 game/ 与 saves/
        File gameRoot = (projectPath != null && new File(projectPath).isDirectory())
                ? new File(projectPath) : getExternalFilesDir(null);

        File stdlib = new File(sdkBase, "lib/python3.12");
        File renpyPy = new File(sdkBase, "renpy.py");
        logger.log("I", TAG, "sdkBase=" + sdkBase + " exists=" + sdkBase.exists());
        logger.log("I", TAG, "gameRoot=" + gameRoot + " exists=" + (gameRoot != null && gameRoot.exists()));
        logger.log("I", TAG, "stdlib=" + stdlib + " encodings=" + new File(stdlib, "encodings").isDirectory());
        logger.log("I", TAG, "renpy.py=" + renpyPy + " exists=" + renpyPy.exists());

        // ★ 修复 store.renpy 绑定错误（真凶⑥）★
        // 清掉 SDK renpy/ 下陈旧字节码，强制从 .py 源码重编译，确保
        // minstore.py 的 `renpy = renpy.exports` 绑定生效。
        File renpyPkg = new File(sdkBase, "renpy");
        com.renpy.mobile.core.runtime.BytecodeCachePolicy.CleanResult pycResult =
                com.renpy.mobile.core.runtime.BytecodeCachePolicy.INSTANCE.cleanRenpyIfNeeded(sdkBase, renpyPkg);
        logger.log("I", TAG, "renpy/ 字节码缓存策略: " + pycResult.getReason()
                + "，本次删除 " + pycResult.getRemovedFiles() + " 个");

        // CPython 嵌入式运行时把 ANDROID_PRIVATE/main.py 当作 __main__ 源码直接执行
        // （不是读它的内容当脚本名！）。官方 RAPT 与本项目 ApkBuilder 的标准做法：
        // 把 renpy.py（顶层入口，含 if __name__ == "__main__": main()）原样复制为 main.py。
        // 上一版误写成一行 "renpy.py" 指针，被 Python 当表达式求值 →
        // NameError: name 'renpy' is not defined，游戏脚本根本没启动（见真机日志 21:21:42）。
        File mainPy = new File(sdkBase, "main.py");
        if (renpyPy.exists()) {
            // ★ 崩溃捕获（绕开 Android 16 对 logcat 的限制）★
            // 真机日志证明此设备 logcat 连自身 tag 都读不到（退出抓取匹配 0 行），
            // 而 native/Java 钩子都抓不到 Python 层异常（脚本异常只让 main() 提前返回、
            // SDL 主动 finish，不会崩进程）。所以直接在 Python 层装 sys.excepthook +
            // atexit，把 traceback 写到日志目录文件，随「分享日志」一起发出。
            String crashPath = new File(logger.getDir(), "crash-traceback.txt").getAbsolutePath();
            setEnv("RENPYNDIDE_CRASH_LOG", crashPath);
            String hook =
                "\n# === RenPyndIDE 崩溃捕获钩子（IDE 注入，勿改）===\n" +
                "import sys as _rp_sys, traceback as _rp_tb, os as _rp_os, atexit as _rp_atexit\n" +
                "_RP_CRASH = _rp_os.environ.get('RENPYNDIDE_CRASH_LOG', './crash-traceback.txt')\n" +
                "def _rp_dump(tag, text):\n" +
                "    try:\n" +
                "        f = open(_RP_CRASH, 'a', encoding='utf-8')\n" +
                "        f.write('=== ' + tag + ' ===\\n' + text + '\\n'); f.flush(); f.close()\n" +
                "    except Exception:\n" +
                "        pass\n" +
                "def _rp_excepthook(t, v, tb):\n" +
                "    _rp_dump('UNCAUGHT EXCEPTION', ''.join(_rp_tb.format_exception(t, v, tb)))\n" +
                "    try:\n" +
                "        _rp_sys.__excepthook__(t, v, tb)\n" +
                "    except Exception:\n" +
                "        pass\n" +
                "_rp_sys.excepthook = _rp_excepthook\n" +
                "# === renpy 顶层 API 绑定固化（替代旧版仅 __getattr__ 转发的空窗方案） ===\n" +
                "# 官方 minstore 把 store.renpy 绑为 renpy.exports；游戏或扩展若写 import renpy，store.renpy 会被覆盖为\n" +
                "# 顶层 renpy 包（纯 Python 包，本身不含 music/list_files/load_module）。这三个 API 都是纯 Python，\n" +
                "# 由 import_all() 中后段导入并挂到 renpy.exports。因此在 import_all 完整结束后，把 exports 的公开属性\n" +
                "# 直接写入顶层 renpy.__dict__（不覆盖已有真子模块），使 __dict__/hasattr/dir 均命中。\n" +
                "# 早期 import_all 尚未完成时的访问由下方兜底 __getattr__ 转发处理；import_all 自身的异常原样上抛不吞。\n" +
                "try:\n" +
                "    import renpy as _rp\n" +
                "    def _rp_getattr(_name):\n" +
                "        if _name.startswith('__'):\n" +
                "            raise AttributeError(_name)\n" +
                "        _exp = _rp.__dict__.get('exports')\n" +
                "        if _exp is not None:\n" +
                "            try:\n" +
                "                return getattr(_exp, _name)\n" +
                "            except AttributeError:\n" +
                "                pass\n" +
                "        raise AttributeError(\"module 'renpy' has no attribute \" + repr(_name))\n" +
                "    _rp.__getattr__ = _rp_getattr\n" +
                "    _rp_orig_import_all = _rp.import_all\n" +
                "    def _rp_import_all():\n" +
                "        _rp_orig_import_all()\n" +
                "        try:\n" +
                "            import renpy.exports as _rp_exp\n" +
                "            _copied = 0\n" +
                "            for _k, _v in list(_rp_exp.__dict__.items()):\n" +
                "                if not _k.startswith('__') and _k not in _rp.__dict__:\n" +
                "                    _rp.__dict__[_k] = _v\n" +
                "                    _copied += 1\n" +
                "            _rp_dump('SHIM', 'renpy 顶层 API 固化完成 copied=' + str(_copied)\n" +
                "                + ' music=' + str('music' in _rp.__dict__)\n" +
                "                + ' list_files=' + str('list_files' in _rp.__dict__)\n" +
                "                + ' load_module=' + str('load_module' in _rp.__dict__))\n" +
                "        except Exception as _e:\n" +
                "            _rp_dump('SHIM_ERR', 'renpy.exports materialize failed: ' + repr(_e))\n" +
                "        try:\n" +
                "            # Developer 严格检查对齐：保持正式游戏 developer=False 的 default 重复容忍行为\n" +
                "            import renpy.ast as _rp_ast\n" +
                "            _rp_orig_exec_default = _rp_ast.Default.execute_default\n" +
                "            def _rp_exec_default(self, start):\n" +
                "                _rp_dev = _rp.config.developer\n" +
                "                try:\n" +
                "                    _rp.config.developer = False\n" +
                "                    return _rp_orig_exec_default(self, start)\n" +
                "                finally:\n" +
                "                    _rp.config.developer = _rp_dev\n" +
                "            _rp_ast.Default.execute_default = _rp_exec_default\n" +
                "            _rp_dump('SHIM', 'developer 严格检查已对齐正式游戏(default 重复不再致命)')\n" +
                "        except Exception as _e:\n" +
                "            _rp_dump('SHIM_ERR', 'import_all patch: ' + repr(_e))\n" +
                "    _rp.import_all = _rp_import_all\n" +
                "except Exception as _e:\n" +
                "    try:\n" +
                "        _rp_dump('SHIM_ERR', 'shim install failed: ' + repr(_e))\n" +
                "    except Exception:\n" +
                "        pass\n" +
                "# === 固化逻辑结束 ===\n" +
                "def _rp_atexit_diag():\n" +
                "    lines = ['解释器退出（正常结束或 sys.exit）']\n" +
                "    try:\n" +
                "        import renpy\n" +
                "        lines.append('renpy.__name__=' + str(getattr(renpy, '__name__', '?')))\n" +
                "        lines.append('renpy.__file__=' + str(getattr(renpy, '__file__', '?')))\n" +
                "        lines.append('renpy.exports.__name__=' + str(getattr(getattr(renpy, 'exports', None), '__name__', 'MISSING')))\n" +
                "        lines.append('renpy.exports.music=' + str(hasattr(getattr(renpy, 'exports', None), 'music')))\n" +
                "        lines.append('renpy.music=' + str(hasattr(renpy, 'music')))\n" +
                "        lines.append('renpy.list_files=' + str(hasattr(renpy, 'list_files')))\n" +
                "        lines.append('renpy.load_module=' + str(hasattr(renpy, 'load_module')))\n" +
                "    except Exception as _e:\n" +
                "        lines.append('诊断失败: ' + repr(_e))\n" +
                "    _rp_dump('ATEXIT', '\\n'.join(lines))\n" +
                "_rp_atexit.register(_rp_atexit_diag)\n" +
                "# stdout/stderr 也重定向到文件：Ren'Py bootstrap 的错误多用 print(file=sys.stderr) 输出，\n" +
                "# 不经 excepthook；SystemExit 也会跳过 excepthook。这是捕获内部报错的关键。\n" +
                "try:\n" +
                "    _rp_out = open(_RP_CRASH, 'a', encoding='utf-8', buffering=1)\n" +
                "    _rp_sys.stdout = _rp_out\n" +
                "    _rp_sys.stderr = _rp_out\n" +
                "except Exception:\n" +
                "    pass\n" +
                "_rp_dump('PYTHON START', 'Python ' + _rp_sys.version + ' | renpy.py as __main__')\n" +
                "# === 钩子结束 ===\n";
            injectHook(renpyPy, mainPy, hook);
            logger.log("I", TAG, "main.py 已生成（含 Python 崩溃钩子）bytes=" + mainPy.length());
            logger.log("I", TAG, "Python 崩溃栈文件: " + crashPath);
        } else {
            logger.log("E", TAG, "致命：renpy.py 不存在，无法生成 main.py");
        }
        new File(sdkBase, "main.pyo").delete();
        // 清掉上一版「一行指针」残留的字节码缓存，避免 .pyc 被优先加载
        File pycache = new File(sdkBase, "__pycache__");
        if (pycache.isDirectory()) {
            File[] cached = pycache.listFiles();
            if (cached != null) {
                for (File f : cached) {
                    if (f.getName().startsWith("main.") && f.getName().endsWith(".pyc")) f.delete();
                }
            }
        }

        // saves 目录必须可写，否则 Ren'Py 创建 security_keys.txt 失败
        if (gameRoot != null) {
            File saves = new File(gameRoot, "saves");
            if (!saves.exists()) saves.mkdirs();
        }

        String privatePath = sdkBase.getAbsolutePath();
        String publicPath = gameRoot != null ? gameRoot.getAbsolutePath() : getFilesDir().getAbsolutePath();
        String pyLib = new File(sdkBase, "lib").getAbsolutePath();
        String stdlibPath = stdlib.getAbsolutePath();

        // 官方契约的环境变量全集（统一走 setEnv：先缓存真实值，再下发给 native）
        setEnv("ANDROID_ARGUMENT", publicPath);   // 游戏目录（renpy.py 从这找 game/）
        setEnv("ANDROID_PRIVATE", privatePath);   // CPython 运行时 + renpy.py
        setEnv("ANDROID_PUBLIC", publicPath);
        setEnv("ANDROID_OLD_PUBLIC", publicPath);
        setEnv("ANDROID_APK", getApplicationInfo().sourceDir);

        // ★ 致命点：PYTHONHOME/PYTHONPATH 必须含 lib/python3.12（CPython 标准库）★
        setEnv("PYTHONHOME", privatePath);
        setEnv("PYTHONPATH", stdlibPath + ":" + pyLib + ":" + privatePath);
        setEnv("PYTHONOPTIMIZE", "2");
        setEnv("PYTHONFAULTHANDLER", "1");        // native 崩溃时打 Python 栈到 logcat
        setEnv("PYTHONDONTWRITEBYTECODE", "1");
        setEnv("RENPY_PLATFORM", "android-arm64_v8a");

        // 游戏数据诊断：确认 ANDROID_ARGUMENT/game/ 是否齐全（1 秒闪退常见诱因）
        if (gameRoot != null) {
            File gameDir = new File(gameRoot, "game");
            logger.log("I", TAG, "game/ 目录=" + gameDir.getAbsolutePath() + " exists=" + gameDir.exists());
            if (gameDir.isDirectory()) {
                File[] files = gameDir.listFiles();
                int rpyc = 0, rpy = 0;
                if (files != null) {
                    for (File f : files) {
                        String n = f.getName();
                        if (n.endsWith(".rpyc")) rpyc++;
                        else if (n.endsWith(".rpy")) rpy++;
                    }
                }
                logger.log("I", TAG, "game/ 内容：rpyc=" + rpyc + " rpy=" + rpy + " 文件总数=" +
                        (files != null ? files.length : 0));
            }
        }

        logger.log("I", TAG, "=== 环境变量设置完成 ===");
        logger.log("I", TAG, "ANDROID_PRIVATE=" + privatePath);
        logger.log("I", TAG, "ANDROID_ARGUMENT=" + publicPath);
        logger.log("I", TAG, "PYTHONPATH=" + stdlibPath + ":" + pyLib + ":" + privatePath);
    }

    private static void copyFile(File src, File dst) {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            Log.e(TAG, "copyFile " + src + " -> " + dst + ": " + e.getMessage());
        }
    }


    /**
     * 把崩溃钩子插入 renpy.py 生成 main.py。
     * 关键：from __future__ 必须是文件第一条语句（docstring 除外），
     * 所以钩子要插在最后一个 from __future__ 之后、其余代码之前。
     */
    private static void injectHook(File renpyPy, File mainPy, String hook) {
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(renpyPy), "UTF-8"))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            String src = sb.toString();
            int insertAt = -1;
            // 找最后一行 from __future__ import（含续行），插到它后面
            int idx = 0;
            while ((idx = src.indexOf("from __future__ import", idx)) >= 0) {
                int eol = src.indexOf('\n', idx);
                if (eol < 0) eol = src.length();
                insertAt = eol + 1;
                idx = eol + 1;
            }
            if (insertAt < 0) insertAt = 0; // 没有 future 语句则放最前（renpy.py 一定有）
            String out = src.substring(0, insertAt) + hook + src.substring(insertAt);
            try (OutputStream os = new FileOutputStream(mainPy, false)) {
                os.write(out.getBytes("UTF-8"));
            }
        } catch (Exception e) {
            Log.e(TAG, "injectHook 失败，降级为直接复制: " + e.getMessage());
            copyFile(renpyPy, mainPy);
        }
    }

    /** 先记录真实值到缓存，再下发给 native。调试器诊断面板读缓存，杜绝 /proc 假「未设置」。 */
    private void setEnv(String key, String value) {
        ENV_CACHE.put(key, value);
        nativeSetEnv(key, value);
    }

    /** nativeSetEnv 由 librenpython.so 导出（Java_org_renpy_android_PythonSDLActivity_nativeSetEnv）。 */
    public native void nativeSetEnv(String variable, String value);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // ★ 必须在 Python android 模块 import 之前赋值（RAPT 契约）★
        mActivity = this;
        mContext = this;

        Intent i = getIntent();
        if (i != null) {
            projectPath = i.getStringExtra("project_path");
            sdkPath = i.getStringExtra("sdk_path");
        }

        // 日志与崩溃捕捉必须在 SDL 加载 so 之前安装——native 崩溃往往发生在 loadLibraries
        logger = PreviewLogger.get(this);
        logger.log("I", TAG, "onCreate project=" + projectPath + " sdk=" + sdkPath);
        logger.installCrashHandler(() -> logger.log("F", TAG, ">>> 进程即将崩溃，日志已落盘 <<<"));
        logger.startLogcat();

        super.onCreate(savedInstanceState);

        // 调试器面板：由 Intent 开关控制，默认关闭
        boolean debugEnabled = i != null && i.getBooleanExtra("debug_enabled", false);
        if (debugEnabled) {
            try {
                previewDebugger = new PreviewDebugger(this, logger);
                previewDebugger.attach();
                logger.log("I", TAG, "调试器已启用");
            } catch (Throwable t) {
                logger.log("E", TAG, "调试器挂载失败: " + t.getMessage());
            }
        }
    }

    @Override
    protected void onDestroy() {
        logger.log("I", TAG, "onDestroy — 预览会话结束（即将抓取退出前 logcat 全量崩溃栈）");
        // 脚本层主动 finish 时进程仍活着，同步 dump 一次 logcat -d 把
        // Python traceback / tombstone 补进主日志，避免 logcat 单独文件被漏发。
        if (logger != null) {
            try { logger.dumpLogcatOnExit(); } catch (Throwable ignored) { }
            logger.stopLogcat();
        }
        super.onDestroy();
        mActivity = null;
        mContext = null;
        // 正常退出（用户返回 finish 或脚本 finish）后终结 :game 进程：
        // 否则 CPython 解释器、Ren'Py store 模块全局变量与 SDL 上下文残留在常驻进程里，
        // 下次预览会复用脏解释器状态导致黑屏或串档。非 finish 的配置变化不杀进程。
        if (isFinishing()) {
            try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (previewDebugger != null) previewDebugger.bringToFront();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && previewDebugger != null) previewDebugger.bringToFront();
    }

    /**
     * 库列表：我们只有一个 librenpython.so（内部已含 SDL3 + CPython + Ren'Py）。
     * 覆盖默认的 {"SDL3","main"}，否则 SDLActivity 会去找不存在的 libSDL3.so。
     */
    @Override
    protected String[] getLibraries() {
        return new String[] { "renpython" };
    }

    /** 主函数所在的 so：SDL_main 就在 librenpython.so 里。 */
    @Override
    protected String getMainSharedObject() {
        return new File(getApplicationInfo().nativeLibraryDir, "librenpython.so").getAbsolutePath();
    }

    @Override
    protected String getMainFunction() {
        return "SDL_main";
    }

    // ══════════════════════════════════════════════════════════════════
    // Ren'Py RAPT 契约方法（真凶⑤：getDPI 缺失）
    // lib/python3.12/android/__init__.py 通过 JNI 调用 mActivity 的这些方法。
    // 官方 PythonSDLActivity 必须提供；此前只继承 SDLActivity 全缺，
    // choose_variants() → android.get_dpi() → getDPI() 抛 AttributeError。
    // 这里一次性补齐核心方法，避免"修一个报一个"。
    // ══════════════════════════════════════════════════════════════════

    /** 屏幕 DPI：choose_variants() 用它计算屏幕对角线，决定资源变体。 */
    public int getDPI() {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(metrics);
        return metrics.densityDpi;
    }

    /** Android 版本（API level），android.get_version() 用。 */
    public int getAndroidVersion() {
        return android.os.Build.VERSION.SDK_INT;
    }

    /** 设备型号，android.get_model() 用。 */
    public String getDeviceModel() {
        return android.os.Build.MODEL;
    }

    /** 用系统浏览器打开 URL，android.open_url() 用。 */
    public void openUrl(String url) {
        try {
            android.content.Intent intent = new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "openUrl 失败: " + e.getMessage());
        }
    }

    /** 振动，android.vibrate() 用。 */
    @SuppressWarnings("deprecation")
    public void vibrate(double s) {
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (v == null) return;
            long ms = (long) (1000 * s);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                v.vibrate(android.os.VibrationEffect.createOneShot(
                        ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(ms);
            }
        } catch (Exception ignored) {
        }
    }

    /** 屏幕常锁，renpy 的 wake lock 用。 */
    public void setWakeLock(boolean active) {
        try {
            if (wakeLock == null) {
                android.os.PowerManager pm =
                        (android.os.PowerManager) getSystemService(android.content.Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                        "RenPyPreview:WakeLock");
                wakeLock.setReferenceCounted(false);
            }
            if (active) wakeLock.acquire();
            else if (wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
        }
    }
    private android.os.PowerManager.WakeLock wakeLock;

    /** 游戏脚本加载后隐藏 presplash（我们没用 presplash，空实现即可）。 */
    public void hidePresplash() { }

    /** onStop 握手（Ren'Py 用它延迟退出），空实现避免阻塞。 */
    public void armOnStop() { }
    public void finishOnStop() { }

    /** 部分 SDK 版本会查这两个字段，给默认值避免 AttributeError。 */
    public boolean mStopDone = true;
    public int mActivityResultRequestCode = -1;
    public int mActivityResultResultCode = -1;
    public android.content.Intent mActivityResultResultData = null;
}
