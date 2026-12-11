package com.alvi.chargelimit

object Root {
    const val NODE = "/sys/class/power_supply/battery/input_suspend"

    private var proc: Process? = null

    @Synchronized
    fun exec(cmd: String): Boolean {
        return try {
            var p = proc
            if (p == null || !p.isAlive) {
                p = Runtime.getRuntime().exec("su")
                proc = p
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
