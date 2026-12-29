package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BuildModeGatewayTest {

    @Test
    fun changeBuildModeAlwaysAsksAndNeverCachesSessionApproval() = runBlocking {
        val root = Files.createTempDirectory("bm-gw-").toFile()
        try {
            var askCount = 0
            val gw = ToolGateway(
                allowedRoots = listOf(root),
                approver = Approver { askCount++; ApprovalDecision.ALLOW_SESSION },
                snapshotter = LocalFileSnapshotter(File(root, ".snapshots")),
            )
            repeat(3) {
                val res = gw.execute(
                    caller = ToolCaller(CallerKind.AI, "agent"),
                    action = ToolAction(
                        ActionType.CHANGE_BUILD_MODE,
                        targetPath = File(root, "android-build.json").path,
                        summary = "AI switch debug mode",
                    ),
                ) { "switched" }
                assertTrue(res.ok)
            }
            assertEquals("切 debug 模式属非记忆授权，三次都必须弹审批", 3, askCount)
        } finally {
            root.deleteRecursively()
        }
    }
}
