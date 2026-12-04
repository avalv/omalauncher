package dev.omalauncher.widgets.runtime

import dev.omalauncher.voice.ClaudeLink
import dev.omalauncher.voice.LinkEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatTest {
    @Test fun claudeRunsBareWithTheWidgetsModelAndPrompt() {
        val c = AgentChat.command("claude", "haiku", "Translate. It's \"exact\".")
        assertTrue(c.startsWith("exec claude -p --input-format stream-json --output-format stream-json"))
        for (flag in listOf("--tools ''", "--setting-sources ''", "--strict-mcp-config", "--disable-slash-commands", "--no-session-persistence", "--model 'haiku'")) assertTrue(flag, flag in c)
        assertTrue(c.endsWith("--system-prompt 'Translate. It'\\''s \"exact\".'"))
        val plain = AgentChat.command("claude", null, " ")
        assertFalse("--model" in plain)
        assertFalse("--system-prompt" in plain)
    }

    @Test fun onlyKnownAgentsAndPlainModelNames() {
        for ((agent, model) in listOf("bash" to null, "claude" to "haiku; rm -rf ~", "claude" to "a b", "claude" to "$(x)")) {
            assertTrue("$agent $model", runCatching { AgentChat.command(agent, model, null) }.isFailure)
        }
        AgentChat.command("claude", "claude-haiku-5-5[1m]", null)
    }

    @Test fun effortGoesToClaudeOnlyAsOneOfItsLevels() {
        assertTrue(AgentChat.command("claude", "opus", null, "low").contains(" --effort low"))
        assertFalse("--effort" in AgentChat.command("claude", "opus", null))
        assertTrue(runCatching { AgentChat.command("claude", "opus", null, "low; rm -rf ~") }.isFailure)
    }

    @Test fun aRecordedReplyStreamsThenEnds() {
        val sent = ArrayList<String>()
        val link = ClaudeLink { sent += it }
        assertEquals(listOf(LinkEvent.Ready), link.open(null))
        link.prompt("<say from=\"ru\" to=\"zh-TW\">Сколько стоит этот чай?</say>")
        assertTrue(sent.last().contains("\"type\":\"user\""))
        val events = RECORDED.flatMap { link.read(it) }
        assertEquals("這杯茶多少錢？", events.filterIsInstance<LinkEvent.Text>().joinToString("") { it.text })
        assertEquals(LinkEvent.Done(), events.last())
    }

    @Test fun codexRunsItsAppServerWithTheWidgetsPromptReadOnly() {
        assertEquals("exec codex app-server", AgentChat.command("codex", "gpt-5", "x"))
        val sent = ArrayList<String>()
        val link = AgentChat.link("codex", "gpt-5", "Translate.") { sent += it }
        assertTrue(link.open(null).isEmpty())
        assertTrue(sent.single().contains("\"initialize\""))
        assertTrue(link.read("""{"id":1,"result":{}}""").isEmpty())
        val start = sent.first { it.contains("thread/start") }
        for (part in listOf("\"approvalPolicy\":\"never\"", "\"sandbox\":\"read-only\"", "\"baseInstructions\":\"Translate.\"", "\"model\":\"gpt-5\"", "\"ephemeral\":true")) assertTrue(part, part in start)
        assertTrue("the Voice's own instructions stay out", "developerInstructions" !in start)
        assertTrue(LinkEvent.Ready in link.read("""{"id":2,"result":{"thread":{"id":"t1"}}}"""))
        link.prompt("<say from=\"ru\" to=\"zh-TW\">Где аптека?</say>")
        assertTrue(sent.last().contains("turn/start"))
        val events =
            listOf(
                """{"id":3,"result":{"turn":{"id":"u1"}}}""",
                """{"method":"item/agentMessage/delta","params":{"itemId":"m1","delta":"藥局"}}""",
                """{"method":"item/agentMessage/delta","params":{"itemId":"m1","delta":"在哪裡？"}}""",
                """{"method":"turn/completed","params":{"turn":{"id":"u1","status":"completed"}}}""",
            ).flatMap { link.read(it) }
        assertEquals("藥局在哪裡？", events.filterIsInstance<LinkEvent.Text>().joinToString("") { it.text })
        assertEquals(LinkEvent.Done(), events.last())
    }

    @Test fun aReplyIsSpokenSentenceBySentenceAsItArrives() {
        assertEquals(listOf("Hello there."), AgentChat.sentences("Hello there. How a", done = false))
        assertEquals(listOf("Hello there.", "How are"), AgentChat.sentences("Hello there. How are", done = true))
        assertEquals(listOf("請問最近的藥局在哪裡？", "謝謝！"), AgentChat.sentences("請問最近的藥局在哪裡？謝謝！", done = false))
        assertEquals(listOf("Это стоит 3.5 доллара."), AgentChat.sentences("Это стоит 3.5 доллара. Ещ", done = false))
        assertEquals(listOf("«Да!»", "Нет"), AgentChat.sentences("«Да!» Нет", done = true))
        assertEquals(listOf("one", "two"), AgentChat.sentences("one\ntwo", done = true))
        assertEquals(emptyList<String>(), AgentChat.sentences("", done = true))
        assertEquals(emptyList<String>(), AgentChat.sentences("Wait", done = false))
    }

    private companion object {
        val RECORDED =
            listOf(
                """{"type":"system","subtype":"init","session_id":"s1"}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"這"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"杯茶多少錢？"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"result","subtype":"success","is_error":false,"result":"這杯茶多少錢？","session_id":"s1"}""",
            )
    }
}
