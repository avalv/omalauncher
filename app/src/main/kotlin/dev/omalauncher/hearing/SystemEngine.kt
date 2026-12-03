package dev.omalauncher.hearing

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.linux.MicBridge
import java.util.Locale

internal object SystemEngine : Engine {
    override val id = Ears.SYSTEM

    fun available(context: Context) = onDevice(context) || SpeechRecognizer.isRecognitionAvailable(context)

    fun onDevice(context: Context) = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    @MainThread
    override fun listen(
        context: Context,
        bus: AudioBus,
        languages: List<Locale>,
        heard: Heard,
    ): Listening = SystemListening(context.applicationContext, bus, languages.map { it.toLanguageTag() }, heard).also { it.start() }

    val offDevice = HashSet<String>()

    val GOOGLE_NAMES = mapOf("zh-TW" to "cmn-Hant-TW", "zh-CN" to "cmn-Hans-CN", "zh-HK" to "yue-Hant-HK")
}

@MainThread
private class SystemListening(
    private val context: Context,
    private val bus: AudioBus,
    private val asked: List<String>,
    private val heard: Heard,
) : Listening {
    private val main = Handler(Looper.getMainLooper())

    private val first = asked.firstOrNull() ?: Locale.getDefault().toLanguageTag()

    private var onDevice = SystemEngine.onDevice(context) && first !in SystemEngine.offDevice

    private var language: String = first

    private var recognizer: SpeechRecognizer? = null

    private var feeding: AutoCloseable? = null

    private var stopping = false

    private var over = false

    private var retried = false

    private var partial = ""

    private var startedAt = 0L

    private var lastWordAt = 0L

    private var detected: String? = null

    override fun stop() {
        stopping = true
        recognizer?.stopListening() ?: end(null)
    }

    override fun cancel() {
        over = true
        release()
    }

    fun next() {
        if (over) return
        val r =
            recognizer ?: run {
                val made = if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
                made.setRecognitionListener(Listener(made))
                Log.i(TAG, "listening with the ${if (onDevice) "on-device" else "regular"} recognizer in $language")
                recognizer = made
                made
            }
        try {
            r.startListening(fed(intent()))
        } catch (e: SecurityException) {
            Log.w(TAG, "the speech recognizer refused", e)
            fail(R.string.prompt_speech_refused)
        }
    }

    fun start() {
        if (!onDevice || Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isRecognitionAvailable(context)) return next()
        val probe = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        var answered = false
        fun go(installed: List<String>?) {
            if (answered) return
            answered = true
            probe.destroy()
            val missing = installed?.let { known -> asked.filter { tag -> known.none { it.equals(tag, true) || it.equals(SystemEngine.GOOGLE_NAMES[tag], true) } } }.orEmpty()
            Log.i(TAG, "the on-device recognizer knows ${installed ?: "?"}")
            if (missing.isNotEmpty()) {
                Log.i(TAG, "it lacks ${missing.joinToString()}: the regular recognizer listens")
                onDevice = false
            }
            next()
        }
        main.postDelayed({ go(null) }, SUPPORT_WAIT_MS)
        try {
            probe.checkRecognitionSupport(
                intent(),
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) = go(support.installedOnDeviceLanguages)

                    override fun onError(error: Int) = go(null)
                },
            )
        } catch (e: SecurityException) {
            go(null)
        }
    }

    private fun restart() {
        recognizer?.destroy()
        recognizer = null
        next()
    }

    private fun intent() =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(MUTE_BEEPS, true)
            .apply {
                if (Build.VERSION.SDK_INT >= 33) {
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, SESSION_MS)
                }
                if (asked.size > 1 && Build.VERSION.SDK_INT >= 34) {
                    val tags = ArrayList(asked)
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, tags)
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, tags)
                }
            }

    private fun fed(intent: Intent): Intent {
        if (Build.VERSION.SDK_INT < 33) return intent
        feeding?.close()
        val (read, write) = ParcelFileDescriptor.createPipe()
        Os.fcntlInt(write.fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
        val bytes = ByteArray(AudioBus.FRAME * 2)
        val mic =
            bus.listen({ frame ->
                try {
                    Os.write(write.fileDescriptor, bytes, 0, MicBridge.toPcm16(frame, bytes))
                } catch (e: ErrnoException) {
                }
            }, talk = true) { Log.w(TAG, "the shared microphone stopped: $it") }
        feeding =
            AutoCloseable {
                mic.close()
                runCatching { write.close() }
                runCatching { read.close() }
            }
        return intent
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioBus.RATE)
    }

    private fun said(text: String) {
        val t = text.trim()
        partial = ""
        if (!t.any(Char::isLetterOrDigit)) return
        val now = SystemClock.elapsedRealtime()
        heard.phrase(Phrase(t, detected ?: Scripts.languageOf(t, asked), startedAt.takeIf { it > 0 } ?: now, now - (lastWordAt.takeIf { it > 0 } ?: now)))
        startedAt = 0L
    }

    private fun sessionEnded() {
        if (stopping) end(null) else next()
    }

    private fun release() {
        recognizer?.destroy()
        recognizer = null
        feeding?.close()
        feeding = null
    }

    private fun end(error: String?) {
        if (over) return
        over = true
        release()
        heard.ended(error)
    }

    private fun fail(
        @StringRes message: Int,
        code: Int? = null,
    ) {
        Log.w(TAG, "speech recognition failed ($code)")
        end(if (code == null) context.getString(message) else context.getString(message, code))
    }

    private fun unknownLanguage(unavailable: Boolean) {
        val google = SystemEngine.GOOGLE_NAMES[first]
        when {
            google != null && language != google -> {
                Log.i(TAG, "$language isn't known, trying $google")
                language = google
                restart()
            }
            onDevice && SpeechRecognizer.isRecognitionAvailable(context) -> {
                Log.i(TAG, "no on-device model for $first, using the regular recognizer")
                SystemEngine.offDevice += first
                onDevice = false
                language = first
                restart()
            }
            unavailable -> fail(R.string.prompt_speech_not_downloaded)
            else -> fail(R.string.prompt_speech_language)
        }
    }

    private inner class Listener(
        private val r: SpeechRecognizer,
    ) : RecognitionListener {
        private val current get() = r === recognizer && !over

        private fun Bundle.best() = getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        override fun onPartialResults(partial: Bundle) {
            if (!current) return
            val text = partial.best()
            if (text.isBlank() || text == this@SystemListening.partial) return
            val now = SystemClock.elapsedRealtime()
            if (startedAt == 0L) startedAt = now
            lastWordAt = now
            this@SystemListening.partial = text
            heard.partial(text)
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            if (!current) return
            retried = false
            said(segmentResults.best().ifEmpty { partial })
        }

        override fun onEndOfSegmentedSession() {
            if (!current) return
            said(partial)
            sessionEnded()
        }

        override fun onResults(results: Bundle) {
            if (!current) return
            retried = false
            said(results.best().ifEmpty { partial })
            sessionEnded()
        }

        override fun onError(code: Int) {
            if (!current) return
            if (stopping) return end(null)
            when (code) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    said(partial)
                    sessionEnded()
                }
                ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_CLIENT ->
                    if (!retried) {
                        retried = true
                        main.postDelayed({ if (!over) restart() }, RETRY_MS)
                    } else {
                        fail(R.string.prompt_speech_failed, code)
                    }
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> unknownLanguage(false)
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> unknownLanguage(true)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(R.string.prompt_speech_mic_permission)
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> fail(R.string.prompt_speech_network)
                else -> fail(R.string.prompt_speech_failed, code)
            }
        }

        override fun onLanguageDetection(results: Bundle) {
            if (!current) return
            val tag = results.getString(SpeechRecognizer.DETECTED_LANGUAGE)?.takeIf { it.isNotBlank() } ?: return
            val named = SystemEngine.GOOGLE_NAMES.entries.firstOrNull { it.value.equals(tag, ignoreCase = true) }?.key ?: tag
            detected = asked.firstOrNull { it.equals(named, ignoreCase = true) } ?: asked.firstOrNull { Locale.forLanguageTag(it).language == Locale.forLanguageTag(named).language } ?: named
        }

        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {}

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) {}
    }

    companion object {
        private const val TAG = "speech"

        private const val ERROR_SERVER_DISCONNECTED = 11

        private const val RETRY_MS = 300L

        private const val SUPPORT_WAIT_MS = 2000L

        private const val SESSION_MS = 5 * 60 * 1000

        private const val MUTE_BEEPS = "com.google.recognition.extra.MUTE_AUDIO_BEEPS"
    }
}
