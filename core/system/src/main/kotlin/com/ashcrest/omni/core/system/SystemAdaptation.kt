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
 * | 安全访问控件 | 见 [SecureAccess] |
 */
object SystemAdaptation {

    /**
     * 打开系统的「无障碍 / 安全访问」设置页。
     *
     * 金标联盟的「安全访问控件」要求应用在访问剪贴板、读取通知、
     * 使用无障碍服务等敏感能力时，提供明确的用户可见入口。
     * 这里统一跳系统的无障碍设置。
     */
    fun openAccessibilitySettings(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /** 打开通知设置（用户拒绝通知权限后的引导） */
    fun openNotificationSettings(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /** 打开存储设置（清理空间） */
    fun openStorageSettings(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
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

/**
 * 「安全访问控件」适配说明。
 *
 * ## 本项目实际触及的敏感能力
 *
 * 1. **剪贴板读取** — 首页「粘贴」按钮。必须**用户主动点击**才读，
 *    不在前台自动监听（Android 12+ 会自动弹出「已粘贴」提示，且
 *    后台读取剪贴板在 Android 10+ 直接返回空）。
 * 2. **通知** — 下载进度。运行时权限，用户拒绝则降级为应用内进度。
 * 3. **存储写入** — 通过 MediaStore，不需要 `WRITE_EXTERNAL_STORAGE`。
 *
 * ## 明确不做的
 *
 * - 不申请 `QUERY_ALL_PACKAGES`（不需要枚举已安装应用）
 * - 不申请无障碍服务（没有自动化需求）
 * - 不申请 `READ_SMS` / `READ_CONTACTS` 等与功能无关的权限
 *
 * 这些「不申请」本身就是合规的一部分：权限面越小，审核与用户信任成本越低。
 */
object SecureAccess
