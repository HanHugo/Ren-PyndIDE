package com.renpy.mobile.ui.visual

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 首次使用可视化编辑器的新手引导（4 步卡片，遮罩拦截底层点击；右上角/第二行「引导」可随时重看）。
 */
@Composable
fun VisualEditorOnboardingOverlay(onFinish: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val total = 4

    BackHandler(onBack = onFinish)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { /* 吞掉穿透点击 */ }
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = roundedShape(20.dp),
            modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp),
        ) {
            Column(Modifier.padding(20.dp)) {
                // 顶部步骤指示
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "新手引导  ${page + 1} / $total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    repeat(total) { i ->
                        Box(
                            modifier = Modifier
                                .padding(start = 5.dp)
                                .size(if (i == page) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (i == page) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                ),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when (page) {
                            0 -> Icons.Filled.AccountTree
                            1 -> Icons.Filled.OpenInNew
                            2 -> Icons.Filled.CallSplit
                            else -> Icons.Filled.Save
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (page) {
                            0 -> "这就是剧情画布"
                            1 -> "移动卡片 vs 平移画布"
                            2 -> "连线、取消连线、断开连线"
                            else -> "简单/高级切换与保存"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(12.dp))

                when (page) {
                    0 -> {
                        MiniFlowDemo()
                        Spacer(Modifier.height(12.dp))
                        GuideBullet("每一张卡片就是游戏的一步：说一句话、换一张背景、给玩家出选项……")
                        GuideBullet("卡片之间的线代表「接下来执行哪张」，顺着线从上到下播放。")
                        GuideBullet("上方标签可以切换不同剧情段落，「新建段落」只要起个中文名。")
                    }
                    1 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HintPill("按住卡片中间", "拖动这张卡片", Modifier.weight(1f))
                            HintPill("按住卡片外空白处", "移动整个画布视野", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                        GuideBullet("双指捏合可以放大缩小画布；手指在空白处拖动是平移视野。")
                        GuideBullet("卡片如果摆乱了或跑出屏幕，点右上角「适配全图」方框图标就能全部找回来。")
                        GuideBullet("底部的小圆圈把手是用来拉线的，平时拖卡片按卡片正文区域即可。")
                    }
                    2 -> {
                        ConnectDemo()
                        Spacer(Modifier.height(12.dp))
                        GuideBullet("连线：按住卡片下方的小圆点，拖到另一张卡片上会发光吸附，松手就连好。")
                        GuideBullet("连错了不想连：拖到空白处松手，或者点屏幕上方弹出的「取消连线」。")
                        GuideBullet("断开已有连线：手指点一下连线本身，下方会出现「断开连线」按钮；长按底部圆点也能断开该端口连线（都能用右上角撤销恢复）。")
                    }
                    else -> {
                        GuideBullet("默认「简单」模式：添加卡片只给常用中文选项，点卡片「编辑」打开的底部面板也都是大白话。")
                        GuideBullet("需要条件分支、变量、调用等进阶功能时，点第二行「高级」即可，画布和卡片完全通用。")
                        GuideBullet("改完一定点右上角紫色保存图标：会导出 .rpy 脚本到 game/ve_generated；第一次保存会自动把被接管的原脚本备份移出 game/，不会让 label 重复报错。")
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onFinish) {
                        Text("跳过", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    if (page > 0) {
                        TextButton(onClick = { page-- }) { Text("上一步") }
                        Spacer(Modifier.width(4.dp))
                    }
                    Button(onClick = {
                        if (page < total - 1) page++ else onFinish()
                    }) {
                        Text(if (page < total - 1) "下一步" else "开始使用")
                        if (page < total - 1) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideBullet(text: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("• ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun HintPill(top: String, bottom: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = roundedShape(10.dp),
        modifier = modifier,
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(top, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(bottom, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun MiniFlowDemo() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DemoChip("角色说话", MaterialTheme.colorScheme.secondaryContainer)
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        DemoChip("选项分支", MaterialTheme.colorScheme.tertiaryContainer)
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        DemoChip("跳转剧情", MaterialTheme.colorScheme.primaryContainer)
    }
}

@Composable
private fun ConnectDemo() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DemoChip("卡片底部圆点", MaterialTheme.colorScheme.surfaceContainerHigh)
        Text("──拖线──▶", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        DemoChip("发光的目标卡片", MaterialTheme.colorScheme.primaryContainer)
    }
}

@Composable
private fun DemoChip(label: String, color: Color) {
    Surface(color = color, shape = roundedShape(8.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}
