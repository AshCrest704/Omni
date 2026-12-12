package com.ashcrest.omni.app

import android.content.pm.ApplicationInfo
import android.os.Build
import timber.log.Timber

/**
 * 预测性返回手势的运行时开关。
 *
 * ## 为什么这个开关「看起来无效」
 *
 * `android:enableOnBackInvokedCallback` 是**编译期写死在 AndroidManifest 里的**，
 * 系统在 `ActivityThread.handleBindApplication` 阶段读取
 * `ApplicationInfo.isOnBackInvokedCallbackEnabled()` 决定是否派发
 * predictive back 事件。一旦进程启动，这个值就固定了 ——
 * 在 Compose 里改任何 state 都不会影响系统的派发决策。
 *
 * 所以单纯「注册 / 不注册 NavigationBackHandler」是没有意义的：
 * - 系统已经开启派发 → 无论我们注册与否，返回手势都会走 predictive back 通道
 * - 系统未开启派发 → 注册了也收不到进度
 *
 * ## 正确做法（Mishka 同款）
 *
 * 1. 用反射调用隐藏 API `ApplicationInfo.setEnableOnBackInvokedCallback(boolean)`
 *    改写当前进程的 `ApplicationInfo`
 * 2. `Activity.recreate()` 重建 Activity，让新的 Activity 走一次
 *    `handleBindApplication` 之外的重新绑定流程，读到新值
 *
 * `recreate()` 是必须的 —— 只改 `ApplicationInfo` 不重建，系统侧已缓存的
 * 派发状态不会刷新，用户看到的就是「开关跟没有一样」。
 *
 * ## 关于隐藏 API 限制
 *
 * `setEnableOnBackInvokedCallback` 是 `@SystemApi` 级别（`@hide`），
 * 普通应用直接反射会抛 `NoSuchMethodException`。Android 9+ 还有
 * 隐藏 API 名单拦截。
 *
 * 这里的策略是**尽力而为**：
 * - 成功 → 真正的动态开关
 * - 失败 → 退回「只重载 Activity」，此时行为由 manifest 的静态声明决定，
 *   并在日志里明确记录失败原因，不假装成功
 *
 * 注意：**不引入 HiddenApiBypass 库**。它是绕过系统限制的工具，
 * 用于本项目属于过度手段（且会增加审核风险）。如果 ROM 未拦截就能成功，
 * 被拦截则退回静态行为 —— 这是诚实且可接受的降级。
 */
object PredictiveBackSwitch {

    /** 反射方法名 */
    private const val METHOD_NAME = "setEnableOnBackInvokedCallback"

    /**
     * 运行时是否支持动态切换。
     *
     * `setEnableOnBackInvokedCallback` 在 Android 14（UPSIDE_DOWN_CAKE）才加入。
     * 更低的版本只能靠 manifest 静态声明。
     */
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /**
     * 尝试设置预测性返回开关。
     *
     * @return true 表示系统侧已成功改写，需要 `recreate()` 使其生效；
     *         false 表示反射失败（ROM 拦截或版本不支持），调用方应决定是否仍然重载
     */
    fun apply(applicationInfo: ApplicationInfo, enabled: Boolean): Boolean {
        if (!isSupported) {
            Timber.i("预测性返回：系统版本 %d 不支持动态切换", Build.VERSION.SDK_INT)
            return false
        }

        return runCatching {
            val method = ApplicationInfo::class.java.getDeclaredMethod(
                METHOD_NAME,
                Boolean::class.javaPrimitiveType,
            )
            method.isAccessible = true
            method.invoke(applicationInfo, enabled)
            Timber.i("预测性返回：已改写为 %s", enabled)
            true
        }.getOrElse { throwable ->
            // 被隐藏 API 名单拦截时会抛 NoSuchMethodException 或
            // InvocationTargetException；这不是 bug，是系统的限制
            Timber.w(
                throwable,
                "预测性返回：隐藏 API 调用失败（ROM 可能已拦截），退回 manifest 静态声明",
            )
            false
        }
    }
}
