package com.ashcrest.omni.core.system.picker

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract

/**
 * 多选版厂商图库选择器（图片 + 视频可一次多选）。
 *
 * 与 [VendorGalleryPickContract] 的区别：
 * - 单选版走 `ACTION_PICK` 且 `EXTRA_ALLOW_MULTIPLE = false`（转换一次只处理一个文件）
 * - 多选版仍优先厂商原生图库 Activity，但打开 `EXTRA_ALLOW_MULTIPLE = true`，
 *   这样媒体页打开的是 `com.miui.gallery.picker.PickGalleryActivity`（带相册分类），
 *   而不是官方 Photo Picker 的 `com.android.photopicker.hyper.HyperMainActivity`。
 * - 没有可用厂商图库时退回 `MediaStore.ACTION_PICK_IMAGES`（系统 Photo Picker）。
 *
 * 结果同时从 `intent.data` 与 `intent.clipData` 汇总（多选时系统放在 clipData）。
 */
class VendorGalleryMultiPickContract(
    /** 限定 MIME（如图片 `image` 通配、视频 `video` 通配）；null 表示图片 + 视频混合多选（媒体页用）。 */
    private val mimeType: String? = null,
) : ActivityResultContract<Unit, List<Uri>>() {

    override fun createIntent(context: Context, input: Unit): Intent {
        val mimeTypes = when {
            mimeType.isNullOrBlank() -> arrayOf("image/*", "video/*")
            else -> arrayOf(mimeType)
        }
        val typeValue = if (mimeTypes.size == 1) mimeTypes[0] else "*/*"

        GalleryPickerProviders.forEach { provider ->
            val component = ComponentName(provider.packageName, provider.activityName)
            val exists = runCatching {
                context.packageManager.getActivityInfo(component, 0)
            }.isSuccess
            if (exists) {
                return Intent(provider.action).apply {
                    this.component = component
                    // 混合类型（图片 + 视频）只能用 */* 并配合 EXTRA_MIME_TYPES
                    type = typeValue
                    putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }

        // 全都不存在 → 官方 Photo Picker（多选）
        return Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            type = typeValue
            putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
            putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 100)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val out = mutableListOf<Uri>()
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { out.add(it) }
            }
        }
        intent.data?.let { if (!out.contains(it)) out.add(it) }
        return out.distinct()
    }
}
