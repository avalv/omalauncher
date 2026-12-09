package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Collections

class TranslatorAppTest {
    private val log = Collections.synchronizedList(ArrayList<String>())

    private fun speech(
        phrases: List<String>,
        partial: String = "",
    ) = Obj(
            mapOf(
                "available" to bool(true), "listening" to bool(true), "text" to Str(""), "partial" to Str(partial), "final" to Str(""), "error" to Null, "language" to Str("ru-RU"), "engine" to Str("parakeet"),
                "phrases" to Lst(phrases.map { Obj(mapOf("text" to Str(it), "language" to Str("ru-RU"), "ms" to Num(200.0), "speaker" to Null)) }),
                "models" to Obj(mapOf("voices" to bool(false), "parakeet" to bool(true))),
            ),
        )

    private var claude: ((String) -> String)? = null

    private val gate = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    private val said = MutableStateFlow<Value>(speech(emptyList()))

    private val tl =
        MutableStateFlow<Value>(
            Obj(mapOf("available" to bool(true), "languages" to Lst(listOf(Str("en"), Str("ru"), Str("zh-Hant"))), "packs" to Lst(emptyList()), "metered" to bool(false), "busy" to bool(false), "last" to Null, "error" to Null)),
        )

    private val base =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, m, args ->
            if (m.name !in setOf("android", "androidUpdates")) log += "${m.name} ${args?.drop(1)?.joinToString()}"
            if (m.name == "android") Obj(emptyMap()) else null
        } as Services

    private val services =
        object : Services by base {
            override fun speechUpdates(owner: Any): Flow<Value> = said

            override fun translateUpdates(owner: Any): Flow<Value> = tl

            override fun translate(owner: Any, text: String, from: String, to: String, id: Value) {
                log += "TRANSLATE $text $from>$to"
            }

            override fun converse(
                agent: String,
                model: String?,
                system: String?,
                effort: String?,
                session: AgentSession?,
                input: kotlinx.coroutines.channels.ReceiveChannel<String>,
            ): Flow<String> {
                val reply = claude ?: return base.converse(agent, model, system, effort, session, input)
                return kotlinx.coroutines.flow.flow {
                    for (message in input) {
                        val m = org.json.JSONObject(message)
                        if (m.optString("type") != "user") continue
                        val said = m.getJSONObject("message").optString("content")
                        log += "SEND $said"
                        gate.receive()
                        val text = reply(said)
                        emit(org.json.JSONObject(mapOf("type" to "stream_event", "parent_tool_use_id" to org.json.JSONObject.NULL, "event" to org.json.JSONObject(mapOf("type" to "content_block_delta", "delta" to org.json.JSONObject(mapOf("type" to "text_delta", "text" to text)))))).toString())
                        emit(org.json.JSONObject(mapOf("type" to "result", "subtype" to "success", "is_error" to false, "result" to text)).toString())
                    }
                }
            }
        }

    private fun run(
        languages: List<String>,
        steps: suspend (WidgetInstance) -> Unit,
    ) = runBlocking {
        tl.value = Obj((tl.value as Obj).fields + ("languages" to Lst(languages.map(::Str))))
        val src = java.io.File("../fork/samples/translator.owl").readText()
        val w = WidgetInstance(Compiler.compile(src), services, { log += "REPORT $it" })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { while (isActive) { Snapshot.sendApplyNotifications(); delay(5) } }
        w.start(scope) { true }
        try {
            val until = System.currentTimeMillis() + 10_000
            val phrases = w.program.triggers.indexOfFirst { src.startsWith("on said.phrases", it.pos) }
            while ((synchronized(log) { log.none { it.startsWith("speech") } } || !w.watching(phrases)) && System.currentTimeMillis() < until) delay(20)
            delay(100)
            steps(w)
        } finally {
            w.stop()
            scope.cancel()
        }
    }

    private fun translations() = synchronized(log) { log.filter { it.startsWith("TRANSLATE") } }

    @Test fun everyPhraseIsTranslatedOnThePhoneTheFirstOneToo() =
        run(listOf("en", "ru", "zh-Hant")) { w ->
            said.value = speech(listOf("Так, говорю на русском"))
            delay(500)
            said.value = speech(listOf("Так, говорю на русском", "второе"))
            delay(500)
            assertEquals(listOf("TRANSLATE Так, говорю на русском ru-RU>zh-TW", "TRANSLATE второе ru-RU>zh-TW"), translations())
            tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Str("好"), "source" to Str("x"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Num(9.0)))))
            delay(500)
            val entries = w.read(w.program.globals.indexOfFirst { it.name == "entries" }) as Lst
            assertEquals(Str("好"), (entries.items[0] as Obj).fields["tr"])
        }

    @Test fun withoutTheLanguagesItAsksTheAi() =
        run(emptyList()) { _ ->
            said.value = speech(listOf("Так, говорю на русском"))
            delay(500)
            assertEquals(emptyList<String>(), translations())
            assertTrue(synchronized(log) { log.toList() }.toString(), synchronized(log) { log.any { it.startsWith("converse") } })
        }

    private fun entry(w: WidgetInstance) = (w.read(w.program.globals.indexOfFirst { it.name == "entries" }) as Lst).items[0] as Obj

    @Test fun whenTheOfflineModelFailsTheAiTranslatesIt() =
        run(listOf("en", "ru", "zh-Hant")) { _ ->
            said.value = speech(listOf("Привет"))
            delay(500)
            tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Null, "source" to Str("Привет"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Null, "error" to Str("no pack")))))
            delay(500)
            assertTrue(synchronized(log) { log.toList() }.toString(), synchronized(log) { log.any { it.startsWith("converse") } })
        }

    @Test fun theFallbackWaitsInLineForTheAi() =
        run(listOf("en", "ru", "zh-Hant")) { w ->
            said.value = speech(listOf("Привет"))
            delay(500)
            tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Null, "source" to Str("Привет"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Null, "error" to Str("no pack")))))
            delay(300)
            val queue = w.read(w.program.globals.indexOfFirst { it.name == "queue" }) as Lst
            assertEquals(1, queue.items.size)
            assertEquals(bool(true), (queue.items[0] as Obj).fields["ai"])
            assertEquals(Null, entry(w).fields["tr"])
        }

    private fun live(w: WidgetInstance) = w.read(w.program.globals.indexOfFirst { it.name == "live" })

    private fun translated(
        id: String,
        text: String,
    ) {
        tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Str(id), "text" to Str(text), "source" to Str(""), "from" to Str("zh-TW"), "to" to Str("ru-RU"), "ms" to Num(9.0), "error" to Null))))
    }

    @Test fun whatIsBeingSaidIsTranslatedAsItIsSaidAndKeepsWhatTwoUpdatesAgreeOn() =
        run(listOf("en", "ru", "zh-Hant")) { w ->
            said.value = speech(emptyList(), "你好")
            delay(400)
            said.value = speech(emptyList(), "你好 我")
            delay(400)
            assertEquals(listOf("TRANSLATE 你好 zh-TW>ru-RU", "TRANSLATE 你好 我 zh-TW>ru-RU"), translations())
            translated("live", "Привет как")
            delay(300)
            translated("live", "Привет я")
            delay(300)
            val now = live(w) as Obj
            assertEquals(Str("Привет"), now.fields["stable"])
            assertEquals(Str("я"), now.fields["rest"])
            said.value = speech(listOf("你好 我"))
            delay(300)
            assertEquals(Null, live(w))
        }

    @Test fun inAutoTheOfflineDraftShowsFirstAndTheAiReplacesIt() {
        claude = { "對，就是這樣" }
        run(listOf("en", "ru", "zh-Hant")) { w ->
            said.value = speech(listOf("Привет"))
            delay(500)
            assertEquals(listOf("TRANSLATE Привет ru-RU>zh-TW"), translations())
            assertTrue(synchronized(log) { log.toList() }.toString(), synchronized(log) { log.any { it.startsWith("SEND <say from=\"ru-RU\" to=\"zh-TW\">Привет") } })
            tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Str("草稿"), "source" to Str("Привет"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Num(9.0)))))
            delay(300)
            assertEquals(Str("草稿"), entry(w).fields["tr"])
            gate.trySend(Unit)
            delay(500)
            assertEquals(Str("對，就是這樣"), entry(w).fields["tr"])
            tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Str("晚了"), "source" to Str("Привет"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Num(9.0)))))
            delay(300)
            assertEquals(Str("對，就是這樣"), entry(w).fields["tr"])
            assertEquals(0, (w.read(w.program.globals.indexOfFirst { it.name == "queue" }) as Lst).items.size)
        }
    }

    private fun listening(
        w: WidgetInstance,
        on: Boolean = true,
    ) = Snapshot.withMutableSnapshot { w.write(w.program.globals.indexOfFirst { it.name == "listen" }, bool(on)) }

    private fun translatedLast(text: String) {
        tl.value = Obj((tl.value as Obj).fields + ("last" to Obj(mapOf("id" to Num(0.0), "text" to Str(text), "source" to Str("x"), "from" to Str("ru-RU"), "to" to Str("zh-TW"), "ms" to Num(9.0)))))
    }

    private fun queued(w: WidgetInstance) = ((w.read(w.program.globals.indexOfFirst { it.name == "queue" }) as Lst).items.single() as Obj).fields

    @Test fun listeningToPeopleAroundShowsTheirWordsWithoutReadingThemAloud() =
        run(listOf("en", "ru", "zh-Hant")) { w ->
            listening(w)
            delay(300)
            said.value = speech(listOf("Так, говорю на русском"))
            delay(500)
            assertEquals(bool(true), queued(w)["voiced"])
            translatedLast("好")
            delay(500)
            val entries = w.read(w.program.globals.indexOfFirst { it.name == "entries" }) as Lst
            assertEquals(Str("好"), (entries.items[0] as Obj).fields["tr"])
            assertTrue(synchronized(log) { log.none { it.startsWith("speak ") } })
        }

    @Test fun inADialogTheSameWordsAreToBeReadAloud() =
        run(listOf("en", "ru", "zh-Hant")) { w ->
            listening(w, on = false)
            delay(300)
            said.value = speech(listOf("Так, говорю на русском"))
            delay(500)
            assertEquals(bool(false), queued(w)["voiced"])
        }
}
