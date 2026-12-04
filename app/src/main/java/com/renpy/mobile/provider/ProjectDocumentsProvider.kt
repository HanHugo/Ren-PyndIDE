package com.renpy.mobile.provider

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.BaseColumns
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.renpy.mobile.R
import com.renpy.mobile.i18n.t
import com.renpy.mobile.project.ProjectManager
import java.io.File
import java.io.FileNotFoundException

/**
 * 把 Ren'PyndIDE 的项目文件接入 Android 存储访问框架（SAF）。
 *
 * 暴露两个根：
 *  - [ROOT_PROJECTS] 当前配置的项目根目录（可能是 filesDir 私有目录，系统文件管理器
 *    原本访问不到，通过本 Provider 就能像普通文件夹一样浏览/编辑）。
 *  - [ROOT_PUBLIC]   公共文档目录下的 RenPyndIDE 文件夹（含 projects 与 signing，
 *    方便在系统文件管理器里备份密钥、直接管理公共项目）。
 *
 * documentId 形如 `projects|MyGame/game/script.rpy`，前半段是根标识，后半段是相对路径。
 * 解析时用 canonical path 校验，确保 `..` 无法逃出根——这是防止数据错乱的功能性校验，
 * 不对任何子目录（含 signing）做屏蔽。
 */
class ProjectDocumentsProvider : DocumentsProvider() {

    companion object {
        private const val AUTHORITY_SUFFIX = ".documents"
        private const val ROOT_PROJECTS = "projects"
        private const val ROOT_PUBLIC = "public"
        private const val SEP = "|"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_ICON,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_MIME_TYPES,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            BaseColumns._ID,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }

    private data class DocRoot(val key: String, val title: String, val dir: File)

    private val authority: String
        get() = "${context!!.packageName}$AUTHORITY_SUFFIX"

    override fun onCreate(): Boolean = true

