package com.ashcrest.omni.core.downloader.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 当前网络的传输特征。
 *
 * 只关心**对下载并发有影响**的维度，不做「在线/离线」这种粗判断 ——
 * 离线时下载会直接失败，不需要调度器操心。
 */
enum class NetworkProfile(
    /** 展示名 */
    val label: String,
    /**
     * 建议的**同时下载任务数**。
     *
     * 依据：单条 TCP 流在移动网络上的典型吞吐，以及运营商对
     * 单 IP 并发连接的 QoS 策略。
     */
    val suggestedTasks: Int,
    /**
     * 建议的**单文件分片数**。
     *
     * 分片只对支持 Range 的服务器有意义，且收益随分片数递减 ——
     * 8 片之后建连开销与乱序重传的代价会吃掉并行收益。
     */
    val suggestedChunks: Int,
) {
    /** Wi-Fi 6/7 或以太网：带宽充裕，可以放开 */
    FAST("高速网络", suggestedTasks = 4, suggestedChunks = 8),

    /** 普通 Wi-Fi */
    WIFI("Wi-Fi", suggestedTasks = 3, suggestedChunks = 6),

    /** 5G：带宽够但计费敏感，且运营商 QoS 对多连接更严 */
    CELLULAR_5G("5G 移动网络", suggestedTasks = 2, suggestedChunks = 4),

    /** 4G 及以下：并发收益低，容易触发限速 */
    CELLULAR_SLOW("移动网络", suggestedTasks = 1, suggestedChunks = 2),

    /** 按流量计费或极度受限：只开一条流，尽快完成 */
    METERED("按流量计费", suggestedTasks = 1, suggestedChunks = 1),

    /** 探测不到（权限缺失或系统异常）：保守取值 */
    UNKNOWN("未知网络", suggestedTasks = 2, suggestedChunks = 4),
    ;

    /** 是否建议限制并发（省流量/避免限速） */
    val isConservative: Boolean
        get() = this == CELLULAR_SLOW || this == METERED
}

/**
 * 网络状态探测。
 *
 * ## 为什么每次调度都重新探测
 *
 * 用户可能在下载过程中从 Wi-Fi 切到移动网络。若只在启动时探测一次，
 * 切换后仍按 Wi-Fi 的并发数猛拉，会瞬间吃掉用户几百 MB 流量。
 *
 * 探测本身很轻（一次 binder 调用），在调度时调用完全可以接受。
 */
@Singleton
class NetworkProbe @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    /**
     * 探测当前网络特征。
     *
     * 判定顺序刻意如此：
     * 1. **先看是否按流量计费** —— 用户可能把 Wi-Fi 设为计量网络，
     *    这时即使连着 Wi-Fi 也该保守
     * 2. 再看传输介质（以太网 / Wi-Fi / 蜂窝）
     * 3. 蜂窝再看代际（5G 与 4G 的并发策略不同）
     */
    fun probe(): NetworkProfile {
        val manager = runCatching {
            context.getSystemService(ConnectivityManager::class.java)
        }.getOrNull() ?: return NetworkProfile.UNKNOWN

        val capabilities = runCatching {
            manager.getNetworkCapabilities(manager.activeNetwork)
        }.getOrNull() ?: return NetworkProfile.UNKNOWN

        return classify(capabilities)
    }

    private fun classify(capabilities: NetworkCapabilities): NetworkProfile {
        // 计量网络优先判定：用户主动标记的计量网络，无论介质都该保守
        val metered = !capabilities.hasCapability(
            NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
        )

        val isEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val isVpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)

        // VPN 的底层介质不可见，只能按「是否计量」判断
        if (isVpn) {
            return if (metered) NetworkProfile.METERED else NetworkProfile.WIFI
        }

        if (isEthernet) return NetworkProfile.FAST

        if (isWifi) {
            return when {
                metered -> NetworkProfile.METERED
                // Wi-Fi 6/7 会带 high bandwidth 能力标记
                capabilities.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED,
                ) && isHighBandwidth(capabilities) -> NetworkProfile.FAST

                else -> NetworkProfile.WIFI
            }
        }

        if (isCellular) {
            if (metered && isCellularGenerationLow(capabilities)) {
                return NetworkProfile.METERED
            }
            return if (isCellularGeneration5g(capabilities)) {
                NetworkProfile.CELLULAR_5G
            } else {
                NetworkProfile.CELLULAR_SLOW
            }
        }

        return NetworkProfile.UNKNOWN
    }

    /**
     * 是否高带宽网络。
     *
     * 用下行带宽估算值判断：>= 50 Mbps 视为高带宽。
     * `NET_CAPABILITY_NOT_SUSPENDED` 只是辅助，不能单独作为依据。
     */
    private fun isHighBandwidth(capabilities: NetworkCapabilities): Boolean {
        val downKbps = runCatching { capabilities.linkDownstreamBandwidthKbps }.getOrDefault(0)
        return downKbps >= 50_000
    }

    /** 5G 判定：Android 没有直接的「5G」能力标记，用带宽 + 代际属性近似 */
    private fun isCellularGeneration5g(capabilities: NetworkCapabilities): Boolean {
        val downKbps = runCatching { capabilities.linkDownstreamBandwidthKbps }.getOrDefault(0)
        // 5G 的典型下行 > 100 Mbps；NSA 组网下可能偏低，用 30 Mbps 作阈值
        return downKbps >= 30_000
    }

    /** 低速蜂窝：下行 < 3 Mbps 视为 4G 弱信号或 3G */
    private fun isCellularGenerationLow(capabilities: NetworkCapabilities): Boolean {
        val downKbps = runCatching { capabilities.linkDownstreamBandwidthKbps }.getOrDefault(0)
        return downKbps in 1..3_000
    }
}

