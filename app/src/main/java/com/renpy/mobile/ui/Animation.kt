package com.renpy.mobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * M3 Expressive 通用入场容器：内容先透明并下移，再弹性到位。
 *
 * 严格遵循 material-design-3-motion / m3-expressive 技能的
 * **spatial vs effects 分离**原则（references/motion.md 明确点名的最常见动效错误）：
 * - 位移（translationY）是几何属性 → spatial spring（default，damping 0.8，会轻微回弹）；
 * - 透明度（alpha）是效果属性 → effects spring（damping 1.0，绝不回弹）。
 * 若透明度也走 spatial，overshoot 会让 alpha > 1 被截断、视觉上像闪烁故障（glitch）。
 *
 * delayMs 用于列表错峰（stagger）——注意 M3 官方**没有**规定 stagger 数值，
 * 这里的 delayMs 是本 App 的设计决定，不是 M3 规范值。
 */
@Composable
fun EnterBox(
    modifier: Modifier = Modifier,
    delayMs: Int = 0,
    distance: Float = 32f,
    content: @Composable () -> Unit,
) {
    val spatialSpec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultSpatialSpec()
    val effectsSpec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultEffectsSpec()
    val position = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (delayMs > 0) delay(delayMs.toLong())
        // effects 与 spatial 并行推进；两者 spec 不同但都在同一协程里 launch
        launch { fade.animateTo(1f, animationSpec = effectsSpec) }
        position.animateTo(1f, animationSpec = spatialSpec)
    }
    Box(
        modifier = modifier.graphicsLayer {
            alpha = fade.value
            translationY = (1f - position.value) * distance
        },
    ) {
        content()
    }
}

/**
 * 按压弹性缩放。用 fastSpatialSpec 让小组件按压回弹，符合 Expressive 速度分级：
 * 小组件用 fast，不用 slow。
 */
@Composable
fun pressScale(pressed: Boolean): Float {
    val spec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.fastSpatialSpec()
    return animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spec,
        label = "pressScale",
    ).value
}

/**
 * 通用按压回弹容器：按下缩小、松手弹回，并在抬起（未被取消）时触发点击。
 * 用于给卡片/按钮这类可点击元素统一的触觉反馈，避免各界面重复实现 detectTapGestures。
 * [scaleDown] 为按下时的缩放比例，卡片用 0.96、小图标用 0.9 更自然。
 */
@Composable
fun PressScaleBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    scaleDown: Float = 0.96f,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val spec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.fastSpatialSpec()
    val scale by animateFloatAsState(
        targetValue = if (pressed) scaleDown else 1f,
        animationSpec = spec,
        label = "pressScaleBox",
    )
    Box(
        modifier = modifier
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
    ) { content() }
}
