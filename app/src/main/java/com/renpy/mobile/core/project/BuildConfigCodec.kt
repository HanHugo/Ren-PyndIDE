package com.renpy.mobile.core.project

import com.renpy.mobile.core.extension.JsonLite

/**
 * android-build.json 纯 JVM 序列化编解码：口令只写加密后的 storePasswordEnc/keyPasswordEnc，
 * 永不落明文；兼容读取旧版明文 android-build.json（下次保存自动迁移成密文）。
 * 加解密函数由外部注入，因此可在纯 JVM 单测中完整验证。
 */
object BuildConfigCodec {

    data class PasswordPair(val storePassword: String, val keyPassword: String)

    fun encodeFields(
        fields: Map<String, Any?>,
        storePassword: String,
        keyPassword: String,
        encrypt: (String) -> String,
    ): String {
        val out = LinkedHashMap(fields)
        out.remove("storePassword")
        out.remove("keyPassword")
        out["storePasswordEnc"] = if (storePassword.isEmpty()) "" else encrypt(storePassword)
        out["keyPasswordEnc"] = if (keyPassword.isEmpty()) "" else encrypt(keyPassword)
        return JsonLite.stringify(out)
    }

    fun decodePasswords(obj: Map<String, Any?>, decrypt: (String) -> String): PasswordPair {
        val legacyStore = (obj["storePassword"] as? String).orEmpty()
        val legacyKey = (obj["keyPassword"] as? String).orEmpty()
        val storeEnc = (obj["storePasswordEnc"] as? String).orEmpty()
        val keyEnc = (obj["keyPasswordEnc"] as? String).orEmpty()
        return PasswordPair(
            storePassword = resolve(storeEnc, legacyStore, decrypt),
            keyPassword = resolve(keyEnc, legacyKey, decrypt),
        )
    }

    private fun resolve(enc: String, legacyPlain: String, decrypt: (String) -> String): String {
        if (enc.isBlank()) return legacyPlain
        val decrypted = runCatching { decrypt(enc) }.getOrNull()
        return if (!decrypted.isNullOrEmpty()) decrypted else legacyPlain
    }
}
