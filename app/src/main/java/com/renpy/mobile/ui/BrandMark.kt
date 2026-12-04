package com.renpy.mobile.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.MaterialTheme

/**
 * 品牌标志：星空渐变的六芒星（大卫之星）——两个实心等边三角形叠加，
 * 一尖朝上、一尖朝下，中心六边形为两者重叠区（实心）。带入场缩放旋转动画。
 * color 参数保留以兼容旧调用点。
 */
@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    animate: Boolean = true,
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary

    var started by remember { mutableStateOf(!animate) }
    LaunchedEffect(Unit) { started = true }
    // 几何（缩放/旋转）走 spatial spring；透明度走 effects spring（damping 1.0，不回弹）。
    // 依据 m3-expressive 技能 motion.md：opacity 绝不走 spatial，overshoot 会像闪烁。
    val spatialSpec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.slowSpatialSpec()
    val effectsSpec: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultEffectsSpec()
    val p by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = spatialSpec,
        label = "brandGeometry",
    )
    val alpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = effectsSpec,
        label = "brandAlpha",
    )

    Canvas(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            scaleX = 0.6f + 0.4f * p
            scaleY = 0.6f + 0.4f * p
            rotationZ = -25f * (1f - p)
        },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val R = minOf(size.width, size.height) * 0.47f   // 外接圆半径（尖角到中心）

        val brush = Brush.linearGradient(
            colors = listOf(primary, tertiary),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )

        // 大卫之星 = 两个实心等边三角形叠加：一尖朝上、一尖朝下。
        // 两三角形的交集为中心实心六边形，六个朝外的尖角构成六芒星。
        // 同色渐变基于画布绝对坐标，两次绘制重叠区颜色一致，视觉上是一个完整六芒星。
        fun drawSolidTriangle(startDeg: Double) {
            val path = Path()
            for (i in 0..2) {
                val a = Math.toRadians(startDeg + i * 120.0)
                val x = cx + R * Math.cos(a).toFloat()
                val y = cy + R * Math.sin(a).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, brush)
        }

        drawSolidTriangle(-90.0)  // 尖朝上
        drawSolidTriangle(90.0)   // 尖朝下
    }
}
