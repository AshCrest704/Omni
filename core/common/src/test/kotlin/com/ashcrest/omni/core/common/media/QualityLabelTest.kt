package com.ashcrest.omni.core.common.media

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 画质标签测试。
 *
 * ## 守护的核心规则：按短边判定，不按 height
 *
 * 竖屏 1080×1920 的视频 `height = 1920`，若按 height 分档会被标成 2K，
 * 而它实际就是 1080P。这是真机验证时踩过的坑。
 */
class QualityLabelTest {

    @Test
    fun `landscape 1920x1080 is 1080P`() {
        assertEquals("1080P", QualityLabel.fromResolution(1920, 1080))
    }

    @Test
    fun `portrait 1080x1920 is still 1080P`() {
        // 关键回归：竖屏不能因为 height=1920 被判成 2K
        assertEquals("1080P", QualityLabel.fromResolution(1080, 1920))
    }

    @Test
    fun `portrait 720x1280 is 720P`() {
        assertEquals("720P", QualityLabel.fromResolution(720, 1280))
    }

    @Test
    fun `4k both orientations`() {
        assertEquals("4K", QualityLabel.fromResolution(3840, 2160))
        assertEquals("4K", QualityLabel.fromResolution(2160, 3840))
    }

    @Test
    fun `2k both orientations`() {
        assertEquals("2K", QualityLabel.fromResolution(2560, 1440))
        assertEquals("2K", QualityLabel.fromResolution(1440, 2560))
    }

    @Test
    fun `low resolutions`() {
        assertEquals("480P", QualityLabel.fromResolution(854, 480))
        assertEquals("360P", QualityLabel.fromResolution(640, 360))
        assertEquals("低清", QualityLabel.fromResolution(320, 240))
    }

    @Test
    fun `unknown resolution`() {
        assertEquals("未知", QualityLabel.fromResolution(0, 0))
        assertEquals("未知", QualityLabel.fromResolution(-1, 100))
    }

    @Test
    fun `dimension format`() {
        assertEquals("1920 × 1080", QualityLabel.dimension(1920, 1080))
        assertEquals("尺寸未知", QualityLabel.dimension(0, 0))
    }

    @Test
    fun `bitrate formatting`() {
        // 整数 Mbps 去掉多余的 .0，显示更干净
        assertEquals("5 Mbps", QualityLabel.bitrate(5_000_000))
        assertEquals("8.2 Mbps", QualityLabel.bitrate(8_200_000))
        assertEquals("800 kbps", QualityLabel.bitrate(800_000))
        assertEquals("", QualityLabel.bitrate(0))
    }

    @Test
    fun `describe skips empty fields`() {
        val desc = QualityLabel.describe(1920, 1080, fps = 30, bitsPerSecond = 5_000_000)
        assertEquals("1080P · 1920 × 1080 · 30 fps · 5 Mbps", desc)
    }

    @Test
    fun `describe without fps or bitrate`() {
        assertEquals("720P · 1280 × 720", QualityLabel.describe(1280, 720))
    }
}
