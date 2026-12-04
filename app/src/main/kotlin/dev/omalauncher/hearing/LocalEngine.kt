package dev.omalauncher.hearing

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.omalauncher.BuildConfig
import dev.omalauncher.audio.AudioBus
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal class LocalEngine(
    private val models: List<LocalModel>,
) : Engine {
    override val id = models.joinToString("+") { it.id }

    @MainThread
    override fun listen(
        context: Context,
        bus: AudioBus,
        ask: Ask,
        heard: Heard,
    ): Listening = LocalListening(context.applicationContext, models, bus, ask, heard).also { it.start() }
}

private class Frame(
    val at: Long,
    val samples: FloatArray,
)

private class LocalListening(
    private val context: Context,
    private val models: List<LocalModel>,
    private val bus: AudioBus,
    private val ask: Ask,
    private val heard: Heard,
) : Listening {
    private val asked = ask.languages.map { it.toLanguageTag() }

    private val frames = LinkedBlockingQueue<Frame>(MAX_FRAMES)

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var stopping = false

    @Volatile private var cancelled = false

    @Volatile private var micError: String? = null

    private var mic: AutoCloseable? = null

    fun start() {
        mic =
            bus.listen({ frame -> frames.offer(Frame(SystemClock.elapsedRealtime(), frame)) }, talk = Tuning.MIC_MODE.int == Tuning.MIC_CALL, speech = true) { error ->
                micError = error
                stopping = true
            }
        Thread(::run, "hearing").start()
    }

    override fun stop() {
        stopping = true
        mic?.close()
        mic = null
    }

    override fun cancel() {
        cancelled = true
        stopping = true
    }

    private fun post(call: Heard.() -> Unit) = main.post { if (!cancelled) heard.call() }

    @WorkerThread
    private fun run() {
        var error: String? = null
        val held = ArrayList<() -> Unit>()
        try {
            val recognizers = models.associateWith { m -> m.acquire(context).also { held += { m.release() } } }
            val id = if (models.size > 1) LanguageId.acquire(context).also { held += LanguageId::release } else null
            val voices = if (ask.speakers != null && Voices.ready(context)) Voices.acquire(context).also { held += Voices::release } else null
            listen(Router(recognizers, id, voices))
        } catch (e: Throwable) {
            Log.w(TAG, "listening failed", e)
            error = e.message ?: e.toString()
        }
        held.forEach { it() }
        main.post {
            mic?.close()
            mic = null
            if (!cancelled) heard.ended(micError ?: error)
        }
    }

    private inner class Router(
        private val recognizers: Map<LocalModel, OfflineRecognizer>,
        private val languageId: SpokenLanguageIdentification?,
        val voices: SpeakerEmbeddingExtractor?,
    ) {
        var model = models.first()
            private set

        val recognizer get() = recognizers.getValue(model)

        var language: String? = asked.singleOrNull()
            private set

        @WorkerThread
        fun route(samples: FloatArray) {
            val id = languageId ?: return
            val t = SystemClock.elapsedRealtime()
            val code = LanguageId.identify(id, samples)
            val tag = asked.firstOrNull { Locale.forLanguageTag(it).language == code }
            val to = tag?.let { t2 -> models.firstOrNull { it.knows(Locale.forLanguageTag(t2).language) } }
            Log.i(TAG, "heard $code in ${SystemClock.elapsedRealtime() - t}ms: ${to?.id ?: "not one asked, stays with ${model.id}"}")
            if (to != null) model = to
            language = tag
        }
    }

    @WorkerThread
    private fun listen(router: Router) {
        val vad = Vad(null, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = models.first().vad(context), threshold = Tuning.VAD_THRESHOLD.value, minSilenceDuration = ask.pauseMs / 1000f, minSpeechDuration = Tuning.VAD_MIN_SPEECH_S.value, windowSize = AudioBus.FRAME, maxSpeechDuration = Tuning.VAD_MAX_SPEECH_S.value), sampleRate = AudioBus.RATE, numThreads = 1))
        try {
            var phrase = FloatArray(AudioBus.RATE * 30)
            var length = 0
            var speaking = false
            var startedAt = 0L
            var lastVoice = 0L
            var lastPartial = 0L
            var partialEvery = Tuning.PARTIAL_MS.value.toLong()
            var lastText = ""
            var background = Float.NaN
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
                } else if (!speaking) {
                    val level = decibels(samples)
                    background = if (background.isNaN()) level else background + (level - background) * BACKGROUND_PULL
                }
                if (!speaking && length > KEEP) {
                    System.arraycopy(phrase, length - KEEP, phrase, 0, KEEP)
                    length = KEEP
                }
                if (speaking && frames.isEmpty() && SystemClock.elapsedRealtime() - lastPartial >= partialEvery) {
                    val (text, ms) = decode(router.model, router.recognizer, phrase.copyOf(length))
                    partialEvery = maxOf(Tuning.PARTIAL_MS.value.toLong(), ms * 3 / 2)
                    lastPartial = SystemClock.elapsedRealtime()
                    if (text.text.isNotBlank()) {
                        lastText = text.text
                        post { partial(text.text) }
                    }
                }
                if (!vad.empty()) {
                    while (!vad.empty()) vad.pop()
                    say(router, phrase.copyOf(length), startedAt, lastVoice, lastText, background)
                    length = 0
                    speaking = false
                    lastText = ""
                    partialEvery = Tuning.PARTIAL_MS.value.toLong()
                }
            }
            if (cancelled || !speaking) return
            say(router, phrase.copyOf(length), startedAt, lastVoice, lastText, background)
        } finally {
            vad.release()
        }
    }

    @WorkerThread
    private fun say(
        router: Router,
        samples: FloatArray,
        startedAt: Long,
        lastVoice: Long,
        lastText: String,
        background: Float,
    ) {
        Log.i(TAG, "loudness: speech %.0f dB, background %.0f dB".format(decibels(samples), background))
        router.route(samples)
        val (result, _) = decode(router.model, router.recognizer, samples)
        val text = result.text.ifBlank { lastText }.trim()
        if (!text.any(Char::isLetterOrDigit)) return
        val language = router.language ?: result.language?.let { l -> asked.firstOrNull { Locale.forLanguageTag(it).language == l } ?: l } ?: Scripts.languageOf(text, asked)
        val speaker = router.voices?.let { Voices.print(it, samples) }?.let { ask.speakers?.who(it, long = samples.size >= Tuning.VOICE_NEW_S.value * AudioBus.RATE) }
        ask.speakers?.let { Log.i(TAG, "voice ${speaker ?: "?"}: closest known one %.2f alike, ${it.size} known".format(it.lastScore)) }
        val phrase = Phrase(text, language, startedAt, SystemClock.elapsedRealtime() - lastVoice, speaker)
        post { phrase(phrase) }
    }

    private class Result(
        val text: String,
        val language: String?,
    )

    @WorkerThread
    private fun decode(
        model: LocalModel,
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

    private fun decibels(samples: FloatArray): Float {
        var sum = 0.0
        for (x in samples) sum += x * x
        return (10 * kotlin.math.log10(sum / samples.size.coerceAtLeast(1) + 1e-10)).toFloat()
    }

    companion object {
        private const val TAG = "hearing"

        private const val BACKGROUND_PULL = 0.05f

        private const val POLL_MS = 100L

        private const val ONSET_MS = 250L

        private const val KEEP = AudioBus.RATE / 2

        private const val MAX_FRAMES = AudioBus.RATE * 60 / AudioBus.FRAME

        private val LANGUAGE = Regex("^<\\|([a-z]{2,3})\\|>$")
    }
}
