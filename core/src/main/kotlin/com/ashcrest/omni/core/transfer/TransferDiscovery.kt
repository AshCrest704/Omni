package com.ashcrest.omni.core.transfer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import timber.log.Timber

/** 一条局域网发现结果。 */
data class DiscoveredPeer(
    /** 实例名（mDNS 唯一标识，用于去重）。 */
    val instance: String,
    val address: String,
    val port: Int,
    /** 对方**声称**的指纹；不可信，仅用于预填 UI，连接时仍必须由 TLS 校验。 */
    val claimedFingerprint: String,
    val deviceName: String,
    /** 广播里自称的设备类型（phone / flip / iphone / tablet / computer）；可能为空。 */
    val declaredKind: String? = null,
)

/**
 * 局域网发现（Android 系统 [NsdManager]，DNS-SD / mDNS）。
 *
 * ## 为什么用系统 NsdManager 而不是在 Rust 里跑 mDNS
 *
 * 1. Android 的 mDNS 需要 `NsdManager` 才能在部分 ROM 上正确工作（多播锁、Wi-Fi 省电策略）；
 * 2. 省掉一个 Rust 依赖与约 200 KB 的 .so 体积；
 * 3. 发现协议是标准 DNS-SD，与 Windows 侧 `mdns-sd` 完全互通 —— **协议一致，实现各用平台最稳的**。
 *
 * ## 身份边界（文档 18.8）
 *
 * TXT 里的 `fp` 只是「对方声称自己是谁」。攻击者可以广播任意指纹，
 * 因此 [DiscoveredPeer.claimedFingerprint] **不能**直接用于信任判断：
 * 真正的校验发生在 TLS 握手（客户端钉扎服务端证书、服务端强制要客户端证书）。
 * UI 用它做「预填」，用户仍需核对指纹。
 *
 * ## 服务定义
 *
 * - 类型：`_omni-transfer._tcp.`
 * - TXT：`v`（协议版本）、`fp`（指纹 hex）、`n`（设备名，百分号编码）
 */
@Singleton
class TransferDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val nsdManager: NsdManager?
        get() = context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    /**
     * 广播本机服务。
     *
     * @param port 实际监听端口
     * @param fingerprint 本机证书指纹
     */
    fun advertise(
        port: Int,
        fingerprint: String,
        deviceName: String,
        deviceKind: String = "phone",
    ): Registration {
        val manager = nsdManager ?: throw IllegalStateException("系统不支持 NSD")
        val info = NsdServiceInfo().apply {
            serviceName = "omni-${fingerprint.take(8)}"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("v", "1")
            setAttribute("fp", fingerprint.lowercase())
            setAttribute("n", percentEncode(deviceName))
            // 设备类型自称（phone / flip / iphone / tablet / computer），仅用于列表图标
            setAttribute("t", deviceKind)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Timber.i("传输服务已广播：%s", info.serviceName)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Timber.w("传输服务广播失败：errorCode=%d", errorCode)
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        return Registration(manager, listener)
    }

    /**
     * 持续浏览局域网内的 Omni 传输服务。
     *
     * 用 `callbackFlow`：收集开始时启发发现、取消时立即停止，避免泄漏监听器。
     */
    fun discover(): Flow<DiscoveredPeer> = callbackFlow {
        val manager = nsdManager
        if (manager == null) {
            close(IllegalStateException("系统不支持 NSD"))
            return@callbackFlow
        }

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                Timber.w("解析服务失败：%s errorCode=%d", info.serviceName, errorCode)
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val fp = info.attributes["fp"]?.toString(Charsets.UTF_8)?.lowercase().orEmpty()
                // 没有合法指纹的广播无法核验身份，直接丢弃（文档 18.8）
                if (fp.length != 64) return
                val host = info.host?.hostAddress ?: return
                trySend(
                    DiscoveredPeer(
                        instance = info.serviceName ?: host,
                        address = host,
                        port = info.port,
                        claimedFingerprint = fp,
                        deviceName = percentDecode(
                            info.attributes["n"]?.toString(Charsets.UTF_8).orEmpty(),
                        ),
                        declaredKind = info.attributes["t"]?.toString(Charsets.UTF_8)
                            ?.trim()?.lowercase()?.ifBlank { null },
                    ),
                )
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Timber.w("开始发现失败：errorCode=%d", errorCode)
                close(IllegalStateException("局域网发现启动失败（$errorCode）"))
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onDiscoveryStarted(serviceType: String) {
                Timber.i("开始发现 Omni 设备")
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceType != SERVICE_TYPE) return
                // resolveService 一次只能跑一个，系统对并发有限制；用 try 兜底
                runCatching {
                    manager.resolveService(info, resolveListener)
                }.onFailure { Timber.w(it, "解析服务失败") }
            }

            override fun onServiceLost(info: NsdServiceInfo) = Unit
        }

        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        awaitClose {
            runCatching { manager.stopServiceDiscovery(discoveryListener) }
        }
    }

    /** 广播句柄：调用 [stop] 注销。 */
    class Registration(
        private val manager: NsdManager,
        private val listener: NsdManager.RegistrationListener,
    ) {
        fun stop() {
            runCatching { manager.unregisterService(listener) }
        }
    }

    private companion object {
        /** DNS-SD 服务类型；与 Windows 侧 `mdns-sd` 的 `_omni-transfer._tcp.local.` 对应。 */
        const val SERVICE_TYPE = "_omni-transfer._tcp."

        fun percentEncode(s: String): String {
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt().toChar()
                if (c.isLetterOrDigit() && b < 0x80 || c in "-_.~") {
                    sb.append(c)
                } else {
                    sb.append('%').append("%02X".format(b))
                }
            }
            return sb.toString()
        }

        fun percentDecode(s: String): String {
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                if (s[i] == '%' && i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) {
                        out.write(v)
                        i += 3
                        continue
                    }
                }
                out.write(s[i].code)
                i++
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}
