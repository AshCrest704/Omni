package com.ashcrest.omni.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import java.lang.reflect.InvocationTargetException
import org.lsposed.hiddenapibypass.HiddenApiBypass
import timber.log.Timber

/**
 * 预测性返回手势的运行时开关。
 *
 * ## 为什么 manifest 里不能再写 `enableOnBackInvokedCallback`
 *
 * 该属性是**编译期常量**：系统在 `ActivityThread.handleBindApplication`
 * 阶段把它塞进 `ApplicationInfo`，进程内 `ViewRootImpl` 建窗口时读一次，
 * 决定是否向系统注册返回回调（也就是能否收到 predictive back 的进度）。
 * 一旦写死在 manifest 里，用户在设置里改什么都没用 —— 这正是之前
 * 「开关是摆设」的根因：`recreate()` 只是重建 UI，重新读到的还是那个静态值。
 *
 * 所以现在：
 * - manifest **不声明**该属性（见 `AndroidManifest.xml` 里的注释）
 * - 进程启动时由 [OmniApp] 按设置写入（本类的 [apply]）
 * - 用户切换时由 `MainActivity` 再写一次 + `recreate()`
 *
 * ## 为什么必须用 HiddenApiBypass
 *
 * `ApplicationInfo.setEnableOnBackInvokedCallback(boolean)` 是 `@SystemApi`
 * （`@hide`），不在 SDK 里。纯反射会在 Android 9+ 的隐藏 API 名单拦截处
 * 直接抛 `NoSuchMethodException` —— 之前的实现就是「runCatching 吞掉异常 →
 * 静默失败」，看起来写成功了，其实什么都没改。
 *
 * [HiddenApiBypass] 只用来给**这两个**方法签名开豁免（setter + 回读用 getter），
 * 不是通用反射绕过工具，项目内其它地方不要用。
 *
 * ## 诚实降级
 *
 * 部分 ROM 会把隐藏 API 彻底封死，此时连 HiddenApiBypass 也无效。
 * 这种情况**不假装成功**：返回 [Outcome.Failed] 并带上可展示给用户的原因，
 * 由调用方（`OmniApp` / `MainActivity`）提示用户。
 */
object PredictiveBackSwitch {

    /** setter：`@hide public void setEnableOnBackInvokedCallback(boolean)` */
    private const val SETTER_NAME = "setEnableOnBackInvokedCallback"

    /** getter：`@hide public boolean isOnBackInvokedCallbackEnabled()`，用于回读校验 */
    private const val GETTER_NAME = "isOnBackInvokedCallbackEnabled"

    /**
     * 隐藏 API 豁免前缀。
     *
     * `VMRuntime.setHiddenApiExemptions` 按**前缀**匹配签名，签名形如
     * `Landroid/content/pm/ApplicationInfo;->setEnableOnBackInvokedCallback(Z)V`，
     * 所以不带参数部分也能命中。
     *
     * 刻意只豁免这两个方法，而不是 `Landroid/content/pm/ApplicationInfo;->`
     * （那会放开整个类，超出本功能所需）。
     */
    private val EXEMPTIONS = arrayOf(
        "Landroid/content/pm/ApplicationInfo;->$SETTER_NAME",
        "Landroid/content/pm/ApplicationInfo;->$GETTER_NAME",
    )

    /** 启动读取 DataStore 的兜底值：与 `OmniSettings.predictiveBack` 默认值保持一致 */
    const val DEFAULT_VALUE = true

    /**
     * 进程启动时最近一次写入的**实际值**。
     *
     * `null` 表示未知（未写过 / 写入失败）。`MainActivity` 用它和 DataStore 的
     * 当前设置做一次对账：若启动时因为读取超时用了兜底值，首帧会补写一次，
     * 避免「设置显示关闭、系统仍在派发」的错位。
     */
    @Volatile
    var lastAppliedValue: Boolean? = null
        private set

    /** 启动阶段的写入结果，供 `MainActivity` 首帧消费一次并提示用户 */
    @Volatile
    private var startupOutcome: Outcome? = null

    /**
     * 运行时是否支持动态切换。
     *
     * `setEnableOnBackInvokedCallback` 自 Android 14（UPSIDE_DOWN_CAKE）起存在。
     * 本项目 `minSdk = 36`，正常永远为 true，保留判断是为了逻辑自洽。
     */
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /** 写入结果 */
    sealed interface Outcome {
        /** 写入成功且回读校验一致 */
        data object Applied : Outcome

        /** 写入没抛异常，但回读不到（getter 不存在或同样被拦），无法校验 */
        data object AppliedUnverified : Outcome

        /** 系统版本不支持（Android 14 以下） */
        data object Unsupported : Outcome

        /**
         * 写入失败，[reason] 是可以直接展示给用户的中文原因。
         * 技术细节（异常栈）只进日志，不糊到用户脸上。
         */
        data class Failed(val reason: String) : Outcome
    }

