package org.renpy.android;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Ren'Py 游戏预览 Activity（运行在独立进程 :game）。
 *
 * 继承 SDL3 的 SDLActivity：Surface 创建、触摸、键盘、生命周期全部由 SDLActivity
 * 标准管线处理。librenpython.so 内自带的 SDL_main 会通过 JNI 回调本类的
 * preparePython()，我们在那里设置 Ren'Py Android 分支所需的环境变量，
 * 把「已编译的项目」作为游戏加载，从而在主 App 之外真正跑起 Ren'Py 游戏画面。
 *
 * 启动方式：
 *   Intent(this, PythonSDLActivity.class)
 *       .putExtra("project_path", <项目根目录，含 game/>)
 *       .putExtra("sdk_path", <SDK 根目录，含 renpy.py / renpy/ / lib/>)
 */
public class PythonSDLActivity extends SDLActivity {

    private static final String TAG = "RenPyPreview";

    private String projectPath;
    private String sdkPath;

    /** 由 native SDL_main 通过 JNI 调用（无参、实例方法），在 Py_InitializeFromConfig 之前。 */
    public void preparePython() {
        Log.i(TAG, "preparePython project=" + projectPath + " sdk=" + sdkPath);

        File privateDir = new File(sdkPath != null ? sdkPath : getFilesDir().getAbsolutePath());
        File publicDir = new File(projectPath != null ? projectPath : getFilesDir().getAbsolutePath());

        // Ren'Py 的 SDL_main 会 chdir(ANDROID_PRIVATE) 并运行 <private>/main.py。
        // 确保 private 目录里有 main.py（从 SDK 的 renpy.py 复制）。
        File mainPy = new File(privateDir, "main.py");
        if (!mainPy.exists()) {
            File renpyPy = new File(privateDir, "renpy.py");
            if (renpyPy.exists()) {
                copyFile(renpyPy, mainPy);
            }
        }

        // saves 目录必须可写，否则 Ren'Py 创建 security_keys.txt 失败。
        File saves = new File(publicDir, "saves");
        if (!saves.exists()) saves.mkdirs();

        nativeSetEnv("ANDROID_PRIVATE", privateDir.getAbsolutePath());
        nativeSetEnv("ANDROID_PUBLIC", publicDir.getAbsolutePath());
        nativeSetEnv("ANDROID_OLD_PUBLIC", publicDir.getAbsolutePath());
        nativeSetEnv("ANDROID_ARGUMENT", publicDir.getAbsolutePath());
        nativeSetEnv("ANDROID_APK", getApplicationInfo().sourceDir);
        nativeSetEnv("PYTHONHOME", privateDir.getAbsolutePath());
        nativeSetEnv("PYTHONPATH", privateDir.getAbsolutePath() + ":" +
                new File(privateDir, "lib").getAbsolutePath());
        nativeSetEnv("PYTHONOPTIMIZE", "2");
        nativeSetEnv("RENPY_PLATFORM", "android-arm64_v8a");
        Log.i(TAG, "preparePython env ready");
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

    /** nativeSetEnv 由 librenpython.so 导出（Java_org_renpy_android_PythonSDLActivity_nativeSetEnv）。 */
    public native void nativeSetEnv(String variable, String value);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent i = getIntent();
        if (i != null) {
            projectPath = i.getStringExtra("project_path");
            sdkPath = i.getStringExtra("sdk_path");
        }
        Log.i(TAG, "onCreate project=" + projectPath + " sdk=" + sdkPath);
        super.onCreate(savedInstanceState);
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
}
