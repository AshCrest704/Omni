package com.ashcrest.omni.core.common.media

/**
 * 画质标签推导。
 *
 * ## 必须按「短边」判定，不能按 height
 *
 * 竖屏 1080×1920 的视频 `height = 1920`，若按 height 分档会被标成 2K，
 * 而它实际就是 1080P。这是 Arca 真机验证时踩过的坑。
 *
 * 正确做法：取 `minOf(width, height)`（即短边，也就是视频的「宽」语义）后分档。
 */
object QualityLabel {

    /**
     * 根据分辨率给出画质标签。
     *
     * @return `4K` / `2K` / `1080P` / `720P` / `480P` / `360P`；宽高未知返回 `未知`
     */
    fun fromResolution(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return "未知"
        val shortSide = minOf(width, height)
        return when {
            shortSide >= 2160 -> "4K"
            shortSide >= 1440 -> "2K"
            shortSide >= 1080 -> "1080P"
            shortSide >= 720 -> "720P"
            shortSide >= 480 -> "480P"
            shortSide >= 360 -> "360P"
            else -> "低清"
        }
    }

    /** `1920 × 1080` 形式的尺寸描述 */
    fun dimension(width: Int, height: Int): String =
        if (width > 0 && height > 0) "$width × $height" else "尺寸未知"

    /** 把码率（bps）转成 `5000 kbps` / `8.2 Mbps` */
    fun bitrate(bitsPerSecond: Long): String {
        if (bitsPerSecond <= 0) return ""
        return if (bitsPerSecond >= 1_000_000) {
            val mbps = bitsPerSecond / 1_000_000.0
            "${round1(mbps)} Mbps"
        } else {
            "${bitsPerSecond / 1000} kbps"
        }
    }

    /** 帧率描述，如 `30 fps`；未知返回空串 */
    fun frameRate(fps: Int): String = if (fps > 0) "$fps fps" else ""

    /**
     * 组合成完整的档位描述，如 `1080P · 1920 × 1080 · 30 fps · 5000 kbps`。
     * 空字段自动跳过，不会出现连续分隔符。
     */
    fun describe(
        width: Int,
        height: Int,
        fps: Int = 0,
        bitsPerSecond: Long = 0,
        codec: String? = null,
    ): String = buildList {
        add(fromResolution(width, height))
        if (width > 0 && height > 0) add(dimension(width, height))
        frameRate(fps).takeIf { it.isNotEmpty() }?.let(::add)
        bitrate(bitsPerSecond).takeIf { it.isNotEmpty() }?.let(::add)
        codec?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
    }.joinToString(" · ")

    private fun round1(value: Double): String {
        val rounded = Math.round(value * 10) / 10.0
        val raw = rounded.toString()
        return if (raw.endsWith(".0")) raw.dropLast(2) else raw
    }
}
