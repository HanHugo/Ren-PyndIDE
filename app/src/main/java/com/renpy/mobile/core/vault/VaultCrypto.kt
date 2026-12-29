package com.renpy.mobile.core.vault

import com.renpy.mobile.core.extension.JsonLite
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 签名私钥云保险箱端到端加密（纯 JVM，可单测）：
 * - 口令经 PBKDF2-HmacSHA256（20 万次迭代 + 每次随机 16B 盐）派生 AES-256 密钥；
 * - 载荷 JSON（文件名→base64字节）经 AES-256-GCM（每次随机 12B IV，128-bit 认证标签）加密；
 * - 上传 GitHub 的仅是外层元数据信封（版本/迭代/盐/IV/密文 base64），不含任何明文文件名、别名或口令；
 * - 口令错误时 GCM 认证失败抛 SecurityException，绝不返回解密残片。
 */
object VaultCrypto {

    const val FORMAT_VERSION = 1L
    const val ITERATIONS = 200_000
    const val MIN_PASSPHRASE_LEN = 8

    fun encrypt(files: Map<String, ByteArray>, passphrase: CharArray): String {
        require(passphrase.size >= MIN_PASSPHRASE_LEN) {
            "保险箱口令至少 $MIN_PASSPHRASE_LEN 位"
        }
        require(files.isNotEmpty()) { "保险箱内容不能为空" }
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt, ITERATIONS)
        return try {
            val plainMap = linkedMapOf<String, Any?>()
            for ((k, v) in files) plainMap[k] = Base64.getEncoder().encodeToString(v)
            val plainBytes = JsonLite.stringify(plainMap).toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val enc = cipher.doFinal(plainBytes)
            JsonLite.stringify(
                linkedMapOf<String, Any?>(
                    "v" to FORMAT_VERSION,
                    "kdf" to "PBKDF2WithHmacSHA256",
                    "iterations" to ITERATIONS,
                    "salt" to Base64.getEncoder().encodeToString(salt),
                    "iv" to Base64.getEncoder().encodeToString(iv),
                    "cipher" to Base64.getEncoder().encodeToString(enc),
                )
            )
        } finally {
            java.util.Arrays.fill(keyBytes, 0.toByte())
        }
    }

    fun decrypt(envelopeJson: String, passphrase: CharArray): Map<String, ByteArray> {
        val obj = try {
            JsonLite.parseObject(envelopeJson)
        } catch (e: Exception) {
            throw SecurityException("保险箱文件格式无效", e)
        }
        val v = (obj["v"] as? Number)?.toLong() ?: -1L
        if (v != FORMAT_VERSION) throw SecurityException("不支持的保险箱格式版本：$v")
        val salt = b64(obj["salt"] as? String ?: throw SecurityException("缺少盐字段"))
        val iv = b64(obj["iv"] as? String ?: throw SecurityException("缺少 IV 字段"))
        val cipherBytes = b64(obj["cipher"] as? String ?: throw SecurityException("缺少密文字段"))
        val keyBytes = deriveKey(passphrase, salt, ITERATIONS)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            val map = JsonLite.parseObject(plain)
            val out = linkedMapOf<String, ByteArray>()
            for ((k, value) in map) {
                out[k] = Base64.getDecoder().decode(value as String)
            }
            out
        } catch (e: AEADBadTagException) {
            throw SecurityException("保险箱口令错误或密文已损坏", e)
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            throw SecurityException("保险箱解密失败：${e.message}", e)
        } finally {
            java.util.Arrays.fill(keyBytes, 0.toByte())
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(s: String): ByteArray = Base64.getDecoder().decode(s)
}
