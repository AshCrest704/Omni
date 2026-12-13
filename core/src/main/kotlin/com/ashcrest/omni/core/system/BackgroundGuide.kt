package com.ashcrest.omni.core.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.getSystemService

/**
 * 后台保活引导。
 *
 * ## 设计原则
 *
 * 各厂商的「自启动管理」「后台运行」页面 `ComponentName` **不是公开 API**，
 * 随 ROM 版本变化，且部分被厂商做了签名校验。
 *
 * 因此这里的策略是：**能跳就跳，不能跳给文案**。
 * 按厂商顺序试探若干候选 ComponentName，全部失败则回落到
 * `ACTION_APPLICATION_DETAILS_SETTINGS`（应用详情页），
 * 用户至少能顺着找到。**不做反射私有 API 的越界操作。**
 */
object BackgroundGuide {

    /** 一个可跳转的目标 */
    data class Target(
        val label: String,
        val intent: Intent?,
        /** 跳不过去时给用户看的手动步骤 */
        val manualSteps: String,
    )

    /** 电池优化豁免页（这是标准 API，一定能跳） */
    fun batteryOptimizationTarget(context: Context): Target {
        val pm = context.getSystemService<PowerManager>()
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        if (ignoring) {
            return Target(
                label = "电池优化",
                intent = null,
                manualSteps = "已加入电池优化白名单，无需操作。",
            )
        }
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return Target(
            label = "电池优化",
            intent = intent,
            manualSteps = "打开系统设置 → 电池 → 电池优化 → 找到「Omni」→ 选择「不限制」。",
        )
    }

    /** 应用详情页（保底目标，永远可用） */
    fun appDetailsTarget(context: Context): Target = Target(
        label = "应用详情",
        intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ),
        manualSteps = "在应用详情页里找到「权限」「通知」「电池」等入口逐项放开。",
    )

    /**
     * 自启动 / 后台运行管理页。
     *
     * 按厂商试探候选 ComponentName，第一个能解析的胜出。
     */
    fun autoStartTarget(context: Context): Target {
        val vendor = Vendor.detect()
        val candidates = candidatesFor(vendor)

        for ((label, component) in candidates) {
            val intent = Intent().apply {
                this.component = component
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolvable = runCatching {
                context.packageManager.resolveActivity(intent, 0) != null
            }.getOrDefault(false)
            if (resolvable) {
                return Target(label = label, intent = intent, manualSteps = manualStepsFor(vendor))
            }
        }

        // 全部失败 → 回落到应用详情页
        return appDetailsTarget(context).copy(
            label = "自启动管理",
            manualSteps = manualStepsFor(vendor),
        )
    }

    /** 分厂商的候选 ComponentName（不保证有效，逐个试） */
    private fun candidatesFor(vendor: Vendor): List<Pair<String, ComponentName>> = when (vendor) {
        Vendor.XIAOMI -> listOf(
            "小米自启动管理" to ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            "小米后台运行" to ComponentName(
                "com.miui.powerkeeper",
                "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
            ),
        )

        Vendor.OPPO -> listOf(
            "OPPO 自启动管理" to ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            ),
            "OPPO 自启动管理(旧)" to ComponentName(
                "com.oppo.safe",
                "com.oppo.safe.permission.startup.StartupAppListActivity",
            ),
            "realme 自启动" to ComponentName(
                "com.coloros.safecenter",
                "com.coloros.safecenter.startupapp.StartupAppListActivity",
            ),
        )

        Vendor.VIVO -> listOf(
            "vivo 自启动管理" to ComponentName(
                "com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            ),
            "iQOO 后台管理" to ComponentName(
                "com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            ),
        )

        Vendor.HONOR -> listOf(
            "荣耀自启动管理" to ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            "荣耀应用启动管理" to ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.mainscreen.MainScreenActivity",
            ),
        )

        Vendor.HUAWEI -> listOf(
            "华为自启动管理" to ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            "华为应用启动管理" to ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.optimize.process.ProtectActivity",
            ),
        )

        Vendor.SAMSUNG -> listOf(
            "三星电池管理" to ComponentName(
                "com.samsung.android.lool",
                "com.samsung.android.sm.ui.battery.BatteryActivity",
            ),
        )

        Vendor.MEIZU -> listOf(
            "魅族后台管理" to ComponentName(
                "com.meizu.safe",
                "com.meizu.safe.permission.SmartBGActivity",
            ),
        )

        Vendor.OTHER -> emptyList()
    }

    /** 分厂商的手动步骤文案 */
    private fun manualStepsFor(vendor: Vendor): String = when (vendor) {
        Vendor.XIAOMI ->
            "打开系统设置 → 应用设置 → 应用管理 → 找到「Omni」→ 自启动 打开；" +
                "再进 省电与电池 → 应用智能省电 → Omni → 选择「无限制」。"

        Vendor.OPPO ->
            "打开系统设置 → 电池 → 应用耗电管理 → 找到「Omni」→ " +
                "允许后台运行 / 允许自启动 / 允许关联启动 全部打开。"

        Vendor.VIVO ->
            "打开系统设置 → 电池 → 后台高耗电 → 找到「Omni」→ 允许后台高耗电；" +
                "再进 i管家 → 应用管理 → 权限管理 → 自启动 → 允许「Omni」。"

        Vendor.HONOR, Vendor.HUAWEI ->
            "打开系统设置 → 电池 → 应用启动管理 → 找到「Omni」→ 关闭「自动管理」，" +
                "把「自启动」「关联启动」「后台活动」全部打开。"

        Vendor.SAMSUNG ->
            "打开系统设置 → 电池 → 后台使用限制 → 把「Omni」加入「永不休眠的应用」。"

        Vendor.MEIZU ->
            "打开手机管家 → 权限管理 → 后台管理 → 找到「Omni」→ 允许后台运行。"

        Vendor.OTHER ->
            "请在系统设置的应用管理里找到「Omni」，允许自启动与后台运行。"
    }

    /** 尝试启动一个目标；失败返回 false，调用方应展示 [Target.manualSteps] */
    fun launch(context: Context, target: Target): Boolean {
        val intent = target.intent ?: return false
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }
}
