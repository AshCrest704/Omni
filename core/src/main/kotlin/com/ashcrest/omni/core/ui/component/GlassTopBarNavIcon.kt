package com.ashcrest.omni.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 多选页顶栏左侧的返回/取消选择按钮。
 *
 * 普通态显示 ChevronBackward（返回上一级），多选态显示 Close1（退出多选）。
 * 动画交给 [TopBarStateContent]：它保留玻璃阴影绘制空间，避免缩放时阴影被裁成方块。
 * 按钮本体统一走 [TopBarIconButton]（与右上角图标按钮同一元素）。
 */
@Composable
fun GlassTopBarNavIcon(
    selectionMode: Boolean,
    onBack: () -> Unit,
    onExitSelection: () -> Unit,
    label: String,
) {
    TopBarStateContent(
        state = selectionMode,
        contentAlignment = Alignment.CenterStart,
        label = label,
    ) { raw ->
        val inSelection = raw == true
        TopBarIconButton(
            icon = remember(inSelection) {
                (if (inSelection) MiuixIcons.Symbol.Close1 else MiuixIcons.Symbol.ChevronBackward)
                    .toImageVector(defaultSize = 28.dp)
            },
            contentDescription = if (inSelection) "取消选择" else "返回",
            onClick = { if (inSelection) onExitSelection() else onBack() },
        )
    }
}
