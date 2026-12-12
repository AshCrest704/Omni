package com.ashcrest.omni.core.common.url

/**
 * 分享链接展开策略。
 *
 * ## 核心教训（来自 Arca 的线上故障）
 *
 * 短链展开时，**终止域判定只能对「跳转落点」生效，绝不能对起点生效**。
 *
 * 故障现场：抖音 App 的分享按钮生成的**全部**是 `v.douyin.com` 短链，
 * 而终止域表里含 `douyin.com`。因为 `v.douyin.com` 以 `.douyin.com` 结尾，
 * 第 0 跳就被判定为「已到达终点」，短链原样返回 →
 * 后续正则匹配不到 16~20 位作品 ID → 用户看到「无法从链接中提取作品 ID」。
 * 讽刺的是用户用的正是官方分享链接。
 *
 * 单元测试全绿，因为测试用的都是展开好的长链。
 *
 * 因此本类只负责**描述**策略，实际跟跳逻辑由 `core:network` 的
 * `HttpFetcher.followManual` 执行，且必须遵守「起点不参与终止判定」。
 */
data class ShortLinkSpec(
    /** 需要展开的短链 host（这些 host 出现即视为短链入口） */
    val shortHosts: List<String>,
    /** 跟跳的终止 host：落到这些域（或其子域）即停止 */
    val stopHosts: List<String>,
    /** 最多跟跳次数，防止环形重定向 */
    val maxRedirects: Int = 6,
) {
    fun isShortHost(host: String?): Boolean = Urls.hostMatchesAny(host, shortHosts)

    fun isStopHost(host: String?): Boolean = Urls.hostMatchesAny(host, stopHosts)
}
