package com.powerguard.app

import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.net.InetAddress
import java.util.concurrent.Executors

class MonitorService : Service() {
    companion object {
        const val ACTION_START = "com.powerguard.START"
        const val ACTION_MUTE = "com.powerguard.MUTE"
        const val ACTION_TEST = "com.powerguard.TEST"
        private const val CHANNEL = "powerguard_monitor"
        private const val NOTIFICATION_ID = 41
    }
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var failures = 0
    private var alarmActive = false
    private var muted = false
    private var tone: ToneGenerator? = null
    private var lastState: Boolean? = null
    private var toneStep = 0
    private var monitoring = false

    private val alarmLoop = object : Runnable {
        override fun run() {
            if (!alarmActive || muted) return
            val style = getSharedPreferences("powerguard", MODE_PRIVATE).getInt("siren", 0)
            try {
                when (style) {
                    0 -> { tone?.startTone(if (toneStep % 2 == 0) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_SUP_ERROR, 650); handler.postDelayed(this, 700) }
                    1 -> { tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1800); handler.postDelayed(this, 1900) }
                    2 -> { tone?.startTone(if (toneStep % 2 == 0) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_SUP_ERROR, 220); handler.postDelayed(this, 300) }
                    3 -> { tone?.startTone(if (toneStep % 2 == 0) ToneGenerator.TONE_CDMA_ABBR_ALERT else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 320); handler.postDelayed(this, 380) }
                    else -> { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 650); handler.postDelayed(this, 900) }
                }
            } catch (_: Exception) { handler.postDelayed(this, 1000) }
            toneStep++
        }
    }

    private val checkTask = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("powerguard", MODE_PRIVATE)
            val host = prefs.getString("host", "") ?: ""
            val port = prefs.getInt("port", 80)
            executor.execute {
                val ok = checkDevice(host, port)
                handler.post {
                    if (ok) {
                        failures = 0
                        if (lastState == false) sendEvent("Power/device connection restored")
                        if (alarmActive) stopAlarm()
                    } else {
                        failures++
                        if (failures == 3) {
                            sendEvent("Device unreachable: $host:$port")
                            startAlarm()
                        }
                    }
                    lastState = ok
                    updateNotification(if (ok) "Connected: $host:$port" else "Connection failures: $failures")
                    handler.postDelayed(this, 5000)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification("Starting monitor"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_MUTE -> { muted = true; stopAlarm(); sendEvent("Siren muted; monitoring continues") }
            ACTION_START -> {
                monitoring = true
                failures = 0
                muted = false
                handler.removeCallbacks(checkTask)
                handler.post(checkTask)
            }
            ACTION_TEST -> {
                muted = false
                startAlarm()
                handler.postDelayed({ stopAlarm(); if (!monitoring) stopSelf() }, 5000)
            }
        }
        return START_STICKY
    }

    private fun checkDevice(host: String, port: Int): Boolean {
        if (host.isBlank()) return false
        try { if (InetAddress.getByName(host).isReachable(1500)) return true } catch (_: Exception) {}
        return try { Socket().use { it.connect(InetSocketAddress(host, port), 2000); true } } catch (_: Exception) { false }
    }

    private fun startAlarm() {
        if (alarmActive || muted) return
        alarmActive = true
        toneStep = 0
        try { tone = ToneGenerator(AudioManager.STREAM_ALARM, 100) } catch (_: Exception) { tone = null }
        handler.removeCallbacks(alarmLoop)
        alarmLoop.run()
    }

    private fun stopAlarm() {
        alarmActive = false
        handler.removeCallbacks(alarmLoop)
        try { tone?.stopTone(); tone?.release() } catch (_: Exception) {}
        tone = null
    }

    private fun sendEvent(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify((System.currentTimeMillis() % 100000).toInt(), notification(message))
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_alert)
        .setContentTitle("PowerGuard")
        .setContentText(text)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "PowerGuard monitoring", NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopAlarm()
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
