package dev.omalauncher.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentLink
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.VOICE_LINKS
import java.util.concurrent.Executors

enum class Permission { Ask, Auto, Bypass }

@MainThread
class AgentRun(
    private val context: Context,
    private val proot: Proot,
    val bin: String,
    val lane: String,
    resume: String?,
    private val permission: () -> Permission,
    private val events: Events,
) {
    interface Events {
        fun session(
            run: AgentRun,
            id: String,
        )

        fun replied(
            run: AgentRun,
            text: String,
        )

        fun failed(
            run: AgentRun,
            message: String,
        )

        fun changed(run: AgentRun)
    }

    data class Pending(
        val id: String,
        val what: String,
        val question: String? = null,
        val choices: List<String> = emptyList(),
    )

    var task by mutableStateOf("")
        private set
    var now by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var since by mutableLongStateOf(0L)
        private set
    val steps = mutableStateListOf<String>()
    val asks = mutableStateListOf<Pending>()
    val queue = mutableStateListOf<String>()

    private var session: String? = resume
    private var link: AgentLink? = null
    private var process: Process? = null
    private val reply = StringBuilder()
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "assistant-write").apply { isDaemon = true } }

    val alive get() = process?.isAlive == true

    fun give(text: String) {
        if (busy) {
            queue += text
            events.changed(this)
        } else {
            begin(text)
        }
    }

    fun instead(text: String) {
        queue.clear()
        if (busy) {
            queue += text
            link?.cancel()
        } else {
            begin(text)
        }
    }

    fun stop() {
        queue.clear()
        if (busy) link?.cancel()
    }

    fun answer(
        id: String,
        allow: Boolean,
        instead: String? = null,
    ) {
        val p = asks.firstOrNull { it.id == id } ?: return
        asks.remove(p)
        if (p.question != null) {
            link?.answerQuestion(id, instead)
        } else if (link?.answer(id, allow, false, instead) == false && instead != null) {
            queue.add(0, instead)
        }
        events.changed(this)
    }

    fun close() {
        val p = process
        process = null
        link = null
        busy = false
        asks.clear()
        if (p != null) writer.execute { killTree(p) }
        writer.shutdown()
    }

    private fun begin(text: String) {
        if (!alive && !start()) return
        task = title(text)
        now = context.getString(R.string.assistant_agent_starting)
        steps.clear()
        reply.clear()
        busy = true
        since = System.currentTimeMillis()
        link?.prompt(text)
        events.changed(this)
    }

    private fun start(): Boolean {
        val make = VOICE_LINKS[bin] ?: return false.also { events.failed(this, bin) }
        var to: Process? = null
        val l = make { line -> to?.let { p -> writer.execute { write(p, line) } } }
        val p =
            runCatching { proot.process(l.command(session)).redirectErrorStream(false).start() }.getOrElse {
                events.failed(this, it.message.orEmpty())
                return false
            }
        process = p
        to = p
        link = l
        handle(l.open(session))
        Thread({
            runCatching { p.inputStream.bufferedReader().forEachLine { line -> main.post { if (process === p) handle(l.read(line)) } } }
            runCatching { p.waitFor() }
            main.post { if (process === p) exited() }
        }, "assistant-read").apply { isDaemon = true }.start()
        Thread({ runCatching { p.errorStream.bufferedReader().forEachLine { Log.i(TAG, "$bin: $it") } } }, "assistant-err").apply { isDaemon = true }.start()
        return true
    }

    private fun write(
        p: Process,
        line: String,
    ) {
        runCatching {
            p.outputStream.write((line + "\n").toByteArray())
            p.outputStream.flush()
        }.onFailure { Log.w(TAG, "couldn't write to $bin", it) }
    }

    private fun exited() {
        process = null
        link = null
        asks.clear()
        if (busy) {
            busy = false
            queue.clear()
            events.failed(this, context.getString(R.string.assistant_agent_exited))
        }
        events.changed(this)
    }

    private fun broke(message: String) {
        val p = process
        process = null
        link = null
        busy = false
        asks.clear()
        queue.clear()
        if (p != null) writer.execute { killTree(p) }
        events.failed(this, message)
    }

    private fun handle(list: List<LinkEvent>) {
        for (e in list) {
            when (e) {
                is LinkEvent.Session -> {
                    session = e.id
                    events.session(this, e.id)
                }
                is LinkEvent.Text -> reply.append(e.text)
                is LinkEvent.Step -> {
                    val said = describe(e.act)
                    now = said
                    if (!e.sub) steps += said
                    while (steps.size > 30) steps.removeAt(0)
                }
                is LinkEvent.Ask -> decide(e)
                is LinkEvent.Question -> {
                    asks += Pending(e.id, e.question, e.question, e.choices)
                    now = context.getString(R.string.assistant_agent_waiting)
                }
                is LinkEvent.Done -> done(e)
                is LinkEvent.Failed -> if (busy) broke(e.message) else events.failed(this, e.message)
                is LinkEvent.Retrying -> now = context.getString(R.string.assistant_agent_retrying)
                else -> {}
            }
        }
        events.changed(this)
    }

    private fun decide(e: LinkEvent.Ask) {
        val allow =
            when (permission()) {
                Permission.Bypass -> true
                Permission.Auto -> e.act.verb in SAFE
                Permission.Ask -> false
            }
        if (allow) {
            link?.answer(e.id, true, false, null)
            return
        }
        asks += Pending(e.id, describe(e.act) + (e.detail.takeIf { it.isNotBlank() && it != e.act.what }?.let { ": $it" } ?: ""))
        now = context.getString(R.string.assistant_agent_waiting)
    }

    private fun done(e: LinkEvent.Done) {
        busy = false
        asks.clear()
        val text = reply.toString().trim()
        reply.clear()
        when {
            e.cancelled -> {}
            text.isNotEmpty() -> events.replied(this, text)
            e.error != null -> events.failed(this, e.error)
        }
        if (queue.isNotEmpty()) begin(queue.removeAt(0))
    }

    private fun describe(act: Act): String {
        val id =
            when (act.verb) {
                Act.Verb.Run -> R.string.voice_do_run
                Act.Verb.Read -> R.string.voice_do_read
                Act.Verb.Write -> R.string.voice_do_write
                Act.Verb.Edit -> R.string.voice_do_edit
                Act.Verb.Delete -> R.string.voice_do_delete
                Act.Verb.Search -> R.string.voice_do_search
                Act.Verb.SearchWeb -> R.string.voice_do_web
                Act.Verb.Subtask -> R.string.voice_do_subtask
                Act.Verb.Plan -> R.string.voice_do_plan
                Act.Verb.Tool -> if (act.what.isEmpty()) R.string.voice_do_tool_unknown else R.string.voice_do_tool
            }
        return context.getString(id, act.what)
    }

    private fun title(text: String): String {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        return if (first.length <= TITLE) first else first.take(TITLE).substringBeforeLast(' ') + "…"
    }

    companion object {
        private const val TAG = "assistant"

        private const val TITLE = 48

        private val SAFE = setOf(Act.Verb.Read, Act.Verb.Search, Act.Verb.SearchWeb, Act.Verb.Plan, Act.Verb.Subtask, Act.Verb.Write, Act.Verb.Edit)
    }
}
