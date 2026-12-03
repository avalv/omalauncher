package dev.omalauncher.widgets.runtime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.audio.VoiceDetector
import dev.omalauncher.voice.Speaker
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart

@MainThread
class WidgetSpeaker(
    context: Context,
    private val bus: AudioBus,
) {
    private val speaker = Speaker(context).also { it.onQuiet = ::stopWatching }

    private val main = Handler(Looper.getMainLooper())

    private var watching: AutoCloseable? = null

    private var interrupted = false

    private var owner by mutableStateOf<Any?>(null)

    fun updates(owner: Any): Flow<Value> =
        snapshotFlow { value(owner) }
            .onStart { speaker.warmUp() }
            .onCompletion { stop(owner) }

    fun speak(
        owner: Any,
        text: String,
        language: String?,
        rate: Float?,
        voice: String?,
    ) {
        if (this.owner !== owner) speaker.stop()
        this.owner = owner
        speaker.use(language, voice, rate ?: 1f)
        interrupted = false
        speaker.speak(text)
        if (speaker.speaking) watch()
    }

    private fun watch() {
        if (watching != null || !bus.talking) return
        val voice = VoiceDetector()
        var loudest = -100.0
        var frames = 0
        watching =
            bus.listen({ frame ->
                val spoke = voice.add(frame)
                loudest = maxOf(loudest, voice.level)
                if (++frames % LOG_FRAMES == 0) {
                    Log.i(TAG, "while speaking: loudest ${loudest.toInt()} dB over a floor of ${voice.floor.toInt()} dB")
                    loudest = -100.0
                }
                if (spoke) main.post(::interrupt)
            }, talk = true) {}
    }

    private fun stopWatching() {
        watching?.close()
        watching = null
    }

    private fun interrupt() {
        if (!speaker.speaking) return
        Log.i(TAG, "the user spoke over the phone: it stops")
        interrupted = true
        speaker.stop()
    }

    fun spokeSince(since: Long) = speaker.speaking || (!interrupted && speaker.quietAt + ECHO_MS >= since)

    fun stop(owner: Any) {
        if (this.owner !== owner) return
        speaker.stop()
        this.owner = null
    }

    private fun value(owner: Any): Value {
        val mine = this.owner === owner
        return Obj(
            mapOf(
                "available" to bool(speaker.problem == null || speaker.ready),
                "speaking" to bool(mine && speaker.speaking),
                "languages" to Lst(if (speaker.ready) speaker.languages().map(::Str) else emptyList()),
                "error" to (speaker.problem?.takeIf { mine }?.let(::Str) ?: Null),
                "startMs" to (speaker.startedInMs?.takeIf { mine }?.let { Num(it.toDouble()) } ?: Null),
                "ms" to (speaker.spokeMs?.takeIf { mine }?.let { Num(it.toDouble()) } ?: Null),
            ),
        )
    }

    private companion object {
        const val ECHO_MS = 700L

        const val LOG_FRAMES = 31

        const val TAG = "speaker"
    }
}
