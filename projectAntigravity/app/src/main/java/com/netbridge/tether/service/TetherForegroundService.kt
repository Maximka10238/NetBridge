package com.netbridge.tether.service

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.netbridge.tether.MainActivity
import com.netbridge.tether.R
import com.netbridge.tether.model.TetherMode
import com.netbridge.tether.model.TetherRepository
import com.netbridge.tether.proxy.ProxyServer
import com.netbridge.tether.wifi.WifiDirectManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class TetherForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.netbridge.tether.START"
        const val ACTION_STOP = "com.netbridge.tether.STOP"
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_PORT = "extra_port"

        private const val CHANNEL_ID = "netbridge_tether_channel"
        private const val NOTIFICATION_ID = 1001
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var statsJob: Job? = null
    private var proxyServer: ProxyServer? = null
    private var wifiDirectManager: WifiDirectManager? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        wifiDirectManager = WifiDirectManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTethering()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val modeName = intent?.getStringExtra(EXTRA_MODE) ?: TetherMode.WIFI_DIRECT.name
                val mode = runCatching { TetherMode.valueOf(modeName) }.getOrDefault(TetherMode.WIFI_DIRECT)
                val port = intent?.getIntExtra(EXTRA_PORT, 8080) ?: 8080
                startTethering(mode, port)
            }
        }
        return START_STICKY
    }

    private fun startTethering(mode: TetherMode, port: Int) {
        if (TetherRepository.state.value.isRunning) return

        TetherRepository.update {
            it.copy(
                isStarting = true,
                mode = mode,
                proxyPort = port,
                errorMessage = null,
                bytesReceived = 0L,
                bytesSent = 0L,
                downloadSpeedBps = 0L,
                uploadSpeedBps = 0L,
                elapsedSeconds = 0L
            )
        }

        val notification = buildNotification("Запуск прокси-сервера...", "Порт $port")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireWakeLock()

        try {
            proxyServer?.stop()
            proxyServer = ProxyServer(port).also { it.start() }
        } catch (e: Exception) {
            TetherRepository.update {
                it.copy(
                    isRunning = false,
                    isStarting = false,
                    errorMessage = "Не удалось открыть порт $port: ${e.message}"
                )
            }
            stopSelf()
            return
        }

        if (mode == TetherMode.WIFI_DIRECT) {
            wifiDirectManager?.startGroup(
                onSuccess = { ssid, password, ip ->
                    TetherRepository.update {
                        it.copy(
                            isRunning = true,
                            isStarting = false,
                            wifiDirectSsid = ssid,
                            wifiDirectPassword = password,
                            wifiDirectIp = ip
                        )
                    }
                    startStatsLoop()
                },
                onError = { error ->
                    // Keep proxy running even if Wi-Fi Direct fails, or report error clearly
                    TetherRepository.update {
                        it.copy(
                            isRunning = true,
                            isStarting = false,
                            wifiDirectSsid = null,
                            wifiDirectPassword = null,
                            errorMessage = error
                        )
                    }
                    startStatsLoop()
                }
            )
        } else {
            TetherRepository.update {
                it.copy(
                    isRunning = true,
                    isStarting = false,
                    wifiDirectSsid = null,
                    wifiDirectPassword = null
                )
            }
            startStatsLoop()
        }
    }

    private fun startStatsLoop() {
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            var prevRx = 0L
            var prevTx = 0L
            var elapsed = 0L
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            while (isActive) {
                delay(1000L)
                elapsed += 1L
                val server = proxyServer ?: break
                val rx = server.bytesReceived.get()
                val tx = server.bytesSent.get()
                val rxSpeed = (rx - prevRx).coerceAtLeast(0L)
                val txSpeed = (tx - prevTx).coerceAtLeast(0L)
                prevRx = rx
                prevTx = tx

                val active = server.activeConnections.get()
                TetherRepository.update {
                    it.copy(
                        bytesReceived = rx,
                        bytesSent = tx,
                        downloadSpeedBps = rxSpeed,
                        uploadSpeedBps = txSpeed,
                        activeConnections = active,
                        elapsedSeconds = elapsed
                    )
                }

                val modeLabel = if (TetherRepository.state.value.mode == TetherMode.WIFI_DIRECT) {
                    "Wi-Fi Direct"
                } else {
                    "USB (ADB)"
                }
                val title = "NetBridge активен • $modeLabel"
                val content = "↓ ${formatBytes(rxSpeed)}/с  ↑ ${formatBytes(txSpeed)}/с  • Всего: ${formatBytes(rx + tx)}"
                nm.notify(NOTIFICATION_ID, buildNotification(title, content))
            }
        }
    }

    private fun stopTethering() {
        statsJob?.cancel()
        statsJob = null
        proxyServer?.stop()
        proxyServer = null
        wifiDirectManager?.stopGroup()
        releaseWakeLock()

        TetherRepository.update {
            it.copy(
                isRunning = false,
                isStarting = false,
                downloadSpeedBps = 0L,
                uploadSpeedBps = 0L,
                activeConnections = 0
            )
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NetBridge::ProxyWakeLock").apply {
            acquire(12 * 60 * 60 * 1000L) // 12 hours max per session lock, renewed if needed
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Раздача интернета NetBridge",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Показывает статус и скорость работы прокси-сервера"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TetherForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stopPending)
            .build()
    }

    override fun onDestroy() {
        stopTethering()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes Б"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f КБ", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.2f МБ", mb)
        val gb = mb / 1024.0
        return String.format("%.2f ГБ", gb)
    }
}
