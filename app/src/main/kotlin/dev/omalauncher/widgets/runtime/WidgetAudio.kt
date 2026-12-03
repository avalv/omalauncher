package dev.omalauncher.widgets.runtime

import android.Manifest
import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.R
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.audio.Sound
import dev.omalauncher.audio.Spectrum
import dev.omalauncher.system.hasPermission
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onCompletion
import kotlin.math.roundToInt

@MainThread
class WidgetAudio(
    private val context: Context,
    private val bus: AudioBus,
) {
    var askMic: ((granted: (Boolean) -> Unit) -> Unit)? = null

    private val listening = mutableStateMapOf<Any, Unit>()

    private val errors = mutableStateMapOf<Any, String>()

    private val sound = MutableStateFlow(Sound.SILENT)

    private var spectrum: AutoCloseable? = null

    fun updates(owner: Any): Flow<Value> {
        val available = bus.available
        return combine(snapshotFlow { (owner in listening) to errors[owner] }, sound) { (mine, error), heard -> value(available, mine, error, heard) }
            .conflate()
            .onCompletion { forget(owner) }
    }

    fun act(
        owner: Any,
        word: String,
    ) {
        when (word) {
            "start" -> start(owner)
            "toggle" -> if (owner in listening) stop(owner) else start(owner)
            "stop" -> stop(owner)
        }
    }

    private fun start(owner: Any) {
        if (owner in listening) return
        errors.remove(owner)
        if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) return listen(owner)
        val ask = askMic ?: return denied(owner)
        ask { granted -> if (granted) listen(owner) else denied(owner) }
    }

    private fun listen(owner: Any) {
        listening[owner] = Unit
        if (spectrum != null) return
        val analyzer = Spectrum()
        spectrum = bus.listen({ frame -> sound.value = analyzer.add(frame) }, ::broke)
    }

    private fun stop(owner: Any) {
        listening.remove(owner)
        if (listening.isNotEmpty()) return
        spectrum?.close()
        spectrum = null
        sound.value = Sound.SILENT
    }

    private fun forget(owner: Any) {
        stop(owner)
        errors.remove(owner)
    }

    private fun denied(owner: Any) {
        errors[owner] = context.getString(R.string.prompt_speech_mic_permission)
    }

    private fun broke(message: String) {
        spectrum = null
        sound.value = Sound.SILENT
        val gone = listening.keys.toList()
        listening.clear()
        val shown = context.getString(R.string.audio_mic_unavailable, message)
        gone.forEach { errors[it] = shown }
    }

    private fun value(
        available: Boolean,
        mine: Boolean,
        error: String?,
        heard: Sound,
    ): Value {
        val sound = if (mine) heard else Sound.SILENT
        return Obj(
            mapOf(
                "available" to bool(available),
                "listening" to bool(mine),
                "level" to Num(round(sound.level)),
                "bands" to Lst(sound.bands.map { Num(round(it)) }),
                "error" to (error?.let(::Str) ?: Null),
            ),
        )
    }

    private fun round(v: Float) = (v * 1000).roundToInt() / 1000.0
}
