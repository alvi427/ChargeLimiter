package com.alvi.chargelimit

import android.content.SharedPreferences

/** Temperature statistics for one charging session. Values are in tenths of a degree C. */
object TempStats {

    fun update(p: SharedPreferences, t: Int, plugged: Boolean) {
        val was = p.getBoolean("t_plugged", false)
        var mn = p.getInt("t_min", t)
        var mx = p.getInt("t_max", t)
        var sum = p.getLong("t_sum", 0L)
        var cnt = p.getInt("t_cnt", 0)

        if (plugged && !was) { // a new charging session starts
            mn = t
            mx = t
            sum = 0L
            cnt = 0
        }
        if (plugged) {
            mn = minOf(mn, t)
            mx = maxOf(mx, t)
            sum += t
            cnt++
        }
        p.edit()
            .putBoolean("t_plugged", plugged)
            .putInt("t_min", mn)
            .putInt("t_max", mx)
            .putLong("t_sum", sum)
            .putInt("t_cnt", cnt)
            .apply()
    }

    fun reset(p: SharedPreferences) {
        p.edit().putInt("t_cnt", 0).putLong("t_sum", 0L).remove("t_min").remove("t_max").apply()
    }
}
