package com.alvi.chargelimit

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var info: TextView
    private lateinit var tempView: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var lastIntent: Intent? = null
    private var cycles = "..."

    private val RED = Color.parseColor("#E53935")
    private val CARD = Color.parseColor("#161616")
    private val GRAY = Color.parseColor("#B0B0B0")

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            show(i)
            // the service saves the new stats a moment later
            ui.postDelayed({ showTemp() }, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(24))
            setBackgroundColor(Color.BLACK)
        }

        root.addView(label("CHARGE LIMITER", 26f, RED).apply { typeface = Typeface.DEFAULT_BOLD })
        root.addView(label("Root battery charge control", 13f, GRAY))

        info = label("", 17f).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = bg(CARD, RED, 16)
            setLineSpacing(0f, 1.25f)
        }
        root.addView(info, lp(top = 20))

        val limitLabel = label("", 16f)
        val limitBar = seek(prefs.getInt("limit", 80) - OFF)
        val resumeLabel = label("", 16f)
        val resumeBar = seek(prefs.getInt("resume", 70) - OFF)

        fun refresh() {
            limitLabel.text = "Stop charging at: ${prefs.getInt("limit", 80)}%"
            resumeLabel.text = "Resume charging at: ${prefs.getInt("resume", 70)}%"
        }

        limitBar.setOnSeekBarChangeListener(listener { v ->
            val lim = maxOf(v, OFF + 1)
            val e = prefs.edit().putInt("limit", lim)
            if (prefs.getInt("resume", 70) >= lim) {
                e.putInt("resume", lim - 1)
                resumeBar.progress = lim - 1 - OFF
            }
            e.apply()
            refresh()
        })
        resumeBar.setOnSeekBarChangeListener(listener { v ->
            val r = minOf(v, prefs.getInt("limit", 80) - 1)
            prefs.edit().putInt("resume", r).apply()
            refresh()
        })
        refresh()

        root.addView(limitLabel, lp(top = 22))
        root.addView(limitBar)
        root.addView(resumeLabel, lp(top = 10))
        root.addView(resumeBar)

        root.addView(themedSwitch("Enable charge limit", "enabled"), lp(top = 22))

        val speedLabel = label("", 16f)
        val speedBar = seek(0).apply {
            max = SMAX
            progress = (prefs.getInt("speed_ma", 1500) - SPEED_MIN) / 100
        }
        fun refreshSpeed() {
            speedLabel.text = "Max charge current: ${prefs.getInt("speed_ma", 1500)} mA"
        }
        speedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) {
                    prefs.edit().putInt("speed_ma", SPEED_MIN + p * 100).apply()
                    refreshSpeed()
                }
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        refreshSpeed()

        root.addView(label("Charging speed", 20f, RED).apply { typeface = Typeface.DEFAULT_BOLD }, lp(top = 28))
        root.addView(
            label(
                "Lower current = slower, gentler charging. The firmware keeps resetting it, " +
                    "so while charging the app rewrites it every second and keeps the CPU awake.",
                12f, GRAY
            )
        )
        root.addView(speedLabel, lp(top = 12))
        root.addView(speedBar)
        root.addView(themedSwitch("Enable speed limit", "speed_enabled"), lp(top = 12))

        root.addView(label("Temperature", 20f, RED).apply { typeface = Typeface.DEFAULT_BOLD }, lp(top = 28))
        root.addView(
            label(
                "Min, average and max cover the current charging session and reset when you plug in. " +
                    "Turn tracking on to record them in the background.",
                12f, GRAY
            )
        )
        tempView = label("", 17f).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = bg(CARD, RED, 16)
            setLineSpacing(0f, 1.25f)
        }
        root.addView(tempView, lp(top = 12))
        root.addView(themedSwitch("Track temperature while charging", "track_temp"), lp(top = 12))
        root.addView(button("Reset temperature stats", false) {
            TempStats.reset(prefs)
            showTemp()
        }, lp(top = 8))

        root.addView(button("Test: stop charging", true) { test(1) }, lp(top = 22))
        root.addView(button("Test: resume charging", true) { test(0) }, lp(top = 10))
        root.addView(button("Developer Info", false) { showDev() }, lp(top = 22))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(root)
        })
    }

    // ---------- UI helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun bg(fill: Int, stroke: Int?, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun label(t: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
    }

    private fun button(t: String, filled: Boolean, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = if (filled) bg(RED, null, 12) else bg(Color.BLACK, RED, 12)
        setOnClickListener { f() }
    }

    private fun seek(progress: Int) = SeekBar(this).apply {
        max = MAXP
        this.progress = progress
        progressTintList = ColorStateList.valueOf(RED)
        thumbTintList = ColorStateList.valueOf(RED)
        progressBackgroundTintList = ColorStateList.valueOf(Color.DKGRAY)
    }

    private fun listener(f: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
            if (fromUser) f(p + OFF)
        }
        override fun onStartTrackingTouch(s: SeekBar) {}
        override fun onStopTrackingTouch(s: SeekBar) {}
    }

    private fun themedSwitch(title: String, key: String): Switch {
        val on = intArrayOf(android.R.attr.state_checked)
        val off = intArrayOf()
        return Switch(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.WHITE)
            thumbTintList = ColorStateList(arrayOf(on, off), intArrayOf(RED, GRAY))
            trackTintList = ColorStateList(
                arrayOf(on, off),
                intArrayOf(Color.parseColor("#66E53935"), Color.parseColor("#44FFFFFF"))
            )
            isChecked = prefs.getBoolean(key, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(key, checked).apply()
                syncService()
            }
        }
    }

    private fun syncService() {
        val svc = Intent(this, ChargeService::class.java)
        if (prefs.getBoolean("enabled", false) || prefs.getBoolean("speed_enabled", false) ||
            prefs.getBoolean("track_temp", false)
        ) {
            startForegroundService(svc)
        } else {
            stopService(svc)
        }
    }

    // ---------- actions ----------

    private fun test(v: Int) {
        io.execute {
            val ok = Root.exec("echo $v > ${Root.NODE}")
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) "Command sent" else "Root not available",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open this", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDev() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(16))
            background = bg(Color.BLACK, RED, 20)
        }
        box.addView(label("Developer Info", 22f, RED).apply { typeface = Typeface.DEFAULT_BOLD })

        box.addView(label("Name", 12f, GRAY), lp(top = 18))
        box.addView(label("ALVI", 18f))

        box.addView(label("GitHub", 12f, GRAY), lp(top = 14))
        box.addView(label("github.com/alvi427", 16f, RED).apply {
            setOnClickListener { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/alvi427"))) }
        })

        box.addView(label("Email", 12f, GRAY), lp(top = 14))
        box.addView(label("mail.with.alvi@gmail.com", 16f, RED).apply {
            setOnClickListener {
                open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:mail.with.alvi@gmail.com")))
            }
        })

        val d = AlertDialog.Builder(this).setView(box).create()
        box.addView(button("Close", true) { d.dismiss() }, lp(top = 22))
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
    }

    // ---------- battery info ----------

    private fun loadCycles() {
        io.execute {
            var c = Root.cat(Root.CYCLE)
            if (c == null && Build.VERSION.SDK_INT >= 34) {
                val n = lastIntent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
                if (n > 0) c = n.toString()
            }
            cycles = c ?: "N/A"
            runOnUiThread { lastIntent?.let { show(it) } }
        }
    }

    private fun fmt(v: Double) = String.format("%.1f °C", v)

    private fun showTemp() {
        val cur = lastIntent?.let { fmt(it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0) } ?: "-"
        val cnt = prefs.getInt("t_cnt", 0)
        val mn = if (cnt > 0) fmt(prefs.getInt("t_min", 0) / 10.0) else "-"
        val mx = if (cnt > 0) fmt(prefs.getInt("t_max", 0) / 10.0) else "-"
        val avg = if (cnt > 0) fmt(prefs.getLong("t_sum", 0L).toDouble() / cnt / 10.0) else "-"
        tempView.text = "Current: $cur\nMinimum: $mn\nAverage: $avg\nMaximum: $mx"
    }

    private fun show(i: Intent) {
        lastIntent = i
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val st = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            else -> "Unknown"
        }
        info.text = "Battery: ${level * 100 / scale}%\n" +
            "Status: $st\n" +
            "Cycle count: $cycles"
        showTemp()
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { show(it) }
        loadCycles()
    }

    override fun onPause() {
        ui.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(rx)
        } catch (_: Exception) {
        }
        super.onPause()
    }

    companion object {
        const val OFF = 20
        const val MAXP = 80
        const val SPEED_MIN = 500
        const val SMAX = 30
    }
}
