package com.renpy.mobile.i18n

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.io.File

/**
 * 运行时字符串字典。
 *
 * t() 直接读 [dict]（一个 mutableState）：
 * - 在 Composable 中调用会订阅，语言切换后自动重组、文字即时更新；
 * - 在普通类（编译服务 / 日志 / 消息）中调用也能拿到当前字典快照，不依赖 Compose 上下文。
 *
 * 字典未命中的 key 原样返回简体中文原文，故任何情况下界面都不会出现空白或 key 泄漏。
 */
object Strings {
    private const val PREFS = "renpyndide_prefs"
    private const val KEY_LANGUAGE = "language_code"
    private const val KEY_CUSTOM_CODE = "custom_language_code"

    /** 当前语言偏好（AUTO 也存这里，运行时再解析为具体语言）。 */
    private val _language = mutableStateOf(AppLanguage.AUTO)
    val language: AppLanguage get() = _language.value

    /** 当前选中的自定义包 code（language == CUSTOM 时有效）。 */
    private val _customCode = mutableStateOf<String?>(null)
    val customCode: String? get() = _customCode.value

    /** 当前生效的具体语言（AUTO 已解析；CUSTOM 返回 CUSTOM）。 */
    private val _effective = mutableStateOf(AppLanguage.SIMPLIFIED)
    val effective: AppLanguage get() = _effective.value

    /** 当前生效的 code：内置语言为语言 code，CUSTOM 为用户包 code。 */
    private val _effectiveCode = mutableStateOf(AppLanguage.SIMPLIFIED.code)
    val effectiveCode: String get() = _effectiveCode.value

    /** 合并后的最终字典；读取即订阅。 */
    private val _dict = mutableStateOf<Map<String, String>>(emptyMap())
    val dict: Map<String, String> get() = _dict.value

    /** 已加载的包信息，供设置页展示。 */
    private val _loaded = mutableStateOf<List<TranslationPack>>(emptyList())
    val loadedPacks: List<TranslationPack> get() = _loaded.value

    private var appContext: Context? = null

    /** App 启动时调用一次：绑定 context、恢复语言偏好、加载字典。 */
    fun init(context: Context) {
        appContext = context.applicationContext
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedCode = sp.getString(KEY_LANGUAGE, AppLanguage.AUTO.code)
        val saved = AppLanguage.fromCode(savedCode)
        if (saved == AppLanguage.CUSTOM) {
            // 自定义包：code 单独存，且必须是内置之外的 code
            val cc = sp.getString(KEY_CUSTOM_CODE, null)
            if (cc != null && !AppLanguage.isBuiltIn(cc)) {
                _customCode.value = cc
                _language.value = AppLanguage.CUSTOM
            } else {
                _language.value = AppLanguage.AUTO
            }
        } else {
            _language.value = saved
        }
        reload()
    }

