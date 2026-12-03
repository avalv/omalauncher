package dev.omalauncher.hearing

import android.content.Context
import androidx.annotation.MainThread
import dev.omalauncher.audio.AudioBus
import java.util.Locale

data class Phrase(
    val text: String,
    val language: String?,
    val startedAt: Long,
    val ms: Long,
)

@MainThread
interface Heard {
    fun partial(text: String)

    fun phrase(phrase: Phrase)

    fun ended(error: String?)
}

@MainThread
interface Listening {
    fun stop()

    fun cancel()
}

interface Engine {
    val id: String

    @MainThread
    fun listen(
        context: Context,
        bus: AudioBus,
        languages: List<Locale>,
        heard: Heard,
    ): Listening
}

object Ears {
    const val AUTO = "auto"

    const val SYSTEM = "system"

    const val LOCAL = "local"

    fun pick(
        context: Context,
        languages: List<Locale>,
        wanted: String,
    ): Engine {
        if (wanted == SYSTEM) return SystemEngine
        val asked = languages.ifEmpty { listOf(Locale.getDefault()) }.map { it.language }
        val ready = LocalModel.ALL.filter { (wanted == AUTO || wanted == LOCAL || wanted == it.id) && it.ready(context) }
        return LocalModel.cover(ready, asked, LanguageId.ready(context))?.let(::LocalEngine) ?: SystemEngine
    }

    fun available(context: Context) = SystemEngine.available(context) || LocalModel.ALL.any { it.ready(context) }
}
