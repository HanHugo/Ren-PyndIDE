package com.renpy.mobile.ui.visual

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.visual.StageImageResolver
import com.renpy.mobile.core.visual.StagePlacement
import com.renpy.mobile.core.visual.StageSceneBuilder
import com.renpy.mobile.core.visual.StageSprite
import com.renpy.mobile.core.visual.VisualCharacter
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualImageDef
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 舞台摆位全屏页：16:9 舞台真实图片解码，立绘 1:1 跟手拖拽（零动效），
 * 靠近 left/center/right 磁吸；自定义位置写节点 extra，导出生成 transform。
 * 背景/转场/选图写回焦点 scene/show/hide 节点；底部对话框预览最近一句对话。
 * 撤销快照由调用方打开时压一次，整段摆位可一键撤销。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StageEditorScreen(
    projectRoot: File,
    graph: VisualGraph,
    focusNode: VisualNode,
    characters: List<VisualCharacter>,
    imageDefs: List<VisualImageDef>,
    imageAssets: List<String>,
    onUpdateNode: (nodeId: String, transform: (VisualNode) -> VisualNode) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler { onClose() }
    val scene = remember(graph, focusNode.id) { StageSceneBuilder.build(graph, focusNode.id) }
    var selectedSpriteId by remember(focusNode.id) {
        mutableStateOf(
            scene.sprites.firstOrNull { it.nodeId == focusNode.id }?.nodeId
                ?: scene.sprites.lastOrNull()?.nodeId,
        )
    }
    var pickerOpen by remember { mutableStateOf(false) }

    // 图片解码缓存：game/ 相对路径 -> ImageBitmap（采样解码，IO 线程）
    val bitmaps = remember { mutableStateMapOf<String, ImageBitmap?>() }
    val neededPaths = remember(scene, imageAssets, imageDefs) {
        buildList {
            StageImageResolver.resolve(scene.backgroundImage, imageAssets, imageDefs)?.let { add(it) }
            scene.sprites.forEach { sprite ->
                StageImageResolver.resolve(sprite.imageName, imageAssets, imageDefs)?.let { add(it) }
            }
        }.distinct()
    }
    LaunchedEffect(neededPaths) {
        val missing = neededPaths.filter { it !in bitmaps }
        if (missing.isEmpty()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            missing.associateWith { rel -> decodeSampled(File(projectRoot, "game/$rel"), 1280) }
        }
        bitmaps.putAll(loaded)
    }
    fun bitmapFor(imageName: String): ImageBitmap? =
        StageImageResolver.resolve(imageName, imageAssets, imageDefs)?.let { bitmaps[it] }

    val selectedSprite = scene.sprites.firstOrNull { it.nodeId == selectedSpriteId }
    val dialogueNode = scene.dialogueNodeId?.let { graph.nodeById(it) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            TopAppBar(
                title = {
                    Column {
                        Text(t("舞台摆位"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${nodeTypeLabel(focusNode.type)}" +
                                if (focusNode.imageName.isNotEmpty()) " · ${focusNode.imageName}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回节点图"))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )

            // ── 16:9 舞台 ──
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color(0xFF14101F)),
            ) {
                val stageW = maxWidth
                val stageH = maxHeight
                val bgBitmap = bitmapFor(scene.backgroundImage)
                if (bgBitmap != null) {
                    Image(
                        bitmap = bgBitmap,
                        contentDescription = scene.backgroundImage,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (scene.backgroundImage.isNotEmpty()) {
                    PlaceholderBox(
                        name = scene.backgroundImage,
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                    )
                } else {
                    Text(
                        t("还没有背景，先加一个 scene 节点"),
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                scene.sprites.forEach { sprite ->
                    SpriteView(
                        sprite = sprite,
                        bitmap = bitmapFor(sprite.imageName),
                        stageW = stageW,
                        stageH = stageH,
                        selected = sprite.nodeId == selectedSpriteId,
                        onSelect = { selectedSpriteId = sprite.nodeId },
                        onPlacement = { placement ->
                            onUpdateNode(sprite.nodeId) { StagePlacement.applyTo(it, placement) }
                        },
                    )
                }

                // 对话框预览
                if (dialogueNode != null) {
                    DialoguePreview(
                        node = dialogueNode,
                        characters = characters,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            // ── 控制区 ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (focusNode.type in setOf(
                        VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE,
                    )
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = when (focusNode.type) {
                                VisualNodeType.SCENE -> t("背景图")
                                VisualNodeType.SHOW -> t("立绘图")
                                else -> t("隐藏的图片")
                            } + "：" + focusNode.imageName.ifEmpty { t("（未设置）") },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { pickerOpen = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(t("选图"))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(t("转场 with"), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TRANSITIONS.forEach { (label, value) ->
                            FilterChip(
                                selected = focusNode.transition == value,
                                onClick = { onUpdateNode(focusNode.id) { it.copy(transition = value) } },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (scene.sprites.isNotEmpty()) {
                    Text(t("立绘"), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        scene.sprites.forEach { sprite ->
                            FilterChip(
                                selected = sprite.nodeId == selectedSpriteId,
                                onClick = { selectedSpriteId = sprite.nodeId },
                                label = { Text(sprite.imageName) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (selectedSprite != null) {
                    val placement = selectedSprite.placement
                    Text(
                        t("位置") + "：" + (placement.preset
                            ?: "xalign ${format2(placement.xalign)} · yalign ${format2(placement.yalign)}"),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StagePlacement.PRESETS.forEach { (name, x) ->
                            FilterChip(
                                selected = placement.preset == name,
                                onClick = {
                                    onUpdateNode(selectedSprite.nodeId) {
                                        StagePlacement.applyTo(it, StagePlacement(x, 1.0, 1.0))
                                    }
                                },
                                label = { Text(name) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    PlacementSlider(
                        label = "xalign",
                        value = placement.xalign.toFloat(),
                        range = 0f..1f,
                        onChange = { v ->
                            onUpdateNode(selectedSprite.nodeId) {
                                StagePlacement.applyTo(it, placement.copy(xalign = v.toDouble()).snapped())
                            }
                        },
                    )
                    PlacementSlider(
                        label = "yalign",
                        value = placement.yalign.toFloat(),
                        range = 0f..1f,
                        onChange = { v ->
                            onUpdateNode(selectedSprite.nodeId) {
                                StagePlacement.applyTo(it, placement.copy(yalign = v.toDouble()).snapped())
                            }
                        },
                    )
                    PlacementSlider(
                        label = t("缩放 zoom"),
                        value = placement.zoom.toFloat(),
                        range = StagePlacement.MIN_ZOOM.toFloat()..StagePlacement.MAX_ZOOM.toFloat(),
                        onChange = { v ->
                            onUpdateNode(selectedSprite.nodeId) {
                                StagePlacement.applyTo(it, placement.copy(zoom = v.toDouble()))
                            }
                        },
                    )
                    Text(
                        t("直接在舞台上拖立绘也可以，靠近 left / center / right 会吸附。自定义位置导出时生成 transform。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (focusNode.type == VisualNodeType.SCENE) {
                    Text(
                        t("舞台上还没有立绘。在节点图里加 show 节点后，这里就能拖拽摆位。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (pickerOpen) {
        ImagePickerSheet(
            projectRoot = projectRoot,
            imageAssets = imageAssets,
            imageDefs = imageDefs,
            currentName = focusNode.imageName,
            onPick = { imageName ->
                pickerOpen = false
                onUpdateNode(focusNode.id) { it.copy(imageName = imageName) }
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun SpriteView(
    sprite: StageSprite,
    bitmap: ImageBitmap?,
    stageW: Dp,
    stageH: Dp,
    selected: Boolean,
    onSelect: () -> Unit,
    onPlacement: (StagePlacement) -> Unit,
) {
    val density = LocalDensity.current
    val placement = sprite.placement
    val aspect = if (bitmap != null && bitmap.height > 0) {
        bitmap.width.toFloat() / bitmap.height.toFloat()
    } else 0.45f
    var spriteH = stageH * (0.85f * placement.zoom.toFloat())
    var spriteW = spriteH * aspect
    val maxW = stageW * 0.9f
    if (spriteW > maxW) {
        spriteW = maxW
        spriteH = spriteW / aspect
    }
    val left = (stageW - spriteW) * placement.xalign.toFloat()
    val top = (stageH - spriteH) * placement.yalign.toFloat()

    val currentPlacement by rememberUpdatedState(placement)
    val currentOnPlacement by rememberUpdatedState(onPlacement)
    val travelX = (stageW - spriteW).value
    val travelY = (stageH - spriteH).value

    Box(
        modifier = Modifier
            .offset(x = left, y = top)
            .size(width = spriteW, height = spriteH)
            .alpha(if (sprite.willHide) 0.45f else 1f)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else Color.White.copy(alpha = 0.35f),
                shape = roundedShape(6.dp),
            )
            .pointerInput(sprite.nodeId) {
                detectTapGestures(onTap = { onSelect() })
            }
            .pointerInput(sprite.nodeId, travelX, travelY) {
                detectDragGestures(
                    onDragStart = { onSelect() },
                ) { change, dragAmount ->
                    change.consume()
                    // 1:1 跟手：像素位移直接换算 align 增量，零动效零延迟
                    val dx = if (travelX > 1f) dragAmount.x / density.density / travelX else 0f
                    val dy = if (travelY > 1f) dragAmount.y / density.density / travelY else 0f
                    val p = currentPlacement
                    currentOnPlacement(
                        p.copy(
                            xalign = p.xalign + dx,
                            yalign = p.yalign + dy,
                        ).snapped(),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = sprite.imageName,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.Person,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    sprite.imageName,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Text(
                    t("未找到图片文件"),
                    color = Color.White.copy(alpha = 0.5f),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        // 名称标签（选中或将隐藏时）
        if (selected || sprite.willHide) {
            Text(
                text = sprite.imageName + if (sprite.willHide) " · " + t("将隐藏") else "",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f), roundedShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun DialoguePreview(
    node: VisualNode,
    characters: List<VisualCharacter>,
    modifier: Modifier = Modifier,
) {
    val character = characters.firstOrNull { it.id == node.characterId }
        ?: characters.firstOrNull { it.varName == node.speaker }
    val name = character?.name ?: node.speaker
    Column(
        modifier = modifier
            .clip(roundedShape(10.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (node.type == VisualNodeType.DIALOGUE && name.isNotEmpty()) {
            Text(
                text = name,
                color = parseHexColor(character?.color) ?: Color(0xFFFFD54F),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(2.dp))
        }
        Text(
            text = node.text,
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            fontStyle = if (node.type == VisualNodeType.NARRATION) FontStyle.Italic else FontStyle.Normal,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImagePickerSheet(
    projectRoot: File,
    imageAssets: List<String>,
    imageDefs: List<VisualImageDef>,
    currentName: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(t("从项目图片中选择"), style = MaterialTheme.typography.titleLargeEmphasized)
            Spacer(Modifier.height(4.dp))
            Text(
                t("图片名按 Ren'Py 约定由文件名推导（bg_room.png → bg room）。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (imageAssets.isEmpty()) {
                Text(
                    t("项目 game/ 下还没有图片。把图片放进 game/images 后重新打开。"),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.heightIn(max = 520.dp),
                ) {
                    items(imageAssets, key = { it }) { asset ->
                        val imageName = imageDefs.firstOrNull { it.path == asset }?.name
                            ?: StageImageResolver.imageNameOf(asset)
                        val thumb by produceState<ImageBitmap?>(null, asset) {
                            value = withContext(Dispatchers.IO) {
                                decodeSampled(File(projectRoot, "game/$asset"), 256)
                            }
                        }
                        Column(
                            modifier = Modifier
                                .clip(roundedShape(10.dp))
                                .border(
                                    width = if (imageName == currentName) 2.dp else 1.dp,
                                    color = if (imageName == currentName) {
                                        MaterialTheme.colorScheme.primary
                                    } else MaterialTheme.colorScheme.outlineVariant,
                                    shape = roundedShape(10.dp),
                                )
                                .clickable { onPick(imageName) }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(4f / 3f)
                                    .clip(roundedShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = thumb
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = imageName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        Icons.Filled.Image,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                imageName,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                asset,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PlaceholderBox(name: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.border(1.dp, Color.White.copy(alpha = 0.35f), roundedShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.Image,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(40.dp),
            )
            Text(name, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
            Text(
                t("未找到图片文件"),
                color = Color.White.copy(alpha = 0.5f),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun PlacementSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        )
        Text(
            format2(value.toDouble()),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(40.dp),
        )
    }
}

/** 采样解码（仿布局助手）：大图先降采样，避免舞台解码原图爆内存。 */
private fun decodeSampled(file: File, maxDim: Int): ImageBitmap? {
    if (!file.isFile) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = maxOf(
            1,
            (maxOf(bounds.outWidth, bounds.outHeight).toFloat() / maxDim).roundToInt(),
        )
        BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

private fun parseHexColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val h = hex.trim().removePrefix("#")
    return try {
        when (h.length) {
            6 -> Color(("FF" + h).toLong(16))
            8 -> Color(h.toLong(16))
            else -> null
        }
    } catch (e: Exception) {
        null
    }
}

private fun format2(v: Double): String =
    String.format(java.util.Locale.US, "%.2f", v)

private val TRANSITIONS = listOf(
    "none" to "",
    "dissolve" to "dissolve",
    "fade" to "fade",
    "moveinright" to "moveinright",
    "moveinleft" to "moveinleft",
    "moveinbottom" to "moveinbottom",
    "zoomin" to "zoomin",
    "pixellate" to "pixellate",
)
