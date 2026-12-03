package dev.omalauncher.hearing

import dev.omalauncher.widgets.lang.SPEECH_ENGINES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptsTest {
    @Test fun theWritingTellsAPairApart() {
        val pair = listOf("ru-RU", "zh-TW")
        assertEquals("ru-RU", Scripts.languageOf("Привет, как дела?", pair))
        assertEquals("zh-TW", Scripts.languageOf("你好，今天天氣很好", pair))
        assertEquals("en-US", Scripts.languageOf("Hello there", listOf("zh-TW", "en-US")))
        assertEquals("ja", Scripts.languageOf("こんにちは", listOf("ja", "en")))
    }

    @Test fun oneLanguageIsThatLanguage() = assertEquals("ru-RU", Scripts.languageOf("hello", listOf("ru-RU")))

    @Test fun twoLanguagesInOneWritingStayUnknown() {
        assertNull(Scripts.languageOf("Привіт", listOf("ru-RU", "uk-UA")))
        assertNull(Scripts.languageOf("123", listOf("ru-RU", "zh-TW")))
    }

    @Test fun everyModelIsAnEngineWidgetsCanAskFor() = assertTrue(LocalModel.ALL.all { it.id in SPEECH_ENGINES })
}
