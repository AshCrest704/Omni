package com.ashcrest.omni.core.ui.component

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 多选 + 重命名/删除弹窗的状态容器。
 *
 * 下载页与转换记录页共用同一套交互：长按进入多选、单选可重命名、批量删除需确认、
 * 返回键按「弹窗 → 多选 → 上一级」顺序处理。两页的差异（任务列表、初始文件名、
 * 删除/重命名动作）由调用方注入。
 *
 * 注意：必须在 `BackInterceptorHost` 之前创建，保持声明顺序与原有返回拦截一致。
 */
class SelectionUiState(
    initialSelectionMode: Boolean = false,
    private val onDelete: (keys: List<String>, deleteLocalFiles: Boolean) -> Unit,
    private val onRename: (key: String, newName: String) -> Unit,
) {
    var selectionMode by mutableStateOf(initialSelectionMode)

    /** key → 是否选中；用 mutableStateMap 保证勾选变化触发重组。 */
    val selectedKeys = mutableStateMapOf<String, Boolean>()

    var deleteDialogOpen by mutableStateOf(false)
    var deleteWithLocalFiles by mutableStateOf(false)

    var renameDialogOpen by mutableStateOf(false)
    var renameTaskKey by mutableStateOf<String?>(null)
    val renameTextState = TextFieldState()

    /** 打开重命名弹窗；[initialName] 返回当前任务的文件名（为空则忽略）。 */
    fun openRenameDialog(initialName: String?) {
        val key = selectedKeys.keys.firstOrNull() ?: return
        if (initialName == null) return
        renameTaskKey = key
        renameTextState.setTextAndPlaceCursorAtEnd(initialName)
        renameDialogOpen = true
    }

    /** 退出多选：清空选中并收起工具栏。 */
    fun exitSelection() {
        selectionMode = false
        selectedKeys.clear()
    }

    /** 打开删除确认弹窗，并重置「同时删除本地文件」开关。 */
    fun requestDelete() {
        deleteWithLocalFiles = false
        deleteDialogOpen = true
    }

    /** 确认删除：取走选中 key、退出多选并调用 [onDelete]。 */
    fun confirmDelete() {
        val keys = selectedKeys.keys.toList()
        deleteDialogOpen = false
        exitSelection()
        onDelete(keys, deleteWithLocalFiles)
    }

    /** 确认重命名：取走 key 与输入值并调用 [onRename]。 */
    fun confirmRename() {
        val key = renameTaskKey
        val newName = renameTextState.text.toString()
        renameDialogOpen = false
        if (key != null) onRename(key, newName)
    }

    /**
     * 返回键处理顺序：先关重命名弹窗 → 再关删除弹窗 → 再退出多选；都没有则返回 false。
     * 登记到外壳的 `BackInterceptorHost`，保证横滑返回与系统返回键走同一条路径。
     */
    fun handleBack(): Boolean = when {
        renameDialogOpen -> { renameDialogOpen = false; true }
        deleteDialogOpen -> { deleteDialogOpen = false; true }
        selectionMode -> { exitSelection(); true }
        else -> false
    }
}

/** 记住一份 [SelectionUiState]。 */
@Composable
fun rememberSelectionUiState(
    onDelete: (keys: List<String>, deleteLocalFiles: Boolean) -> Unit,
    onRename: (key: String, newName: String) -> Unit,
): SelectionUiState = remember {
    SelectionUiState(onDelete = onDelete, onRename = onRename)
}
