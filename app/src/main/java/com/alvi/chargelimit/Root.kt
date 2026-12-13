package com.alvi.chargelimit

import java.io.File

object Root {
    const val NODE = "/sys/class/power_supply/battery/input_suspend"
    const val CYCLE = "/sys/class/power_supply/battery/cycle_count"
    const val CURRENT = "/sys/class/power_supply/primary_chg/constant_charge_current"
    const val FULL = "/sys/class/power_supply/battery/charge_full"
    const val DESIGN = "/sys/class/power_supply/battery/charge_full_design"

    private var proc: Process? = null

    @Synchronized
    fun exec(cmd: String): Boolean {
        return try {
            var p = proc
            if (p == null || !p.isAlive) {
                p = Runtime.getRuntime().exec("su")
                proc = p
                // keep the shell's output pipes from ever filling up
                p.outputStream.write("exec >/dev/null 2>&1\n".toByteArray())
            }
            val o = p!!.outputStream
            o.write((cmd + "\n").toByteArray())
            o.flush()
            true
        } catch (e: Exception) {
            proc = null
            false
        }
    }

    /** Reads a file: directly first, then through root if that fails. */
    fun cat(path: String): String? {
        try {
            val t = File(path).readText().trim()
            if (t.isNotEmpty()) return t
        } catch (_: Exception) {
        }
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "cat $path"))
            val t = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            if (t.isEmpty()) null else t
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun close() {
        try {
            proc?.outputStream?.apply {
                write("exit\n".toByteArray())
                flush()
            }
        } catch (_: Exception) {
        }
        proc?.destroy()
        proc = null
    }
}
