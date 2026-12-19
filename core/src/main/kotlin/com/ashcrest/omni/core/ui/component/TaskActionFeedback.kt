package com.ashcrest.omni.core.ui.component

import android.content.Context
import android.widget.Toast

/** 批量删除后的统一提示文案。 */
fun showDeleteResult(context: Context, count: Int) {
    Toast.makeText(
        context,
        if (count > 0) "已删除 $count 个任务" else "删除失败",
        Toast.LENGTH_SHORT,
    ).show()
}

/** 重命名后的统一提示文案。 */
fun showRenameResult(context: Context, success: Boolean) {
    Toast.makeText(
        context,
        if (success) "已重命名" else "重命名失败",
        Toast.LENGTH_SHORT,
    ).show()
}
