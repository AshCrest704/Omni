package com.ashcrest.omni.core.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * 平台 Cookie 容器。
 *
 * ## 存在意义
 *
 * 本项目**不做登录**（各平台解析器拿直链都不需要 Cookie），
 * 但短链跟跳、部分 CDN 的会话校验仍需保留服务端下发的 Cookie。
 * 用一个内存实现即可，进程重启后重新获取 —— 不落盘，避免隐私面扩大。
 *
 * ## 并发
 *
 * OkHttp 会在多个下载线程里同时读写 CookieJar，
 * 所以内部用 [ConcurrentHashMap] + 每个 host 一把锁。
 */
class PlatformCookieJar : CookieJar {

    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val key = url.host
        synchronized(store) {
            val existing = store.getOrPut(key) { mutableListOf() }
            for (cookie in cookies) {
                // 同名同路径的旧 Cookie 必须被替换，否则会发出两份冲突的头
                existing.removeAll { it.name == cookie.name && it.path == cookie.path }
                if (cookie.expiresAt > System.currentTimeMillis()) {
                    existing.add(cookie)
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val key = url.host
        val now = System.currentTimeMillis()
        synchronized(store) {
            val list = store[key] ?: return emptyList()
            list.removeAll { it.expiresAt <= now }
            return list.filter { it.matches(url) }
        }
    }

    /** 清空全部 Cookie（设置页「清除会话」用） */
    fun clear() {
        synchronized(store) { store.clear() }
    }

    /** 直接注入一条 Cookie（解析器手工设置时用） */
    fun put(host: String, cookie: Cookie) {
        synchronized(store) {
            val list = store.getOrPut(host) { mutableListOf() }
            list.removeAll { it.name == cookie.name && it.path == cookie.path }
            list.add(cookie)
        }
    }
}
