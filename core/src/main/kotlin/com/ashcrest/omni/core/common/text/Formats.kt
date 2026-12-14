package com.ashcrest.omni.core.common.text

/**
 * 文件大小与时间的展示格式化。
 *
 * 全部输出中文，且刻意**不做本地化**（本项目只发布中文）——
 * 避免 `String.format` 在部分 ROM 上受系统 Locale 影响输出逗号小数点。
 */
object Formats {

    private val UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

    /**
     * 人类可读的字节数，如 `1.24 MB`。
     *
     * 规则：小于 1 KB 用整数（`512 B`），其余保留 1~2 位小数并去掉末尾 0。
     */
    fun bytes(value: Long): String {
        if (value < 0) return "未知"
        if (value < 1024) return "$value B"
        var size = value.toDouble()
        var unit = 0
        while (size >= 1024 && unit < UNITS.lastIndex) {
            size /= 1024
            unit++
        }
        // <10 保留两位，其余保留一位，视觉上更稳定
        val text = if (size < 10) {
            roundTo(size, 2)
        } else {
            roundTo(size, 1)
        }
        return "$text ${UNITS[unit]}"
    }

    /** 下载速度，如 `3.2 MB/s` */
    fun speed(bytesPerSecond: Long): String =
        if (bytesPerSecond <= 0) "--" else "${bytes(bytesPerSecond)}/s"

    /** 剩余时间，如 `1 分 20 秒`；无法估算时返回 `--` */
    fun eta(seconds: Long): String {
        if (seconds <= 0 || seconds > 86_400) return "--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "$h 时 $m 分"
            m > 0 -> "$m 分 $s 秒"
            else -> "$s 秒"
        }
    }

    /** 媒体时长，如 `03:21` / `1:02:33` */
    fun duration(millis: Long): String {
        if (millis <= 0) return "--:--"
        val totalSeconds = millis / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            "$h:${pad(m)}:${pad(s)}"
        } else {
            "${pad(m)}:${pad(s)}"
        }
    }

    /** 百分比，如 `42.5%` */
    fun percent(fraction: Float): String {
        if (fraction.isNaN()) return "0%"
        val clamped = fraction.coerceIn(0f, 1f) * 100
        return "${roundTo(clamped.toDouble(), 1)}%"
    }

    /**
     * **耗时**的紧凑写法，用于「下载用了多久」这类场景。
     *
     * 与 [duration] 的区别：
     * - [duration] 是**媒体时长**（视频多长），格式固定为 `mm:ss` / `h:mm:ss`；
     * - 本函数是**过程耗时**，按量级选单位，读起来更自然：
     *   `12s`（<1 分钟）/ `3m 20s`（<1 小时）/ `1h 5m`（≥1 小时）。
     *
     * 小于 1 秒时返回 `<1s` —— 直接显示 `0s` 会让人以为没下载。
     */
    fun durationCompact(millis: Long): String {
        if (millis <= 0) return "<1s"
        val totalSeconds = millis / 1000
        if (totalSeconds < 1) return "<1s"
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return when {
            h > 0 -> if (m > 0) "${h}h ${m}m" else "${h}h"
            m > 0 -> if (s > 0) "${m}m ${s}s" else "${m}m"
            else -> "${s}s"
        }
    }

    private fun pad(value: Long): String = if (value < 10) "0$value" else value.toString()

    /**
     * 四舍五入到指定位数并去掉多余的 0。
     *
     * 不用 `String.format("%.2f")`：它会受 Locale 影响输出 `1,24`，
     * 在部分定制 ROM 上直接显示成错误的小数点。
     */
    private fun roundTo(value: Double, digits: Int): String {
        var factor = 1.0
        repeat(digits) { factor *= 10 }
        val rounded = Math.round(value * factor) / factor
        val raw = rounded.toString()
        return if (raw.contains('.')) raw.trimEnd('0').trimEnd('.') else raw
    }
}
