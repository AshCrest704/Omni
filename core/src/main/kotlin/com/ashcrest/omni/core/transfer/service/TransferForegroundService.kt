package com.ashcrest.omni.core.transfer.service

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
import com.ashcrest.omni.core.common.native.OmniNative
import com.ashcrest.omni.core.transfer.TransferRepository
import com.ashcrest.omni.core.transfer.TransferSessionState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 文件传输接收的前台服务。
 *
 * ## 为什么必须存在（文档 1.3 / 交付标准）
 *
 * 接收是长连接长任务。没有前台服务时，进程一退到后台就会被系统按缓存进程回收，
 * 对方看到的是「连接莫名中断」。前台服务 + 常驻通知把它抬成可见的前台任务。
 *
 * ## 诚实说明的限制
 *
 * 用户「强行停止」应用后，Android 会冻结进程且不发任何广播，
 * 此时**无法继续接收**。恢复要等用户重新打开应用。这是平台约束，不是实现缺陷。
 *
 * ## 服务类型
 *
 * `dataSync`（同下载服务）：传输用户主动发起的数据。
 * Android 14+ 需要 `FOREGROUND_SERVICE_DATA_SYNC` 权限 + 类型声明。
 */
@AndroidEntryPoint
class TransferForegroundService : Service() {

    @Inject
    lateinit var repository: TransferRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var receiveJob: Job? = null
    private var progressJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        enterForeground(buildIdleNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopReceive()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT)
                val allowOverwrite = intent.getBooleanExtra(EXTRA_ALLOW_OVERWRITE, false)
                startReceive(port, allowOverwrite)
                return START_NOT_STICKY
            }

            else -> enterForeground(buildIdleNotification())
        }
        return START_NOT_STICKY
    }

    private fun startReceive(port: Int, allowOverwrite: Boolean) {
        if (receiveJob?.isActive == true) return
        TransferSessionState.reset()
        TransferSessionState.start(port)
        enterForeground(buildProgressNotification("等待连接…", 0f))

        receiveJob = scope.launch {
            // 进度轮询：原生侧是全局原子量，500ms 足够；通知更新节流在同一条路径上
            progressJob = launch {
                while (true) {
                    val snap = OmniNative.transferProgress().split("|")
                    if (snap.size >= 3) {
                        val bytes = snap[1].toLongOrNull() ?: 0L
                        val total = snap[2].toLongOrNull() ?: 0L
                        val phase = when (snap[0]) {
                            "connecting" -> "连接中…"
                            "waiting" -> "等待对方确认…"
                            "transferring" -> "传输中"
                            "verifying" -> "校验中…"
                            else -> "等待连接…"
                        }
                        val frac = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
                        TransferSessionState.updateProgress(frac, phase)
                        notify(buildProgressNotification(phase, frac))
                    }
                    delay(500)
                }
            }

            runCatching { repository.serveMany(port, deviceName = DEVICE_NAME, allowOverwrite = allowOverwrite) }
                .onSuccess { files ->
                    files.forEach { f ->
                        TransferSessionState.addReceived(
                            TransferSessionState.Result(f.fileName, f.size, f.sha256, f.uri?.toString()),
                        )
                        repository.recordHistory(
                            direction = "receive",
                            peerFingerprint = "",
                            peerName = "",
                            fileName = f.fileName,
                            size = f.size,
                            sha256 = f.sha256,
                            status = "done",
                        )
                    }
                    TransferSessionState.finish()
                    notify(buildDoneNotification(files.size))
                }
                .onFailure { t ->
                    Timber.e(t, "前台接收失败")
                    TransferSessionState.finish(t.message)
                    notify(buildFailedNotification(t.message ?: "接收失败"))
                }

            progressJob?.cancel()
            progressJob = null
            stopSelf()
        }
    }

    private fun stopReceive() {
        receiveJob?.cancel()
        receiveJob = null
        progressJob?.cancel()
        progressJob = null
        OmniNative.transferCancel()
        TransferSessionState.finish("已停止")
    }

    override fun onDestroy() {
        progressJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 通知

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

    private fun notify(notification: Notification) {
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIFICATION_ID, notification)
        }
    }

    private fun buildIdleNotification(): Notification =
        baseBuilder()
            .setContentTitle("文件传输")
            .setContentText("等待接收…")
            .setOngoing(true)
            .build()

    private fun buildProgressNotification(phase: String, progress: Float): Notification =
        baseBuilder()
            .setContentTitle("正在接收")
            .setContentText(phase)
            .setProgress(100, (progress * 100).toInt(), false)
            .setOngoing(true)
            .build()

    private fun buildDoneNotification(count: Int): Notification =
        baseBuilder()
            .setContentTitle("接收完成")
            .setContentText("已接收 $count 个文件")
            .setOngoing(false)
            .setAutoCancel(true)
            .build()

    private fun buildFailedNotification(reason: String): Notification =
        baseBuilder()
            .setContentTitle("接收失败")
            .setContentText(reason)
            .setOngoing(false)
            .setAutoCancel(true)
            .build()

    private fun baseBuilder(): NotificationCompat.Builder {
        val stopIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "停止", stopPending)
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "文件传输",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "接收文件时的进度与结果"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "omni_transfer"
        private const val NOTIFICATION_ID = 0x0F11
        private const val ACTION_START = "com.ashcrest.omni.transfer.START"
        private const val ACTION_STOP = "com.ashcrest.omni.transfer.STOP"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_ALLOW_OVERWRITE = "allow_overwrite"
        private const val DEFAULT_PORT = 47811
        private const val DEVICE_NAME = "Omni Android"

        /** 启动接收会话（前台服务托管）。 */
        fun startReceive(context: Context, port: Int, allowOverwrite: Boolean) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_ALLOW_OVERWRITE, allowOverwrite)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** 停止接收会话。 */
        fun stopReceive(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
