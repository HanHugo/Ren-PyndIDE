package com.renpy.mobile.core.project

import com.renpy.mobile.model.FileNode
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TreeRefreshPolicyTest {
    @Test
    fun signatureChangesOnAddAndModify() {
        val dir = Files.createTempDirectory("treesig").toFile()
        try {
            val f1 = java.io.File(dir, "a.rpy").apply { writeText("print 1") }
            val n1 = listOf(FileNode("a.rpy", false, emptyList(), f1.absolutePath))
            val s1 = TreeRefreshPolicy.signature(n1)
            assertEquals(s1, TreeRefreshPolicy.signature(n1))
            val f2 = java.io.File(dir, "b.rpy").apply { writeText("print 2") }
            val n2 = listOf(
                FileNode("b.rpy", false, emptyList(), f2.absolutePath),
                FileNode("a.rpy", false, emptyList(), f1.absolutePath),
            )
            assertNotEquals(s1, TreeRefreshPolicy.signature(n2))
            f1.setLastModified(f1.lastModified() + 5000L)
            assertNotEquals(s1, TreeRefreshPolicy.signature(n1))
        } finally {
            dir.deleteRecursively()
        }
    }
}
