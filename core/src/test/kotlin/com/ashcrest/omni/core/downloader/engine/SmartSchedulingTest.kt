package com.ashcrest.omni.core.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 智能调度决策测试。
 *
 * 这些用例锁住的是「智能模式到底怎么决策」——没有测试的话，
 * 智能模式很容易退化成「写死一个数字」，用户看不出区别但实际没起作用。
 */
class SmartSchedulingTest {

    // ---------------------------------------------------------------- 并发

    @Test
    fun `no pending tasks yields single slot`() {
        assertEquals(
            1,
            SmartScheduling.concurrency(NetworkProfile.WIFI, pendingTasks = 0, totalBytes = 0),
        )
    }

    @Test
    fun `metered network always single task`() {
        // 计量网络下无论多少任务都只开一条流，避免用户流量账单爆炸
        assertEquals(
            1,
            SmartScheduling.concurrency(
                NetworkProfile.METERED,
                pendingTasks = 100,
                totalBytes = 10L * 1024 * 1024 * 1024,
            ),
        )
    }

    @Test
    fun `slow cellular is conservative`() {
        val result = SmartScheduling.concurrency(
            NetworkProfile.CELLULAR_SLOW,
            pendingTasks = 20,
            totalBytes = 1024L * 1024 * 1024,
        )
        assertEquals(NetworkProfile.CELLULAR_SLOW.suggestedTasks, result)
    }

    @Test
    fun `few tasks cap concurrency`() {
        // 只有 2 个任务时开 4 并发没意义
        val result = SmartScheduling.concurrency(
            NetworkProfile.FAST,
            pendingTasks = 2,
            totalBytes = 100L * 1024 * 1024,
        )
        assertTrue("2 个任务不应超过 2 并发", result <= 2)
    }

    @Test
    fun `many small files increase concurrency`() {
        // 大量小文件：等待时间可重叠，并发更划算
        val manySmall = SmartScheduling.concurrency(
            NetworkProfile.FAST,
            pendingTasks = 50,
            totalBytes = 50L * 1024 * 1024, // 平均 1 MiB
        )
        val fewLarge = SmartScheduling.concurrency(
            NetworkProfile.FAST,
            pendingTasks = 50,
            totalBytes = 50L * 1024 * 1024 * 1024, // 平均 1 GiB
        )
        assertTrue(
            "小文件并发应高于大文件：$manySmall vs $fewLarge",
            manySmall > fewLarge,
        )
    }

    @Test
    fun `unknown total bytes does not skew decision`() {
        // 大小未知时不该加也不该减
        val result = SmartScheduling.concurrency(
            NetworkProfile.WIFI,
            pendingTasks = 10,
            totalBytes = 0,
        )
        assertEquals(NetworkProfile.WIFI.suggestedTasks, result)
    }

    @Test
    fun `fast network beats wifi`() {
        val fast = SmartScheduling.concurrency(NetworkProfile.FAST, 20, 200L * 1024 * 1024)
        val wifi = SmartScheduling.concurrency(NetworkProfile.WIFI, 20, 200L * 1024 * 1024)
        assertTrue("高速网络并发应 >= Wi-Fi：$fast vs $wifi", fast >= wifi)
    }

