package dev.omalauncher.hearing

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.omalauncher.BuildConfig
import dev.omalauncher.audio.AudioBus
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal class LocalEngine(
    private val model: LocalModel,
) : Engine {
    override val id get() = model.id

    override fun hears(
        context: Context,
        language: Locale,
    ) = language.language in model.languages && model.ready(context)

    @MainThread
    override fun listen(
        context: Context,
        bus: AudioBus,
        languages: List<Locale>,
        heard: Heard,
    ): Listening = LocalListening(context.applicationContext, model, bus, languages.map { it.toLanguageTag() }, heard).also { it.start() }
}

private class Frame(
    val at: Long,
    val samples: FloatArray,
)

private class LocalListening(
    private val context: Context,
    private val model: LocalModel,
    private val bus: AudioBus,
    private val asked: List<String>,
    private val heard: Heard,
) : Listening {
    private val frames = LinkedBlockingQueue<Frame>(MAX_FRAMES)

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var stopping = false

    @Volatile private var cancelled = false

    @Volatile private var micError: String? = null

    private var mic: AutoCloseable? = null

    fun start() {
        mic =
            bus.listen({ frame -> frames.offer(Frame(SystemClock.elapsedRealtime(), frame)) }, talk = true) { error ->
                micError = error
                stopping = true
            }
        Thread(::run, "hearing-${model.id}").start()
    }

    override fun stop() {
        stopping = true
    }

    override fun cancel() {
        cancelled = true
        stopping = true
    }

    private fun post(call: Heard.() -> Unit) = main.post { if (!cancelled) heard.call() }

    @WorkerThread
    private fun run() {
        var error: String? = null
        try {
            val recognizer = Recognizers.acquire(context, model)
            try {
                listen(recognizer)
            } finally {
                Recognizers.release(model)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "listening failed", e)
            error = e.message ?: e.toString()
        }
        main.post {
            mic?.close()
            mic = null
            if (!cancelled) heard.ended(micError ?: error)
        }
    }

    @WorkerThread
    private fun listen(recognizer: OfflineRecognizer) {
        val vad = Vad(null, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = model.vad(context), threshold = 0.5f, minSilenceDuration = PAUSE_S, minSpeechDuration = 0.15f, windowSize = AudioBus.FRAME, maxSpeechDuration = 20f), sampleRate = AudioBus.RATE, numThreads = 1))
        try {
            var phrase = FloatArray(AudioBus.RATE * 30)
            var length = 0
            var speaking = false
            var startedAt = 0L
            var lastVoice = 0L
            var lastPartial = 0L
            var partialEvery = PARTIAL_MS
            var lastText = ""
            while (!cancelled) {
                val frame = frames.poll(POLL_MS, TimeUnit.MILLISECONDS)
                if (frame == null) {
                    if (stopping) break
                    continue
                }
                val samples = frame.samples
                vad.acceptWaveform(samples)
                if (length + samples.size > phrase.size) phrase = phrase.copyOf(phrase.size * 2)
                System.arraycopy(samples, 0, phrase, length, samples.size)
                length += samples.size
                if (vad.isSpeechDetected()) {
                    if (!speaking) {
                        speaking = true
                        startedAt = frame.at - ONSET_MS
                        lastPartial = 0
                    }
                    lastVoice = frame.at
                } else if (!speaking && length > KEEP) {
                    System.arraycopy(phrase, length - KEEP, phrase, 0, KEEP)
                    length = KEEP
                }
                if (speaking && frames.isEmpty() && SystemClock.elapsedRealtime() - lastPartial >= partialEvery) {
                    val (text, ms) = decode(recognizer, phrase.copyOf(length))
                    partialEvery = maxOf(PARTIAL_MS, ms * 3 / 2)
                    lastPartial = SystemClock.elapsedRealtime()
                    if (text.text.isNotBlank()) {
                        lastText = text.text
                        post { partial(text.text) }
                    }
                }
                if (!vad.empty()) {
                    while (!vad.empty()) vad.pop()
                    say(recognizer, phrase.copyOf(length), startedAt, lastVoice, lastText)
                    length = 0
                    speaking = false
                    lastText = ""
                    partialEvery = PARTIAL_MS
                }
            }
            if (cancelled || !speaking) return
            say(recognizer, phrase.copyOf(length), startedAt, lastVoice, lastText)
        } finally {
            vad.release()
        }
    }

    @WorkerThread
    private fun say(
        recognizer: OfflineRecognizer,
        samples: FloatArray,
        startedAt: Long,
        lastVoice: Long,
        lastText: String,
    ) {
        val (result, _) = decode(recognizer, samples)
        val text = result.text.ifBlank { lastText }.trim()
        if (!text.any(Char::isLetterOrDigit)) return
        val language = result.language?.let { l -> asked.firstOrNull { Locale.forLanguageTag(it).language == l } ?: l } ?: Scripts.languageOf(text, asked)
        val phrase = Phrase(text, language, startedAt, SystemClock.elapsedRealtime() - lastVoice)
        post { phrase(phrase) }
    }

    private class Result(
        val text: String,
        val language: String?,
    )

    @WorkerThread
    private fun decode(
        recognizer: OfflineRecognizer,
        samples: FloatArray,
    ): Pair<Result, Long> {
        val t = SystemClock.elapsedRealtime()
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, AudioBus.RATE)
            recognizer.decode(stream)
            val r = recognizer.getResult(stream)
            val ms = SystemClock.elapsedRealtime() - t
            val audio = samples.size * 1000L / AudioBus.RATE
            val said = if (BuildConfig.DEBUG) ": ${r.text}" else ", ${r.text.length} chars"
            Log.i(TAG, "${model.id} decoded ${audio}ms in ${ms}ms, language ${r.lang.ifEmpty { "?" }}$said")
            return Result(r.text.trim(), LANGUAGE.find(r.lang)?.groupValues?.get(1)) to ms
        } finally {
            stream.release()
        }
    }

    companion object {
        private const val TAG = "hearing"

        private const val PAUSE_S = 0.5f

        private const val PARTIAL_MS = 300L

        private const val POLL_MS = 100L

        private const val ONSET_MS = 250L

        private const val KEEP = AudioBus.RATE / 2

        private const val MAX_FRAMES = AudioBus.RATE * 60 / AudioBus.FRAME

        private val LANGUAGE = Regex("^<\\|([a-z]{2,3})\\|>$")
    }
}