    /**
     * 把用户设置写入当前进程的 `ApplicationInfo`。
     *
     * 注意：改的是**进程内这份** `ApplicationInfo` 副本，`ViewRootImpl` 建窗口时
     * 读的就是它；写入后必须 `recreate()` 让窗口重建才会重新读取。
     *
     * @param applicationInfo 通常是 `Application.applicationInfo` / `Activity.applicationInfo`
     * @param enabled true = 启用预测性返回派发
     */
    fun apply(applicationInfo: ApplicationInfo, enabled: Boolean): Outcome {
        if (!isSupported) {
            Timber.i("预测性返回：系统版本 %d 不支持动态切换", Build.VERSION.SDK_INT)
            return Outcome.Unsupported
        }

        // 1. 先开隐藏 API 豁免。
        //    豁免失败**不直接放弃**：有些 ROM 本来就不拦这个 setter，
        //    此时反射照样能成功，只是豁免这步白做。
        val exempted = runCatching {
            HiddenApiBypass.addHiddenApiExemptions(*EXEMPTIONS)
        }.getOrElse { throwable ->
            Timber.w(throwable, "预测性返回：隐藏 API 豁免失败，继续尝试反射")
            false
        }

        // 2. 反射写入
        val writeError = runCatching {
            val method = ApplicationInfo::class.java.getDeclaredMethod(
                SETTER_NAME,
                Boolean::class.javaPrimitiveType,
            )
            method.isAccessible = true
            method.invoke(applicationInfo, enabled)
        }.exceptionOrNull()

        if (writeError != null) {
            lastAppliedValue = null
            Timber.w(writeError, "预测性返回：写入 %s 失败（豁免=%s）", enabled, exempted)
            return Outcome.Failed(describe(writeError, exempted))
        }

        lastAppliedValue = enabled

        // 3. 回读校验。
        //    「invoke 没抛异常」不等于「真的改掉了」：个别 ROM 的 setter 是空实现。
        //    回读不到就标记未校验，绝不谎报成功。
        val readBack = runCatching {
            val getter = ApplicationInfo::class.java.getDeclaredMethod(GETTER_NAME)
            getter.isAccessible = true
            getter.invoke(applicationInfo) as? Boolean
        }.getOrNull()

        return when {
            readBack == null -> {
                Timber.i("预测性返回：已写入 %s，但无法回读校验", enabled)
                Outcome.AppliedUnverified
            }

            readBack == enabled -> {
                Timber.i("预测性返回：已写入并校验为 %s", enabled)
                Outcome.Applied
            }

            else -> {
                lastAppliedValue = null
                Timber.w("预测性返回：写入后回读仍为 %s（期望 %s），ROM 忽略了该设置", readBack, enabled)
                Outcome.Failed("系统忽略了该设置（回读仍为「${if (readBack) "开启" else "关闭"}」）")
            }
        }
    }

    // ------------------------------------------------------------------
    // 同步持久化镜像（SharedPreferences）
    //
    // DataStore 首读是异步的：如果等它读完再写 ApplicationInfo 标志位，
    // 就可能发生在窗口创建之后 → 窗口按旧值派发，而 App 以为是新值 → 冷启动偶发返回失效。
    // 这里用 SharedPreferences 做一份**可同步读取**的镜像：
    // - OmniApp.onCreate（任何 Activity/窗口创建之前）同步读出并写入标志位；
    // - 用户切换设置时（MainActivity）写回。
    // 这样整个进程生命周期内标志位只在启动时写一次，没有异步回写造成的竞态。
    // ------------------------------------------------------------------

    private const val PREFS_NAME = "omni_predictive_back"
    private const val KEY_ENABLED = "enabled"

    /** 同步读取上次持久化的值（没写过返回 [DEFAULT_VALUE]）。 */
    fun readPersisted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, DEFAULT_VALUE)

    /** 写入同步镜像（用户切换设置时调用）。 */
    fun persist(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }


    fun recordStartupOutcome(outcome: Outcome) {
        startupOutcome = outcome
    }

    /** 取出并清空启动阶段的写入结果（只提示一次） */
    fun consumeStartupOutcome(): Outcome? = startupOutcome.also { startupOutcome = null }

    /**
     * 把反射异常翻译成用户能看懂的原因。
     *
     * `Method.invoke` 会把目标方法内部抛的异常包一层 `InvocationTargetException`，
     * 先拆包，否则永远只能看到「调用失败」这种没用的信息。
     */
    private fun describe(error: Throwable, exempted: Boolean): String {
        val cause = (error as? InvocationTargetException)?.targetException ?: error
        return when {
            cause is NoSuchMethodException ->
                "系统隐藏了 ApplicationInfo.$SETTER_NAME（ROM 拦截隐藏 API）"

            cause is IllegalAccessException ->
                "隐藏 API 调用被拒绝（${cause.javaClass.simpleName}）"

            !exempted ->
                "无法解除隐藏 API 限制（${cause.javaClass.simpleName}）"

            else ->
                "隐藏 API 调用失败（${cause.javaClass.simpleName}）"
        }
    }
}
