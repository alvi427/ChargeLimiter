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
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.Executors

class ChargeService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private var suspended = false
    private var plugged = false
    private var looping = false
    private var lastIntent: Intent? = null
    private var lastText = ""
    private var wl: PowerManager.WakeLock? = null

    @Volatile private var limiting = false
    @Volatile private var origUa = DEFAULT_UA

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            handle(i)
        }
    }

    // Runs once a second while charging with the speed limit on.
    // The firmware keeps resetting the current, so we lower it again each time.
    private val tick = object : Runnable {
        override fun run() {
            val p = prefs()
            if (!p.getBoolean("speed_enabled", false) || !plugged) {
                stopLoop()
                worker.execute { restoreCurrent() }
                return
            }
            val target = minOf(p.getInt("speed_ma", 1500) * 1000, origUa)
            limiting = true
            // Only ever lowers the value, never raises it.
            // Uses shell builtins only (no process is forked per tick).
            worker.execute {
                Root.exec(
                    "read v < ${Root.CURRENT}; " +
                        "[ \"\$v\" -gt $target ] && echo $target > ${Root.CURRENT}"
                )
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun prefs(): SharedPreferences = getSharedPreferences("cfg", MODE_PRIVATE)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // settings may have changed, so re-apply them right away
        lastIntent?.let { handle(it) }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH, "Charge Limit", NotificationManager.IMPORTANCE_LOW)
        )
        val n = build("Starting...")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        val pkg = packageName
        worker.execute {
            Root.exec("dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1")
            // remember the firmware's normal charge current (highest value ever seen)
            val v = Root.cat(Root.CURRENT)?.toIntOrNull() ?: 0
            val o = maxOf(v, prefs().getInt("orig_ua", 0))
            if (o > 0) {
                origUa = o
                prefs().edit().putInt("orig_ua", o).apply()
            }
        }
        registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { handle(it) }
    }

    private fun handle(i: Intent) {
        lastIntent = i
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val pct = level * 100 / scale
        plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

        val p = prefs()
        val limitOn = p.getBoolean("enabled", false)
        val speedOn = p.getBoolean("speed_enabled", false)
        if (p.getBoolean("track_temp", false)) {
            TempStats.update(p, i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0), plugged)
        }
        var text = "$pct%"

        if (limitOn) {
            val limit = p.getInt("limit", 80)
            val resume = p.getInt("resume", 70)
            if (pct >= limit) suspended = true
            else if (pct <= resume) suspended = false
            val v = if (suspended) 1 else 0
            worker.execute { Root.exec("echo $v > ${Root.NODE}") }
            text += if (suspended) " - charging stopped (limit $limit%)"
            else " - charging on (limit $limit%)"
        } else if (suspended) {
            suspended = false
            worker.execute { Root.exec("echo 0 > ${Root.NODE}") }
        }

        if (speedOn) text += " | max ${p.getInt("speed_ma", 1500)} mA"

        if (speedOn && plugged && !looping) startLoop()

        if (text != lastText) {
            lastText = text
            getSystemService(NotificationManager::class.java).notify(1, build(text))
        }
    }

    private fun startLoop() {
        looping = true
        if (wl == null) {
            wl = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "chargelimiter:speed")
                .apply { setReferenceCounted(false) }
        }
        // keeps the CPU running with the screen off, so the loop never pauses
        wl?.acquire()
        handler.post(tick)
    }

    private fun stopLoop() {
        looping = false
        wl?.let { if (it.isHeld) it.release() }
    }

    private fun restoreCurrent() {
        if (limiting) {
            Root.exec("echo $origUa > ${Root.CURRENT}")
            limiting = false
        }
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CH)
            .setContentTitle("Charge Limiter")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        stopLoop()
        try {
            unregisterReceiver(rx)
        } catch (_: Exception) {
        }
        // Restore normal charging when the service stops
        worker.execute {
            Root.exec("echo 0 > ${Root.NODE}")
            restoreCurrent()
            Root.close()
        }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val CH = "charge_limit"
        const val DEFAULT_UA = 3480000
        const val TICK_MS = 1000L
    }
}