internal object Recognizers {
    private const val UNLOAD_MS = 2 * 60 * 1000L

    private const val THREADS = 4

    private class Loaded(
        val recognizer: OfflineRecognizer,
        var users: Int,
    )

    private val loaded = HashMap<String, Loaded>()

    private val main = Handler(Looper.getMainLooper())

    @WorkerThread
    fun acquire(
        context: Context,
        model: LocalModel,
    ): OfflineRecognizer =
        synchronized(this) {
            main.removeCallbacksAndMessages(model.id)
            loaded[model.id]?.let {
                it.users++
                return it.recognizer
            }
            val t = SystemClock.elapsedRealtime()
            val recognizer = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = model.model(context, THREADS)))
            Log.i("hearing", "${model.id} loaded in ${SystemClock.elapsedRealtime() - t}ms")
            loaded[model.id] = Loaded(recognizer, 1)
            recognizer
        }

    @WorkerThread
    fun release(model: LocalModel) {
        synchronized(this) {
            val l = loaded[model.id] ?: return
            if (--l.users > 0) return
            main.postDelayed({ unload(model.id) }, model.id, UNLOAD_MS)
        }
    }

    private fun unload(id: String) {
        synchronized(this) {
            val l = loaded[id] ?: return
            if (l.users > 0) return
            loaded.remove(id)
            l.recognizer.release()
        }
        Log.i("hearing", "$id unloaded")
    }
}
