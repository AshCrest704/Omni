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

    /**
     * **时刻**的绝对时间格式，用于「这个文件是什么时候下的」。
     *
     * 输出按距今时长选择精度，避免信息冗余：
     * - 今天：`14:32`
     * - 昨天：`昨天 14:32`
     * - 今年内更早：`3月5日 14:32`
     * - 跨年：`2025/3/5 14:32`
     *
     * ## 为什么用 `java.util.Calendar` 而不是 `java.time`
     *
     * `java.time` 在 API 26+ 才原生可用。本项目 `minSdk = 36`，
     * 理论上可以直接用；这里仍用 `Calendar` 是为了与项目现有代码
     * （`Formats` 之外的历史实现）保持一致，避免混用两套时间 API。
     *
     * @param millis UTC 毫秒（`System.currentTimeMillis()` 的语义）
     */
    fun timestamp(millis: Long): String {
        if (millis <= 0) return ""
        val then = java.util.Calendar.getInstance().apply { timeInMillis = millis }
        val now = java.util.Calendar.getInstance()

        val hm = "${pad(then.get(java.util.Calendar.HOUR_OF_DAY).toLong())}:" +
            pad(then.get(java.util.Calendar.MINUTE).toLong())

        // 同一自然日 → 只显示时分
        val sameDay = then.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) &&
            then.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)
        if (sameDay) return hm

        // 昨天：用 DAY_OF_YEAR 差判断（跨月安全，但不能跨年，所以先比 YEAR）
        val yesterday = now.clone() as java.util.Calendar
        yesterday.add(java.util.Calendar.DAY_OF_YEAR, -1)
        val isYesterday = then.get(java.util.Calendar.YEAR) == yesterday.get(java.util.Calendar.YEAR) &&
            then.get(java.util.Calendar.DAY_OF_YEAR) == yesterday.get(java.util.Calendar.DAY_OF_YEAR)
        if (isYesterday) return "昨天 $hm"

        val month = then.get(java.util.Calendar.MONTH) + 1
        val day = then.get(java.util.Calendar.DAY_OF_MONTH)
        return if (then.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)) {
            "${month}月${day}日 $hm"
        } else {
            "${then.get(java.util.Calendar.YEAR)}/${month}/${day} $hm"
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
