package com.renpy.mobile.ui

import android.content.Context
import java.io.File
import com.renpy.mobile.i18n.t

/**
 * 预览调试器（:game 进程）与设置界面（主进程）共享的外观偏好。
 *
 * 复用主进程的 renpyndide_prefs，保证「设置 → 外观 → 调试器外观」里改的选项，
 * 下次启动预览时 :game 进程能读到最新值。写入统一用 commit() 落盘，
 * 避免 apply() 异步写导致「刚改完就开预览读不到」的竞态。
 *
 * 同时读取主 App 的主题/动效偏好（theme_mode / palette / motion_level / motion_speed），
 * 供调试器真正跟随软件配色与动效设置。
 *
 * 【跨进程一致性修复】SharedPreferences 在 :game 读进程缓存的是启动时的内存快照，
 * 主进程 commit() 落盘后 :game 永远读不到新值；且多进程同时写同一 XML 会互相覆盖。
 * 此处采用单写入者模型（仅主进程通过 SharedPreferences 写），读取端直接读磁盘 XML
 * 并按 (lastModified, length) 做轻量缓存：文件未变零解析，文件已变立即读最新值。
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

/** 调试面板大小档位。STANDARD 为自适应尽量大（横屏下几乎占满）。 */
enum class DbgPanelSize {
    COMPACT, STANDARD, LARGE;
    fun label(): String = when (this) {
        COMPACT -> t("偏小")
        STANDARD -> t("标准")
        LARGE -> t("超大")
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
    private const val K_PANEL_SIZE = "dbg_panel_size"
    private const val K_FOLLOW_THEME = "dbg_follow_theme"
    private const val K_ICON_PATH = "dbg_icon_path"
    private const val K_BG_PATH = "dbg_bg_path"
    private const val K_COLLAPSE_ICON_PATH = "dbg_collapse_icon_path"

    // 主 App 主题/动效偏好（与 MainActivity 中的 KEY_* 完全一致，跨进程共享）
    private const val K_THEME_MODE = "theme_mode"
    private const val K_PALETTE = "palette"
    private const val K_MOTION_LEVEL = "motion_level"
    private const val K_MOTION_SPEED = "motion_speed"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun edit(ctx: Context) = sp(ctx).edit()

    // ── 主进程写入（commit 落盘，保证跨进程立即可见） ──
    fun setFabIcon(ctx: Context, v: DbgFabIcon) = edit(ctx).putInt(K_FAB_ICON, v.ordinal).commit()
    fun setPanelBg(ctx: Context, v: DbgPanelBg) = edit(ctx).putInt(K_PANEL_BG, v.ordinal).commit()
    fun setBgAlpha(ctx: Context, v: Int) = edit(ctx).putInt(K_BG_ALPHA, v.coerceIn(20, 100)).commit()
    fun setFabSize(ctx: Context, v: DbgFabSize) = edit(ctx).putInt(K_FAB_SIZE, v.ordinal).commit()
    fun setIdleHide(ctx: Context, v: DbgIdleHide) = edit(ctx).putInt(K_IDLE_HIDE, v.ordinal).commit()
    fun setFontScale(ctx: Context, v: DbgFontScale) = edit(ctx).putInt(K_FONT_SCALE, v.ordinal).commit()
    fun setPanelSize(ctx: Context, v: DbgPanelSize) = edit(ctx).putInt(K_PANEL_SIZE, v.ordinal).commit()
    fun setFollowTheme(ctx: Context, v: Boolean) = edit(ctx).putBoolean(K_FOLLOW_THEME, v).commit()
    fun setIconPath(ctx: Context, path: String) = edit(ctx).putString(K_ICON_PATH, path).commit()
    fun setBgPath(ctx: Context, path: String) = edit(ctx).putString(K_BG_PATH, path).commit()
    fun setCollapseIconPath(ctx: Context, path: String) = edit(ctx).putString(K_COLLAPSE_ICON_PATH, path).commit()

    // ── 跨进程即时读取（直接读 XML 文件，避免读进程内存缓存过期） ──
    @Volatile private var cachedStamp: String = ""
    private var cachedMap: Map<String, Any> = emptyMap()

    private fun m(ctx: Context): Map<String, Any> {
        val f = File(File(ctx.applicationInfo.dataDir, "shared_prefs"), "$PREFS.xml")
        val stamp = "${f.lastModified()}_${f.length()}"
        synchronized(this) {
            if (stamp.isNotBlank() && stamp == cachedStamp && f.length() > 0L) return cachedMap
            val fresh = runCatching {
                if (f.isFile) com.renpy.mobile.core.project.SharedPrefsXmlCodec.parse(f.readBytes()) else null
            }.getOrNull()
            if (fresh != null) {
                cachedMap = fresh
                cachedStamp = stamp
                return fresh
            }
            return HashMap(sp(ctx).all)
        }
    }

    private fun mi(ctx: Context, k: String, def: Int) = (m(ctx)[k] as? Int) ?: def
    private fun mb(ctx: Context, k: String, def: Boolean) = (m(ctx)[k] as? Boolean) ?: def
    private fun mstr(ctx: Context, k: String, def: String) = (m(ctx)[k] as? String) ?: def

    // ── 读取（给设置界面回填状态） ──
    fun fabIcon(ctx: Context): DbgFabIcon =
        DbgFabIcon.entries.getOrElse(mi(ctx, K_FAB_ICON, 0)) { DbgFabIcon.BUG }
    fun panelBg(ctx: Context): DbgPanelBg =
        DbgPanelBg.entries.getOrElse(mi(ctx, K_PANEL_BG, 1)) { DbgPanelBg.GLASS }
    fun bgAlpha(ctx: Context): Int = mi(ctx, K_BG_ALPHA, 60)
    fun fabSize(ctx: Context): DbgFabSize =
        DbgFabSize.entries.getOrElse(mi(ctx, K_FAB_SIZE, 1)) { DbgFabSize.NORMAL }
    fun idleHide(ctx: Context): DbgIdleHide =
        DbgIdleHide.entries.getOrElse(mi(ctx, K_IDLE_HIDE, 1)) { DbgIdleHide.S4 }
    fun fontScale(ctx: Context): DbgFontScale =
        DbgFontScale.entries.getOrElse(mi(ctx, K_FONT_SCALE, 1)) { DbgFontScale.NORMAL }
    fun panelSize(ctx: Context): DbgPanelSize =
        DbgPanelSize.entries.getOrElse(mi(ctx, K_PANEL_SIZE, 1)) { DbgPanelSize.STANDARD }
    fun followTheme(ctx: Context): Boolean = mb(ctx, K_FOLLOW_THEME, true)
    fun iconPath(ctx: Context): String = mstr(ctx, K_ICON_PATH, "")
    fun bgPath(ctx: Context): String = mstr(ctx, K_BG_PATH, "")
    fun collapseIconPath(ctx: Context): String = mstr(ctx, K_COLLAPSE_ICON_PATH, "")

    // ── :game 进程 Java 侧读取（@JvmStatic，返回基础类型） ──
    @JvmStatic fun getFabIconOrdinal(ctx: Context): Int = mi(ctx, K_FAB_ICON, 0)
    @JvmStatic fun getPanelBgOrdinal(ctx: Context): Int = mi(ctx, K_PANEL_BG, 1)
    @JvmStatic fun getBgAlpha(ctx: Context): Int = mi(ctx, K_BG_ALPHA, 60)
    @JvmStatic fun getFabSizeDp(ctx: Context): Int = fabSize(ctx).dp
    @JvmStatic fun getIdleHideMs(ctx: Context): Long = idleHide(ctx).ms
    @JvmStatic fun getFontFactor(ctx: Context): Float = fontScale(ctx).factor
    @JvmStatic fun getPanelSizeOrdinal(ctx: Context): Int = mi(ctx, K_PANEL_SIZE, 1)
    @JvmStatic fun isFollowTheme(ctx: Context): Boolean = mb(ctx, K_FOLLOW_THEME, true)
    @JvmStatic fun getIconPath(ctx: Context): String = iconPath(ctx)
    @JvmStatic fun getBgPath(ctx: Context): String = bgPath(ctx)
    @JvmStatic fun getCollapseIconPath(ctx: Context): String = collapseIconPath(ctx)

    // ── 主 App 主题/动效偏好（:game 进程跟随用） ──
    @JvmStatic fun getThemeModeOrdinal(ctx: Context): Int = mi(ctx, K_THEME_MODE, 0)
    @JvmStatic fun getPaletteOrdinal(ctx: Context): Int = mi(ctx, K_PALETTE, 0)
    @JvmStatic fun getMotionLevelOrdinal(ctx: Context): Int = mi(ctx, K_MOTION_LEVEL, 0)
    @JvmStatic fun getMotionSpeedOrdinal(ctx: Context): Int = mi(ctx, K_MOTION_SPEED, 1)
}
    fun panelBg(ctx: Context): DbgPanelBg =
        DbgPanelBg.entries.getOrElse(sp(ctx).getInt(K_PANEL_BG, 1)) { DbgPanelBg.GLASS }
    fun bgAlpha(ctx: Context): Int = sp(ctx).getInt(K_BG_ALPHA, 60)
    fun fabSize(ctx: Context): DbgFabSize =
        DbgFabSize.entries.getOrElse(sp(ctx).getInt(K_FAB_SIZE, 1)) { DbgFabSize.NORMAL }
    fun idleHide(ctx: Context): DbgIdleHide =
        DbgIdleHide.entries.getOrElse(sp(ctx).getInt(K_IDLE_HIDE, 1)) { DbgIdleHide.S4 }
    fun fontScale(ctx: Context): DbgFontScale =
        DbgFontScale.entries.getOrElse(sp(ctx).getInt(K_FONT_SCALE, 1)) { DbgFontScale.NORMAL }
    fun panelSize(ctx: Context): DbgPanelSize =
        DbgPanelSize.entries.getOrElse(sp(ctx).getInt(K_PANEL_SIZE, 1)) { DbgPanelSize.STANDARD }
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
    @JvmStatic fun getPanelSizeOrdinal(ctx: Context): Int = sp(ctx).getInt(K_PANEL_SIZE, 1)
    @JvmStatic fun isFollowTheme(ctx: Context): Boolean = sp(ctx).getBoolean(K_FOLLOW_THEME, true)
    @JvmStatic fun getIconPath(ctx: Context): String = iconPath(ctx)
    @JvmStatic fun getBgPath(ctx: Context): String = bgPath(ctx)
    @JvmStatic fun getCollapseIconPath(ctx: Context): String = collapseIconPath(ctx)

    // ── 主 App 主题/动效偏好（:game 进程跟随用） ──
    @JvmStatic fun getThemeModeOrdinal(ctx: Context): Int = sp(ctx).getInt(K_THEME_MODE, 0)
    @JvmStatic fun getPaletteOrdinal(ctx: Context): Int = sp(ctx).getInt(K_PALETTE, 0)
    @JvmStatic fun getMotionLevelOrdinal(ctx: Context): Int = sp(ctx).getInt(K_MOTION_LEVEL, 0)
    @JvmStatic fun getMotionSpeedOrdinal(ctx: Context): Int = sp(ctx).getInt(K_MOTION_SPEED, 1)
}
