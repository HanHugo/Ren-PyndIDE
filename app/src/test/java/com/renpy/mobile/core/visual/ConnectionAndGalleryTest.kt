package com.renpy.mobile.core.visual

import com.renpy.mobile.ui.visual.VisualEditorState

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionAndGalleryTest {

    @Test
    fun snapTargetFindsCardNearInputPortAndInsideExpandedBox() {
        val start = VisualNode("s", VisualNodeType.START, x = 0.0, y = 0.0)
        val a = VisualNode("a", VisualNodeType.DIALOGUE, x = 0.0, y = 200.0)
        val b = VisualNode("b", VisualNodeType.NARRATION, x = 320.0, y = 200.0)
        val graph = VisualGraph("g", "start", nodes = listOf(start, a, b))

        // 靠近 a 顶部输入端口（120, 200）上方 40dp 内，应吸附到 a
        val nearA = ConnectionSnap.targetAt(graph, "s", 124.0, 165.0)
        assertEquals("a", nearA)
        // 靠近 b 右侧中部但仍在 b 外扩框内（距离 b 输入端口 440,200 稍远，但落在框上），应连 b
        val overB = ConnectionSnap.targetAt(graph, "s", 445.0, 215.0)
        assertEquals("b", overB)
        // 远离所有卡片，不吸附任何目标（松手即取消连线）
        assertNull(ConnectionSnap.targetAt(graph, "s", 2000.0, 2000.0))
        // 不允许连自己，也不允许连 START
        assertNull(ConnectionSnap.targetAt(graph, "a", 120.0, 200.0).takeIf { it == "a" })
        assertNull(ConnectionSnap.targetAt(graph, "s", 120.0, 0.0))
    }

    @Test
    fun galleryImportWritesImagesFolderDeduplicatesAndAvoidsOverwrite() {
        val dir = File("/tmp/gallery-import-test").apply { deleteRecursively(); mkdirs() }
        val imgA = byteArrayOf(1, 2, 3, 4)
        val imgB = byteArrayOf(9, 8, 7, 6)

        val r1 = GalleryImageImport.importBytes(dir, imgA, "Sunset Beach.JPG")
        assertEquals("images/sunset_beach.jpg", r1.relativeGamePath)
        assertEquals("sunset beach", r1.imageName)
        assertTrue(File(dir, r1.relativeGamePath).exists())

        // 同名字节完全相同：复用文件不重复建
        val rAgain = GalleryImageImport.importBytes(dir, imgA, "Sunset Beach.JPG")
        assertEquals(r1.relativeGamePath, rAgain.relativeGamePath)
        assertTrue(rAgain.reusedExistingFile)

        // 同名不同字节：自动加序号，不覆盖第一张
        val r2 = GalleryImageImport.importBytes(dir, imgB, "sunset_beach.jpg")
        assertNotEquals(r1.relativeGamePath, r2.relativeGamePath)
        assertEquals("images/sunset_beach_2.jpg", r2.relativeGamePath)
        assertEquals(imgA.toList(), File(dir, r1.relativeGamePath).readBytes().toList())

        // 中文相册文件名：自动退回合法英文/拼音无关命名，image 名也是合法 ASCII
        val r3 = GalleryImageImport.importBytes(dir, imgB, "微信图片_2027.jpg", VisualNodeType.SHOW)
        assertTrue(r3.imageName.matches(Regex("^[A-Za-z_][A-Za-z0-9_ ]*$")))

        // 登记进 VisualEditorState 后导出显式 image 定义，且校验 0 error
        val editor = VisualEditorState(VisualProject(name = "Demo"))
        editor.registerImportedImage(r1.imageName, r1.relativeGamePath)
        editor.registerImportedImage(r2.imageName, r2.relativeGamePath)
        val errors = editor.state.value.issues.filter { it.severity == "error" }
        assertTrue(errors.isEmpty())
        val files = RpyExporter.export(editor.state.value.project)
        val defs = files.entries.first { it.key.contains("01_ve_definitions") }.value
        assertTrue(defs.contains("image ${r1.imageName} = \"${r1.relativeGamePath}\""))
    }
}
