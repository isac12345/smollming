package com.smollming.monitor.access

import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

private const val EOF = "\u0000EOF"

/**
 * One long-lived shell process. Commands go through stdin, output is read
 * until a unique marker line. If anything times out the shell is restarted.
 */
class ShellSession(private val starter: () -> Process) {
    private var proc: Process? = null
    private var writer: OutputStreamWriter? = null
    private var queue = LinkedBlockingQueue<String>()
    private var seq = 0L
    @Volatile private var dead = true

    fun alive(): Boolean = proc != null && !dead

    @Synchronized
    fun close() {
        try { proc?.destroy() } catch (_: Exception) {}
        proc = null; writer = null; dead = true
    }

    @Synchronized
    private fun ensure() {
        if (alive()) return
        close()
        val p = starter()
        val q = LinkedBlockingQueue<String>()
        proc = p; queue = q; dead = false
        writer = OutputStreamWriter(p.outputStream)
        // Our own shell runs at the lowest priority so it never competes with a game.
        try { writer?.write("renice -n 19 -p \$\$ >/dev/null 2>&1\n"); writer?.flush() } catch (_: Exception) {}
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try { p.inputStream.bufferedReader().forEachLine { q.put(it) } } catch (_: Exception) {}
            if (proc === p) dead = true
            q.offer(EOF)
        }.apply { isDaemon = true; start() }
    }

    /** Runs a script and returns everything it printed, or null on failure. */
    @Synchronized
    fun exec(script: String, timeoutMs: Long = 5000): String? {
        try {
            ensure()
            val marker = "@@END${seq++}@@"
            val w = writer ?: return null
            w.write("{\n$script\n} 2>/dev/null\necho\necho $marker\n")
            w.flush()
            val sb = StringBuilder()
            val end = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = end - System.currentTimeMillis()
                val line = if (left > 0) queue.poll(left, TimeUnit.MILLISECONDS) else null
                if (line == null || line == EOF) { close(); return null }
                if (line == marker) return sb.toString()
                sb.append(line).append('\n')
            }
        } catch (e: Exception) {
            close()
        }
        return null
    }
}

object Shells {
    /** Normal app permissions only. */
    fun local() = ShellSession { ProcessBuilder("sh").redirectErrorStream(true).start() }

    /** Root shell through su. */
    fun root() = ShellSession { ProcessBuilder("su").redirectErrorStream(true).start() }

    /** ADB-level shell through Shizuku. */
    fun shizuku() = ShellSession { newShizukuProcess() }

    // Shizuku.newProcess is not public in recent API versions, so call it by reflection.
    private fun newShizukuProcess(): Process {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh"), null, null) as Process
    }
}
