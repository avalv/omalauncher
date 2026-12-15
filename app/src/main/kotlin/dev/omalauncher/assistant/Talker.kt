package dev.omalauncher.assistant

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import dev.omalauncher.voice.AgentLink
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.widgets.runtime.AgentChat
import java.util.concurrent.Executors

interface Chat {
    val fresh: Boolean

    val busy: Boolean

    fun ask(text: String)

    fun close()
}

@MainThread
class Talker(
    private val proot: Proot,
    val agent: String,
    private val model: String?,
    private val events: Events,
) : Chat {
    interface Events {
        fun text(delta: String)

        fun done(error: String?)

        fun directive(line: String)

        fun retract()
    }

    private var link: AgentLink? = null
    private var process: Process? = null
    private var ready = false
    private val waiting = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "talker-write").apply { isDaemon = true } }

    override var busy = false
        private set

    override val fresh: Boolean get() = !asked

    private var asked = false

    override fun ask(text: String) {
        asked = true
        if (process?.isAlive != true && !start()) {
            events.done("talker")
            return
        }
        busy = true
        if (ready) link?.prompt(text) else waiting += text
    }

    fun cancel() {
        if (busy) link?.cancel()
    }

    override fun close() {
        val p = process
        process = null
        link = null
        ready = false
        busy = false
        waiting.clear()
        if (p != null) writer.execute { killTree(p) }
        writer.shutdown()
    }

    private fun start(): Boolean {
        var to: Process? = null
        val l = AgentChat.link(agent, model, PROMPT) { line -> to?.let { p -> writer.execute { runCatching { p.outputStream.write((line + "\n").toByteArray()); p.outputStream.flush() } } } }
        val p =
            runCatching { proot.process(AgentChat.command(agent, model, PROMPT, if (agent == "claude") "low" else null)).redirectErrorStream(false).start() }.getOrElse {
                Log.w(TAG, "the talker didn't start", it)
                return false
            }
        process = p
        to = p
        link = l
        ready = false
        handle(l.open(null))
        Thread({
            runCatching { p.inputStream.bufferedReader().forEachLine { line -> main.post { if (process === p) handle(l.read(line)) } } }
            runCatching { p.waitFor() }
            main.post {
                if (process === p) {
                    process = null
                    if (busy) {
                        busy = false
                        events.done("talker")
                    }
                }
            }
        }, "talker-read").apply { isDaemon = true }.start()
        Thread({ runCatching { p.errorStream.bufferedReader().forEachLine { Log.i(TAG, "talker: $it") } } }, "talker-err").apply { isDaemon = true }.start()
        return true
    }

    private fun handle(list: List<LinkEvent>) {
        for (e in list) {
            when (e) {
                LinkEvent.Ready ->
                    if (!ready) {
                        ready = true
                        while (waiting.isNotEmpty()) link?.prompt(waiting.removeFirst())
                    }
                is LinkEvent.Text -> events.text(e.text)
                is LinkEvent.Ask -> link?.answer(e.id, allow = false, always = false, instead = null)
                is LinkEvent.Done -> {
                    busy = false
                    events.done(e.error.takeIf { !e.cancelled })
                }
                is LinkEvent.Failed -> {
                    busy = false
                    events.done(e.message)
                }
                else -> {}
            }
        }
    }

    companion object {
        private const val TAG = "assistant"

        const val PROMPT =
            "You are the voice of a personal assistant on the user's phone. You talk with the user; a strong coding " +
                "agent in the phone's Linux does the real work for you. Each user turn comes as <said>what they said</said>, " +
                "maybe recognized from speech with misheard words, after a <board> of what the agent's sessions are doing. " +
                "Your words are read aloud: reply in the user's language in one or two short sentences, no markdown, lists, " +
                "emoji or URLs. Chat, opinions, explanations from what you know and questions about the conversation you answer " +
                "yourself. Anything that needs the internet, current facts, files, code, the phone's Linux, the launcher, " +
                "research or many steps goes to the agent: say a few words such as \"Got it, passing it on\", then on a line " +
                "of its own write `@agent queue: <the task, complete enough to do without this conversation, in the user's " +
                "language>`. The agent's main session does tasks one after another; `@agent new: <task>` opens a parallel " +
                "session, only when the user asks for things in parallel or at the same time; `@agent now: <task>` drops what " +
                "the main session is doing for this, only when they say to stop or switch; `@stop <session>` stops a session " +
                "when they ask. To add to a task already running in a session, `@agent queue <session>: <addition>`. When they " +
                "ask how the work is going, answer from the board. The agent's answers come as <result session=\"…\">…</result>: " +
                "tell the user the gist in one or two sentences and don't hand it back. Never invent results the agent hasn't " +
                "given."
    }
}
