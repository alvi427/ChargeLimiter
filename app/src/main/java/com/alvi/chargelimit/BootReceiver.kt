package com.alvi.chargelimit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val p = context.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        if (p.getBoolean("enabled", false) || p.getBoolean("speed_enabled", false) ||
            p.getBoolean("track_temp", false)
        ) {
            context.startForegroundService(Intent(context, ChargeService::class.java))
        }
    }
}
