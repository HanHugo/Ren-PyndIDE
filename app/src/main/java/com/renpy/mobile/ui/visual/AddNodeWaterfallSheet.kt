package com.renpy.mobile.ui.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.ui.theme.roundedShape

private data class WaterfallEntry(
    val title: String,
    val desc: String,
    val type: VisualNodeType,
    val badge: String,
    val codePreview: String,
    val music: Boolean = false,
)

private val simpleWaterfall = listOf(
    WaterfallEntry("角色说话", "让角色说出一句台词，点卡片选好角色再填文字就行。", VisualNodeType.DIALOGUE, "对话", "e \"你好，欢迎来到这个世界！\""),
    WaterfallEntry("旁白", "画面上出现一段旁白文字。", VisualNodeType.NARRATION, "对话", "\"夜风吹过寂静的小镇。\""),
    WaterfallEntry("选项分支", "弹出菜单让玩家做选择，每个选项下方都有独立圆点，拉线走向不同剧情。", VisualNodeType.MENU, "分支", "menu:"),
    WaterfallEntry("换背景", "切换场景背景图，支持淡入淡出转场；也能直接从相册选图导入工程。", VisualNodeType.SCENE, "画面", "scene bg room with dissolve"),
    WaterfallEntry("显示立绘", "把人物立绘放到舞台左边、中间或右边。", VisualNodeType.SHOW, "画面", "show eileen at center"),
    WaterfallEntry("打开界面", "打开一个 Ren'Py 界面（Screen），可以等玩家操作完返回后继续剧情。", VisualNodeType.SCREEN, "Screen", "call screen my_screen"),
    WaterfallEntry("隐藏立绘", "把已经显示在舞台上的立绘撤下去。", VisualNodeType.HIDE, "画面", "hide eileen"),
    WaterfallEntry("放音乐", "播放背景音乐或播放一次音效（在编辑面板里选音频文件）。", VisualNodeType.PYTHON, "音效", "play music \"bgm.ogg\"", music = true),
    WaterfallEntry("跳转剧情", "直接跳到另一个剧情段落，不会再自动返回这里。", VisualNodeType.JUMP, "流程", "jump chapter2"),
    WaterfallEntry("本段结束", "当前剧情段落到这里结束并返回。新建的段落末尾会自带一张。", VisualNodeType.RETURN, "流程", "return"),
    WaterfallEntry("等待几秒", "画面停一下，过指定秒数再继续往下执行。", VisualNodeType.PAUSE, "演出", "pause 1.5"),
    WaterfallEntry("文字备注", "写给自己看的开发备忘，不会出现在游戏画面里。", VisualNodeType.COMMENT, "备注", "# 这里后续再补分支剧情"),
)

private val advancedWaterfall = listOf(
    WaterfallEntry("对话 Dialogue", "指定角色说话，支持角色表情属性与文本插值。", VisualNodeType.DIALOGUE, "台词", "e happy \"文本\""),
    WaterfallEntry("旁白 Narration", "无说话人台词。", VisualNodeType.NARRATION, "台词", "\"旁白文本\""),
    WaterfallEntry("菜单分支 Menu", "多分支选择菜单，支持选项条件与汇合端口。", VisualNodeType.MENU, "分支", "menu:\n    \"选项一\":"),
    WaterfallEntry("条件分支 If/Else", "按 Python 条件表达式走向真/假两条分支，支持汇合。", VisualNodeType.CONDITION, "逻辑", "if affection >= 10:"),
    WaterfallEntry("切换场景 Scene", "清台并切换背景图，支持 at / onlayer / with。", VisualNodeType.SCENE, "舞台", "scene bg room with dissolve"),
    WaterfallEntry("显示图像 Show", "在舞台显示立绘，可进舞台预览摆位置。", VisualNodeType.SHOW, "舞台", "show eileen at center"),
    WaterfallEntry("隐藏图像 Hide", "按标签隐藏已显示图像。", VisualNodeType.HIDE, "舞台", "hide eileen"),
    WaterfallEntry("Screen 界面", "调用 / 显示 / 关闭 Ren'Py screen，支持传参。", VisualNodeType.SCREEN, "Screen", "call screen shop(money=100)"),
    WaterfallEntry("变量赋值 Assign", "修改变量值，导出为 $ var = expr。", VisualNodeType.ASSIGN, "逻辑", "$ gold = gold + 10"),
    WaterfallEntry("跳转 Jump", "jump 到指定 label，不返回。", VisualNodeType.JUMP, "流程", "jump chapter2"),
    WaterfallEntry("调用 Call", "call 一个 label，子段落 return 后回到这里。", VisualNodeType.CALL, "流程", "call sub_scene with args"),
    WaterfallEntry("返回 Return", "从当前 label 返回，可带返回值。", VisualNodeType.RETURN, "流程", "return"),
    WaterfallEntry("暂停 Pause", "等待固定秒数或点击后继续。", VisualNodeType.PAUSE, "演出", "pause 1.0"),
    WaterfallEntry("注释 Comment", "导出为 # 注释行。", VisualNodeType.COMMENT, "备注", "# TODO: 补充音效"),
    WaterfallEntry("Python / 语句原文", "直接写 Ren'Py 语句或 Python 代码块（保留相对缩进）。", VisualNodeType.PYTHON, "代码", "$ renpy.notify(\"OK\")"),
)

/**
 * 瀑布流添加卡片抽屉：两列不等高卡片，按类型色调着色并展示对应的 Ren'Py 语句预览。
 * 简单/高级共用同一面板形态，仅条目数量与文案不同。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddNodeWaterfallSheet(
    simpleMode: Boolean,
    onPick: (type: VisualNodeType, music: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val entries = if (simpleMode) simpleWaterfall else advancedWaterfall

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                Text("添加一张卡片", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (simpleMode) "点卡片直接添加；选中了别的卡片时会自动排在它后面，也可以按住卡片随便拖动。"
                    else "包含全部节点类型（含 Screen 界面），点击即添加到画布视野中心。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalItemSpacing = 10.dp,
            ) {
                items(count = entries.size, key = { entries[it].type.name + entries[it].music }) { idx ->
                    val entry = entries[idx]
                    WaterfallCard(entry = entry, onClick = {
                        onDismiss()
                        onPick(entry.type, entry.music)
                    })
                }
            }
        }
    }
}

@Composable
private fun WaterfallCard(entry: WaterfallEntry, onClick: () -> Unit) {
    val (container, onContainer) = nodeColors(entry.type)
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = roundedShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(roundedShape(18.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), roundedShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Column {
            // 顶部彩色条（随节点类型换色，形成瀑布流色彩层次）
            Box(modifier = Modifier.fillMaxWidth().height(6.dp).background(container))
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(roundedShape(10.dp))
                            .background(container),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(nodeIcon(entry.type), contentDescription = null, tint = onContainer, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        color = container,
                        contentColor = onContainer,
                        shape = roundedShape(8.dp),
                    ) {
                        Text(
                            entry.badge,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    entry.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                    shape = roundedShape(8.dp),
                ) {
                    Text(
                        entry.codePreview,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = accent.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}
