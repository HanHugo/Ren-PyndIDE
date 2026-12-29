package com.renpy.mobile.core.extension

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtMarketTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun parsesValidEntriesAndSkipsMalformedOrNonHttp() {
        val json = """
            {"name":"社区精选","version":1,"extensions":[
              {"id":"com.ok.ui","name":"好控件","version":"1.2","author":"A","description":"d","category":"ui",
               "downloadUrl":"https://example.com/a.zip","sha256":"${"a".repeat(64)}","sizeBytes":12},
              {"id":"bad id","downloadUrl":"https://example.com/b.zip"},
              {"id":"com.bad.url","downloadUrl":"file:///local/b.zip"},
              {"id":"com.ok.ui","downloadUrl":"https://example.com/dup.zip"}
            ]}
        """.trimIndent()
        val idx = ExtMarket.parseIndex(json)
        assertEquals("社区精选", idx.name)
        assertEquals(1, idx.entries.size)
        assertEquals("好控件", idx.entries[0].name)
        assertEquals("12", idx.entries[0].sizeBytes.toString())
    }

    @Test
    fun rejectsNonJsonOrMissingExtensions() {
        assertThrows(IllegalArgumentException::class.java) { ExtMarket.parseIndex("not json") }
        assertThrows(IllegalArgumentException::class.java) { ExtMarket.parseIndex("{}") }
    }

    @Test
    fun normalizesOwnerRepoBranchAndUrl() {
        assertEquals("https://raw.githubusercontent.com/owner/repo/main/index.json", ExtMarket.normalizeIndexUrl("owner/repo"))
        assertEquals("https://raw.githubusercontent.com/owner/repo/dev/index.json", ExtMarket.normalizeIndexUrl("owner/repo@dev"))
        assertEquals("https://example.com/idx/index.json", ExtMarket.normalizeIndexUrl("https://example.com/idx/"))
        assertEquals("https://example.com/a.json", ExtMarket.normalizeIndexUrl("https://example.com/a.json"))
        assertThrows(IllegalArgumentException::class.java) { ExtMarket.normalizeIndexUrl("not-a-repo") }
    }

    @Test
    fun sha256VerificationEnforcesIntegrity() {
        val f = tmp.newFile("pkg.zip").apply { writeBytes("hello".toByteArray()) }
        ExtMarket.verifySha256(f, "") // 空值跳过
        ExtMarket.verifySha256(f, "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824")
        assertThrows(SecurityException::class.java) {
            ExtMarket.verifySha256(f, "0".repeat(64))
        }
    }
}