    /** 切换内置语言并持久化。 */
    fun setLanguage(context: Context, lang: AppLanguage) {
        _language.value = lang
        if (lang != AppLanguage.CUSTOM) _customCode.value = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, lang.code)
            .apply()
        reload()
    }

    /** 切换到某个自定义翻译包作为界面语言。 */
    fun setCustomLanguage(context: Context, code: String) {
        require(!AppLanguage.isBuiltIn(code)) { "自定义语言 code 不能与内置语言相同" }
        _language.value = AppLanguage.CUSTOM
        _customCode.value = code
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, AppLanguage.CUSTOM.code)
            .putString(KEY_CUSTOM_CODE, code)
            .apply()
        reload()
    }

    /** 重新解析语言并重建字典（导入/删除用户包后也调用）。 */
    fun reload() {
        val ctx = appContext ?: return
        val resolved: AppLanguage
        val resolvedCode: String
        when {
            _language.value == AppLanguage.AUTO -> {
                resolved = resolveSystemLanguage()
                resolvedCode = resolved.code
            }
            _language.value == AppLanguage.CUSTOM -> {
                val cc = _customCode.value ?: AppLanguage.SIMPLIFIED.code
                resolved = AppLanguage.CUSTOM
                resolvedCode = cc
            }
            else -> {
                resolved = _language.value
                resolvedCode = resolved.code
            }
        }
        _effective.value = resolved
        _effectiveCode.value = resolvedCode

        // 1) 内置包（简中无包，原文即中文）
        val builtIn = if (resolvedCode == AppLanguage.SIMPLIFIED.code) {
            null
        } else {
            readAssetPack(ctx, resolvedCode)
        }

        // 2) 用户包：文件名 translations/{code}.json，覆盖内置包
        val userPack = readUserPack(ctx, resolvedCode)

        val packs = mutableListOf<TranslationPack>()
        if (builtIn != null) packs += builtIn
        if (userPack != null) packs += userPack
        _loaded.value = packs

        // 3) 合并：内置先入，用户包后入覆盖
        val merged = LinkedHashMap<String, String>()
        builtIn?.entries?.let { merged.putAll(it) }
        userPack?.entries?.let { merged.putAll(it) }
        _dict.value = merged
    }

    /** 列出全部用户翻译包（供管理界面展示）。 */
    fun listUserPacks(context: Context): List<TranslationPack> {
        val dir = userDir(context)
        if (!dir.exists()) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file ->
                runCatching { TranslationPack.fromJson(file.readText()) }.getOrNull()
            }
            .sortedBy { it.name }
    }

    @Volatile private var sourceKeysCache: List<String>? = null

    /** 源码中真实出现的字符串字面量 t()/tr() key 集合（来自 assets/translations/source_keys.json）。 */
    private fun sourceKeys(): List<String> {
        sourceKeysCache?.let { return it }
        val loaded = try {
            val ctx = appContext ?: return emptyList()
            ctx.assets.open("${TranslationPack.ASSETS_DIR}/source_keys.json").bufferedReader().use { it.readText() }.let { raw ->
                val arr = org.json.JSONArray(raw)
                List(arr.length()) { i -> arr.getString(i) }
            }
        } catch (_: Exception) {
            emptyList()
        }
        sourceKeysCache = loaded
        return loaded
    }

    fun sourceEntryCount(): Int = sourceKeys().size

    /** 真实覆盖率：仅统计包内命中源码现有 key 的条目 / 源码总 key 数（过期死 key 不计入，杜绝 >100% 假满覆盖）。 */
    fun coverageOf(pack: TranslationPack): Float {
        val src = sourceKeys()
        if (src.isEmpty()) return 0f
        val srcSet = src.toSet()
        val matched = pack.entries.keys.count { it in srcSet }
        return (matched.toFloat() / src.size).coerceIn(0f, 1f)
    }

    /** 导出完整翻译模板：包含全部源码 key（已有译文填入译文，未译 key 回填中文原文作为键名提示）。 */
    fun fullSourceTemplate(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (k in sourceKeys()) out[k] = _dict.value[k] ?: k
        return out
    }

    /** 系统语言是否已变化；变化时调用 reload 即可刷新（AUTO 模式）。 */
    fun refreshIfSystemLanguageChanged(): Boolean {
        if (_language.value != AppLanguage.AUTO) return false
        val now = resolveSystemLanguage()
        if (now.code != _effectiveCode.value) {
            reload()
            return true
        }
        return false
    }

    private fun readAssetPack(ctx: Context, code: String): TranslationPack? = try {
        ctx.assets.open("${TranslationPack.ASSETS_DIR}/$code.json").use { stream ->
            TranslationPack.fromJson(stream.bufferedReader().use { it.readText() })
        }
    } catch (e: Exception) {
        null
    }

    private fun readUserPack(ctx: Context, code: String): TranslationPack? = try {
        val file = File(ctx.filesDir, "${TranslationPack.USER_DIR}/$code.json")
        if (file.exists()) TranslationPack.fromJson(file.readText()) else null
    } catch (e: Exception) {
        null
    }

    /** 用户包目录绝对路径（设置页导入/导出用）。 */
    fun userDir(context: Context): File = File(context.filesDir, TranslationPack.USER_DIR)

    /** 保存用户包（覆盖同 code 的旧包），随后重载字典。 */
    fun saveUserPack(context: Context, pack: TranslationPack): Result<Unit> = try {
        val dir = userDir(context)
        if (!dir.exists()) dir.mkdirs()
        File(dir, "${pack.code}.json").writeText(TranslationPack.toJson(pack))
        reload()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** 删除用户包，随后重载字典。 */
    fun deleteUserPack(context: Context, code: String): Result<Unit> = try {
        File(userDir(context), "$code.json").delete()
        reload()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** 是否存在用户包。 */
    fun hasUserPack(context: Context, code: String): Boolean =
        File(userDir(context), "$code.json").exists()

    /**
     * 翻译：查字典，未命中返回原文；{0}{1}... 依次替换为参数。
     * 缺参数时占位符原样保留，便于排查。
     */
    fun translate(key: String, vararg args: Any?): String {
        val d = _dict.value
        var result = d[key] ?: key
        args.forEachIndexed { index, value ->
            result = result.replace("{$index}", value.toString())
        }
        return result
    }
}

/**
 * 界面文案翻译入口（普通函数，非 @Composable）。
 * - 内部读取 mutableState：在 Composable 调用链中会订阅，语言切换后自动重组；
 * - 在枚举构造、普通类、后台线程中同样可调用，返回当前字典快照。
 * 因此全项目（含非 Composable 的编译/日志代码）都能统一用 t()。
 */
fun t(key: String, vararg args: Any?): String = Strings.translate(key, *args)

/** 语义同 [t]，别名，用于强调非 Composable 场景（后台服务、日志、消息）。 */
fun tr(key: String, vararg args: Any?): String = Strings.translate(key, *args)
