package com.ashcrest.omni.feature.transfer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Image
import top.yukonga.miuix.kmp.icon.symbol.Video
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 「媒体」类型选择 BottomSheet：先选图片还是视频，再启动对应单类型 MIME 的厂商图库多选。
 *
 * ## 为什么不让图库同时选图片和视频
 *
 * 之前用 type 通配 + `EXTRA_MIME_TYPES`（image 与 video 通配）想一次选两种媒体，
 * 但部分 ROM 的厂商图库（如 MIUI `PickGalleryActivity`）在这种混合类型下**只展示图片**，
 * 根本选不到视频。拆成 image / video 两个**单类型 MIME** 的厂商图库多选后，
 * 图片和视频都能多选，也都保留厂商图库的相册分类（不是系统 Photo Picker 的壳）。
 */
@Composable
fun TransferMediaTypeSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    backdrop: Backdrop?,
    onPickImages: () -> Unit,
    onPickVideos: () -> Unit,
) {
    GlassBottomSheet(
        onDismissRequest = onDismiss,
        show = show,
        backdrop = backdrop,
        title = "选择媒体",
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                MediaTypeRow(
                    label = "图片",
                    icon = remember { MiuixIcons.Symbol.Image.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickImages,
                )
                MediaTypeRow(
                    label = "视频",
                    icon = remember { MiuixIcons.Symbol.Video.toImageVector(defaultSize = 24.dp) },
                    onClick = onPickVideos,
                )
            }
        }
    }
}

@Composable
private fun MediaTypeRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    BasicComponent(
        title = label,
        startAction = {
            Icon(imageVector = icon, contentDescription = null)
        },
        onClick = onClick,
    )
}
