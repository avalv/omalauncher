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
    private val events: Talker.Events,
) : Chat {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "phone-talker").apply { isDaemon = true } }
    private val history = mutableListOf<JSONObject>()

    @Volatile private var server: PhoneModel.Server? = null

    @Volatile private var closed = false
    private var saved = false

    @MainThread
    override fun ask(text: String) {
        worker.execute { turn(text) }
    }

    @MainThread
    fun warm() {
        worker.execute { serverOrNull() }
    }

    @MainThread
    override fun close() {
        closed = true
        worker.execute {
            server?.stop()
            server = null
        }
        worker.shutdown()
    }

    @WorkerThread
    private fun serverOrNull(): PhoneModel.Server? {
        server?.takeIf { it.alive }?.let { return it }
        if (closed) return null
        return PhoneModel.start(context).also { server = it }
    }

    @WorkerThread
    private fun turn(text: String) {
        val s = serverOrNull() ?: return post { events.done("phone model") }
        history += JSONObject().put("role", "user").put("content", userText(text))
        trim()
        var error: String? = null
        for (round in 0 until ROUNDS) {
            val reply = runCatching { complete(s) }.getOrElse {
                Log.w(TAG, "the phone model failed", it)
                error = it.message ?: "phone model"
                null
            } ?: break
            val message = JSONObject().put("role", "assistant").put("content", reply.text)
            if (reply.calls.isEmpty()) {
                history += message
                break
            }
            message.put("tool_calls", JSONArray(reply.calls.map { it.json }))
            history += message
            for (c in reply.calls) history += JSONObject().put("role", "tool").put("tool_call_id", c.id).put("content", run(c))
        }
        if (!saved) {
            saved = true
            PhoneModel.save(s)
        }
        val e = error
        post { events.done(e) }
    }

    private fun userText(text: String): String {
        val said = text.substringAfter("<said>", "").substringBefore("</said>")
        val result = Regex("""<result session="([^"]*)">([\s\S]*)</result>""").find(text)
        val state = "(" + board().removePrefix("<board>").removeSuffix("</board>") + ")"
        return when {
            result != null -> "Большой агент ответил в сессии '${result.groupValues[1]}': ${result.groupValues[2]}\nПерескажи мне главное одной-двумя фразами. $state"
            said.isNotEmpty() -> "$said\n$state"
            else -> text
        }
    }

    private fun trim() {
        while (history.size > KEEP) history.removeAt(0)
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
                val delta = JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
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
                val mode = a.optString("mode").takeIf { it in setOf("queue", "new", "now") } ?: "queue"
                val lane = a.optString("session").takeIf { it.isNotBlank() && mode != "new" }?.let { "$it" } ?: ""
                val task = a.optString("task").replace('\n', ' ').trim()
                if (task.isEmpty()) return "error: empty task"
                post { events.text("\n@agent $mode $lane: $task\n") }
                when (mode) {
                    "new" -> "передано агенту в новой параллельной сессии"
                    "now" -> "агент бросил текущее и делает это"
                    else -> "поставлено агенту в очередь"
                }
            }
            "agent_stop" -> {
                val lane = a.optString("session").ifBlank { "main" }
                post { events.text("\n@stop $lane\n") }
                "остановлено"
            }
            "agent_status" -> board()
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

    private fun post(f: () -> Unit) {
        main.post { if (!closed) f() }
    }

    companion object {
        private const val TAG = "phone-talker"
        private const val ROUNDS = 3
        private const val KEEP = 24

        private const val SYSTEM =
            "You are the voice of a personal assistant on the user's phone and run on the phone itself, offline. The user " +
                "talks by voice, and speech recognition makes mistakes. Your replies are read aloud: answer in the user's " +
                "language in one or two short sentences, with no markdown, lists or emoji. Do simple things yourself with tools: " +
                "notes and documents in the phone's Linux (in ~/notes). Anything that needs the internet, research, code, " +
                "complex reasoning or many steps goes to the big agent through agent_task; don't invent facts. The big agent " +
                "has one session 'main' by default: queue new tasks (mode 'queue'); open a parallel session (mode 'new') only " +
                "when the user explicitly asks for things in parallel or at the same time; interrupt (mode 'now' or agent_stop) " +
                "only when they ask to stop, cancel or switch. When they just want to chat, discuss or get advice, answer " +
                "yourself without tools. Each user message ends with the agent's state in parentheses."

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
                .put(tool("list_files", "List files in a folder of the phone's Linux home.", JSONObject().put("folder", str()), listOf("folder")))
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
