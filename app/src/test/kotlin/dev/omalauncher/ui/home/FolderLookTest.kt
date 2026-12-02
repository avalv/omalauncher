package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.HomeFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderLookTest {
    @Test fun spacesNameAFolderWithoutAName() {
        assertNull(HomeFile.folderName(""))
        assertEquals(" ", HomeFile.folderName("   "))
        assertEquals("Work", HomeFile.folderName("  Work "))
        for (blank in listOf(" ", " ", "​", "ㅤ", " ⠀ ")) assertNull(blank, HomeFile.shownName(HomeFile.folderName(blank)))
        assertEquals("Work", HomeFile.shownName("Work"))
        assertNull(HomeFile.shownName(null))
    }

    @Test fun defaultsKeepTheCenteredFolder() {
        val style = StyleFile.decode(emptyMap()).style
        assertEquals("center", style[Style.FOLDER_OPEN])
        assertEquals(0.6, style[Style.FOLDER_DIM], 0.0)
        assertEquals("accent", style[Style.FOLDER_BORDER])
        assertEquals(0, style[Style.FOLDER_COLUMNS])
        assertEquals("auto", style[Style.FOLDER_LABELS])
        assertEquals("home", style[Style.FOLDER_APP_TILES])
        assertTrue(StyleFile.encode(emptyMap(), style).keys.none { it.startsWith("folders.") })
    }

    @Test fun readsTheFolderSection() {
        val decoded =
            StyleFile.decode(
                Toml.parse(
                    """
                    [folders]
                    open = "in-place"
                    dim = 0.2
                    border = "none"
                    labels = "shown"
                    app-tiles = "bare"
                    columns = 3
                    """.trimIndent(),
                ),
            )
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals("in-place", decoded.style[Style.FOLDER_OPEN])
        assertEquals("none", decoded.style[Style.FOLDER_BORDER])
        assertEquals(3, decoded.style[Style.FOLDER_COLUMNS])
        val bad = StyleFile.decode(mapOf("folders.open" to "sideways"))
        assertEquals("center", bad.style[Style.FOLDER_OPEN])
        assertEquals(1, bad.problems.size)
    }

    @Test fun anchoredFolderGrowsFromItsIconAndStaysOnScreen() {
        val density = Density(1f)
        val centered = FolderGeometry(1000, 2000, 200f, 200f, 0, 4, density)
        assertEquals(500, centered.panel.center.x)
        val icon = IntRect(800, 1800, 1000, 2000)
        val anchored = FolderGeometry(1000, 2000, 200f, 200f, 0, 4, density, anchor = icon)
        assertTrue(anchored.panel.right <= 1000 - 16)
        assertTrue(anchored.panel.bottom <= 2000 - 16)
        assertEquals(centered.panel.width, anchored.panel.width)
        val middle = IntRect(400, 900, 600, 1100)
        assertEquals(500, FolderGeometry(1000, 2000, 200f, 200f, 0, 4, density, anchor = middle).panel.center.x)
    }

    @Test fun untitledFolderHasNoHeaderBand() {
        val density = Density(1f)
        val titled = FolderGeometry(1000, 2000, 200f, 200f, 0, 4, density)
        val untitled = FolderGeometry(1000, 2000, 200f, 200f, 0, 4, density, titled = false)
        assertEquals(36, titled.panel.height - untitled.panel.height)
        assertEquals(untitled.panel.top + 12, untitled.app(0).top)
    }

    @Test fun folderAppsKeepHomesIconSizeButSitCloser() {
        val density = Density(1f)
        val home = 200f
        val g = FolderGeometry(1000, 2000, home, home, 10, 4, density, bare = true, labels = false)
        val cell = g.app(1).left - g.app(0).left
        assertTrue(cell < home)
        val homeIcon = (home - 10 - 8 - 18) * 0.95f
        assertEquals(homeIcon / 0.95f + 8, g.app(0).width.toFloat(), 1f)
        assertTrue(FolderGeometry(1000, 2000, home, home, 10, 4, density, bare = true, labels = true).app(0).height > g.app(0).height)
    }

    @Test fun columnsFollowTheSettingButNotPastTheApps() {
        val density = Density(1f)
        assertEquals(2, FolderGeometry(1000, 2000, 100f, 100f, 0, 4, density).cols)
        assertEquals(3, FolderGeometry(1000, 2000, 100f, 100f, 0, 6, density, columns = 3).cols)
        assertEquals(2, FolderGeometry(1000, 2000, 100f, 100f, 0, 2, density, columns = 5).cols)
    }

    @Test fun theClosedFolderShowsTheOpenFoldersTopLeftCorner() {
        assertEquals(listOf(listOf(0)), folderPreview(1, 0))
        assertEquals(listOf(listOf(0, 1)), folderPreview(2, 0))
        assertEquals(listOf(listOf(0, 1), listOf(2)), folderPreview(3, 0))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), folderPreview(4, 0))
        assertEquals(listOf(listOf(0, 1), listOf(3, 4)), folderPreview(7, 0))
        assertEquals(listOf(listOf(0, 1), listOf(4, 5)), folderPreview(12, 0))
        assertEquals(listOf(listOf(0, 1), listOf(5, 6)), folderPreview(12, 5))
        assertEquals(listOf(listOf(0), listOf(1)), folderPreview(3, 1))
    }
}
