package com.ashcrest.omni.core.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.ashcrest.omni.core.common.result.ignoreFailure
import timber.log.Timber

/**
 * 公平运行内存广播监听器。
 *
 * ## 关于候选 Action 的诚实说明
 *
 * 金标联盟（ITGSA）的「公平运行内存机制」**没有公开一个四家厂商通用的
 * 稳定 Action 常量**。各厂商文档里的名称不一致，部分 action 仅在
 * 白名单应用间派发。因此这里监听一组**候选**，收到就处理，收不到也不影响功能。
 *
 * ## 安全
 *
 * 注册时用 `RECEIVER_NOT_EXPORTED`：避免任意第三方应用伪造「内存压力」
 * 信号打断我们的下载（否则任何 App 都能反复触发 onMemoryKill）。
 */
object MemoryPressureMonitor {

    /**
     * 候选 action 列表。
     *
     * 这些是各厂商文档中出现过的名称，**不保证在本机生效**。
     * 顺序无关，全部监听。
     */
    private val CANDIDATE_ACTIONS = listOf(
        // 通用/联盟层
        "com.android.systemui.action.MEMORY_PRESSURE",
        "android.intent.action.MEMORY_PRESSURE",
        // 小米 HyperOS / MIUI
        "miui.intent.action.MEMORY_PRESSURE",
        "miui.intent.action.LOW_MEMORY",
        "com.miui.action.MEMORY_CLEAN",
        // OPPO / ColorOS
        "com.oppo.action.MEMORY_PRESSURE",
        "com.coloros.action.MEMORY_PRESSURE",
        // vivo / OriginOS
        "com.vivo.action.MEMORY_PRESSURE",
        "com.bbk.action.MEMORY_PRESSURE",
        // 荣耀
        "com.hihonor.action.MEMORY_PRESSURE",
        // 华为
        "com.huawei.action.MEMORY_PRESSURE",
    )

    /**
     * 注册监听。
     *
     * @param onPressure 收到压力信号时的回调（在主线程）
     * @return 注册成功的 receiver；全部失败返回 null（不影响主流程）
     */
    fun register(
        context: Context,
        onPressure: (MemoryPressure) -> Unit,
    ): BroadcastReceiver? {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action.orEmpty()
                val level = classify(action, intent)
                Timber.d("收到内存压力广播: %s → %s", action, level)
                onPressure(level)
            }
        }

        val filter = IntentFilter().apply {
            CANDIDATE_ACTIONS.forEach { addAction(it) }
        }

        return runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiver
        }.onFailure {
            // 部分 ROM 会拒绝注册未知 action，这是预期内的，不算错误
            Timber.d(it, "内存压力广播注册失败（不影响功能）")
        }.getOrNull()
    }

    /** 注销 */
    fun unregister(context: Context, receiver: BroadcastReceiver?) {
        if (receiver == null) return
        ignoreFailure { context.unregisterReceiver(receiver) }
    }

    /**
     * 判定压力等级。
     *
     * 优先读 intent 里的显式等级字段，读不到则按 action 名称猜。
     */
    private fun classify(action: String, intent: Intent?): MemoryPressure {
        val level = intent?.getIntExtra("level", -1) ?: -1
        val percent = intent?.getIntExtra("percent", -1) ?: -1
        val lower = action.lowercase()

        return when {
            // 显式字段优先
            level >= 3 -> MemoryPressure.KILL
            level in 0..2 -> MemoryPressure.WARNING
            percent >= 90 -> MemoryPressure.KILL
            percent in 0..89 -> MemoryPressure.WARNING
            // 名称兜底：含 kill/clear/critical 视为查杀
            lower.contains("kill") || lower.contains("critical") || lower.contains("clean") ->
                MemoryPressure.KILL
            else -> MemoryPressure.WARNING
        }
    }
}