/**
 * 下载调度的智能决策。
 *
 * ## 为什么单独抽出来
 *
 * 决策逻辑要能被单测覆盖，而 [com.ashcrest.omni.core.downloader.DownloadManager]
 * 依赖 Android Context 与 Room，很难在 JVM 测试里跑。
 * 抽成纯函数后可以直接喂各种输入验证边界。
 */
object SmartScheduling {

    /** 单个文件的体量档位 */
    enum class FileSizeTier(val label: String) {
        /** < 8 MiB：分片得不偿失，建连开销 > 并行收益 */
        TINY("小文件"),

        /** 8 MiB ~ 64 MiB */
        SMALL("中小文件"),

        /** 64 MiB ~ 512 MiB */
        MEDIUM("中等文件"),

        /** >= 512 MiB */
        LARGE("大文件"),
        ;

        companion object {
            fun of(bytes: Long): FileSizeTier = when {
                bytes <= 0 -> SMALL // 大小未知时按中等处理，别走极端
                bytes < 8L * 1024 * 1024 -> TINY
                bytes < 64L * 1024 * 1024 -> SMALL
                bytes < 512L * 1024 * 1024 -> MEDIUM
                else -> LARGE
            }
        }
    }

    /**
     * 智能并发数。
     *
     * ## 决策维度
     *
     * 1. **网络特征** —— 移动网络并发收益低且易触发限速
     * 2. **待下载任务数** —— 只有 2 个任务时开 4 并发没意义
     * 3. **任务总字节数** —— 大量小文件适合更高并发（每个任务耗时短，
     *    并发能把等待时间重叠起来）；少量大文件则受单流带宽限制，
     *    提高并发反而让每个流都变慢
     *
     * @param profile 当前网络特征
     * @param pendingTasks 排队中的任务数
     * @param totalBytes 排队任务的总字节数；未知传 0
     */
    fun concurrency(
        profile: NetworkProfile,
        pendingTasks: Int,
        totalBytes: Long,
    ): Int {
        if (pendingTasks <= 0) return 1

        // 计量网络与低速网络：严格按网络建议值，不看任务数
        if (profile == NetworkProfile.METERED) return 1
        if (profile.isConservative) return minOf(profile.suggestedTasks, pendingTasks)

        val base = profile.suggestedTasks

        // 平均文件越小，并发越划算（等待时间可重叠）
        val avgBytes = if (pendingTasks > 0) totalBytes / pendingTasks else 0L
        val sizeBonus = when {
            totalBytes <= 0 -> 0 // 大小未知：不加不减
            avgBytes < 4L * 1024 * 1024 -> 2 // 大量小文件
            avgBytes < 32L * 1024 * 1024 -> 1
            avgBytes > 512L * 1024 * 1024 -> -1 // 少量超大文件
            else -> 0
        }

        // 待下载任务少时不必开满
        val taskCap = when {
            pendingTasks <= 2 -> 2
            pendingTasks <= 4 -> 3
            else -> Int.MAX_VALUE
        }

        return (base + sizeBonus).coerceIn(1, taskCap).coerceAtLeast(1)
    }

    /**
     * 智能分片数。
     *
     * ## 决策维度
     *
     * 1. **网络特征** —— 移动网络多分片会被运营商 QoS 限速
     * 2. **文件大小** —— 小文件分片得不偿失（[ChunkPlanner.MIN_PARALLEL_BYTES] 已兜底）
     * 3. **网络是否支持 Range** —— 由调用方通过 [supportsRange] 传入
     *
     * 分片收益随分片数**递减**：4 片能拿到约 80% 的理论收益，
     * 8 片约 90%，16 片之后基本被建连与乱序重传吃掉。
     *
     * @param profile 当前网络特征
     * @param fileBytes 文件总字节数；未知传 0
     * @param supportsRange 服务器是否支持 Range 请求
     */
    fun chunks(
        profile: NetworkProfile,
        fileBytes: Long,
        supportsRange: Boolean,
    ): Int {
        if (!supportsRange) return 1
        if (profile == NetworkProfile.METERED) return 1

        val tier = FileSizeTier.of(fileBytes)

        // 小文件不分片：ChunkPlanner 也会拒绝，这里提前返回避免无谓的探测
        if (tier == FileSizeTier.TINY) return 1

        val networkCap = profile.suggestedChunks

        // 文件越大，分片收益越明显
        val sizeFactor = when (tier) {
            FileSizeTier.TINY -> 1
            FileSizeTier.SMALL -> 2
            FileSizeTier.MEDIUM -> 4
            FileSizeTier.LARGE -> 8
        }

        return minOf(networkCap, sizeFactor).coerceIn(1, ChunkPlanner.MAX_PARTS)
    }

    /**
     * 该任务是否值得走并行分片。
     *
     * 单独抽出来是因为「分片数 > 1」与「真的并行下载」是两件事：
     * 后者还要求文件足够大（[ChunkPlanner.MIN_PARALLEL_BYTES]）。
     */
    fun shouldParallelize(fileBytes: Long, chunks: Int): Boolean =
        chunks > 1 && fileBytes >= ChunkPlanner.MIN_PARALLEL_BYTES
}
