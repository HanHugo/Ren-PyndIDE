package com.renpy.mobile.core.kernel

/**
 * AI 工具权限预设（借鉴 dsh-Go 的权限预设胶囊模型，纯 Kotlin 实现）：
 * - [FULL_PROJECT] 项目全权（默认）：当前项目根目录内的文件/目录读写、新建、移动、复制、删除、
 *   终端命令、构建模式配置、编译/打包全部直接执行，不弹审批卡片打断对话；
 *   但每次变更前自动打快照（含新建文件回滚删除、目录递归备份），可随时一键回滚。
 * - [AUTO_EDITS] 自动修改：写文件直接执行；删除、移动、终端命令、切换 debug/release 构建模式仍需确认。
 * - [APPROVE_ALL] 每次确认：保持旧行为（写/删/终端等均需确认，仅写文件可会话记忆）。
 *
 * 注意：无论哪一档，以下两条铁律不变：
 * 1) ToolGateway 的 allowedRoots 路径边界检查永远最先执行，逃出项目根目录（../ 或符号链接）一律硬拒；
 * 2) 安装 APK 到系统（INSTALL_APK）与修改 App 签名私钥（CHANGE_SIGNING）不属于项目文件范畴，
 *    即使在项目全权模式下也保留审批。
 */
enum class AiPermissionMode {
    FULL_PROJECT,
    AUTO_EDITS,
    APPROVE_ALL;

    fun needsApprovalForAi(type: ActionType): Boolean = when (this) {
        FULL_PROJECT -> type == ActionType.CHANGE_SIGNING || type == ActionType.INSTALL_APK
        AUTO_EDITS -> type == ActionType.DELETE_FILE ||
            type == ActionType.RENAME_FILE ||
            type == ActionType.RUN_SHELL ||
            type == ActionType.CHANGE_SIGNING ||
            type == ActionType.CHANGE_BUILD_MODE ||
            type == ActionType.INSTALL_APK
        APPROVE_ALL -> type.requiresApproval || type == ActionType.BUILD_APK
    }

    companion object {
        fun fromName(raw: String?): AiPermissionMode =
            entries.firstOrNull { it.name == raw } ?: FULL_PROJECT
    }
}
