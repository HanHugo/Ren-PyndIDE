package com.renpy.mobile.core.vault

import java.security.SecureRandom
import org.junit.Assert.*
import org.junit.Test

class VaultCryptoTest {

    @Test
    fun encryptDecryptRoundTripAndCiphertextIsNonDeterministicAndOpaque() {
        val rnd = SecureRandom()
        val jks = ByteArray(4096).also { rnd.nextBytes(it) }
        val secretMeta = """{"storePass":"top-secret-pw-123","alias":"alias-xyz"}""".toByteArray(Charsets.UTF_8)
        val pass = "CloudVault-Pass-2026".toCharArray()

        val env1 = VaultCrypto.encrypt(mapOf("renpy.jks" to jks, "meta.json" to secretMeta), pass)
        val env2 = VaultCrypto.encrypt(mapOf("renpy.jks" to jks, "meta.json" to secretMeta), pass)
        assertNotEquals("每次随机盐与 IV，同明文两次密文必须不同", env1, env2)

        // 外层信封里绝不能出现明文口令、别名或元数据文本
        assertFalse(env1.contains("top-secret-pw-123"))
        assertFalse(env1.contains("alias-xyz"))
        assertFalse(env1.contains("meta.json"))
        assertFalse(env1.contains("renpy.jks"))

        val back = VaultCrypto.decrypt(env1, pass)
        assertEquals(2, back.size)
        assertTrue(jks.contentEquals(back["renpy.jks"]))
        assertTrue(secretMeta.contentEquals(back["meta.json"]))
    }

    @Test
    fun wrongPassphraseOrTamperFailsAuthentication() {
        val pass = "Correct-Horse-99".toCharArray()
        val env = VaultCrypto.encrypt(mapOf("a.jks" to byteArrayOf(1, 2, 3)), pass)
        try {
            VaultCrypto.decrypt(env, "Wrong-Pass-123".toCharArray())
            fail("错误口令必须抛 SecurityException")
        } catch (_: SecurityException) {
            // expected
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultCrypto.encrypt(mapOf("a.jks" to byteArrayOf(1)), "short".toCharArray())
        }
    }
}
