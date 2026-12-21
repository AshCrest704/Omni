package com.ashcrest.omni.core.transfer

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ashcrest.omni.core.common.native.OmniNative
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber

/** 传输设置（与主设置分开一份，避免把证书类数据混进 `omni_settings`）。 */
private val Context.transferDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "transfer_settings",
)

/**
 * 本机传输身份（自签证书 + 指纹）。
 *
 * ## 存储位置
 *
 * 证书与私钥写在应用私有目录 `files/transfer/identity.crt|identity.key`，
 * 指纹另存 DataStore（仅用于 UI 展示；启动时以证书重算为准，二者不一致时以磁盘为准）。
 * 私钥**绝不**写入日志、不上传。
 */
@Singleton
class TransferIdentityStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val dir: File get() = File(context.filesDir, "transfer").apply { mkdirs() }
    private val certFile: File get() = File(dir, "identity.crt")
    private val keyFile: File get() = File(dir, "identity.key")

    /** 本机指纹；尚未生成身份时为 null。 */
    val fingerprint: Flow<String?> = context.transferDataStore.data.map { it[KEY_FINGERPRINT] }

    /**
     * 读取已有身份，没有就生成；返回指纹。
     *
     * 私钥生成在原生侧完成，PEM 只在这条调用链上出现一次（写文件），不会进日志。
     */
    suspend fun ensureIdentity(): String = withContext(Dispatchers.IO) {
        readLocal()?.let { return@withContext it }

        val payload = OmniNative.transferIdentity()
            ?: throw IllegalStateException(
                "生成传输身份失败：${OmniNative.transferLastError().ifBlank { "原生库不可用" }}",
            )
        // 返回格式：指纹|证书PEM|私钥PEM
        val parts = payload.split("|", limit = 3)
        require(parts.size == 3) { "身份返回格式异常：期望 3 段，实际 ${parts.size} 段" }
        val (fp, certPem, keyPem) = parts
        certFile.writeText(certPem)
        keyFile.writeText(keyPem)
        context.transferDataStore.edit { it[KEY_FINGERPRINT] = fp }
        Timber.i("传输身份已生成，指纹前 12 位：%s", fp.take(12))
        fp
    }

    /** 证书 PEM（没有则 null）。 */
    fun certPem(): String? = certFile.takeIf { it.isFile }?.readText()

    /** 私钥 PEM（没有则 null）；仅供原生调用，**不要**打印。 */
    fun keyPem(): String? = keyFile.takeIf { it.isFile }?.readText()

    /** 指纹短显示：`a1b2c3d4e5f6…` */
    fun shortFingerprint(fp: String): String =
        if (fp.length <= 16) fp else "${fp.take(16)}…"

    private fun readLocal(): String? {
        if (!certFile.isFile || !keyFile.isFile) return null
        return runCatching { OmniNative.transferFingerprint(certFile.readText()) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private companion object {
        val KEY_FINGERPRINT = stringPreferencesKey("transfer_fingerprint")
    }
}
