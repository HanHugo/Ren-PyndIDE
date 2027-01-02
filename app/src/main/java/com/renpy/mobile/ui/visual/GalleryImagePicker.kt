package com.renpy.mobile.ui.visual

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.renpy.mobile.core.visual.GalleryImageImport
import com.renpy.mobile.core.visual.GalleryImportResult
import com.renpy.mobile.core.visual.VisualNodeType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 从系统相册选一张图片并复制进 `game/images/`（使用 AndroidX Photo Picker，旧系统回退文件选择器）。
 * 返回触发函数 `(目标节点id可空, 节点类型提示) -> Unit`。
 */
@Composable
fun rememberGalleryImageLauncher(
    projectRoot: File,
    editorState: VisualEditorState,
    onImportedForNode: (nodeId: String?, result: GalleryImportResult) -> Unit,
    onToast: (String) -> Unit,
): (String?, VisualNodeType) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targetNodeId by remember { mutableStateOf<String?>(null) }
    var typeHint by remember { mutableStateOf(VisualNodeType.SCENE) }
    val latestCallback by rememberUpdatedState(onImportedForNode)
    val latestToast by rememberUpdatedState(onToast)

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("无法读取所选图片")
                        val displayName = queryGalleryDisplayName(context, uri) ?: "photo.png"
                        GalleryImageImport.importBytes(
                            gameDir = File(projectRoot, "game"),
                            bytes = bytes,
                            originalFileName = displayName,
                            imageTypeHint = typeHint,
                        )
                    }
                }
                result.onSuccess { imported ->
                    editorState.registerImportedImage(imported.imageName, imported.relativeGamePath)
                    latestToast("已导入 game/${imported.relativeGamePath}（图片名：${imported.imageName}）")
                    latestCallback(targetNodeId, imported)
                }.onFailure { err ->
                    latestToast("从相册导入图片失败：${err.message ?: "未知错误"}")
                }
            }
        }
    }

    return { nodeId, hint ->
        targetNodeId = nodeId
        typeHint = hint
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

private fun queryGalleryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull()
