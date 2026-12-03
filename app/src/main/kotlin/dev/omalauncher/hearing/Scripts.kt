package dev.omalauncher.hearing

import java.lang.Character.UnicodeScript
import java.util.Locale

object Scripts {
    fun languageOf(
        text: String,
        asked: List<String>,
    ): String? {
        if (asked.size == 1) return asked[0]
        val counts = HashMap<UnicodeScript, Int>()
        text.codePoints().filter(Character::isLetter).forEach { counts.merge(family(UnicodeScript.of(it)), 1, Int::plus) }
        val main = counts.maxByOrNull { it.value }?.key ?: return null
        return asked.filter { scriptOf(it) == main }.singleOrNull()
    }

    fun scriptOf(tag: String): UnicodeScript? {
        val locale = Locale.forLanguageTag(tag)
        val name = locale.getDisplayLanguage(locale)
        return name.codePoints().filter(Character::isLetter).toArray().firstOrNull()?.let { family(UnicodeScript.of(it)) }
    }

    private fun family(script: UnicodeScript) =
        when (script) {
            UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> UnicodeScript.HAN
            else -> script
        }
}
