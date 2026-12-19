package com.ashcrest.omni.core.downloader.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ashcrest.omni.core.common.result.ignoreFailure
import com.ashcrest.omni.core.downloader.DownloadManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 下载前台服务。
 *
 * ## 为什么必须存在
 *
 * 下载是长时任务。没有前台服务撑腰，进程进后台会被系统降权，
 * 随时可能被杀 —— 用户看到的是「下载莫名其妙停了」。
 *
 * ## `dataSync` 类型
 *
 * Android 14+ 强制声明前台服务类型。下载属于 `dataSync`：
 * 传输用户主动请求的数据。必须同时申请
 * `FOREGROUND_SERVICE_DATA_SYNC` 权限。
 *
 * ## 一个必须诚实说明的限制
 *
 * 用户「强行停止」应用后，**静态广播会被系统冻结**，
 * [BootResumeReceiver] 收不到任何事件，直到用户再次手动打开应用。
 * 这是 Android 的硬性设计，无法绕过。
 *
 * 因此恢复逻辑有**两条路径**：广播（系统侧触发）+ `OmniApp.onCreate`
 * ，后者总能兜住。
 */
@AndroidEntryPoint
class DownloadForegroundService : Service() {

    @Inject
    lateinit var downloadManager: DownloadManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        enterForeground(buildIdleNotification())
        startObserving()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                enterForeground(buildIdleNotification())
            }
        }
        // 不粘性：进程被杀后不自动重启，由 Application 侧恢复
        return START_NOT_STICKY
    }

    private fun enterForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * 观察下载进度并更新通知。
     *
     * 节流：进度通知最多 800ms 一次，避免 IPC 造成的全局掉帧。
     * 状态变化（完成/失败）立刻推送。
     */
    private fun startObserving() {
        observeJob = scope.launch {
            var lastNotify = 0L

            downloadManager.observeActive().collectLatest { tasks ->
                val now = System.currentTimeMillis()

                if (tasks.isEmpty()) {
                    // 空闲：显示结果并准备退出
                    val finished = downloadManager.observeAll()
                    notify(NOTIFICATION_ID, buildIdleNotification())
                    return@collectLatest
                }

                if (now - lastNotify < NOTIFY_INTERVAL_MS) return@collectLatest
                lastNotify = now

                val total = tasks.size
                val progressMap = downloadManager.observeProgress().value
                val aggregate = tasks.sumOf { task ->
                    progressMap[task.taskKey]?.downloaded ?: task.downloadedBytes
                }
                val totalBytes = tasks.sumOf { task ->
                    progressMap[task.taskKey]?.total ?: task.totalBytes
                }
                val speed = progressMap.values.sumOf { it.speed }
                // 标题优先显示文件名；
                // 多任务时退回「正在下载 N 个任务」，避免标题过长被截断成省略号。
                val title = if (total == 1) {
                    tasks.first().fileName.substringAfterLast('/').ifBlank { "正在下载" }
                } else {
                    "正在下载"
                }

                notify(
                    NOTIFICATION_ID,
                    buildProgressNotification(total, aggregate, totalBytes, speed, title),
                )
            }
        }
    }

    private fun buildIdleNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Omni 下载")
            .setContentText("正在准备下载…")
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    private fun buildProgressNotification(
        taskCount: Int,
        downloaded: Long,
        total: Long,
        speed: Long,
        title: String,
    ): Notification {
        val fraction = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
        val percent = (fraction * 100).toInt()

        val text = buildString {
            append("$taskCount 个任务")
            if (total > 0) {
                append(" · ")
                append(com.ashcrest.omni.core.common.text.Formats.bytes(downloaded))
                append(" / ")
                append(com.ashcrest.omni.core.common.text.Formats.bytes(total))
            }
            if (speed > 0) {
                append(" · ")
                append(com.ashcrest.omni.core.common.text.Formats.speed(speed))
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "停止", stopPendingIntent())
            .build()
    }

    private fun stopPendingIntent(): PendingIntent {
        val intent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        return PendingIntent.getService(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notify(id: Int, notification: Notification) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(id, notification)
        }.onFailure { Timber.w(it, "通知更新失败") }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "下载进度",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示下载进度与速度"
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        observeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "omni_download_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.ashcrest.omni.action.STOP_DOWNLOAD"

        /** 通知更新节流 */
        private const val NOTIFY_INTERVAL_MS = 800L

        /**
         * 启动服务。
         *
         * 用 `setClassName` 而不是 `Intent(context, Class)`，
         * 避免 `core:downloader` 的公共 API 泄漏 service 实现细节。
         */
        fun start(context: Context) {
            val intent = Intent().apply {
                setClassName(
                    context,
                    DownloadForegroundService::class.java.name,
                )
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { Timber.w(it, "启动下载前台服务失败") }
        }

        /** 停止服务 */
        fun stop(context: Context) {
            val intent = Intent().apply {
                setClassName(context, DownloadForegroundService::class.java.name)
                action = ACTION_STOP
            }
            ignoreFailure { context.startService(intent) }
        }
    }
}
