package com.ashcrest.omni.feature.transfer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 二维码图标。
 *
 * miuix-icons-symbol 0.9.5-rc06 中没有 QrCode 符号（只有 Scan / AiScan），
 * 这里按 Material 的 QrCode 造型手绘一份（三个定位角 + 右下散点），
 * 避免为了一个图标引入整包 material-icons-extended。
 */
internal val QrCodeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "QrCode",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 三个定位角：外框 + 挖空
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
            moveTo(3f, 3f); lineTo(11f, 3f); lineTo(11f, 11f); lineTo(3f, 11f); close()
            moveTo(5f, 5f); lineTo(5f, 9f); lineTo(9f, 9f); lineTo(9f, 5f); close()
            moveTo(13f, 3f); lineTo(21f, 3f); lineTo(21f, 11f); lineTo(13f, 11f); close()
            moveTo(15f, 5f); lineTo(15f, 9f); lineTo(19f, 9f); lineTo(19f, 5f); close()
            moveTo(3f, 13f); lineTo(11f, 13f); lineTo(11f, 21f); lineTo(3f, 21f); close()
            moveTo(5f, 15f); lineTo(5f, 19f); lineTo(9f, 19f); lineTo(9f, 15f); close()
        }
        path(fill = SolidColor(Color.Black)) {
            // 定位角中心
            moveTo(6f, 6f); lineTo(8f, 6f); lineTo(8f, 8f); lineTo(6f, 8f); close()
            moveTo(16f, 6f); lineTo(18f, 6f); lineTo(18f, 8f); lineTo(16f, 8f); close()
            moveTo(6f, 16f); lineTo(8f, 16f); lineTo(8f, 18f); lineTo(6f, 18f); close()
            // 右下散点
            moveTo(13f, 13f); lineTo(15f, 13f); lineTo(15f, 15f); lineTo(13f, 15f); close()
            moveTo(17f, 13f); lineTo(19f, 13f); lineTo(19f, 15f); lineTo(17f, 15f); close()
            moveTo(13f, 17f); lineTo(15f, 17f); lineTo(15f, 19f); lineTo(13f, 19f); close()
            moveTo(18f, 17f); lineTo(20f, 17f); lineTo(20f, 19f); lineTo(18f, 19f); close()
            moveTo(16f, 19f); lineTo(18f, 19f); lineTo(18f, 21f); lineTo(16f, 21f); close()
        }
    }.build()
}
