package io.github.menadion.magus

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// A full bubble: 232 wide, a tail of 9, corners of 20. At density 1 a pixel is a dp.
class GroupBubbleTest {
    private fun tail(spot: Float, width: Float = 232f) = tailPlace(spot, width, 9f, 20f)

    @Test fun `in the middle the tail hangs straight down`() {
        assertEquals(116f to 116f, tail(116f))
    }

    @Test fun `near an edge the base stays off the corner and only the point leans`() {
        assertEquals(29f to 16f, tail(16f))
        assertEquals(203f to 216f, tail(216f))
    }

    @Test fun `the lean stops before it turns into a sliver`() {
        assertEquals(29f to 11f, tail(-30f))
        assertEquals(203f to 221f, tail(260f))
    }

    @Test fun `the base never touches a corner, even on a one-person bubble`() {
        for (width in listOf(88f, 160f, 232f)) for (spot in -40..280) {
            val (base, _) = tail(spot.toFloat(), width)
            assertTrue(base - 9f >= 20f && base + 9f <= width - 20f)
        }
    }

    @Test fun `a dot counts as on the screen until its whole circle is gone`() {
        val screen = Rect(0f, 0f, 400f, 800f)
        val density = Density(1f)
        assertTrue(dotOnScreen(Offset(200f, 400f), screen, density))
        assertTrue(dotOnScreen(Offset(-25f, 400f), screen, density))
        assertFalse(dotOnScreen(Offset(-27f, 400f), screen, density))
        assertFalse(dotOnScreen(Offset(200f, 827f), screen, density))
    }
}
