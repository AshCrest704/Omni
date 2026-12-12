package com.ashcrest.omni.app.di

import com.ashcrest.omni.parser.douyin.DouyinWebCapture
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * 抖音 WebView 捕获的依赖绑定。
 *
 * ## 为什么单独一个模块
 *
 * [com.ashcrest.omni.parser.douyin.DouyinParser] 的构造器带 `@Inject`，
 * 它需要一个 `DouyinWebCapture`。当前 [ParserModule] 是手工构造解析器的，
 * 所以这个绑定不是「必需」的；但**必须有**：
 *
 * - 只要哪天有人改成 `@Inject constructor(parser: DouyinParser)`，
 *   没有这个绑定就会在运行期（Hilt 编译期）炸掉；
 * - 更现实的原因：`DouyinParser` 的默认参数是「未注入」的降级实现，
 *   若 Hilt 用了默认参数构造它，抖音的 WebView 兜底会**静默失效** ——
 *   用户看到的是「接口已变更」，而真正的原因是捕获器没接上。
 *
 * 所以这里显式把接口绑到 Android 实现，让「接上了」成为编译期事实。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DouyinCaptureModule {

    @Binds
    abstract fun bindDouyinWebCapture(impl: DouyinWebCaptureAdapter): DouyinWebCapture
}
