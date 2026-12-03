package dev.omalauncher.widgets.runtime

import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.voice.Speaker
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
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
) {
    private val speaker = Speaker(context)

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
        speaker.speak(text)
    }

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
            ),
        )
    }
}
