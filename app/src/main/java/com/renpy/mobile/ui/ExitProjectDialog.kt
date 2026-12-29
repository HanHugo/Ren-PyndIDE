package com.renpy.mobile.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import com.renpy.mobile.i18n.t

/**
 * 退出项目确认弹窗（干净重写）：
 * - 去掉旧的假 "main" 分支徽章与 delay(720) 假保存动画；
 * - 明确提供「保存并退出」「不保存退出（仅在有未保存改动时出现）」「继续编辑」三个真实分支。
 */
@Composable
fun ExitProjectDialog(
    onDismiss: () -> Unit,
    onSaveExit: () -> Unit,
    onDiscardExit: () -> Unit = onDismiss,
    projectName: String = "",
    dirtyCount: Int = 0,
    saving: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(t("退出项目？")) },
        text = {
            Text(
                when {
                    saving -> t("正在保存 {0} 的更改…", projectName)
                    dirtyCount > 0 -> t("「{0}」还有 {1} 个文件未保存到磁盘。退出前是否保存这些更改？", projectName, dirtyCount)
                    else -> t("「{0}」的所有更改都已保存。", projectName)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onSaveExit, enabled = !saving) {
                Text(t(if (saving) "正在保存…" else "保存并退出"))
            }
        },
        dismissButton = {
            Row {
                if (dirtyCount > 0) {
                    TextButton(onClick = onDiscardExit, enabled = !saving) {
                        Text(t("不保存退出"), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss, enabled = !saving) { Text(t("继续编辑")) }
            }
        },
    )
}
