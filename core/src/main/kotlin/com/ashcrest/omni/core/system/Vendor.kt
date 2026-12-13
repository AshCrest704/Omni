package com.ashcrest.omni.core.system

import android.os.Build

/**
 * 厂商识别。
 *
 * ## 为什么不用 `Build.MANUFACTURER` 直接判断
 *
 * `Build.MANUFACTURER` 在部分 ROM 上被改成英文小写、中文、甚至空串
 * （定制包、海外版、部分刷机包）。真正稳定的是 `ro.product.*` 系统属性。
 *
 * 这里按「属性优先、MANUFACTURER 兜底」的顺序识别，
 * 并把 `ro.product.brand` 也纳入比较 —— 小米的部分机型
 * `MANUFACTURER = "Xiaomi"` 但 `brand = "Redmi"`。
 */
enum class Vendor(
    val label: String,
) {
    XIAOMI("小米 / Redmi / POCO"),
    OPPO("OPPO / 一加 / realme"),
    VIVO("vivo / iQOO"),
    HONOR("荣耀"),
    HUAWEI("华为"),
    SAMSUNG("三星"),
    MEIZU("魅族"),
    OTHER("其他"),
    ;

    /** 是否为国产 ROM（金标联盟成员，需额外的后台保活引导） */
    val isChineseOem: Boolean
        get() = this in setOf(XIAOMI, OPPO, VIVO, HONOR, HUAWEI, MEIZU)

    companion object {

        /** 缓存：系统属性读取有 IPC 开销，不要每次调用都读 */
        @Volatile
        private var cached: Vendor? = null

        fun detect(): Vendor {
            cached?.let { return it }
            val detected = detectInternal()
            cached = detected
            return detected
        }

        private fun detectInternal(): Vendor {
            val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
            val brand = SystemProps.get("ro.product.brand").lowercase()
            val model = Build.MODEL.orEmpty().lowercase()
            val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()

            fun hit(vararg needles: String): Boolean =
                needles.any { needle ->
                    manufacturer.contains(needle) ||
                        brand.contains(needle) ||
                        model.contains(needle) ||
                        fingerprint.contains(needle)
                }

            return when {
                hit("xiaomi", "redmi", "poco", "mi ") -> XIAOMI
                hit("oppo", "oneplus", "realme", "oplus") -> OPPO
                hit("vivo", "iqoo") -> VIVO
                hit("honor") -> HONOR
                hit("huawei", "harmony") -> HUAWEI
                hit("samsung") -> SAMSUNG
                hit("meizu", "mblu") -> MEIZU
                else -> OTHER
            }
        }

        /** 仅供测试注入 */
        internal fun overrideForTest(vendor: Vendor?) {
            cached = vendor
        }
    }
}

/**
 * 读取 Android 系统属性。
 *
 * `android.os.SystemProperties` 是隐藏 API，这里走反射；
 * 反射失败时返回空串（**绝不抛异常**）—— 识别不到厂商只是少了引导文案，
 * 不应该让应用启动崩溃。
 */
internal object SystemProps {

    fun get(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java)
        (method.invoke(null, key) as? String).orEmpty()
    }.getOrDefault("")
}
