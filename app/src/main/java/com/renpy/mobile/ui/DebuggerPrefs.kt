package com.renpy.mobile.ui

import android.content.Context
import com.renpy.mobile.i18n.t

/**
 * 预览调试器（:game 进程）与设置界面（主进程）共享的外观偏好。
 *
 * 复用主进程的 renpyndide_prefs，保证「设置 → 外观 → 调试器外观」里改的选项，
 * 下次启动预览时 :game 进程能读到最新值。写入统一用 commit() 落盘，
 * 避免 apply() 异步写导致「刚改完就开预览读不到」的竞态。
 *
 * Java 侧（PreviewDebugger）通过 @JvmStatic 方法按 int/boolean/String 读取，
 * 不依赖 Kotlin 枚举，保持 Java 编译期无感。
 */

/** 悬浮球图标。CUSTOM 表示用户从相册自定义的图片。 */
enum class DbgFabIcon {
    BUG, TERMINAL, STAR, CIRCLE, CUSTOM;
    fun label(): String = when (this) {
        BUG -> t("虫子")
        TERMINAL -> t("终端")
        STAR -> t("星标")
        CIRCLE -> t("圆点")
        CUSTOM -> t("自定义")
    }
}

/** 调试面板背景样式。 */
enum class DbgPanelBg {
    SOLID, GLASS, GRADIENT, IMAGE;
    fun label(): String = when (this) {
        SOLID -> t("纯色")
        GLASS -> t("毛玻璃")
        GRADIENT -> t("渐变")
        IMAGE -> t("自定义图片")
    }
}

/** 悬浮球大小。 */
enum class DbgFabSize(val dp: Int) {
    SMALL(36), NORMAL(44), LARGE(52);
    fun label(): String = when (this) {
        SMALL -> t("小")
        NORMAL -> t("标准")
        LARGE -> t("大")
    }
}

/** 悬浮球闲置自动贴边隐藏时间。 */
enum class DbgIdleHide(val ms: Long) {
    S3(3000L), S4(4000L), S6(6000L), NEVER(0L);
    fun label(): String = when (this) {
        S3 -> t("3 秒")
        S4 -> t("4 秒")
        S6 -> t("6 秒")
        NEVER -> t("不隐藏")
    }
}

/** 调试面板字号档位。 */
enum class DbgFontScale(val factor: Float) {
    COMPACT(0.86f), NORMAL(1.0f), LOOSE(1.14f);
    fun label(): String = when (this) {
        COMPACT -> t("紧凑")
        NORMAL -> t("标准")
        LOOSE -> t("宽松")
    }
}

object DebuggerPrefs {
    const val PREFS = "renpyndide_prefs"

    private const val K_FAB_ICON = "dbg_fab_icon"
    private const val K_PANEL_BG = "dbg_panel_bg"
    private const val K_BG_ALPHA = "dbg_bg_alpha"       // 0-100
    private const val K_FAB_SIZE = "dbg_fab_size"
    private const val K_IDLE_HIDE = "dbg_idle_hide"
    private const val K_FONT_SCALE = "dbg_font_scale"
    private const val K_FOLLOW_THEME = "dbg_follow_theme"
    private const val K_ICON_PATH = "dbg_icon_path"
    private const val K_BG_PATH = "dbg_bg_path"
    private const val K_COLLAPSE_ICON_PATH = "dbg_collapse_icon_path"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun edit(ctx: Context) = sp(ctx).edit()

