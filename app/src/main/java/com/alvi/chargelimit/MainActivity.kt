package com.alvi.chargelimit

import android.Manifest
import android.animation.ObjectAnimator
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
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs

/** Two pages side by side. Swipe left/right to switch; snaps to a page on release. */
class Pager(ctx: Context) : HorizontalScrollView(ctx) {
    var onPage: ((Int) -> Unit)? = null
    var page = 0
        private set
    private var dir = 0

    private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (abs(vx) > abs(vy) && abs(vx) > 600f) dir = if (vx < 0) 1 else -1
            return false
        }
    })

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    override fun fling(velocityX: Int) {
        // no free-wheeling, we always snap to a page
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        gd.onTouchEvent(ev)
        val r = super.onTouchEvent(ev)
        val a = ev.actionMasked
        if ((a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) && width > 0) {
            val target = if (dir != 0) page + dir else Math.round(scrollX / width.toFloat())
            dir = 0
            goTo(target)
        }
        return r
    }

    fun goTo(p: Int, animate: Boolean = true) {
        val n = (getChildAt(0) as ViewGroup).childCount
        val t = p.coerceIn(0, n - 1)
        page = t
        val x = t * width
        if (animate) {
            ObjectAnimator.ofInt(this, "scrollX", scrollX, x).apply {
                duration = 220
                interpolator = DecelerateInterpolator()
            }.start()
        } else {
            scrollTo(x, 0)
        }
        onPage?.invoke(t)
    }
}

/** SeekBar that keeps the parent scroll views from stealing a slider drag. */
class DragSeekBar(ctx: Context) : SeekBar(ctx) {
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onTouchEvent(event)
    }
}

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var info: TextView
    private lateinit var tempView: TextView
    private lateinit var pager: Pager
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var lastIntent: Intent? = null
    private var cycles = "..."
    private var health = "..."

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

        val screenW = resources.displayMetrics.widthPixels

        fun column() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }

        val page1 = column()
        val page2 = column()

        // =============== PAGE 1: main ===============
        info = label("", 17f).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = bg(CARD, RED, 16)
            setLineSpacing(0f, 1.25f)
        }
        page1.addView(info)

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

        page1.addView(limitLabel, lp(top = 22))
        page1.addView(limitBar)
        page1.addView(resumeLabel, lp(top = 10))
        page1.addView(resumeBar)
        page1.addView(themedSwitch("Enable charge limit", "enabled"), lp(top = 22))

        page1.addView(label("Low temperature charging", 20f, RED).apply { typeface = Typeface.DEFAULT_BOLD }, lp(top = 28))
        page1.addView(
            label(
                "Limits the charge current to 1000 mA so the phone stays cooler. " +
                    "Charging is slower. The firmware keeps resetting the current, so while " +
                    "charging the app rewrites it every second and keeps the CPU awake.",
                12f, GRAY
            )
        )
        page1.addView(themedSwitch("Low temperature charging (1000 mA)", "low_temp"), lp(top = 12))

        // =============== PAGE 2: temperature + tools ===============
        page2.addView(label("Temperature", 20f, RED).apply { typeface = Typeface.DEFAULT_BOLD })
        page2.addView(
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
        page2.addView(tempView, lp(top = 12))
        page2.addView(themedSwitch("Track temperature while charging", "track_temp"), lp(top = 12))
        page2.addView(button("Reset temperature stats", false) {
            TempStats.reset(prefs)
            showTemp()
        }, lp(top = 8))

        page2.addView(button("Test: stop charging", true) { test(1) }, lp(top = 22))
        page2.addView(button("Test: resume charging", true) { test(0) }, lp(top = 10))
        page2.addView(button("Developer Info", false) { showDev() }, lp(top = 22))

        // =============== pager + tabs ===============
        fun scroller(c: View) = ScrollView(this).apply { addView(c) }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(scroller(page1), LinearLayout.LayoutParams(screenW, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(scroller(page2), LinearLayout.LayoutParams(screenW, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        pager = Pager(this).apply { addView(content) }

        val titles = listOf("MAIN", "TEMP & TOOLS")
        val tabText = titles.map {
            label(it, 14f, GRAY).apply {
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(12), 0, dp(10))
            }
        }
        val tabLine = titles.map { View(this) }

        fun selectTab(i: Int) {
            tabText.forEachIndexed { j, t -> t.setTextColor(if (j == i) RED else GRAY) }
            tabLine.forEachIndexed { j, b ->
                b.setBackgroundColor(if (j == i) RED else Color.parseColor("#2A2A2A"))
            }
        }
        pager.onPage = { selectTab(it) }
        selectTab(0)

        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        titles.indices.forEach { i ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            tabText[i].setOnClickListener { pager.goTo(i) }
            col.addView(tabText[i])
            col.addView(tabLine[i], LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
            tabBar.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(8))
            addView(label("CHARGE LIMITER", 26f, RED).apply { typeface = Typeface.DEFAULT_BOLD })
            addView(label("Root battery charge control", 13f, GRAY))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(header)
            addView(tabBar)
            addView(pager, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (pager.page != 0) pager.goTo(0) else super.onBackPressed()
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

    private fun seek(progress: Int) = DragSeekBar(this).apply {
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
        if (prefs.getBoolean("enabled", false) || prefs.getBoolean("low_temp", false) ||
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

    private fun loadInfo() {
        io.execute {
            var c = Root.cat(Root.CYCLE)
            if (c == null && Build.VERSION.SDK_INT >= 34) {
                val n = lastIntent?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) ?: -1
                if (n > 0) c = n.toString()
            }
            cycles = c ?: "N/A"
            val full = Root.cat(Root.FULL)?.toLongOrNull() ?: 0L
            val design = Root.cat(Root.DESIGN)?.toLongOrNull() ?: 0L
            health = if (full > 0 && design > 0) {
                String.format("%.0f%%", full * 100.0 / design)
            } else "N/A"
            runOnUiThread { lastIntent?.let { show(it) } }
        }
    }

    private fun fmt(v: Double) = String.format("%.1f °C", v)

    private fun showTemp() {
        val cnt = prefs.getInt("t_cnt", 0)
        val mn = if (cnt > 0) fmt(prefs.getInt("t_min", 0) / 10.0) else "-"
        val mx = if (cnt > 0) fmt(prefs.getInt("t_max", 0) / 10.0) else "-"
        val avg = if (cnt > 0) fmt(prefs.getLong("t_sum", 0L).toDouble() / cnt / 10.0) else "-"
        tempView.text = "Minimum: $mn\nAverage: $avg\nMaximum: $mx"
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
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
        info.text = "Battery: ${level * 100 / scale}%\n" +
            "Cycle count: $cycles\n" +
            "Battery health: $health\n" +
            "Status: $st\n" +
            "Temperature: ${fmt(temp)}"
        showTemp()
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { show(it) }
        loadInfo()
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
    }
}
