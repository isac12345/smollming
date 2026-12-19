package com.smollming.monitor.access

import android.content.Context
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

private const val DAEMON_EOF = "\u0000DEOF"
private const val END_MARK = "@@END"

/**
 * Persistent client for the lightweight native Rust daemon (`libsmollmingd.so`).
 * Avoids shell spawn, regex, and per-tick allocations for <10 ms `FAST` reads.
 * Returns null on any failure so callers can transparently fall back to `ShellSession`.
 */
class DaemonClient(private val binPath: String, private val level: Level) {
    private var proc: Process? = null
    private var writer: OutputStreamWriter? = null
    private var queue = LinkedBlockingQueue<String>()
    @Volatile private var dead = true

    fun alive(): Boolean = proc != null && !dead

    @Synchronized
    fun close() {
        try {
            writer?.write("QUIT\n")
            writer?.flush()
        } catch (_: Exception) {}
        try { proc?.destroy() } catch (_: Exception) {}
        proc = null
        writer = null
        dead = true
    }

    @Synchronized
    private fun ensure(): Boolean {
        if (alive()) return true
        close()
        return try {
            val p = startProcess()
            val q = LinkedBlockingQueue<String>()
            proc = p
            queue = q
            dead = false
            writer = OutputStreamWriter(p.outputStream)
            Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                try { p.inputStream.bufferedReader().forEachLine { q.put(it) } } catch (_: Exception) {}
                if (proc === p) dead = true
                q.offer(DAEMON_EOF)
            }.apply { isDaemon = true; start() }
            true
        } catch (_: Throwable) {
            close()
            false
        }
    }

    private fun startProcess(): Process {
        return when (level) {
            Level.ROOT -> ProcessBuilder("su", "-c", binPath).redirectErrorStream(true).start()
            Level.SHIZUKU -> {
                val m = Shizuku::class.java.getDeclaredMethod(
                    "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
                )
                m.isAccessible = true
                m.invoke(null, arrayOf(binPath), null, null) as Process
            }
            Level.BASIC -> ProcessBuilder(binPath).redirectErrorStream(true).start()
        }
    }

    /** Sends a single-line command (`FAST`, `THERM`, `FG`, `DISC`) and returns its output. */
    @Synchronized
    fun query(cmd: String, timeoutMs: Long = 1000): String? {
        if (!ensure()) return null
        return try {
            val w = writer ?: return null
            w.write(cmd)
            w.write("\n")
            w.flush()
            val sb = StringBuilder(2048)
            val end = System.currentTimeMillis() + timeoutMs
            var out: String? = null
            while (true) {
                val left = end - System.currentTimeMillis()
                val line = if (left > 0) queue.poll(left, TimeUnit.MILLISECONDS) else null
                if (line == null || line == DAEMON_EOF) {
                    close()
                    break
                }
                if (line == END_MARK) {
                    out = sb.toString()
                    break
                }
                sb.append(line).append('\n')
            }
            out
        } catch (_: Exception) {
            close()
            null
        }
    }

    companion object {
        fun binaryPath(ctx: Context): String? {
            val f = File(ctx.applicationInfo.nativeLibraryDir, "libsmollmingd.so")
            return if (f.isFile && f.canExecute()) f.absolutePath else null
        }
    }
}