    // ── 主进程写入（commit 落盘，保证跨进程立即可见） ──
    fun setFabIcon(ctx: Context, v: DbgFabIcon) = edit(ctx).putInt(K_FAB_ICON, v.ordinal).commit()
    fun setPanelBg(ctx: Context, v: DbgPanelBg) = edit(ctx).putInt(K_PANEL_BG, v.ordinal).commit()
    fun setBgAlpha(ctx: Context, v: Int) = edit(ctx).putInt(K_BG_ALPHA, v.coerceIn(20, 100)).commit()
    fun setFabSize(ctx: Context, v: DbgFabSize) = edit(ctx).putInt(K_FAB_SIZE, v.ordinal).commit()
    fun setIdleHide(ctx: Context, v: DbgIdleHide) = edit(ctx).putInt(K_IDLE_HIDE, v.ordinal).commit()
    fun setFontScale(ctx: Context, v: DbgFontScale) = edit(ctx).putInt(K_FONT_SCALE, v.ordinal).commit()
    fun setFollowTheme(ctx: Context, v: Boolean) = edit(ctx).putBoolean(K_FOLLOW_THEME, v).commit()
    fun setIconPath(ctx: Context, path: String) = edit(ctx).putString(K_ICON_PATH, path).commit()
    fun setBgPath(ctx: Context, path: String) = edit(ctx).putString(K_BG_PATH, path).commit()
    fun setCollapseIconPath(ctx: Context, path: String) = edit(ctx).putString(K_COLLAPSE_ICON_PATH, path).commit()

    // ── 读取（给设置界面回填状态） ──
    fun fabIcon(ctx: Context): DbgFabIcon =
        DbgFabIcon.entries.getOrElse(sp(ctx).getInt(K_FAB_ICON, 0)) { DbgFabIcon.BUG }
    fun panelBg(ctx: Context): DbgPanelBg =
        DbgPanelBg.entries.getOrElse(sp(ctx).getInt(K_PANEL_BG, 1)) { DbgPanelBg.GLASS }
    fun bgAlpha(ctx: Context): Int = sp(ctx).getInt(K_BG_ALPHA, 60)
    fun fabSize(ctx: Context): DbgFabSize =
        DbgFabSize.entries.getOrElse(sp(ctx).getInt(K_FAB_SIZE, 1)) { DbgFabSize.NORMAL }
    fun idleHide(ctx: Context): DbgIdleHide =
        DbgIdleHide.entries.getOrElse(sp(ctx).getInt(K_IDLE_HIDE, 1)) { DbgIdleHide.S4 }
    fun fontScale(ctx: Context): DbgFontScale =
        DbgFontScale.entries.getOrElse(sp(ctx).getInt(K_FONT_SCALE, 1)) { DbgFontScale.NORMAL }
    fun followTheme(ctx: Context): Boolean = sp(ctx).getBoolean(K_FOLLOW_THEME, true)
    fun iconPath(ctx: Context): String = sp(ctx).getString(K_ICON_PATH, "") ?: ""
    fun bgPath(ctx: Context): String = sp(ctx).getString(K_BG_PATH, "") ?: ""
    fun collapseIconPath(ctx: Context): String = sp(ctx).getString(K_COLLAPSE_ICON_PATH, "") ?: ""

    // ── :game 进程 Java 侧读取（@JvmStatic，返回基础类型） ──
    @JvmStatic fun getFabIconOrdinal(ctx: Context): Int = sp(ctx).getInt(K_FAB_ICON, 0)
    @JvmStatic fun getPanelBgOrdinal(ctx: Context): Int = sp(ctx).getInt(K_PANEL_BG, 1)
    @JvmStatic fun getBgAlpha(ctx: Context): Int = sp(ctx).getInt(K_BG_ALPHA, 60)
    @JvmStatic fun getFabSizeDp(ctx: Context): Int = fabSize(ctx).dp
    @JvmStatic fun getIdleHideMs(ctx: Context): Long = idleHide(ctx).ms
    @JvmStatic fun getFontFactor(ctx: Context): Float = fontScale(ctx).factor
    @JvmStatic fun isFollowTheme(ctx: Context): Boolean = sp(ctx).getBoolean(K_FOLLOW_THEME, true)
    @JvmStatic fun getIconPath(ctx: Context): String = iconPath(ctx)
    @JvmStatic fun getBgPath(ctx: Context): String = bgPath(ctx)
    @JvmStatic fun getCollapseIconPath(ctx: Context): String = collapseIconPath(ctx)
}
