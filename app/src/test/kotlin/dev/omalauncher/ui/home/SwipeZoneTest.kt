package dev.omalauncher.ui.home

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.SwipeZone
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeZoneTest {
    @Test fun thirdsOfTheWidth() {
        assertEquals(SwipeZone.LEFT, swipeZone(0f, 900))
        assertEquals(SwipeZone.LEFT, swipeZone(299f, 900))
        assertEquals(SwipeZone.CENTER, swipeZone(300f, 900))
        assertEquals(SwipeZone.CENTER, swipeZone(599f, 900))
        assertEquals(SwipeZone.RIGHT, swipeZone(600f, 900))
        assertEquals(SwipeZone.RIGHT, swipeZone(900f, 900))
        assertEquals(SwipeZone.LEFT, swipeZone(-20f, 900))
        assertEquals(SwipeZone.CENTER, swipeZone(10f, 0))
    }

    @Test fun zonesAreUnsetByDefault() {
        val style = StyleFile.decode(emptyMap()).style
        for (setting in Style.SWIPE_UP_ZONES + Style.SWIPE_DOWN_ZONES) assertNull(style[setting])
        assertEquals("none", style[Style.SWIPE_DOWN])
    }

    @Test fun readsZonesAndSystemPanels() {
        val table =
            Toml.parse(
                """
                [gestures]
                swipe-down = "notifications"
                swipe-down-left = "notifications"
                swipe-down-right = "quick-settings"
                swipe-up-center = "controls.owl"
                """.trimIndent(),
            )
        val decoded = StyleFile.decode(table)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals("notifications", decoded.style[Style.SWIPE_DOWN])
        assertEquals("notifications", decoded.style[Style.SWIPE_DOWN_ZONES[SwipeZone.LEFT.ordinal]])
        assertNull(decoded.style[Style.SWIPE_DOWN_ZONES[SwipeZone.CENTER.ordinal]])
        assertEquals("quick-settings", decoded.style[Style.SWIPE_DOWN_ZONES[SwipeZone.RIGHT.ordinal]])
        assertEquals("controls.owl", decoded.style[Style.SWIPE_UP_ZONES[SwipeZone.CENTER.ordinal]])
    }

    @Test fun writesOnlyTheZonesThatAreSet() {
        val style = StyleFile.decode(emptyMap()).style.with(Style.SWIPE_DOWN_ZONES[SwipeZone.RIGHT.ordinal], "quick-settings")
        val out = StyleFile.encode(emptyMap(), style)
        assertEquals("quick-settings", out["gestures.swipe-down-right"])
        assertEquals(listOf("gestures.swipe-down-right"), out.keys.filter { it.startsWith("gestures.") })
        assertTrue(Toml.write(out).contains("swipe-down-right = \"quick-settings\""))
    }
}
