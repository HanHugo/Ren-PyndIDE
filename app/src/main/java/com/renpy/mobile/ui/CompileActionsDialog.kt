package com.renpy.mobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape
import kotlinx.coroutines.launch

/**
 * 编译成功后弹出的「下一步」选择卡（Material 3 Expressive）。
 * - 主操作「预览游戏」：真实 Ren'Py 引擎 + 调试器；次操作「打包 APK」。
 * - 成功图标 + emphasized 标题、弹性入场走 motionScheme，兼容 Reduce Motion。
 * - 尺寸 48dp 以上触摸目标、48 色角色、deliberate shape 对比。
 */
@Composable
fun CompileActionsDialog(
    onDismiss: () -> Unit,
    onPreview: () -> Unit,
    onBuild: () -> Unit,
) {
    val spatial: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultEffectsSpec()
    val enter = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, animationSpec = effects) }
        enter.animateTo(1f, animationSpec = spatial)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp)
                .padding(horizontal = 28.dp)
                .graphicsLayer {
                    val p = enter.value
                    scaleX = 0.9f + 0.1f * p
                    scaleY = 0.9f + 0.1f * p
                    alpha = fade.value
                },
            shape = roundedShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 成功徽标：tertiary（区别于普通 primary），表达「编译成功」
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(roundedShape(18.dp))
                        .background(MaterialTheme.colorScheme.tertiaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Spacer(Modifier.height(18.dp))
                Text(
                    t("编译完成"),
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    t("脚本已编译到最新。现在想做什么？"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(24.dp))
                // 主操作：预览游戏（真实引擎 + 调试器）
                ChoiceCard(
                    title = t("预览游戏"),
                    subtitle = t("真实 Ren'Py 引擎运行，可交互、可开调试器"),
                    icon = Icons.Filled.PlayArrow,
                    primary = true,
                    onClick = onPreview,
                    effects = effects,
                )
                Spacer(Modifier.height(12.dp))
                // 次操作：打包 APK
                ChoiceCard(
                    title = t("打包 APK"),
                    subtitle = t("生成可安装的 Android 安装包"),
                    icon = Icons.Filled.Android,
                    primary = false,
                    onClick = onBuild,
                    effects = effects,
                )

                Spacer(Modifier.height(20.dp))
                // 取消：轻量文本按钮
                androidx.compose.material3.TextButton(onClick = onDismiss) {
                    Text(t("稍后再说"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 选择卡：按压回弹 + 主/次两级色彩，最小高度 68dp（>48dp 触摸目标）。 */
@Composable
private fun ChoiceCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
    effects: FiniteAnimationSpec<Float>,
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "choiceCardPress",
    )
    val container = if (primary) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceContainerLow
    val content = if (primary) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSurface
    val iconContainer = if (primary) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.secondaryContainer
    val iconContent = if (primary) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSecondaryContainer

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        val consumed = tryAwaitRelease()
                        pressed = false
                        if (consumed) onClick()
                    },
                )
            },
        shape = roundedShape(20.dp),
        color = container,
        shadowElevation = if (primary) 2.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .height(68.dp)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(roundedShape(13.dp))
                    .background(iconContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconContent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMediumEmphasized, color = content)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.8f))
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                androidx.compose.material.icons.Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = content.copy(alpha = 0.55f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
