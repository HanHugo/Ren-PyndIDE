package com.renpy.mobile.core.project

/** 编辑器后台同步策略（纯 JVM，可单测）：干净标签跟随外部更新，脏标签绝不静默覆盖。 */
object FileSyncPolicy {

    enum class Action {
        /** 磁盘与基线一致。 */
        UNCHANGED,
        /** 磁盘已删除。 */
        DELETED_ON_DISK,
        /** 外部改动且编辑器未脏：可安全自动重载。 */
        RELOAD_CLEAN,
        /** 外部改动但编辑器有未保存修改：仅提示，不自动覆盖，保存时弹冲突选择。 */
        NOTIFY_DIRTY_CONFLICT,
    }

    fun decide(diskHash: String?, baseHash: String?, dirty: Boolean): Action {
        if (diskHash == null) return Action.DELETED_ON_DISK
        if (diskHash == baseHash) return Action.UNCHANGED
        return if (dirty) Action.NOTIFY_DIRTY_CONFLICT else Action.RELOAD_CLEAN
    }
}
