package dev.omalauncher.linux

import android.os.Handler
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import dev.omalauncher.audio.AudioBus
import java.io.File
import java.io.FileDescriptor
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MicBridge(
    private val proot: Proot,
    private val bus: AudioBus,
) {
    private val fifo = File(proot.runtimeDir, FIFO)

    private val main = Handler(Looper.getMainLooper())

    private var started = false

    private var open: AutoCloseable? = null

    private var stream: Pipe? = null

    private class Pipe(
        private val fd: FileDescriptor,
    ) {
        private var closed = false

        @Synchronized
        fun write(
            bytes: ByteArray,
            n: Int,
        ): Boolean {
            if (closed) return true
            try {
                Os.write(fd, bytes, 0, n)
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EAGAIN) return false
            }
            return true
        }

        @Synchronized
        fun close() {
            if (closed) return
            closed = true
            runCatching { Os.close(fd) }
        }
    }

    @Volatile private var wanted = false

    private val wakes = Object()

    fun start() {
        wanted = true
        synchronized(wakes) { wakes.notifyAll() }
        if (started) return
        started = true
        thread(name = "mic-bridge", isDaemon = true) { watch() }
    }

    fun stop() {
        wanted = false
        main.post { listen(false) }
    }

    @WorkerThread
    private fun watch() {
        var backoff = MIN_BACKOFF_MS
        while (true) {
            synchronized(wakes) { while (!wanted) wakes.wait() }
            run {
                val began = System.currentTimeMillis()
                runCatching {
                    recheck()
                    proot.run("exec pactl subscribe") { line -> if ("source-output" in line) recheck() }
                }.onFailure { Log.w(TAG, "watching Linux's recordings failed", it) }
                main.post { listen(false) }
                if (System.currentTimeMillis() - began > MAX_BACKOFF_MS) backoff = MIN_BACKOFF_MS
            }
            Thread.sleep(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    @WorkerThread
    private fun recheck() {
        var recordings = 0
        proot.run(COUNT) { line -> line.trim().toIntOrNull()?.let { recordings = it } }
        val on = recordings > 0 && wanted
        main.post { listen(on) }
    }

    @MainThread
    private fun listen(on: Boolean) {
        if (on && !wanted) return
        if (on == (open != null)) return
        if (!on) {
            open?.close()
            open = null
            stream = null
            Log.i(TAG, "Linux stopped recording")
            return
        }
        val out =
            try {
                Pipe(Os.open(fifo.path, OsConstants.O_WRONLY or OsConstants.O_NONBLOCK, 0))
            } catch (e: ErrnoException) {
                Log.w(TAG, "no microphone pipe yet", e)
                return
            }
        stream = out
        Log.i(TAG, "Linux is recording")
        val bytes = ByteArray(AudioBus.FRAME * 2)
        val heard =
            bus.listen({ frame -> write(out, frame, bytes) }) { problem ->
                Log.w(TAG, "microphone: $problem")
                if (stream === out) {
                    open = null
                    stream = null
                }
                out.close()
            }
        open =
            AutoCloseable {
                heard.close()
                out.close()
            }
    }

    @WorkerThread
    private fun write(
        out: Pipe,
        frame: FloatArray,
        bytes: ByteArray,
    ) {
        if (out.write(bytes, toPcm16(frame, bytes))) return
        main.post {
            if (stream !== out) return@post
            Log.w(TAG, "microphone pipe closed")
            listen(false)
        }
    }

    companion object {
        const val FIFO = "mic.fifo"

        const val SOURCE = "microphone"

        private const val TAG = "mic"

        private const val MIN_BACKOFF_MS = 1000L

        private const val MAX_BACKOFF_MS = 60_000L

        private val COUNT =
            "s=\$(pactl list short sources | awk '\$2 == \"$SOURCE\" { print \$1 }'); " +
                "pactl list short source-outputs | awk -v s=\"\$s\" '\$2 == s' | wc -l"

        fun toPcm16(
            frame: FloatArray,
            into: ByteArray,
        ): Int {
            val n = minOf(frame.size, into.size / 2)
            for (i in 0 until n) {
                val v = (frame[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt()
                into[2 * i] = v.toByte()
                into[2 * i + 1] = (v shr 8).toByte()
            }
            return n * 2
        }
    }
}
