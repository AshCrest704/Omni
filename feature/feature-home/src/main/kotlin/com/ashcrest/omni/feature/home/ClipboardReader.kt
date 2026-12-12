package com.ashcrest.omni.feature.home

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ashcrest.omni.core.common.url.Urls
import com.ashcrest.omni.core.datastore.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 剪贴板监听。
 *
 * ## 合规约束（金标联盟「安全访问控件」）
 *
 * Android 10+ **后台读取剪贴板直接返回空**，这是系统的硬限制，
 * 无法绕过（也不应绕过）。因此本实现：
 *
 * 1. 只在**用户主动进入首页且应用处于前台**时读一次
 * 2. 默认**关闭**（[com.ashcrest.omni.core.datastore.OmniSettings.autoReadClipboard] = false），
 *    需要用户在设置里显式开启
 * 3. 读到后**不自动解析**，只把链接填进输入框并提示，
 *    由用户确认后再发起网络请求
 *
 * 这样既不越权，也符合「用户知情、用户可控」的隐私原则。
 */
@Singleton
class ClipboardReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {

    /** 读取结果 */
    data class Result(
        val text: String,
        val url: String,
    )

    /**
     * 读一次剪贴板。
     *
     * @return 剪贴板里的第一个链接；没有链接或未开启自动读取时返回 null
     */
    suspend fun readLinkIfEnabled(): Result? {
        val enabled = runCatching {
            settingsRepository.settings.first().autoReadClipboard
        }.getOrDefault(false)
        if (!enabled) return null

        return readLink()
    }

    /** 无条件读一次（用户点了「粘贴」按钮时用） */
    fun readLink(): Result? {
        val clip = runCatching {
            val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
            manager.primaryClip
        }.getOrNull() ?: return null

        if (clip.itemCount == 0) return null
        val text = runCatching { clip.getItemAt(0).coerceToText(context).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val url = Urls.extractFirst(text) ?: return null
        return Result(text = text, url = url)
    }
}
