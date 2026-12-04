package com.renpy.mobile.ui

import com.renpy.mobile.i18n.t

/**
 * 个性化设置相关的枚举定义。
 * 集中放在这里，便于主题层、设置页、MainActivity 共用。
 *
 * 显示文字通过 label()/desc() 动态取 t()，切换语言后立即生效。
 * Kotlin 枚举常量只初始化一次，故不能把 t() 结果存进构造属性（那样切换语言后仍是旧语言）。
 */

enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    fun label(): String = when (this) {
        SYSTEM -> t("跟随系统")
        LIGHT -> t("浅色")
        DARK -> t("深色")
    }

    fun desc(): String = when (this) {
        SYSTEM -> t("根据设备深色模式自动切换")
        LIGHT -> t("始终使用浅色主题")
        DARK -> t("始终使用深色主题")
    }
}

enum class FontSize(val scale: Float) {
    SMALL(0.85f), NORMAL(1.0f), LARGE(1.15f), XLARGE(1.3f);

    fun label(): String = when (this) {
        SMALL -> t("小")
        NORMAL -> t("标准")
        LARGE -> t("大")
        XLARGE -> t("超大")
    }
}

enum class AppPalette {
    INDIGO, OCEAN, FOREST, SUNSET, DYNAMIC;

    fun label(): String = when (this) {
        INDIGO -> t("靛蓝紫")
        OCEAN -> t("海洋蓝")
        FOREST -> t("森林绿")
        SUNSET -> t("暖阳橙")
        DYNAMIC -> t("动态取色")
    }
}

/** 编辑器项目树布局偏好。 */
enum class EditorLayout {
    AUTO, DRAWER;

    fun label(): String = when (this) {
        AUTO -> t("智能适配")
        DRAWER -> t("始终抽屉")
    }

    fun desc(): String = when (this) {
        AUTO -> t("横屏常驻双栏，竖屏用抽屉")
        DRAWER -> t("无论横竖屏，项目树都从侧边滑出")
    }
}

/** 动效开关：跟随系统 / 完整 Expressive / 减少动效。 */
enum class MotionLevel {
    FOLLOW_SYSTEM, FULL, REDUCED;

    fun label(): String = when (this) {
        FOLLOW_SYSTEM -> t("跟随系统")
        FULL -> t("完整动效")
        REDUCED -> t("减少动效")
    }

    fun desc(): String = when (this) {
        FOLLOW_SYSTEM -> t("根据系统动画设置自动决定")
        FULL -> t("始终使用完整的弹性动效")
        REDUCED -> t("关闭弹性动画，仅保留即时切换")
    }
}

/** 动效速度：快 / 标准 / 慢。 */
enum class MotionSpeed {
    FAST, DEFAULT, SLOW;

    fun label(): String = when (this) {
        FAST -> t("快")
        DEFAULT -> t("标准")
        SLOW -> t("慢")
    }
}

/** 界面圆润度：偏方正 / 标准 / 更圆润。取值是圆角倍率。 */
enum class CornerStyle(val scale: Float) {
    SQUARE(0.55f), STANDARD(1.0f), ROUNDED(1.45f);

    fun label(): String = when (this) {
        SQUARE -> t("偏方正")
        STANDARD -> t("标准")
        ROUNDED -> t("更圆润")
    }
}

/** 编辑器默认字号档位（sp）。捏合缩放可临时覆盖，重置回到这里。 */
enum class EditorFontSize(val sp: Float) {
    SMALL(11f), NORMAL(13f), LARGE(16f), XLARGE(20f);

    fun label(): String = when (this) {
        SMALL -> t("小")
        NORMAL -> t("标准")
        LARGE -> t("大")
        XLARGE -> t("超大")
    }
}
