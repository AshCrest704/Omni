package com.ashcrest.omni.core.downloader

/**
 * 下载并发 / 分片上限与下拉取值。
 *
 * 设置存储、下载调度、设置页 UI 共用同一份常量，避免「UI 能选 6、调度只认 4」
 * 这类上下限漂移。
 */
object DownloadLimits {
    /** 智能模式哨兵值 */
    const val SMART = 0

    /** 无限制模式哨兵值（实际仍受 [MAX_RUNNING_TASKS] 约束） */
    const val UNLIMITED = -1

    /** 用户可指定的最大任务并发数 */
    const val MAX_CONCURRENT_TASKS = 6

    /** 实际同时运行的任务数硬上限（「无限制」也收敛到这里） */
    const val MAX_RUNNING_TASKS = 16

    /** 单文件最大分片数（也是设置页下拉最高档） */
    const val MAX_THREADS_PER_FILE = 16

    /** 设置页「任务并发」下拉的落盘取值 */
    val CONCURRENCY_CHOICES = listOf(SMART, 1, 2, 3, 4, 5, 6, UNLIMITED)

    /** 设置页「单文件分片」下拉的落盘取值 */
    val THREAD_CHOICES = listOf(SMART, 1, 2, 4, 6, 8, MAX_THREADS_PER_FILE)
}
