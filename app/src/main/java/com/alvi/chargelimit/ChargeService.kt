package com.alvi.chargelimit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import java.util.concurrent.Executors

class ChargeService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private var suspended = false

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            handle(i)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "চার্জ লিমিট", NotificationManager.IMPORTANCE_LOW)
        )
        val n = build("শুরু হচ্ছে...")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        val pkg = packageName
        worker.execute { Root.exec("dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1") }
        registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { handle(it) }
    }

    private fun handle(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val pct = level * 100 / scale

        val p = getSharedPreferences("cfg", MODE_PRIVATE)
        val limit = p.getInt("limit", 80)
        val resume = p.getInt("resume", 70)

        if (pct >= limit) suspended = true
        else if (pct <= resume) suspended = false

        val v = if (suspended) 1 else 0
        worker.execute { Root.exec("echo $v > ${Root.NODE}") }

        val text = if (suspended) "$pct% - চার্জ বন্ধ (লিমিট $limit%)"
        else "$pct% - চার্জ চালু (লিমিট $limit%)"
        getSystemService(NotificationManager::class.java).notify(1, build(text))
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CH)
            .setContentTitle("চার্জ লিমিটার")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(rx)
        } catch (_: Exception) {
        }
        // সার্ভিস বন্ধ হলে চার্জিং আবার চালু করে দেওয়া হয়
        worker.execute {
            Root.exec("echo 0 > ${Root.NODE}")
            Root.close()
        }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val CH = "charge_limit"
    }
}
