package dev.omalauncher.audio

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import java.util.concurrent.CopyOnWriteArrayList

class AudioBus(
    private val context: Context,
) {
    fun interface Listener {
        @WorkerThread
        fun heard(frame: FloatArray)
    }

    private class Entry(
        val listener: Listener,
        val failed: (String) -> Unit,
    )

    private val main = Handler(Looper.getMainLooper())

    private val entries = CopyOnWriteArrayList<Entry>()

    private var reader: Reader? = null

    private var last: Thread? = null

    val available: Boolean get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    @MainThread
    fun listen(
        listener: Listener,
        failed: (String) -> Unit,
    ): AutoCloseable {
        val entry = Entry(listener, failed)
        entries += entry
        if (reader == null) reader = Reader(last).also { last = it }.also { it.start() }
        keep()
        return AutoCloseable { if (Looper.myLooper() == Looper.getMainLooper()) leave(entry) else main.post { leave(entry) } }
    }

    @MainThread
    private fun leave(entry: Entry) {
        if (!entries.remove(entry) || entries.isNotEmpty()) return
        reader?.running = false
        reader = null
        keep()
    }

    private var kept = false

    @MainThread
    fun keep() {
        val want = entries.isNotEmpty() && (kept || inForeground())
        if (want == kept) return
        kept = want
        MicService.set(context, want)
    }

    private fun inForeground() = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    @MainThread
    private fun broke(
        reader: Reader,
        message: String,
    ) {
        if (this.reader !== reader) return
        this.reader = null
        val gone = entries.toList()
        entries.clear()
        keep()
        gone.forEach { it.failed(message) }
    }

    private inner class Reader(
        private val previous: Thread?,
    ) : Thread("audio-bus") {
        @Volatile var running = true

        override fun run() {
            previous?.join()
            val problem = runCatching { capture() }.exceptionOrNull()
            if (problem != null && running) {
                Log.w(TAG, "microphone", problem)
                val message = problem.message ?: problem.toString()
                main.post { broke(this, message) }
            }
        }

        private fun capture() {
            check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "no microphone permission" }
            val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT), RATE * 4)
            val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, size)
            try {
                check(record.state == AudioRecord.STATE_INITIALIZED) { "the microphone can't be opened" }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "the microphone is busy" }
                Log.i(TAG, "open")
                while (running) {
                    val frame = FloatArray(FRAME)
                    val n = record.read(frame, 0, FRAME, AudioRecord.READ_BLOCKING)
                    check(n > 0) { "the microphone stopped ($n)" }
                    val heard = if (n == FRAME) frame else frame.copyOf(n)
                    for (e in entries) e.listener.heard(heard)
                }
            } finally {
                record.release()
                Log.i(TAG, "closed")
            }
        }
    }

    companion object {
        const val RATE = 16000

        const val FRAME = 512

        private const val TAG = "AudioBus"
    }
}
