package com.ashcrest.omni.core.common.platform

/**
 * 支持的平台。
 *
 * [key] 是稳定存储键（写进数据库、URL 参数），**永远不要改**；
 * [label] 是展示名，可随平台改名而调整。
 */
enum class Platform(
    val key: String,
    val label: String,
) {
    DOUYIN("douyin", "抖音"),
    KUAISHOU("kuaishou", "快手"),
    BILIBILI("bilibili", "哔哩哔哩"),
    XIAOHONGSHU("xiaohongshu", "小红书"),
    WEIBO("weibo", "微博"),
    NETEASE("netease", "网易云音乐"),
    TOUTIAO("toutiao", "今日头条"),
    PIPIXIA("pipixia", "皮皮虾"),
    PIPIGAOXIAO("pipigaoxiao", "皮皮搞笑"),
    ZUIYOU("zuiyou", "最右"),
    DOUBAO("doubao", "豆包"),
    JIMENG("jimeng", "即梦"),
    YOUTUBE("youtube", "YouTube"),
    X("x", "X"),
    INSTAGRAM("instagram", "Instagram"),
    UNKNOWN("unknown", "未知平台"),
    ;

    companion object {
        fun fromKey(key: String?): Platform =
            entries.firstOrNull { it.key == key } ?: UNKNOWN
    }
}
