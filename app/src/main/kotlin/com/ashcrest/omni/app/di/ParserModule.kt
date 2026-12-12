package com.ashcrest.omni.app.di

import com.ashcrest.omni.core.common.platform.Platform
import com.ashcrest.omni.core.network.HttpFetcher
import com.ashcrest.omni.parser.bilibili.BilibiliParser
import com.ashcrest.omni.parser.core.IParser
import com.ashcrest.omni.parser.core.ParserRegistry
import com.ashcrest.omni.parser.doubao.DoubaoParser
import com.ashcrest.omni.parser.douyin.DouyinParser
import com.ashcrest.omni.parser.instagram.InstagramParser
import com.ashcrest.omni.parser.jimeng.JimengParser
import com.ashcrest.omni.parser.kuaishou.KuaishouParser
import com.ashcrest.omni.parser.netease.NeteaseParser
import com.ashcrest.omni.parser.pipigaoxiao.PipigaoxiaoParser
import com.ashcrest.omni.parser.pipixia.PipixiaParser
import com.ashcrest.omni.parser.toutiao.ToutiaoParser
import com.ashcrest.omni.parser.weibo.WeiboParser
import com.ashcrest.omni.parser.x.XParser
import com.ashcrest.omni.parser.xiaohongshu.XiaohongshuParser
import com.ashcrest.omni.parser.youtube.YoutubeParser
import com.ashcrest.omni.parser.zuiyou.ZuiyouParser
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 解析器装配。
 *
 * ## 顺序即优先级
 *
 * 列表顺序决定 [ParserRegistry.find] 的匹配顺序：
 * **更具体的规则必须排在更宽泛的规则之前**。
 *
 * 当前的冲突点与排序依据：
 *
 * | 冲突 | 处理 |
 * |---|---|
 * | 即梦（`jimeng.jianying.com`） vs 剪映（`jianying.com`） | 即梦在前，域名更具体 |
 * | 网易云（`music.163.com`） vs 通用 163 | 网易云在前 |
 * | 豆包 vs 抖音 | 域名不重叠，顺序无关 |
 * | 皮皮搞笑（`ippzone`） vs 皮皮虾（`pipix`） | 域名不重叠 |
 *
 * ## 为什么直接构造而不用 `@IntoSet`
 *
 * `@IntoSet` 得到的是无序 `Set`，而这里**顺序是语义的一部分**。
 * 用 `@Provides` 显式构造列表，顺序一目了然，也便于测试。
 */
@Module
@InstallIn(SingletonComponent::class)
object ParserModule {

    @Provides
    @Singleton
    fun provideParserRegistry(
        fetcher: HttpFetcher,
        /**
         * 抖音的 WebView 兜底捕获。
         *
         * 抖音免签名 HTTP 通道已全部关闭（2026-12 实测），只有这条通道还能拿到数据。
         * 它依赖 WebView，所以实现在 `core/downloader`、接线在 app 层，
         * `parser-douyin` 只认抽象接口 —— 那边是纯 JVM 可测模块。
         */
        douyinWebCapture: DouyinWebCaptureAdapter,
    ): ParserRegistry =
        ParserRegistry(
            listOf(
                // ---- AI 内容（域名最具体，必须靠前）----
                JimengParser(fetcher),
                DoubaoParser(fetcher),

                // ---- 音乐 ----
                NeteaseParser(fetcher),

                // ---- 国内短视频 ----
                PipigaoxiaoParser(fetcher),
                PipixiaParser(fetcher),
                ZuiyouParser(fetcher),
                ToutiaoParser(fetcher),
                WeiboParser(fetcher),
                BilibiliParser(fetcher),
                XiaohongshuParser(fetcher),
                KuaishouParser(fetcher),
                DouyinParser(fetcher, douyinWebCapture),

                // ---- 海外 ----
                YoutubeParser(fetcher),
                XParser(fetcher),
                InstagramParser(fetcher),
            ),
        )

    /** 供设置页「支持平台」列表使用 */
    @Provides
    @Singleton
    fun provideSupportedPlatforms(registry: ParserRegistry): List<Platform> =
        registry.platforms
}
