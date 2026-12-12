package com.ashcrest.omni.core.system

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.getSystemService

/**
 * 公平运行内存（ITGSA）适配。
 *
 * ## 真相说明（必须诚实记录）
 *
 * 截至开发时，金标联盟的「公平运行内存机制」**并未公开一个四家厂商通用的
 * 稳定广播 Action 常量**。各厂商文档名称不一致，部分仅在白名单应用间派发。
 *
 * 所以本项目的策略是：
 *
 * 1. 监听一组**候选** action，收到就处理，收不到不影响功能
 * 2. 注册用 `RECEIVER_NOT_EXPORTED`，避免任意应用伪造内存压力信号打断下载
 * 3. **真正的可靠底座是「常态化持久化」** —— 让下载状态在任意时刻
 *    都是可持久化、可恢复的，而不是依赖某个广播到达
 *
 * 这正是金标联盟文档强调的：适配的核心不在「收到广播再处理」，
 * 而在于让状态随时可恢复。
 */
enum class MemoryTier(
    val label: String,
    /** 建议的下载缓冲上限（字节） */
    val suggestedBufferBytes: Long,
) {
    TIER_6G("6GB", 512L * 1024 * 1024),
    TIER_8G("8GB", 768L * 1024 * 1024),
    TIER_12G("12GB+", 1024L * 1024 * 1024),
    UNKNOWN("未知", 512L * 1024 * 1024),
    ;

    companion object {
        /** 按物理内存总量分档 */
        fun fromTotalMem(totalBytes: Long): MemoryTier = when {
            totalBytes <= 0 -> UNKNOWN
            totalBytes <= 6L * 1024 * 1024 * 1024 -> TIER_6G
            totalBytes <= 8L * 1024 * 1024 * 1024 -> TIER_8G
            else -> TIER_12G
        }
    }
}

/** 内存压力等级 */
enum class MemoryPressure {
    /** 预警：应释放非必要内存，但**不中断**下载 */
    WARNING,

    /** 查杀前兆：应在极短时间内持久化现场 */
    KILL,
}

/**
 * 读取本机内存信息。
 */
class MemoryInfoReader(private val context: Context) {

    private val activityManager: ActivityManager?
        get() = context.getSystemService()

    /** 物理内存总量（字节），读不到返回 0 */
    fun totalMemBytes(): Long = runCatching {
        val am = activityManager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem
    }.getOrDefault(0L)

    /** 当前可用内存（字节） */
    fun availableMemBytes(): Long = runCatching {
        val am = activityManager ?: return 0L
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.availMem
    }.getOrDefault(0L)

    /** 本机是否处于低内存状态 */
    fun isLowMemory(): Boolean = runCatching {
        val am = activityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.lowMemory
    }.getOrDefault(false)

    fun tier(): MemoryTier = MemoryTier.fromTotalMem(totalMemBytes())
}
