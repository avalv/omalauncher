package dev.omalauncher.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.shellQuote
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.util.concurrent.Executors

internal class PhoneTalker(
    private val context: Context,
    private val proot: Proot,
    private val board: () -> String,
    private val tools: PhoneTools,
    private val events: Talker.Events,
) : Chat {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "phone-talker").apply { isDaemon = true } }
    private val history = mutableListOf<JSONObject>()

    @Volatile private var closed = false

    override val fresh: Boolean get() = !asked

    override val busy: Boolean get() = turning || synchronized(pending) { pending.isNotEmpty() }

    @Volatile private var turning = false

    private var asked = false

    init {
        PhoneModel.acquire()
    }

    @MainThread
    override fun ask(text: String) {
        asked = true
        synchronized(pending) { pending += text }
        worker.execute { next() }
    }

    private val pending = mutableListOf<String>()

    @WorkerThread
    private fun next() {
        val texts = synchronized(pending) { pending.toList().also { pending.clear() } }
        if (texts.isEmpty()) return
        turn(texts.joinToString("\n"))
    }

    @MainThread
    fun warm() {
        worker.execute { serverOrNull() }
    }

    @MainThread
    override fun close() {
        if (closed) return
        closed = true
        worker.shutdown()
        PhoneModel.release()
    }

    @WorkerThread
    private fun serverOrNull(): PhoneModel.Server? = if (closed) null else PhoneModel.server(context)

    @WorkerThread
    private fun turn(text: String) {
        turning = true
        try {
            talk(text)
        } finally {
            turning = false
        }
    }

    @WorkerThread
    private fun finish(error: String?) {
        turning = false
        post { events.done(error) }
    }

    @WorkerThread
    private fun talk(text: String) {
        val s = serverOrNull() ?: return finish("phone model")
        val content = userText(text)
        said = text.lowercase()
        stopped = false
        Log.i(TAG, "user: ${content.take(300).replace('\n', ' ')}")
        history += JSONObject().put("role", "user").put("content", content)
        trim()
        var error: String? = null
        for (round in 0 until ROUNDS) {
            val reply = runCatching { complete(s) }.getOrElse {
                Log.w(TAG, "the phone model failed", it)
                error = it.message ?: "phone model"
                null
            } ?: break
            Log.i(TAG, "round $round: ${reply.text.take(200).replace('\n', ' ')} ${reply.calls.joinToString { it.name + " " + it.args }}")
            val message = JSONObject().put("role", "assistant").put("content", reply.text)
            if (reply.calls.isEmpty()) {
                history += message
                break
            }
            message.put("tool_calls", JSONArray(reply.calls.map { it.json }))
            history += message
            for (c in reply.calls) {
                val out = run(c).take(TOOL_CHARS)
                Log.i(TAG, "tool ${c.name} -> ${out.take(120).replace('\n', ' ')}")
                history += JSONObject().put("role", "tool").put("tool_call_id", c.id).put("content", out)
            }
        }
        finish(error)
        PhoneModel.saveOnce(s)
        if (used > PhoneModel.CONTEXT * COMPACT_AT) compact(s)
    }

    @Volatile private var used = 0

    private var said = ""

    private var stopped = false

    @MainThread
    fun compactNow() {
        worker.execute { PhoneModel.server(context)?.let(::compact) }
    }

    val historySize get() = history.size

    @WorkerThread
    private fun compact(s: PhoneModel.Server) {
        var cut = history.size - KEEP_RECENT
        while (cut > 0 && history[cut].optString("role") != "user") cut--
        if (cut <= 0) return
        val old = history.subList(0, cut).joinToString("\n") { m -> m.optString("role") + ": " + m.optString("content").ifEmpty { m.optJSONArray("tool_calls")?.toString().orEmpty() } }
        val body =
            JSONObject()
                .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", SUMMARY)).put(JSONObject().put("role", "user").put("content", old)))
                .put("temperature", 0.2)
                .put("max_tokens", SUMMARY_TOKENS)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val summary =
            runCatching {
                val c = s.url("/v1/chat/completions").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.readTimeout = 120_000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
            }.getOrElse {
                Log.w(TAG, "couldn't summarize the conversation", it)
                return
            }
        if (summary.isEmpty()) return
        val rest = history.subList(cut, history.size).toList()
        history.clear()
        history += JSONObject().put("role", "user").put("content", "Summary of our conversation so far:\n$summary")
        history += JSONObject().put("role", "assistant").put("content", "OK.")
        history += rest
        Log.i(TAG, "compacted ${old.length} characters of the conversation into ${summary.length}, $used tokens were in use")
        used = 0
    }

    private fun userText(text: String): String {
        val parts = mutableListOf<String>()
        Regex("""<recent>([\s\S]*?)</recent>""").find(text)?.let { parts += "Earlier in this conversation:\n" + it.groupValues[1].trim() }
        for (m in Regex("""<result session="([^"]*)">([\s\S]*?)</result>""").findAll(text)) {
            parts += "The big agent answered in session '${m.groupValues[1]}': ${m.groupValues[2].trim()}\nTell me the gist in one or two sentences."
        }
        val said = Regex("""<said>([\s\S]*?)</said>""").findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (said.isNotEmpty()) parts += said
        if (parts.isEmpty()) parts += text
        return parts.joinToString("\n\n") + "\n(" + board().removePrefix("<board>").removeSuffix("</board>") + ")"
    }

    private fun trim() {
        while (history.size > 1 && history.sumOf { it.toString().length } > MAX_CHARS) history.removeAt(0)
        while (history.isNotEmpty() && history[0].optString("role") != "user") history.removeAt(0)
    }

    private class Call(
        val id: String,
        val name: String,
        val args: JSONObject,
        val json: JSONObject,
    )

    private class Reply(
        val text: String,
        val calls: List<Call>,
    )

    @WorkerThread
    private fun complete(s: PhoneModel.Server): Reply {
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM))
        history.forEach(messages::put)
        val body =
            JSONObject()
                .put("messages", messages)
                .put("tools", TOOLS)
                .put("stream", true)
                .put("temperature", 0.3)
                .put("cache_prompt", true)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val c = s.url("/v1/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = StringBuilder()
        val names = sortedMapOf<Int, String>()
        val ids = sortedMapOf<Int, String>()
        val args = sortedMapOf<Int, StringBuilder>()
        c.inputStream.bufferedReader().use { r ->
            for (line in r.lineSequence()) {
                if (closed) break
                if (!line.startsWith("data: ")) continue
                val data = line.removePrefix("data: ").trim()
                if (data == "[DONE]") break
                val chunk = JSONObject(data)
                chunk.optJSONObject("timings")?.let { t -> used = t.optInt("cache_n") + t.optInt("prompt_n") + t.optInt("predicted_n") }
                val delta = chunk.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                delta.optString("content").takeIf { it.isNotEmpty() && !delta.isNull("content") }?.let { d ->
                    text.append(d)
                    post { events.text(d) }
                }
                val calls = delta.optJSONArray("tool_calls") ?: continue
                for (i in 0 until calls.length()) {
                    val t = calls.getJSONObject(i)
                    val k = t.optInt("index", i)
                    t.optString("id").takeIf { it.isNotEmpty() }?.let { ids[k] = it }
                    val f = t.optJSONObject("function") ?: continue
                    f.optString("name").takeIf { it.isNotEmpty() }?.let { names[k] = it }
                    args.getOrPut(k) { StringBuilder() }.append(f.optString("arguments"))
                }
            }
        }
        val calls =
            names.map { (k, name) ->
                val id = ids[k] ?: "call$k"
                val raw = args[k]?.toString().orEmpty()
                val json = JSONObject().put("id", id).put("type", "function").put("function", JSONObject().put("name", name).put("arguments", raw))
                Call(id, name, runCatching { JSONObject(raw) }.getOrDefault(JSONObject()), json)
            }
        return Reply(text.toString(), calls)
    }

    @WorkerThread
    private fun run(c: Call): String {
        val a = c.args
        return when (c.name) {
            "agent_task" -> {
                if (stopped) return "not started: the agent was just stopped as the user asked; don't restart it"
                val asked = a.optString("mode").takeIf { it in setOf("queue", "new", "now") } ?: "queue"
                val mode = if (asked == "new" && PARALLEL.none { it in said }) "queue" else asked
                val lane = a.optString("session").trim().takeIf { mode != "new" && LANE.matches(it) } ?: ""
                val task = a.optString("task").replace('\n', ' ').trim()
                if (task.isEmpty()) return "error: empty task"
                main.post { events.directive("@agent $mode $lane: $task") }
                when (mode) {
                    "new" -> "передано агенту в новой параллельной сессии"
                    "now" -> "агент бросил текущее и делает это"
                    else -> "поставлено агенту в очередь"
                }
            }
            "agent_stop" -> {
                stopped = true
                val lane = a.optString("session").trim().takeIf { LANE.matches(it) } ?: "main"
                main.post { events.directive("@stop $lane") }
                "остановлено"
            }
            "agent_status" -> board()
            "set_timer", "set_alarm", "open_app", "phone_setting" -> onMain { tools.run(c.name, a) }
            "read_file" -> sh("cat -- ${path(a.optString("path"))} | head -c 8000")
            "list_files" -> sh("ls -1 -- ${path(a.optString("folder").ifBlank { "~/notes" })}")
            "write_file" -> write(a.optString("path"), a.optString("content"), append = false)
            "append_file" -> write(a.optString("path"), a.optString("content"), append = true)
            else -> "error: no tool ${c.name}"
        }
    }

    private fun path(p: String): String {
        val t = p.trim().ifEmpty { "~/notes" }
        return if (t.startsWith("~/")) "\"\$HOME\"/" + shellQuote(t.removePrefix("~/")) else shellQuote(t)
    }

    @WorkerThread
    private fun write(
        p: String,
        content: String,
        append: Boolean,
    ): String {
        if (p.isBlank()) return "error: no path"
        val q = path(if ('/' in p || p.startsWith("~")) p else "~/notes/$p")
        return runCatching {
            val proc = proot.process("mkdir -p \"\$(dirname $q)\" && cat ${if (append) ">>" else ">"} $q").redirectErrorStream(true).start()
            proc.outputStream.use { it.write((if (append) "\n" + content else content).toByteArray()) }
            val out = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() == 0) "ok" else "error: $out"
        }.getOrElse { "error: ${it.message}" }
    }

    @WorkerThread
    private fun sh(script: String): String =
        runCatching {
            val proc = proot.process(script).redirectErrorStream(true).start()
            proc.outputStream.close()
            val out = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            out.ifBlank { "(пусто)" }
        }.getOrElse { "error: ${it.message}" }

    @WorkerThread
    private fun onMain(f: () -> String): String {
        val done = java.util.concurrent.CountDownLatch(1)
        var out = "error: the phone didn't answer"
        main.post {
            out = runCatching(f).getOrElse { "error: ${it.message}" }
            done.countDown()
        }
        done.await(MAIN_WAIT_S, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    private fun post(f: () -> Unit) {
        main.post { if (!closed) f() }
    }

    companion object {
        private const val TAG = "phone-talker"
        private const val ROUNDS = 3
        private const val KEEP_RECENT = 8
        private val PARALLEL = listOf("параллел", "одновремен", "заодно", "в то же время", "parallel", "at the same time", "meanwhile", "simultaneous")
        private const val COMPACT_AT = 0.6
        private const val SUMMARY_TOKENS = 400
        private const val SUMMARY =
            "Summarize this conversation between a user and their phone assistant for the assistant itself, so it can go on " +
                "without the full text: the user's facts and preferences, decisions, file names and their contents in short, " +
                "tasks given to the big agent and their state, open questions. Write it in the user's language, as short notes, " +
                "under 150 words."
        private const val MAIN_WAIT_S = 10L
        private val MAX_CHARS = PhoneModel.CONTEXT * 3
        private const val TOOL_CHARS = 2_000
        private val LANE = Regex("[A-Za-z0-9]+")

        private const val SYSTEM =
            "You are the voice of a personal assistant on the user's phone and run on the phone itself, offline. The user " +
                "talks by voice, and speech recognition makes mistakes. Your replies are read aloud: answer in the user's " +
                "language in one or two short sentences, with no markdown, lists or emoji. Do simple things yourself with tools: " +
                "notes and documents in the phone's Linux (in ~/notes), timers, alarms, opening apps, the flashlight, volume and Do Not Disturb; " +
                "Wi-Fi, Bluetooth and brightness only open their panel, as Android doesn't let apps switch them. Anything that needs the internet, research, code, " +
                "complex reasoning or many steps goes to the big agent through agent_task; don't invent facts. The big agent " +
                "has one session 'main' by default: queue new tasks (mode 'queue'); open a parallel session (mode 'new') only " +
                "when the user explicitly asks for things in parallel or at the same time; interrupt (mode 'now' or agent_stop) " +
                "only when they ask to stop, cancel or switch. When they just want to chat, discuss or get advice, answer " +
                "yourself without tools. Each user message ends with the agent's state in parentheses. About yourself, if asked: you " +
                "are Qwen3.5 4B running on the phone's own chip, GPU when it can, with a 32 thousand token context; older parts of " +
                "a long conversation get summarized."

        private fun tool(
            name: String,
            description: String,
            props: JSONObject,
            required: List<String>,
        ) = JSONObject().put("type", "function").put(
            "function",
            JSONObject().put("name", name).put("description", description)
                .put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required))),
        )

        private fun str(description: String? = null) = JSONObject().put("type", "string").apply { description?.let { put("description", it) } }

        private val TOOLS =
            JSONArray()
                .put(tool("read_file", "Read a text file in the phone's Linux home.", JSONObject().put("path", str()), listOf("path")))
                .put(tool("write_file", "Create or overwrite a text file (Markdown is fine) in the phone's Linux home.", JSONObject().put("path", str()).put("content", str()), listOf("path", "content")))
                .put(tool("append_file", "Append text to the end of a file.", JSONObject().put("path", str()).put("content", str()), listOf("path", "content")))
                .put(tool("open_app", "Open an Android app by its name.", JSONObject().put("name", str()), listOf("name")))
                .put(
                    tool(
                        "set_timer",
                        "Start a countdown timer.",
                        JSONObject().put("minutes", JSONObject().put("type", "number")).put("label", str()),
                        listOf("minutes"),
                    ),
                ).put(tool("set_alarm", "Set an alarm at a time of day.", JSONObject().put("time", str("HH:MM, 24h")).put("label", str()), listOf("time")))
                .put(
                    tool(
                        "phone_setting",
                        "Change a phone setting.",
                        JSONObject()
                            .put("setting", JSONObject().put("type", "string").put("enum", JSONArray(listOf("volume", "brightness", "wifi", "bluetooth", "flashlight", "do_not_disturb"))))
                            .put("value", str("on, off, or a percent")),
                        listOf("setting", "value"),
                    ),
                ).put(tool("list_files", "List files in a folder of the phone's Linux home.", JSONObject().put("folder", str()), listOf("folder")))
                .put(
                    tool(
                        "agent_task",
                        "Give a task to the big cloud agent (a strong coding/research agent with full access to the phone's Linux, internet and files). " +
                            "Use for anything needing research, the internet, code, complex reasoning or many steps. mode: 'queue' adds it after the current task " +
                            "in the same session (default, saves tokens); 'new' starts a parallel session, only when the user explicitly asks for things in " +
                            "parallel; 'now' interrupts the current task and does this instead.",
                        JSONObject().put("task", str()).put("mode", JSONObject().put("type", "string").put("enum", JSONArray(listOf("queue", "new", "now"))))
                            .put("session", str("which session for queue/now; default the main one")),
                        listOf("task", "mode"),
                    ),
                ).put(tool("agent_stop", "Stop what the big agent is doing in a session.", JSONObject().put("session", str()), emptyList()))
                .put(tool("agent_status", "Get what the big agent is doing now, from its sessions.", JSONObject().put("session", str()), emptyList()))
    }
}
