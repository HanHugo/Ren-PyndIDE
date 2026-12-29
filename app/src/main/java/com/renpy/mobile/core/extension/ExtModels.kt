package com.renpy.mobile.core.extension

enum class ExtSeverity { INFO, WARN, ERROR }

data class ExtManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    val formatVersion: Int = 1,
    val renpyMinVersion: String = "",
    val category: String = "other",
    val entryRoot: String = "game",
    val requiresRuntime: List<String> = emptyList(),
    val permissionsHint: List<String> = emptyList(),
) {
    companion object {
        val ID_REGEX = Regex("[A-Za-z0-9_.-]{2,80}")

        fun fromJson(raw: Map<String, Any?>): ExtManifest {
            val id = (raw["id"] as? String)?.trim().orEmpty()
            require(ID_REGEX.matches(id)) { "扩展 id 不合法（仅限字母数字._-，2~80 位）：$id" }
            val name = (raw["name"] as? String)?.trim().orEmpty().ifBlank { id }
            val ver = (raw["version"] as? String)?.trim().orEmpty().ifBlank { "1.0.0" }
            val listStr = { key: String ->
                (raw[key] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
            }
            return ExtManifest(
                id = id,
                name = name,
                version = ver,
                author = (raw["author"] as? String).orEmpty(),
                description = (raw["description"] as? String).orEmpty(),
                formatVersion = ((raw["formatVersion"] as? Number)?.toInt() ?: 1),
                renpyMinVersion = (raw["renpyMinVersion"] as? String).orEmpty(),
                category = (raw["category"] as? String).orEmpty().ifBlank { "other" },
                entryRoot = (raw["entryRoot"] as? String).orEmpty().ifBlank { "game" },
                requiresRuntime = listStr("requiresRuntime"),
                permissionsHint = listStr("permissionsHint"),
            )
        }

        fun toJson(m: ExtManifest): String = JsonLite.stringify(
            mapOf(
                "formatVersion" to m.formatVersion,
                "id" to m.id,
                "name" to m.name,
                "version" to m.version,
                "author" to m.author,
                "description" to m.description,
                "renpyMinVersion" to m.renpyMinVersion,
                "category" to m.category,
                "entryRoot" to m.entryRoot,
                "requiresRuntime" to m.requiresRuntime,
                "permissionsHint" to m.permissionsHint,
            )
        )

        /** 无 manifest 的社区散装脚本自动合成临时清单（清洗文件名成合法 id）。 */
        fun infer(sourceName: String): ExtManifest {
            val baseName = sourceName.substringBeforeLast('.')
            val clean = baseName.replace(Regex("[^A-Za-z0-9_.-]"), "_").trim('_', '.')
            // 纯中文名脚本清洗后只剩 "_"，必须用文件名稳定哈希区分；同一文件重导幂等、不同中文名互不碰撞
            val hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(baseName.toByteArray(Charsets.UTF_8))
                .take(4).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val rawId = if (clean.length >= 2 && clean.any { it.isLetterOrDigit() }) "com.ext.$clean" else "com.ext.s$hash"
            val validId = rawId.take(80).trimEnd('.', '_')
            return ExtManifest(id = validId, name = baseName.ifBlank { sourceName }, version = "1.0.0")
        }
    }
}

/** 映射后准备写入项目 <root>/<targetRelPath> 的文件（targetRelPath 已归一为正斜杠，位于 game/ 下）。 */
data class MappedExtFile(
    val targetRelPath: String,
    val bytes: ByteArray,
    val transcodedToUtf8: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is MappedExtFile && targetRelPath == other.targetRelPath && bytes.contentEquals(other.bytes)
    override fun hashCode(): Int = targetRelPath.hashCode() * 31 + bytes.contentHashCode()
}

data class ExtFinding(
    val severity: ExtSeverity,
    val code: String,
    val message: String,
    val file: String = "",
    val line: Int = 0,
)

data class ExtSymbol(val kind: String, val name: String, val file: String, val line: Int)

data class ParsedExtPackage(
    val manifest: ExtManifest,
    /** 映射到项目 game/ 目录内的相对路径（如 "tl/zh_CN/x.rpy" 或 "extensions/id/a.rpy"）。 */
    val gameFiles: List<MappedExtFile>,
    val binaryPaths: List<String>,
    val hasExplicitManifest: Boolean,
    val sourceLabel: String,
)

data class ExtLintReport(
    val manifest: ExtManifest,
    val symbols: List<ExtSymbol>,
    val findings: List<ExtFinding>,
    val conflicts: List<String>,
    val runtimeMissing: List<String>,
    val binaries: List<String>,
    val overwriteExisting: List<String>,
) {
    val isInstallableByDefault: Boolean
        get() = conflicts.isEmpty() && runtimeMissing.isEmpty() && binaries.isEmpty()
}

data class InstalledEntry(
    val gameRelPath: String,
    val sha256: String,
    val backupFileName: String?,
)

data class InstalledExtension(
    val id: String,
    val name: String,
    val version: String,
    val enabled: Boolean,
    val installedAt: Long,
    val entries: List<InstalledEntry>,
) {
    fun toJson(): String = JsonLite.stringify(
        mapOf(
            "id" to id, "name" to name, "version" to version,
            "enabled" to enabled, "installedAt" to installedAt,
            "files" to entries.map { e ->
                mapOf("path" to "game/" + e.gameRelPath, "sha256" to e.sha256, "backup" to e.backupFileName)
            },
        )
    )

    companion object {
        fun fromJson(raw: Map<String, Any?>): InstalledExtension {
            val list = (raw["files"] as? List<*>)?.mapNotNull { item ->
                (item as? Map<String, Any?>)?.let { m ->
                    val full = (m["path"] as? String).orEmpty()
                    InstalledEntry(
                        gameRelPath = full.removePrefix("game/"),
                        sha256 = (m["sha256"] as? String).orEmpty(),
                        backupFileName = m["backup"] as? String,
                    )
                }
            } ?: emptyList()
            return InstalledExtension(
                id = (raw["id"] as? String).orEmpty(),
                name = (raw["name"] as? String).orEmpty(),
                version = (raw["version"] as? String).orEmpty(),
                enabled = (raw["enabled"] as? Boolean) ?: true,
                installedAt = (raw["installedAt"] as? Number)?.toLong() ?: 0L,
                entries = list,
            )
        }
    }
}
