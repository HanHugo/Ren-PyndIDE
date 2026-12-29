import java.io.File
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 统一签名：优先读环境变量 RENPY_KEYSTORE_PROPERTIES 指向的配置，其次读仓库根目录 keystore.properties（已 gitignore）。
// 本地签名文件与密码备份在私有仓库 Ren-PyndIDE-keystore；GitHub Actions 从 Secrets 生成 keystore.properties。
val keystorePropsFile: File? = run {
    val envPath = System.getenv("RENPY_KEYSTORE_PROPERTIES")
    when {
        !envPath.isNullOrBlank() && File(envPath).isFile -> File(envPath)
        rootProject.file("keystore.properties").isFile -> rootProject.file("keystore.properties")
        else -> null
    }
}
val keystoreProps = Properties().apply {
    keystorePropsFile?.let { f -> FileInputStream(f).use { load(it) } }
}
val hasUnifiedKey = keystorePropsFile != null
val unifiedStoreFile: File? = if (hasUnifiedKey) {
    val raw = keystoreProps.getProperty("storeFile", "renpy-release.jks")
    val direct = File(raw)
    val fromPropsDir = File(keystorePropsFile!!.parentFile, raw)
    when {
        direct.isAbsolute && direct.isFile -> direct
        fromPropsDir.isFile -> fromPropsDir
        rootProject.file(raw).isFile -> rootProject.file(raw)
        else -> direct.absoluteFile
    }
} else null

android {
    namespace = "com.renpy.mobile"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.renpy.mobile"
        // minSdk 24 → 26：内置 BeanShell 3.0 的 Invocable 使用 MethodHandle.invoke
        // （运行时需 API 26+，与 QFun 同引擎一致）；且 Shizuku 本身要求 Android 8.0+，
        // 实际可用下限已是 26。保持与插件生态一致，避免 Java 脚本在旧设备崩溃。
        minSdk = 26
        // Termux 兼容性：Android 10 (API 29) 起禁止 exec 应用私有可写目录里的二进制
        // （W^X 策略，execve 返回 EACCES），而 bootstrap 的 bash/apt 都装在 files/usr 下。
        // 官方 Termux 至今把 targetSdk 钉在 28 以保留该能力，这里同样处理。
        targetSdk = 28
        versionCode = 33
        versionName = "0.6.1"
    }

    signingConfigs {
        create("unified") {
            if (hasUnifiedKey && unifiedStoreFile != null) {
                storeFile = unifiedStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias", "renpy")
                keyPassword = keystoreProps.getProperty("keyPassword", keystoreProps.getProperty("storePassword"))
            }
        }
    }

    buildTypes {
        debug {
            if (hasUnifiedKey) {
                signingConfig = signingConfigs.getByName("unified")
            }
        }
        release {
            isMinifyEnabled = false
            if (hasUnifiedKey) {
                signingConfig = signingConfigs.getByName("unified")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // targetSdk=28 是 Termux bootstrap 在应用私有目录 exec 二进制（W^X）的既定兼容设计，
    // lint 的 ExpiredTargetSdkVersion 属于 Google Play 上架策略、与本地分发无关，
    // 关闭 release lint 检查，避免其阻断 assembleRelease（不影响构建产物与版本号）。
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // 内置的 Termux bootstrap 已是 zip，禁止 aapt 二次压缩，
    // 保证运行时能直接按流式从 assets 读取并解压。
    androidResources {
        noCompress += "termux-bootstrap-aarch64.zip"
    }

    // 内置引擎桥接用 dlopen(nativeLibraryDir/librenpython.so) 加载 38MB 引擎库，
    // 需要 .so 在设备安装时落地为实体文件（而非直接从 APK 映射），故保留旧式解包。
    packagingOptions {
        jniLibs {
            useLegacyPackaging = true
        }
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    // M3 Expressive：material3 1.5.0 公开了 MotionScheme / 新组件 / 48 色角色，由 BOM 统一管理
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.graphics:graphics-shapes:1.0.1")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Termux 终端模拟器（Apache 2.0）：真 PTY + 完整终端能力
    implementation(project(":termux-libs:terminal-view"))

    // Shizuku（Apache 2.0）：以 adb/root 授权身份执行 shell，
    // 供插件读取其他 App 私有目录（如 WorkBuddy 的 MMKV）等需要更高权限的场景。
    // 未安装/未授权时全部能力降级为不可用，不影响内置终端与编译链。
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // BeanShell 3.0（Apache 2.0）：源码内嵌于 bsh 包，提供"手机上直接写 Java 脚本"的解释执行引擎。
    // dalvik-dx（Apache 2.0）：设备端把 jar 的 .class 转 dex，供 Java 插件动态加载外部类库。
    implementation("com.jakewharton.android.repackaged:dalvik-dx:16.0.1")
}
