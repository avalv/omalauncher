package dev.omalauncher.widgets.runtime

import android.Manifest
import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import java.util.Locale
import dev.omalauncher.R
import android.util.Log
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.hearing.Ears
import dev.omalauncher.hearing.Heard
import dev.omalauncher.hearing.Listening
import dev.omalauncher.hearing.Phrase
import dev.omalauncher.voice.Speech
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import dev.omalauncher.system.hasPermission

@MainThread
class Dictation(
    private val context: Context,
    private val deaf: (since: Long) -> Boolean = { false },
    private val bus: AudioBus? = null,
) {
    private val speech =
        Speech(context).also {
            it.deaf = deaf
            it.feed = bus
        }

    private var owner by mutableStateOf<Any?>(null)

    private var final by mutableStateOf("")

    private var local by mutableStateOf<Local?>(null)

    private inner class Local(
        val engine: String,
        val owner: Any,
    ) : Heard {
        var listening by mutableStateOf(true)

        var text by mutableStateOf("")

        var phrases by mutableStateOf<List<Phrase>>(emptyList())

        var error by mutableStateOf<String?>(null)

        var heard: Listening? = null

        override fun partial(text: String) {
            this.text = (phrases.map { it.text } + text).joinToString(" ")
        }

        override fun phrase(phrase: Phrase) {
            if (deaf(phrase.startedAt)) {
                Log.i(TAG, "dropped a phrase heard while the phone was speaking")
                text = phrases.joinToString(" ") { it.text }
                return
            }
            phrases = phrases + phrase
            text = phrases.joinToString(" ") { it.text }
        }

        override fun ended(error: String?) {
            listening = false
            this.error = error
            if (local === this && this@Dictation.owner === owner) final = text
        }
    }

    var askMic: ((granted: (Boolean) -> Unit) -> Unit)? = null

    fun heard(owner: Any) = final.takeIf { this.owner === owner && it.isNotEmpty() }

    fun updates(owner: Any): Flow<Value> {
        val available = speech.available
        return snapshotFlow { value(owner, available) }.onCompletion {
            if (this@Dictation.owner !== owner) return@onCompletion
            speech.cancel()
            local?.heard?.cancel()
            local = null
            this@Dictation.owner = null
            final = ""
        }
    }

    fun value(
        owner: Any,
        available: Boolean = speech.available,
    ): Value {
        val mine = this.owner === owner
        local?.takeIf { mine }?.let { return it.value(available) }
        return Obj(
            mapOf(
                "available" to bool(available),
                "listening" to bool(mine && speech.listening),
                "text" to Str(if (mine) speech.text else ""),
                "final" to Str(if (mine) final else ""),
                "error" to (speech.error?.takeIf { mine }?.let(::Str) ?: Null),
                "language" to ((if (mine) speech.heardLanguage ?: speech.asked.firstOrNull()?.toLanguageTag() else null)?.let(::Str) ?: Null),
                "phrases" to Lst(if (mine) speech.phrases.map { phrase(it.text, it.language, it.ms) } else emptyList()),
                "engine" to (if (mine) Str(Ears.SYSTEM) else Null),
            ),
        )
    }

    private fun Local.value(available: Boolean) =
        Obj(
            mapOf(
                "available" to bool(available),
                "listening" to bool(listening),
                "text" to Str(text),
                "final" to Str(final),
                "error" to (error?.let(::Str) ?: Null),
                "language" to ((phrases.lastOrNull()?.language ?: asked.firstOrNull()?.toLanguageTag())?.let(::Str) ?: Null),
                "phrases" to Lst(phrases.map { phrase(it.text, it.language, it.ms) }),
                "engine" to Str(engine),
            ),
        )

    private fun phrase(
        text: String,
        language: String?,
        ms: Long?,
    ) = Obj(mapOf("text" to Str(text), "language" to (language?.let(::Str) ?: Null), "ms" to (ms?.let { Num(it.toDouble()) } ?: Null)))

    private var asked: List<Locale> = emptyList()

    private var engine = Ears.AUTO

    fun act(
        owner: Any,
        word: String,
        languages: List<Locale> = emptyList(),
        engine: String = Ears.AUTO,
    ) {
        val l = local
        val mine = this.owner === owner && (l?.listening ?: speech.listening)
        when (word) {
            "start" -> start(owner, languages, engine)
            "toggle" -> if (mine) stopListening() else start(owner, languages, engine)
            "stop" -> if (mine) stopListening()
            "cancel" -> if (mine) cancelListening()
        }
    }

    private fun stopListening() = local?.heard?.stop() ?: speech.stop()

    private fun cancelListening() {
        val l = local ?: return speech.cancel()
        l.heard?.cancel()
        l.listening = false
    }

    private fun start(
        owner: Any,
        languages: List<Locale>,
        engine: String,
    ) {
        speech.asked = languages
        asked = languages
        this.engine = engine
        if (!context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            val ask = askMic
            if (ask != null) {
                ask { granted -> if (granted) listen(owner) else denied(owner) }
            } else {
                denied(owner)
            }
            return
        }
        listen(owner)
    }

    private fun listen(owner: Any) {
        speech.cancel()
        local?.heard?.cancel()
        local = null
        this.owner = owner
        final = ""
        val bus = bus
        val chosen = bus?.let { Ears.pick(context, asked, engine) }
        if (bus != null && chosen != null) {
            Log.i(TAG, "listening with ${chosen.id} in ${asked.joinToString { it.toLanguageTag() }}")
            val l = Local(chosen.id, owner)
            local = l
            l.heard = chosen.listen(context, bus, asked, l)
            return
        }
        speech.start(hold = true) { heard -> if (this.owner === owner) final = heard }
    }

    private fun denied(owner: Any) {
        speech.cancel()
        local?.heard?.cancel()
        local = null
        this.owner = owner
        final = ""
        speech.error = context.getString(R.string.prompt_speech_mic_permission)
    }

    private companion object {
        const val TAG = "speech"
    }
}
