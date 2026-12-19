package com.ashcrest.omni.core.network

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 网络层依赖装配。
 *
 * [PlatformCookieJar] 需要在这里提供（无 `@Inject` 构造器，且必须单例）；
 * [HttpClients] 与 [HttpFetcher] 都有 `@Inject` 构造器，由 Hilt 直接构造，
 * **不要再写 `@Provides`**，否则会重复绑定（DuplicateBindings）。
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideCookieJar(): PlatformCookieJar = PlatformCookieJar()
}
