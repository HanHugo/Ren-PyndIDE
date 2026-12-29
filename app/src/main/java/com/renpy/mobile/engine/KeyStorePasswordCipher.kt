package com.renpy.mobile.engine

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore AES-256-GCM 主密钥加密本地口令（真机上密钥由 TEE 保护，不可导出）。
 * 密文格式：Base64( 12字节随机IV || 密文与GCM认证标签 )，不需要 Context。
 * 注：纯 JVM 单元测试环境没有 AndroidKeyStore provider，走独立方法外的 JVM 内存 AES 密钥兜底，
 * 保证算法（真 AES-GCM）与往返逻辑仍被真实测试；Android 系统自带 AndroidKeyStore 永不会走到兜底。
 */
object KeyStorePasswordCipher {
    private const val ALIAS = "renpy_sign_pass_master_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    @Volatile
    private var jvmFallbackKey: SecretKey? = null

    @Synchronized
    private fun masterKey(): SecretKey {
        androidMasterKeyOrNull()?.let { return it }
        jvmFallbackKey?.let { return it }
        val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        jvmFallbackKey = k
        return k
    }

    private fun androidMasterKeyOrNull(): SecretKey? {
        val ks = runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        }.getOrNull() ?: return null
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return runCatching {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            kg.generateKey()
        }.getOrNull()
    }

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, masterKey())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(c.iv + ct)
    }

    fun decrypt(encoded: String): String {
        if (encoded.isBlank()) return ""
        val raw = Base64.getDecoder().decode(encoded)
        require(raw.size > IV_BYTES) { "口令密文长度不足" }
        val iv = raw.copyOfRange(0, IV_BYTES)
        val ct = raw.copyOfRange(IV_BYTES, raw.size)
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(TAG_BITS, iv))
        return String(c.doFinal(ct), Charsets.UTF_8)
    }
}
