package com.ashcrest.omni.core.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 通知权限的统一判定与申请入口。
 *
 * ## 为什么不能只查一个东西
 *
 * Android 13（API 33）之前没有 `POST_NOTIFICATIONS` 运行时权限，
 * 但用户仍可在系统设置里关掉通知；13+ 之后是**运行时权限**，
 * 而且 `POST_NOTIFICATIONS` 授予后用户还能在设置里再次关闭。
 *
 * 所以「现在能不能发通知」必须用
 * [NotificationManagerCompat.areNotificationsEnabled] 判断（覆盖全部版本、含用户在设置里的手动关闭），
 * 而「要不要弹系统权限对话框」才用 `POST_NOTIFICATIONS` 的运行时授权状态判断。
 * 两者混用会出现「13+ 已授予但用户在设置里关了通知 → 以为可以发」的 bug。
 */
object NotificationPermission {

    /** 运行时权限是否存在（Android 13+ 才有）。 */
    fun isRuntimePermissionRequired(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * 通知当前是否**真正可用**。
     *
     * 用 `areNotificationsEnabled()` 而不是只查 `POST_NOTIFICATIONS`：
     * 后者在 13 以下是恒 true（权限不存在），但用户可能已在系统设置里关了通知。
     */
    fun canPostNotifications(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * `POST_NOTIFICATIONS` 运行时权限是否已授予。
     *
     * 13 以下没有这个权限，直接视为「无需申请」→ true。
     * 注意它只表示**权限位**，不代表通知通道可用，发通知前仍应查 [canPostNotifications]。
     */
    fun isRuntimePermissionGranted(context: Context): Boolean {
        if (!isRuntimePermissionRequired()) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 是否应该拉起系统权限对话框。
     *
     * 条件：13+ 且权限位未授予。**不看** `areNotificationsEnabled()` ——
     * 用户在设置里手动关通知时权限位仍是 granted，此时再弹权限对话框系统不会显示，
     * 应该引导去设置页（见 `SettingsViewModel.openNotificationSettings`）。
     */
    fun shouldRequestRuntimePermission(context: Context): Boolean =
        isRuntimePermissionRequired() && !isRuntimePermissionGranted(context)
}
