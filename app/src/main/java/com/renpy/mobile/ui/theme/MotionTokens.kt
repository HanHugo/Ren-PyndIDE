package com.renpy.mobile.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.renpy.mobile.ui.MotionLevel
import com.renpy.mobile.ui.MotionSpeed

/**
 * 全局动效 token —— 统一 M3 Expressive motionScheme 与 Reduce Motion 降级。
 *
 * 设计依据：
 * - abhixv/google-m3-expressive-design-skill `references/motion.md`：
 *   几何/位移属性走 spatial spring，颜色/透明度走 effects spring（damping 1.0，不回弹）。
 * - canine-labs/DESIGN.md §7：Motion is a functional requirement；必须提供 reduced-motion 替代。
 * - albermonte/android-skills `compose-mapping.md`：系统动画缩放为 0 时使用即时（instant）转场。
 *
 * 逻辑来源：SetupWizard.kt 现有的 reduceMotion() / mSpatial() 已验证实现，
 * 此处提升为全局共享 token，逐字保留其判定与降级行为，不改变任何动画表现。
 */

/**
 * 当前是否应减少动效（Composable 版）：读取 App 级覆盖，FOLLOW_SYSTEM 时回退到系统判定。
 * 各屏幕应优先用这个，替代直接调用 reduceMotion(context)。
 */
@Composable
fun currentReduceMotion(): Boolean {
    val level = LocalMotionLevel.current
    val context = LocalContext.current
    return shouldReduceMotion(level, context)
}

/** 当前设备是否关闭了动画（系统「移除动画」/ 动画时长缩放为 0）。 */
fun reduceMotion(context: Context): Boolean =
    try {
        Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    } catch (e: Exception) {
        false
    }

/** 空间弹簧 spec：可中断、按尺寸分级；Reduce Motion 时 snap。 */
@Composable
fun <T> expressiveSpatialSpec(reduced: Boolean, speed: Speed = Speed.DEFAULT): FiniteAnimationSpec<T> {
    val scheme = MaterialTheme.motionScheme
    if (reduced) return snap<T>()
    return when (speed) {
        Speed.FAST -> scheme.fastSpatialSpec()
        Speed.SLOW -> scheme.slowSpatialSpec()
        Speed.DEFAULT -> scheme.defaultSpatialSpec()
    }
}

/** 效果弹簧 spec（透明度/颜色）；Reduce Motion 时 snap。 */
@Composable
fun <T> expressiveEffectsSpec(reduced: Boolean, speed: Speed = Speed.DEFAULT): FiniteAnimationSpec<T> {
    val scheme = MaterialTheme.motionScheme
    if (reduced) return snap<T>()
    return when (speed) {
        Speed.FAST -> scheme.fastEffectsSpec()
        Speed.SLOW -> scheme.slowEffectsSpec()
        Speed.DEFAULT -> scheme.defaultEffectsSpec()
    }
}

enum class Speed { FAST, DEFAULT, SLOW }

/**
 * App 级动效偏好覆盖。
 * - LocalMotionLevel：跟随系统 / 完整 / 减少；LocalMotionSpeed：快 / 标准 / 慢
 * - 由 RenPyMobileTheme 从 SharedPreferences 恢复后写入，全 App 的 motionScheme 与
 *   reduceMotion() 都读它，实现外观页一处开关全局生效。
 */
val LocalMotionLevel = compositionLocalOf { MotionLevel.FOLLOW_SYSTEM }
val LocalMotionSpeed = compositionLocalOf { MotionSpeed.DEFAULT }

/**
 * 是否应减少动效：App 覆盖优先，其次系统动画缩放。
 * 供无法直接访问 CompositionLocal 的普通函数使用（传入已解析的 level）。
 */
fun shouldReduceMotion(level: MotionLevel, context: Context): Boolean = when (level) {
    MotionLevel.FULL -> false
    MotionLevel.REDUCED -> true
    MotionLevel.FOLLOW_SYSTEM -> reduceMotion(context)
}

/**
 * 可配置动效方案：包住 M3 官方 standard()/expressive()，按速度档把 spec 映射到
 * 官方 fast/default/slow 三档（不编造 spring 数值）；REDUCED 时统一 snap。
 * - 速度映射：FAST → 用 fast*Spec；SLOW → 用 slow*Spec；DEFAULT → 用 default*Spec
 *   无论调用方请求 fast/default/slow，都整体偏移到用户选定档，实现"全局速度"直观效果。
 */
class ConfigurableMotionScheme(
    private val base: MotionScheme,
    private val speed: MotionSpeed,
    private val reduced: Boolean,
) : MotionScheme {
    private fun <T> spec(fast: () -> FiniteAnimationSpec<T>, normal: () -> FiniteAnimationSpec<T>, slow: () -> FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        when {
            reduced -> snap<T>()
            speed == MotionSpeed.FAST -> fast()
            speed == MotionSpeed.SLOW -> slow()
            else -> normal()
        }

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spec({ base.fastSpatialSpec() }, { base.defaultSpatialSpec() }, { base.slowSpatialSpec() })
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spec({ base.fastSpatialSpec() }, { base.fastSpatialSpec() }, { base.defaultSpatialSpec() })
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spec({ base.defaultSpatialSpec() }, { base.slowSpatialSpec() }, { base.slowSpatialSpec() })
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = spec({ base.fastEffectsSpec() }, { base.defaultEffectsSpec() }, { base.slowEffectsSpec() })
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = spec({ base.fastEffectsSpec() }, { base.fastEffectsSpec() }, { base.defaultEffectsSpec() })
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = spec({ base.defaultEffectsSpec() }, { base.slowEffectsSpec() }, { base.slowEffectsSpec() })
}
