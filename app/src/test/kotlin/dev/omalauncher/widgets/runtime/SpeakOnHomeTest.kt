package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class SpeakOnHomeTest {
    private val spoken = ArrayList<String>()

    private val errors = ArrayList<String>()

    private var listened: LongRange? = null

    private val base = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private val services =
        object : Services by base {
            override fun listened(owner: Any) = listened

            override fun speak(
                owner: Any,
                text: String,
                language: String?,
                rate: Float?,
                voice: String?,
            ) {
                spoken += text
            }
        }

    private fun widget() = WidgetInstance(Compiler.compile("widget \"t\" {\n meta { owl: 31 }\n every frame { speak(\"hi\") }\n Text { text: 1 } }"), services, { errors += it })

    @Test fun aTileOnHomeSpeaksOnItsOwnOnlyWhileItsMicIsOn() {
        val w = widget()
        w.frame(0.016)
        assertEquals(emptyList<String>(), spoken)
        assertTrue(errors.toString(), errors.single().contains("while this widget's microphone is on"))

        listened = 0L..Long.MAX_VALUE
        w.frame(0.016)
        assertEquals(listOf("hi"), spoken)

        listened = 0L..1L
        w.frame(0.016)
        assertEquals(listOf("hi"), spoken)
    }
}