    private fun roots(): List<DocRoot> {
        val ctx = context!!
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "RenPyndIDE",
        )
        return listOf(
            DocRoot(ROOT_PROJECTS, t("项目文件"), ProjectManager.projectsRoot(ctx)),
            DocRoot(ROOT_PUBLIC, t("RenPyndIDE 公共目录"), publicDir),
        )
    }

    private fun rootByKey(key: String): DocRoot? = roots().firstOrNull { it.key == key }

    /** 把 documentId 解析成 (根, 真实文件)，并阻止逃出根目录的路径穿越。 */
    private fun resolve(documentId: String?): Pair<DocRoot, File>? {
        if (documentId.isNullOrBlank()) return null
        val idx = documentId.indexOf(SEP)
        if (idx <= 0) return null
        val root = rootByKey(documentId.substring(0, idx)) ?: return null
        val rel = documentId.substring(idx + 1).trimStart('/')
        val base = try { root.dir.canonicalFile } catch (e: Exception) { return null }
        val target = try {
            if (rel.isEmpty()) base else File(base, rel).canonicalFile
        } catch (e: Exception) { return null }
        // 必须在根内：等于根本身，或以 "根/" 开头。
        val inside = target == base || target.path.startsWith(base.path + File.separator)
        return if (inside) root to target else null
    }

    private fun docId(root: DocRoot, file: File): String {
        val base = root.dir.canonicalFile
        val rel = file.canonicalFile.path.removePrefix(base.path).trimStart(File.separatorChar)
        return "${root.key}$SEP$rel"
    }

    private fun mergeProjection(
        requested: Array<String>?,
        default: Array<String>,
    ): Array<String> {
        if (requested.isNullOrEmpty()) return default
        val set = LinkedHashSet<String>(requested.toList())
        set.addAll(default)
        return set.toTypedArray()
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "")
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
            ?: "application/octet-stream"
    }

    private fun pfdMode(mode: String?): Int = when (mode) {
        "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        "rw" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
        "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_APPEND or ParcelFileDescriptor.MODE_CREATE
        else -> ParcelFileDescriptor.MODE_READ_ONLY
    }

    private fun documentFlags(isDir: Boolean): Int =
        if (isDir) {
            DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE
        } else {
            DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
                    DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                    DocumentsContract.Document.FLAG_SUPPORTS_RENAME or
                    DocumentsContract.Document.FLAG_SUPPORTS_COPY or
                    DocumentsContract.Document.FLAG_SUPPORTS_MOVE
        }

    private fun addDocumentRow(c: MatrixCursor, root: DocRoot, file: File) {
        val id = docId(root, file)
        val isDir = file.isDirectory
        c.newRow().apply {
            add(BaseColumns._ID, id.hashCode())
            add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, id)
            add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, file.name.ifEmpty { root.dir.name })
            add(
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                if (isDir) DocumentsContract.Document.MIME_TYPE_DIR else mimeOf(file.name),
            )
            add(DocumentsContract.Document.COLUMN_FLAGS, documentFlags(isDir))
            add(DocumentsContract.Document.COLUMN_SIZE, if (isDir) 0L else file.length())
            add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, file.lastModified())
        }
    }

    override fun queryRoots(projection: Array<String>?): Cursor {
        val c = MatrixCursor(mergeProjection(projection, DEFAULT_ROOT_PROJECTION))
        val flags = DocumentsContract.Root.FLAG_SUPPORTS_CREATE
        roots().forEach { root ->
            c.newRow().apply {
                add(DocumentsContract.Root.COLUMN_ROOT_ID, root.key)
                add(DocumentsContract.Root.COLUMN_FLAGS, flags)
                add(DocumentsContract.Root.COLUMN_ICON, R.mipmap.ic_launcher)
                add(DocumentsContract.Root.COLUMN_TITLE, root.title)
                add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, docId(root, root.dir))
                add(DocumentsContract.Root.COLUMN_MIME_TYPES, null)
            }
        }
        return c
    }

    override fun queryChildDocuments(
        parentDocumentId: String?,
        projection: Array<String>?,
        sortOrder: String?,
    ): Cursor {
        val c = MatrixCursor(mergeProjection(projection, DEFAULT_DOCUMENT_PROJECTION))
        val (root, dir) = resolve(parentDocumentId) ?: return c
        if (!dir.isDirectory) return c
        val children = (dir.listFiles() ?: emptyArray())
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        children.forEach { addDocumentRow(c, root, it) }
        return c
    }

    override fun queryDocument(documentId: String?, projection: Array<String>?): Cursor {
        val c = MatrixCursor(mergeProjection(projection, DEFAULT_DOCUMENT_PROJECTION))
        val (root, file) = resolve(documentId) ?: throw FileNotFoundException(documentId)
        addDocumentRow(c, root, file)
        return c
    }

    override fun getDocumentType(documentId: String?): String {
        val (_, file) = resolve(documentId) ?: throw FileNotFoundException(documentId)
        return if (file.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else mimeOf(file.name)
    }

    override fun openDocument(
        documentId: String?,
        mode: String?,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val (_, file) = resolve(documentId) ?: throw FileNotFoundException(documentId)
        if (!file.isFile) throw FileNotFoundException("Not a file: $documentId")
        return ParcelFileDescriptor.open(file, pfdMode(mode))
    }

    /** 生成一个不覆盖既有文件的名字：name (1).ext、name (2).ext …… */
    private fun uniqueFile(parent: File, displayName: String): File {
        val base = File(parent, displayName)
        if (!base.exists()) return base
        val dot = displayName.lastIndexOf('.')
        val stem = if (dot > 0) displayName.substring(0, dot) else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = File(parent, "$stem ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    private fun safeName(displayName: String?): String {
        val n = displayName?.trim().orEmpty()
        require(n.isNotEmpty() && n != "." && n != ".." && !n.contains('/') && !n.contains('\\')) {
            "非法文件名: $displayName"
        }
        return n
    }

    override fun createDocument(
        parentDocumentId: String?,
        mimeType: String?,
        displayName: String?,
    ): String? {
        val (root, parent) = resolve(parentDocumentId) ?: return null
        if (!parent.isDirectory) return null
        val target = uniqueFile(parent, safeName(displayName))
        val ok = if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
            target.mkdirs()
        } else {
            target.createNewFile()
        }
        return if (ok) docId(root, target) else null
    }

    override fun deleteDocument(documentId: String?) {
        val (root, file) = resolve(documentId) ?: return
        // 不允许删除根本身（只删根下的内容）。
        if (file == root.dir.canonicalFile) return
        if (file.isDirectory) file.deleteRecursively() else file.delete()
    }

    override fun renameDocument(documentId: String?, displayName: String?): String? {
        val (root, file) = resolve(documentId) ?: return null
        val parent = file.parentFile ?: return null
        if (file == root.dir.canonicalFile) return null
        val target = uniqueFile(parent, safeName(displayName))
        return if (file.renameTo(target)) docId(root, target) else null
    }

    private fun copyRecursively(src: File, dst: File): Boolean {
        if (src.isDirectory) {
            if (!dst.mkdirs() && !dst.isDirectory) return false
            return (src.listFiles() ?: emptyArray()).all { child ->
                copyRecursively(child, File(dst, child.name))
            }
        }
        return try {
            src.copyTo(dst, overwrite = false)
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun copyDocument(sourceDocumentId: String?, targetParentDocumentId: String?): String? {
        val (_, src) = resolve(sourceDocumentId) ?: return null
        val (dstRoot, dstParent) = resolve(targetParentDocumentId) ?: return null
        if (!dstParent.isDirectory) return null
        val target = uniqueFile(dstParent, src.name)
        return if (copyRecursively(src, target)) docId(dstRoot, target) else null
    }

    override fun moveDocument(
        sourceDocumentId: String?,
        sourceParentDocumentId: String?,
        targetParentDocumentId: String?,
    ): String? {
        val (_, src) = resolve(sourceDocumentId) ?: return null
        val (dstRoot, dstParent) = resolve(targetParentDocumentId) ?: return null
        if (!dstParent.isDirectory) return null
        val target = uniqueFile(dstParent, src.name)
        // 直接 rename 在同文件系统最快；跨根（filesDir ↔ 公共目录）时回退到复制+删除。
        val moved = if (src.renameTo(target)) true else copyRecursively(src, target).also { copied ->
            if (copied) src.deleteRecursively()
        }
        return if (moved) docId(dstRoot, target) else null
    }
}
