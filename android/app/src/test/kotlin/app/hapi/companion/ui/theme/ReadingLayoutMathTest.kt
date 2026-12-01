package app.hapi.companion.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingLayoutMathTest {
    @Test
    fun compactAndMediumWidthsKeepTheExistingReadingCap() {
        assertEquals(412.dp, readingColumnWidth(412.dp))
        assertEquals(752.dp, readingColumnWidth(800.dp))
        assertEquals(1f, readingTextScale(412.dp))
        assertEquals(1f, readingTextScale(800.dp))
    }

    @Test
    fun expandedWidthsTargetEightyPercentAndCapAt1120() {
        assertEquals(1024.dp, readingColumnWidth(1280.dp))
        assertEquals(1120.dp, readingColumnWidth(1600.dp))
        assertEquals(1.125f, readingTextScale(1280.dp))
        assertEquals(1.125f, readingTextScale(1600.dp))
    }

    @Test
    fun composerStaysAtSevenHundredContentWidthAndCentersWithGutters() {
        assertEquals(412.dp, composerColumnWidth(412.dp))
        assertEquals(732.dp, composerColumnWidth(800.dp))
        assertEquals(732.dp, composerColumnWidth(1280.dp))
        assertEquals(700.dp, ComposerMaxWidth)
    }
}
