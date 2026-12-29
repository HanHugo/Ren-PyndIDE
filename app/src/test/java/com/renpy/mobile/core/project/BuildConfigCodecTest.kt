package com.renpy.mobile.core.project

import com.renpy.mobile.core.extension.JsonLite
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class BuildConfigCodecTest {
    // 纯 JVM 假加解密器（可逆但可识别），用来验证编解码对加解密器的调用与零明文约束
    private fun fakeEncrypt(plain: String): String =
        "FAKE:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray(Charsets.UTF_8))

    private fun fakeDecrypt(encoded: String): String {
        require(encoded.startsWith("FAKE:")) { "not a fake ciphertext" }
        return String(Base64.getDecoder().decode(encoded.removePrefix("FAKE:")), Charsets.UTF_8).reversed()
    }

    @Test
    fun encodeNeverWritesPlaintextAndDecodeRoundTrips() {
        val json = BuildConfigCodec.encodeFields(
            mapOf("appName" to "Demo", "storePassword" to "should-be-stripped", "keyPassword" to "also-strip"),
            storePassword = "S3cret!Store", keyPassword = "S3cret!Key",
            encrypt = ::fakeEncrypt,
        )
        assertFalse(json.contains("S3cret!Store"))
        assertFalse(json.contains("S3cret!Key"))
        assertFalse(json.contains("should-be-stripped"))
        assertFalse(json.contains("\"storePassword\""))
        assertTrue(json.contains("storePasswordEnc"))
        assertTrue(json.contains("\"appName\":\"Demo\""))

        val pair = BuildConfigCodec.decodePasswords(JsonLite.parseObject(json), ::fakeDecrypt)
        assertEquals("S3cret!Store", pair.storePassword)
        assertEquals("S3cret!Key", pair.keyPassword)
    }

    @Test
    fun legacyPlaintextConfigMigratesToEncryptedOnSave() {
        val legacy = JsonLite.parseObject(
            """{"appName":"Old","storePassword":"legacyStore99","keyPassword":"legacyKey88"}"""
        )
        val oldPair = BuildConfigCodec.decodePasswords(legacy, ::fakeDecrypt)
        assertEquals("legacyStore99", oldPair.storePassword)

        val savedJson = BuildConfigCodec.encodeFields(
            legacy, oldPair.storePassword, oldPair.keyPassword, ::fakeEncrypt,
        )
        assertFalse(savedJson.contains("legacyStore99"))
        assertFalse(savedJson.contains("legacyKey88"))
        val migrated = BuildConfigCodec.decodePasswords(JsonLite.parseObject(savedJson), ::fakeDecrypt)
        assertEquals(oldPair, migrated)
    }

    @Test
    fun corruptCiphertextFallsBackToLegacyOrEmptyWithoutThrowing() {
        val badDecrypt: (String) -> String = { throw SecurityException("bad tag") }
        val withLegacy = mapOf("storePasswordEnc" to "corrupt", "storePassword" to "fallbackPass")
        assertEquals("fallbackPass", BuildConfigCodec.decodePasswords(withLegacy, badDecrypt).storePassword)
        val noLegacy = mapOf("storePasswordEnc" to "corrupt")
        assertEquals("", BuildConfigCodec.decodePasswords(noLegacy, badDecrypt).storePassword)
    }
}