    @Test
    fun `concurrency always at least one`() {
        // 任何输入组合都不能返回 0，否则调度会死锁
        listOf(
            NetworkProfile.FAST,
            NetworkProfile.WIFI,
            NetworkProfile.CELLULAR_5G,
            NetworkProfile.CELLULAR_SLOW,
            NetworkProfile.METERED,
            NetworkProfile.UNKNOWN,
        ).forEach { profile ->
            listOf(0, 1, 2, 5, 100).forEach { tasks ->
                listOf(0L, 1L, 1024L, 1024L * 1024 * 1024).forEach { bytes ->
                    val result = SmartScheduling.concurrency(profile, tasks, bytes)
                    assertTrue(
                        "并发数必须 >= 1：profile=$profile tasks=$tasks bytes=$bytes → $result",
                        result >= 1,
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------------- 分片

    @Test
    fun `no range support means single chunk`() {
        assertEquals(
            1,
            SmartScheduling.chunks(
                NetworkProfile.FAST,
                fileBytes = 1024L * 1024 * 1024,
                supportsRange = false,
            ),
        )
    }

    @Test
    fun `metered network single chunk`() {
        assertEquals(
            1,
            SmartScheduling.chunks(
                NetworkProfile.METERED,
                fileBytes = 1024L * 1024 * 1024,
                supportsRange = true,
            ),
        )
    }

    @Test
    fun `tiny file single chunk`() {
        assertEquals(
            1,
            SmartScheduling.chunks(
                NetworkProfile.FAST,
                fileBytes = 4L * 1024 * 1024,
                supportsRange = true,
            ),
        )
    }

    @Test
    fun `larger file more chunks`() {
        val small = SmartScheduling.chunks(NetworkProfile.FAST, 20L * 1024 * 1024, true)
        val medium = SmartScheduling.chunks(NetworkProfile.FAST, 200L * 1024 * 1024, true)
        val large = SmartScheduling.chunks(NetworkProfile.FAST, 2L * 1024 * 1024 * 1024, true)

        assertTrue("文件越大分片应越多：$small / $medium / $large", small <= medium)
        assertTrue("文件越大分片应越多：$medium / $large", medium <= large)
    }

    @Test
    fun `chunks capped by network profile`() {
        // 大文件在慢速网络上也不该开满 8 片
        val slow = SmartScheduling.chunks(
            NetworkProfile.CELLULAR_SLOW,
            fileBytes = 2L * 1024 * 1024 * 1024,
            supportsRange = true,
        )
        assertTrue(
            "慢速网络分片应受网络上限约束：$slow <= ${NetworkProfile.CELLULAR_SLOW.suggestedChunks}",
            slow <= NetworkProfile.CELLULAR_SLOW.suggestedChunks,
        )
    }

    @Test
    fun `chunks never exceed planner max`() {
        val result = SmartScheduling.chunks(
            NetworkProfile.FAST,
            fileBytes = Long.MAX_VALUE / 2,
            supportsRange = true,
        )
        assertTrue("分片数不能超过 ChunkPlanner 上限", result <= ChunkPlanner.MAX_PARTS)
    }

    @Test
    fun `chunks always at least one`() {
        listOf(
            NetworkProfile.FAST,
            NetworkProfile.WIFI,
            NetworkProfile.CELLULAR_5G,
            NetworkProfile.CELLULAR_SLOW,
            NetworkProfile.METERED,
            NetworkProfile.UNKNOWN,
        ).forEach { profile ->
            listOf(0L, 1L, 1024L, 1024L * 1024 * 1024).forEach { bytes ->
                val result = SmartScheduling.chunks(profile, bytes, supportsRange = true)
                assertTrue(
                    "分片数必须 >= 1：profile=$profile bytes=$bytes → $result",
                    result >= 1,
                )
            }
        }
    }

    // ---------------------------------------------------------------- 并行判定

    @Test
    fun `should not parallelize below minimum bytes`() {
        // 即使算出了 8 片，文件小于 8 MiB 也不该真的并行
        assertFalse(
            SmartScheduling.shouldParallelize(
                fileBytes = ChunkPlanner.MIN_PARALLEL_BYTES - 1,
                chunks = 8,
            ),
        )
    }

    @Test
    fun `should parallelize large file with chunks`() {
        assertTrue(
            SmartScheduling.shouldParallelize(
                fileBytes = ChunkPlanner.MIN_PARALLEL_BYTES,
                chunks = 4,
            ),
        )
    }

    @Test
    fun `single chunk never parallelizes`() {
        assertFalse(
            SmartScheduling.shouldParallelize(
                fileBytes = 10L * 1024 * 1024 * 1024,
                chunks = 1,
            ),
        )
    }

    // ---------------------------------------------------------------- 文件档位

    @Test
    fun `file size tiers`() {
        assertEquals(
            SmartScheduling.FileSizeTier.TINY,
            SmartScheduling.FileSizeTier.of(4L * 1024 * 1024),
        )
        assertEquals(
            SmartScheduling.FileSizeTier.SMALL,
            SmartScheduling.FileSizeTier.of(32L * 1024 * 1024),
        )
        assertEquals(
            SmartScheduling.FileSizeTier.MEDIUM,
            SmartScheduling.FileSizeTier.of(200L * 1024 * 1024),
        )
        assertEquals(
            SmartScheduling.FileSizeTier.LARGE,
            SmartScheduling.FileSizeTier.of(2L * 1024 * 1024 * 1024),
        )
    }

    @Test
    fun `unknown size treated as small not extreme`() {
        // 大小未知时不能判成 TINY（会放弃分片）也不能判成 LARGE（会开满）
        assertEquals(
            SmartScheduling.FileSizeTier.SMALL,
            SmartScheduling.FileSizeTier.of(0),
        )
        assertEquals(
            SmartScheduling.FileSizeTier.SMALL,
            SmartScheduling.FileSizeTier.of(-1),
        )
    }
}
