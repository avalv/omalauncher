package dev.omalauncher.assistant

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.audio.AudioBus
import dev.omalauncher.hearing.Ask
import dev.omalauncher.hearing.Ears
import dev.omalauncher.hearing.Heard
import dev.omalauncher.hearing.Listening
import dev.omalauncher.hearing.Phrase
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.Proot
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.VOICE_LINKS
import dev.omalauncher.widgets.render.Markdown
import dev.omalauncher.widgets.render.MarkdownLook
import dev.omalauncher.widgets.runtime.AgentChat
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

@MainThread
class Assistant(
    private val context: Context,
    private val proot: Proot,
    private val agents: AgentStore,
    private val speaker: Speaker,
    private val bus: AudioBus,
    private val voiceOf: () -> Triple<String?, String?, Float>,
) {

    enum class TalkerKind { Phone, Claude, Codex, Off }

    private val prefs = context.getSharedPreferences("assistant", Context.MODE_PRIVATE)

    val conversations = Conversations(File(context.filesDir, "assistant")).also { it.load() }

    var current by mutableStateOf<String?>(null)
        private set
    val lines = mutableStateListOf<Line>()
    val runs = mutableStateListOf<AgentRun>()

    var permission by mutableStateOf(runCatching { Permission.valueOf(prefs.getString("permission", null) ?: "") }.getOrDefault(Permission.Auto))
        private set
    var talkerKind by mutableStateOf(runCatching { TalkerKind.valueOf(prefs.getString("talker", null) ?: "") }.getOrDefault(TalkerKind.Claude))
        private set
    var agentBin by mutableStateOf(prefs.getString("agent", null))
        private set
    var replacesVoice by mutableStateOf(prefs.getBoolean("replacesVoice", true))
        private set

    var rate by mutableFloatStateOf(prefs.getFloat("rate", 0f).takeIf { it in MIN_RATE..MAX_RATE } ?: voiceOf().third.coerceIn(MIN_RATE, MAX_RATE))
        private set

    fun chooseRate(r: Float) {
        if (r == rate) return
        rate = r
        prefs.edit().putFloat("rate", r).apply()
        useVoice()
    }

    private fun useVoice() {
        val (language, voice, _) = voiceOf()
        speaker.use(language, voice, rate)
    }

    var thinking by mutableStateOf(false)
        private set
    var voice by mutableStateOf(false)
        private set
    var dictating by mutableStateOf(false)
        private set
    var said by mutableStateOf("")
        private set
    private var dictated: ((String) -> Unit)? = null
    private var meter: AutoCloseable? = null
    var heard by mutableStateOf("")
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    val speaking get() = speaker.speaking

    val voiceAgents: List<Agent> get() = agents.installed.filter { it.bin in VOICE_LINKS }

    val agent: Agent? get() = voiceAgents.firstOrNull { it.bin == conversation?.agent } ?: voiceAgents.firstOrNull { it.bin == agentBin } ?: voiceAgents.firstOrNull { it.bin == agents.default?.bin } ?: voiceAgents.firstOrNull()

    val conversation get() = current?.let(conversations::get)

    private var talker: Chat? = null
    private var reply = StringBuilder()
    private var replyLine = -1
    private var spoken = 0
    private var listening: Listening? = null
    private var hearing: Hearing? = null
    private var sentByHand: String? = null
    private var about: Pair<String, String>? = null
    private val disk = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun choosePermission(p: Permission) {
        permission = p
        prefs.edit().putString("permission", p.name).apply()
    }

    fun chooseTalker(k: TalkerKind) {
        talkerKind = k
        prefs.edit().putString("talker", k.name).apply()
        closeTalker()
        if (k != TalkerKind.Phone) PhoneModel.stopNow()
    }

    fun chooseAgent(bin: String) {
        agentBin = bin
        prefs.edit().putString("agent", bin).apply()
    }

    fun chooseReplacesVoice(on: Boolean) {
        replacesVoice = on
        prefs.edit().putBoolean("replacesVoice", on).apply()
    }

    fun warm() {
        if (talker == null && talkerInUse == TalkerKind.Phone) (makeTalker() as? PhoneTalker)?.warm()
    }

    fun hidden() {
        if (talker is PhoneTalker) closeTalker()
    }

    fun opened(edit: Pair<String, String>?) {
        if (edit != null) {
            newConversation()
            about = edit
            note(edit.first)
        } else if (current == null) {
            conversations.all.firstOrNull()?.let { open(it.id) }
        }
    }

    fun open(id: String) {
        if (id == current) return
        closeAll()
        current = id
        remember(id)
        lines.clear()
        lines += conversations.lines(id)
        about = null
    }

    fun newConversation() {
        closeAll()
        current = null
        remember(null)
        lines.clear()
        about = null
    }

    fun rename(
        id: String,
        title: String,
    ) = conversations.update(id) { it.copy(title = title) }

    fun pin(id: String) = conversations.update(id) { it.copy(pinned = !it.pinned) }

    fun restart(id: String) {
        open(id)
        closeAll()
        note(context.getString(R.string.assistant_restarted))
    }

    fun delete(id: String) {
        val c = conversations.get(id) ?: return
        if (id == current) newConversation()
        conversations.remove(id)
        val ids = c.sessions.values.filter { SAFE_ID.matches(it) }
        if (ids.isEmpty()) return
        val script =
            ids.joinToString("; ") { s ->
                when (c.agent) {
                    "claude" -> "rm -f \$HOME/.claude/projects/*/$s.jsonl"
                    "codex" -> "find \$HOME/.codex/sessions -name '*$s*' -delete"
                    else -> "true"
                }
            }
        disk.execute { runCatching { proot.process(script).start().waitFor() } }
    }

    fun send(
        text: String,
        pictures: List<String> = emptyList(),
    ) {
        val said = text.trim()
        if (said.isEmpty() && pictures.isEmpty()) return
        problem = null
        val id = current ?: start(said)
        if (said.isNotEmpty()) add(Line("me", said))
        pictures.forEach { add(Line("picture", it)) }
        conversations.touch(id)
        if (pictures.isNotEmpty() || talkerInUse == TalkerKind.Off) {
            toAgent("main", "queue", withPictures(said, pictures))
            return
        }
        talk("${board()}<said>$said</said>")
    }

    fun answer(
        run: AgentRun,
        id: String,
        allow: Boolean,
    ) = run.answer(id, allow)

    fun stopRun(run: AgentRun) {
        if (run.lane == "main") return run.stop()
        run.close()
        runs.remove(run)
    }

    fun startDictation(done: (String) -> Unit) {
        if (voice || dictating) return
        dictating = true
        dictated = done
        said = ""
        heard = ""
        listen()
    }

    fun stopDictation() {
        if (!dictating) return
        val t = listOf(said, heard).filter { it.isNotBlank() }.joinToString(" ").trim()
        dictating = false
        said = ""
        heard = ""
        dropListening()
        if (t.isNotEmpty()) dictated?.invoke(t)
        dictated = null
    }

    fun cancelDictation() {
        if (!dictating) return
        dictating = false
        said = ""
        heard = ""
        dictated = null
        dropListening()
    }

    fun startVoice() {
        if (dictating) stopDictation()
        if (voice) return
        voice = true
        heard = ""
        useVoice()
        listen()
    }

    fun cancelHeard() {
        stopVoice()
    }

    fun sendHeard() {
        val t = heard
        if (t.isBlank()) return
        sentByHand = t
        heard = ""
        send(t)
    }

    fun stopVoice(): String {
        val t = heard
        voice = false
        heard = ""
        level = 0f
        dropListening()
        speaker.stop()
        return t
    }

    fun hush() = speaker.stop()

    fun close() {
        stopDictation()
        stopVoice()
        closeAll()
    }

    private fun start(said: String): String {
        val bin = agent?.bin ?: "claude"
        val c = conversations.create(bin)
        conversations.update(c.id) { it.copy(title = said.take(TITLE).ifEmpty { context.getString(R.string.assistant_new) }, first = said.take(80)) }
        current = c.id
        remember(c.id)
        return c.id
    }

    private fun add(l: Line) {
        lines += l
        current?.let { conversations.saveLines(it, lines.toList()) }
    }

    private fun note(text: String) = add(Line("note", text))

    private fun withPictures(
        text: String,
        pictures: List<String>,
    ) = if (pictures.isEmpty()) text else text + "\n\n" + pictures.joinToString("\n") { "[attached file: $it]" }

    private fun board(): String {
        if (runs.isEmpty()) return "<board>no agent sessions yet</board>"
        return "<board>" +
            runs.joinToString("; ") { r ->
                "${r.lane}: " + (if (r.busy) "busy with \"${r.task}\", now ${r.now}" else "idle") + (if (r.queue.isNotEmpty()) ", ${r.queue.size} queued" else "") +
                    (if (r.asks.isNotEmpty()) ", waiting for the user's permission" else "")
            } + "</board>"
    }

    private fun talk(message: String) {
        if (talker != null && talkerOf != talkerInUse && talker?.busy != true) closeTalker()
        val t = talker ?: makeTalker() ?: return toAgent("main", "queue", message.substringAfter("<said>").substringBefore("</said>"))
        val fresh = t.fresh
        if (!thinking) {
            reply = StringBuilder()
            replyLine = -1
            spoken = 0
        }
        thinking = true
        t.ask(if (fresh) recap() + message else message)
    }

    private fun recap(): String {
        val recent = lines.dropLast(1).takeLast(RECALL).filter { it.who == "me" || it.who == "talker" || it.who.startsWith("agent") }
        if (recent.isEmpty()) return ""
        return "<recent>" + recent.joinToString("\n") { "${it.who}: ${it.text}" } + "</recent>\n"
    }

    val talkerKinds: List<TalkerKind>
        get() =
            TalkerKind.entries.filter {
                when (it) {
                    TalkerKind.Off -> true
                    TalkerKind.Phone -> PhoneModel.ready(context)
                    else -> binOf(it) in agents.installed.map(Agent::bin)
                }
            }

    val talkerInUse: TalkerKind
        get() {
            val kinds = talkerKinds
            val chosen = talkerKind.takeIf { it in kinds } ?: kinds.first()
            return if (chosen != TalkerKind.Phone && chosen != TalkerKind.Off && TalkerKind.Phone in kinds && !online()) TalkerKind.Phone else chosen
        }

    private fun online(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun binOf(k: TalkerKind) =
        when (k) {
            TalkerKind.Claude -> "claude"
            TalkerKind.Codex -> "codex"
            TalkerKind.Off, TalkerKind.Phone -> null
        }

    private var talkerOf: TalkerKind? = null

    private fun makeTalker(): Chat? {
        talkerOf = talkerInUse
        if (talkerInUse == TalkerKind.Phone) return PhoneTalker(context, proot, ::board, TalkerEvents(current)).also { talker = it }
        val kind = binOf(talkerInUse) ?: return null
        return Talker(proot, kind, if (kind == "claude") "haiku" else null, TalkerEvents(current)).also { talker = it }
    }

    private inner class TalkerEvents(
        private val conversation: String?,
    ) : Talker.Events {
        override fun retract() {
            reply = StringBuilder()
            if (replyLine in lines.indices) {
                lines.removeAt(replyLine)
                replyLine = -1
            }
            spoken = 0
        }

        override fun directive(line: String) {
            if (current != conversation && conversation != null) return
            DIRECTIVE.find(line)?.let { m -> act(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) }
        }

        override fun text(delta: String) {
            reply.append(delta)
            val shown = visible(reply.toString(), done = false)
            if (shown.isNotBlank()) {
                if (replyLine < 0 || replyLine >= lines.size) {
                    lines += Line("talker", shown)
                    replyLine = lines.lastIndex
                } else {
                    lines[replyLine] = lines[replyLine].copy(text = shown)
                }
            }
            speakSome(shown, done = false)
        }

        override fun done(error: String?) {
            thinking = talker?.busy == true
            val full = reply.toString()
            val shown = visible(full, done = true)
            if (replyLine in lines.indices) lines[replyLine] = lines[replyLine].copy(text = shown) else if (shown.isNotBlank()) lines += Line("talker", shown)
            current?.let { conversations.saveLines(it, lines.toList()) }
            speakSome(shown, done = true)
            replyLine = -1
            reply = StringBuilder()
            spoken = 0
            if (error != null && full.isBlank()) problem = context.getString(R.string.assistant_talker_failed)
            for (m in DIRECTIVE.findAll(full)) act(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
        }
    }

    private fun act(
        verb: String,
        mode: String,
        lane: String,
        rest: String,
    ) {
        when (verb) {
            "agent" -> toAgent(lane.ifEmpty { "main" }, mode, rest.trim())
            "stop" -> runs.firstOrNull { it.lane == lane.ifEmpty { rest.trim() } }?.let(::stopRun)
        }
    }

    private fun toAgent(
        lane: String,
        mode: String,
        task: String,
    ) {
        if (task.isBlank()) return
        if (agent != null) reloaded = false
        val bin =
            agent?.bin ?: return run {
                if (reloaded) {
                    problem = context.getString(R.string.assistant_no_agent)
                } else {
                    reloaded = true
                    disk.execute {
                        agents.load()
                        main.post { toAgent(lane, mode, task) }
                    }
                }
            }
        val text = about?.second?.let { "$it\n\n$task" }.also { about = null } ?: task
        val run =
            when (mode) {
                "new" -> if (runs.none { it.busy }) runs.firstOrNull { it.lane == "main" } ?: newRun(bin, "main") else newRun(bin, nextLane())
                else -> runs.firstOrNull { it.lane == lane } ?: runs.firstOrNull { it.lane == "main" } ?: newRun(bin, "main")
            }
        if (mode == "now") run.instead(text) else run.give(text)
    }

    private fun nextLane(): String {
        val used = runs.map { it.lane } + conversation?.sessions?.keys.orEmpty()
        return ((used.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 1) + 1).toString()
    }

    private fun newRun(
        bin: String,
        lane: String,
    ): AgentRun {
        val resume = conversation?.sessions?.get(lane)
        return AgentRun(context, proot, bin, lane, resume, { permission }, RunEvents()).also { runs += it }
    }

    private inner class RunEvents : AgentRun.Events {
        override fun session(
            run: AgentRun,
            id: String,
        ) {
            val c = current ?: return
            conversations.update(c) { it.copy(sessions = it.sessions + (run.lane to id)) }
        }

        override fun replied(
            run: AgentRun,
            text: String,
        ) {
            add(Line("agent:${run.lane}", text))
            if (talker != null && talkerInUse != TalkerKind.Off) {
                talk("${board()}<result session=\"${run.lane}\">$text</result>")
            } else if (voice) {
                AgentChat.sentences(plain(text), true).forEach(speaker::speak)
            }
        }

        override fun failed(
            run: AgentRun,
            message: String,
        ) {
            note(context.getString(R.string.assistant_agent_failed, message))
        }

        override fun changed(run: AgentRun) {}
    }

    private fun visible(
        text: String,
        done: Boolean,
    ): String {
        val ls = text.split('\n')
        val keep = ls.filterIndexed { i, l -> !l.trimStart().startsWith("@") && (done || i < ls.lastIndex || !l.trimStart().startsWith("@")) }
        return keep.joinToString("\n").trim()
    }

    private fun plain(text: String) = Markdown.render(text, PLAIN).text

    private fun speakSome(
        shown: String,
        done: Boolean,
    ) {
        if (!voice) return
        val all = AgentChat.sentences(plain(shown), done)
        while (spoken < all.size) speaker.speak(all[spoken++])
    }

    private fun listen() {
        val ask = Ask(listOf(Locale.getDefault()), pauseMs = PAUSE_MS)
        val engine = Ears.pick(context, ask)
        if (engine == null) {
            problem = context.getString(R.string.assistant_no_hearing)
            voice = false
            dictating = false
            return
        }
        dropListening()
        val h = Hearing()
        hearing = h
        listening = engine.listen(context, bus, ask, h)
        meter = bus.listen(Meter(), failed = {})
    }

    private fun dropListening() {
        hearing = null
        listening?.cancel()
        listening = null
        meter?.close()
        meter = null
        level = 0f
    }

    private inner class Meter : AudioBus.Listener {
        private var sum = 0.0
        private var count = 0

        override fun heard(frame: FloatArray) {
            for (x in frame) sum += x * x
            count += frame.size
            if (count < AudioBus.RATE / METER_HZ) return
            val rms = kotlin.math.sqrt(sum / count)
            sum = 0.0
            count = 0
            val l = ((20 * kotlin.math.log10(rms.coerceAtLeast(1e-6)) + 60) / 45).toFloat().coerceIn(0f, 1f)
            main.post { if (meter != null) level = l }
        }
    }

    private inner class Hearing : Heard {
        override fun partial(text: String) {
            if (hearing !== this) return
            if (dictating) {
                heard = text
                return
            }
            if (!voice) return
            val words = text.trim().lowercase().split(Regex("\\s+")).map { w -> w.filter(Char::isLetter) }.filter { it.length >= 2 }
            if (speaker.speaking && (words.size >= BARGE_WORDS || words.singleOrNull() in STOPS)) speaker.stop()
            heard = text
        }

        override fun phrase(phrase: Phrase) {
            if (hearing !== this) return
            if (dictating) {
                heard = ""
                phrase.text.trim().takeIf { it.isNotEmpty() }?.let { said = if (said.isEmpty()) it else "$said $it" }
                return
            }
            if (!voice) return
            level = 0f
            val t = phrase.text.trim()
            val hand = sentByHand
            sentByHand = null
            heard = ""
            if (hand != null && (t == hand || t.startsWith(hand) || hand.startsWith(t))) return
            heardPhrase(t)
        }

        override fun ended(error: String?) {
            if (hearing !== this) return
            hearing = null
            listening = null
            if (dictating) {
                if (error != null) {
                    problem = error
                    dictating = false
                    dictated = null
                } else {
                    listen()
                }
                return
            }
            if (!voice) return
            if (error != null) {
                problem = error
                voice = false
            } else {
                listen()
            }
        }
    }

    fun heardPhrase(t: String) {
        if (t.isEmpty() || noise(t)) return
        send(t)
    }

    fun debugConversations(): String =
        conversations.all.joinToString("\n") { "${it.id} | ${it.title} | ${conversations.lines(it.id).size} lines" } + "\nfiles:\n" +
            File(context.filesDir, "assistant").listFiles().orEmpty().sortedBy { it.lastModified() }.joinToString("\n") {
                "${it.name} ${it.length()} ${java.text.SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(it.lastModified())}"
            }

    fun debugDelete(prefix: String) = conversations.all.filter { it.title.startsWith(prefix) }.map { it.id }.forEach(::delete)

    fun debugCompact() = (talker as? PhoneTalker)?.compactNow()

    fun debugState(): String =
        buildString {
            (talker as? PhoneTalker)?.let { appendLine("phone history: ${it.historySize} messages") }
            appendLine("state: $talkerInUse${if (talker != null) " (open)" else ""}, thinking $thinking, voice $voice, dictating $dictating, problem $problem")
            appendLine(PhoneModel.status())
            appendLine("agents: ${agents.installed.joinToString { it.bin }}; voice agents: ${voiceAgents.joinToString { it.bin }}; agent ${agent?.bin}")
            for (r in runs) appendLine("run ${r.lane}: busy ${r.busy}, task ${r.task}, now ${r.now}, queue ${r.queue.size}, asks ${r.asks.joinToString { it.what }}")
            for (l in lines.takeLast(DEBUG_LINES)) appendLine("${l.who}: ${l.text.replace('\n', ' ').take(300)}")
        }

    private fun noise(t: String): Boolean {
        val words = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        if (words.size == 1 && words[0] in STOPS) return false
        val echo = speaker.speaking || System.currentTimeMillis() - lastSpoke < ECHO_MS
        if (echo && words.size < BARGE_WORDS) return true
        val waiting = runs.any { it.asks.isNotEmpty() }
        return !waiting && words.size == 1 && words[0] in FILLERS
    }

    private var lastSpoke = 0L

    private var reloaded = false

    private fun remember(id: String?) = prefs.edit().putString("current", id).apply()

    init {
        prefs.getString("current", null)?.takeIf { conversations.get(it) != null }?.let { id ->
            current = id
            lines += conversations.lines(id)
        }
    }

    init {
        MainScope().launch { snapshotFlow { speaker.speaking }.collect { if (!it) lastSpoke = System.currentTimeMillis() } }
    }

    private fun closeTalker() {
        talker?.close()
        talker = null
        thinking = false
    }

    private fun closeAll() {
        closeTalker()
        runs.forEach { it.close() }
        runs.clear()
    }

    private val attachDir get() = File(proot.home, ".cache/omalauncher/assistant").apply { mkdirs() }

    fun newPictureFile() = File(attachDir, "photo-${System.currentTimeMillis()}.jpg")

    fun pictureFile(f: File): String? = proot.guestPath(f)

    @WorkerThread
    fun picture(uri: Uri): String? {
        val ext = context.contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"
        val f = File(attachDir, "file-${System.currentTimeMillis()}-${(0..999).random()}.$ext")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
            proot.guestPath(f)
        }.getOrNull()
    }

    @WorkerThread
    fun thumbnail(guest: String): ImageBitmap? =
        runCatching {
            val f = proot.hostFile(guest)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            val scale = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / THUMB).coerceAtLeast(1))
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = scale })?.asImageBitmap()
        }.getOrNull()

    companion object {
        private const val TITLE = 40
        private const val THUMB = 400
        private const val BARGE_WORDS = 2
        private val STOPS = setOf("стоп", "хватит", "отмена", "нет", "stop", "cancel", "no", "wait", "подожди", "погоди")
        private const val DEBUG_LINES = 12
        private const val ECHO_MS = 1200L
        private val FILLERS = setOf("ага", "угу", "ой", "ох", "ах", "эх", "эм", "мм", "хм", "а", "о", "э", "ну", "okay", "ok", "oh", "ohh", "ah", "uh", "um", "hm", "hmm")
        private val PLAIN = MarkdownLook(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.Color.Gray, androidx.compose.ui.graphics.Color.Black)
        private const val METER_HZ = 16
        const val MIN_RATE = 0.8f
        const val MAX_RATE = 2f
        private const val RECALL = 12
        private const val PAUSE_MS = 700
        private val SAFE_ID = Regex("[A-Za-z0-9-]{8,80}")
        private val DIRECTIVE = Regex("""(?m)^\s*@(agent|stop)\s*(queue|new|now)?\s*([A-Za-z0-9]*)\s*:?\s*(.*)$""")
    }
}
