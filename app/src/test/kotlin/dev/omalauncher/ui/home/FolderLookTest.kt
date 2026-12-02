package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderLookTest {
    private fun geometry(
        count: Int,
        cell: Float = 200f,
        gap: Int = 0,
        width: Int = 1000,
        height: Int = 2000,
        area: IntRect = IntRect(0, 0, width, height),
        columns: Int = 0,
        anchor: IntRect? = null,
        titled: Boolean = true,
        bare: Boolean = false,
        labels: Boolean? = null,
    ) = FolderGeometry(width, height, area, cell, cell, gap, count, Density(1f), columns, anchor, titled, bare, labels)

    @Test fun anchoredFolderGrowsFromItsIconAndStaysOnScreen() {
        val area = IntRect(0, 80, 1000, 1700)
        val centered = geometry(4, area = area)
        assertEquals(500, centered.panel.center.x)
        val icon = IntRect(800, 1500, 1000, 1700)
        val anchored = geometry(4, area = area, anchor = icon)
        assertTrue(anchored.panel.right <= 1000 - 16)
        assertTrue(anchored.panel.bottom <= area.bottom)
        assertEquals(centered.panel.width, anchored.panel.width)
        val middle = IntRect(400, 900, 600, 1100)
        assertEquals(500, geometry(4, area = area, anchor = middle).panel.center.x)
    }

    @Test fun anOpenFolderStaysOffTheBars() {
        val area = IntRect(0, 100, 1000, 1600)
        val top = geometry(4, area = area, anchor = IntRect(0, 100, 200, 300))
        assertTrue(top.panel.top >= area.top)
        for (anchor in listOf(null, IntRect(800, 1400, 1000, 1600))) {
            val tall = geometry(40, area = area, anchor = anchor)
            assertTrue(tall.panel.top >= area.top)
            assertTrue(tall.panel.bottom <= area.bottom)
        }
    }

    @Test fun aFolderThatFitsStaysCenteredOnTheScreen() {
        val small = geometry(4, area = IntRect(0, 100, 1000, 1600))
        assertEquals(geometry(4).panel, small.panel)
        assertEquals(1000, small.panel.left + small.panel.right)
        assertEquals(2000, small.panel.top + small.panel.bottom)
    }

    @Test fun untitledFolderHasNoHeaderBand() {
        val titled = geometry(4)
        val untitled = geometry(4, titled = false)
        assertEquals(36, titled.panel.height - untitled.panel.height)
        assertEquals(untitled.panel.top + 12, untitled.app(0).top)
    }

    @Test fun folderAppsKeepHomesIconSizeButSitCloser() {
        val home = 200f
        val gap = 10
        val homeIcon = tileIconSize((home - gap - 8).dp, (home - gap - 8).dp, label = true, full = true)
        for (labels in listOf(false, true)) {
            val g = geometry(4, cell = home, gap = gap, bare = true, labels = labels)
            val app = g.app(0)
            assertEquals(homeIcon.value, tileIconSize((app.width - 8).dp, (app.height - 8).dp, g.showsLabels, full = true).value, 1f)
            assertTrue(g.app(1).left - app.left < home)
        }
    }

    @Test fun aSquashedFolderNeverDrawsANegativeIcon() {
        assertEquals(0f, tileIconSize(40.dp, 10.dp, label = true, full = false).value, 0f)
        val g = geometry(60, cell = 200f, area = IntRect(0, 0, 1000, 400), height = 400, labels = true)
        val app = g.app(0)
        assertTrue(tileIconSize((app.width - 8).dp, (app.height - 8).dp, g.showsLabels, full = false).value >= 0f)
    }

    @Test fun columnsFollowTheSettingButNotPastTheApps() {
        assertEquals(2, geometry(4, cell = 100f).cols)
        assertEquals(3, geometry(6, cell = 100f, columns = 3).cols)
        assertEquals(2, geometry(2, cell = 100f, columns = 5).cols)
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
