package com.ashcrest.omni.core.downloader.engine

import com.ashcrest.omni.core.network.HttpFetcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 短链展开终止域测试。
 *
 * ## 这组测试守护的是一个真实的线上故障
 *
 * 抖音 App 分享按钮生成的全是 `v.douyin.com` 短链，
 * 而 `v.douyin.com` 是 `douyin.com` 的子域。
 *
 * 如果终止域判定作用在**起点**上，第 0 跳就会命中终止域，
 * 一跳都不跟就把短链原样返回 —— 下游拿不到作品 ID，
 * 用户看到「无法从链接中提取作品 ID」，而用的正是官方分享链接。
 *
 * 因此 `shouldStopAfterHop` 只应在**跟完一跳之后**被调用，
 * 且必须能正确处理「起点即子域」的情况。
 */
class ShortLinkStopTest {

    private val douyinStopHosts = setOf(
        "www.douyin.com",
        "douyin.com",
        "www.iesdouyin.com",
        "iesdouyin.com",
    )

    @Test
    fun `landing on douyin root stops`() {
        assertTrue(
            HttpFetcher.shouldStopAfterHop("www.douyin.com", douyinStopHosts),
        )
    }

    @Test
    fun `landing on iesdouyin stops`() {
        assertTrue(
            HttpFetcher.shouldStopAfterHop("www.iesdouyin.com", douyinStopHosts),
        )
    }

    @Test
    fun `landing on lookalike does not stop`() {
        assertFalse(
            HttpFetcher.shouldStopAfterHop("evil-douyin.com", douyinStopHosts),
        )
        assertFalse(
            HttpFetcher.shouldStopAfterHop("douyin.com.evil.net", douyinStopHosts),
        )
    }

    @Test
    fun `null host does not stop`() {
        assertFalse(HttpFetcher.shouldStopAfterHop(null, douyinStopHosts))
    }

    @Test
    fun `empty stop set never stops`() {
        assertFalse(HttpFetcher.shouldStopAfterHop("any.com", emptySet()))
    }

    /**
     * 关键回归：起点是 `v.douyin.com`（终止域的子域），
     * 但**这一步不该由 shouldStopAfterHop 判定** —— 它只在跳转后调用。
     *
     * 这里显式记录这个事实：如果未来有人把判定挪到循环开头，
     * `isStopHost("v.douyin.com", stopHosts)` 会返回 true 并造成故障。
     * 测试断言的是「该函数本身会命中」，以此提醒调用方**不得**用于起点。
     */
    @Test
    fun `isStopHost matches short link host by itself`() {
        assertTrue(
            HttpFetcher.isStopHost("v.douyin.com", douyinStopHosts),
        )
    }

    @Test
    fun `isStopHost label comparison rejects suffix attacks`() {
        assertFalse(HttpFetcher.isStopHost("notdouyin.com", douyinStopHosts))
        assertFalse(HttpFetcher.isStopHost("douyin.company", douyinStopHosts))
    }

    @Test
    fun `bilibili short link lands on bilibili`() {
        val stop = setOf("bilibili.com", "www.bilibili.com", "m.bilibili.com")
        assertTrue(HttpFetcher.shouldStopAfterHop("www.bilibili.com", stop))
        assertFalse(HttpFetcher.shouldStopAfterHop("b23.tv", stop))
    }
}
