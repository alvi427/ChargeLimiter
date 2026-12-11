package com.alvi.chargelimit

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var info: TextView

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            show(i)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        info = TextView(this).apply { textSize = 18f }
        root.addView(info)

        val limitLabel = TextView(this).apply { textSize = 16f; setPadding(0, pad, 0, 0) }
        val limitBar = SeekBar(this).apply { max = MAXP; progress = prefs.getInt("limit", 80) - OFF }
        val resumeLabel = TextView(this).apply { textSize = 16f; setPadding(0, pad, 0, 0) }
        val resumeBar = SeekBar(this).apply { max = MAXP; progress = prefs.getInt("resume", 70) - OFF }

        fun refresh() {
            limitLabel.text = "চার্জ বন্ধ হবে: ${prefs.getInt("limit", 80)}%"
            resumeLabel.text = "আবার চালু হবে: ${prefs.getInt("resume", 70)}%"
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

        root.addView(limitLabel)
        root.addView(limitBar)
        root.addView(resumeLabel)
        root.addView(resumeBar)

        val sw = Switch(this).apply {
            text = "চার্জ লিমিট চালু"
            textSize = 18f
            setPadding(0, pad, 0, pad)
            isChecked = prefs.getBoolean("enabled", false)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("enabled", on).apply()
                val svc = Intent(this@MainActivity, ChargeService::class.java)
                if (on) startForegroundService(svc) else stopService(svc)
            }
        }
        root.addView(sw)

        root.addView(Button(this).apply {
            text = "টেস্ট: চার্জ বন্ধ"
            setOnClickListener { test(1) }
        })
        root.addView(Button(this).apply {
            text = "টেস্ট: চার্জ চালু"
            setOnClickListener { test(0) }
        })

        setContentView(root)
    }

    private fun test(v: Int) {
        Thread {
            val ok = Root.exec("echo $v > ${Root.NODE}")
            runOnUiThread {
                Toast.makeText(this, if (ok) "কমান্ড পাঠানো হয়েছে" else "root পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun listener(f: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
            if (fromUser) f(p + OFF)
        }
        override fun onStartTrackingTouch(s: SeekBar) {}
        override fun onStopTrackingTouch(s: SeekBar) {}
    }

    private fun show(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val st = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "চার্জ হচ্ছে"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "ডিসচার্জ হচ্ছে"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "চার্জ হচ্ছে না"
            BatteryManager.BATTERY_STATUS_FULL -> "পূর্ণ"
            else -> "অজানা"
        }
        info.text = "ব্যাটারি: ${level * 100 / scale}%\nঅবস্থা: $st"
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { show(it) }
    }

    override fun onPause() {
        try {
            unregisterReceiver(rx)
        } catch (_: Exception) {
        }
        super.onPause()
    }

    companion object {
        const val OFF = 20
        const val MAXP = 80
    }
}
