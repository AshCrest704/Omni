package com.ashcrest.omni.core.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 系统级适配开关（金标联盟 / 各厂商开放能力）。
 *
 * ## 覆盖的能力
 *
 * | 能力 | 实现 |
 * |---|---|
 * | 深色模式声明 | Manifest `com.android.settings.support_dark_mode` |
 * | 字体缩放声明 | Manifest `android.settings.support_font_scale` |
 * | OriginOS 强制反色 | Manifest `android.vivo_nightmode_support = false` |
 * | 导航条适配 | `enableEdgeToEdge` + `WindowInsets.safeDrawing` |
 */
object SystemAdaptation {

    /** 打开通知设置 */
    fun openNotificationSettings(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /** 打开应用详情页 */
    fun openAppDetails(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)
}

