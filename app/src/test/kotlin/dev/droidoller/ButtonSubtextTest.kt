package dev.droidoller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ButtonSubtextTest {
    private val area = LabelBounds(0f, 0f, 200f, 120f)
    private val button = LabelBounds(80f, 45f, 120f, 75f)
    private val below = LabelBounds(85f, 78f, 115f, 105f)
    private val above = LabelBounds(85f, 18f, 115f, 43f)
    private val size = SubtextSize(32f, 12f)

    private fun place(vararg occupied: LabelBounds) =
        placeButtonSubtext(button, area, listOf(size), 4f, occupied.toList())?.bounds

    @Test fun prefersBelowAndUsesAboveWhenANeighborBlocksIt() {
        assertEquals(LabelBounds(84f, 79f, 116f, 91f), place(button))
        assertEquals(LabelBounds(84f, 29f, 116f, 41f), place(button, below))
    }

    @Test fun triesRightThenLeftWhenBothVerticalPositionsAreBlocked() {
        val right = LabelBounds(124f, 54f, 156f, 66f)
        assertEquals(right, place(button, below, above))
        assertEquals(LabelBounds(44f, 54f, 76f, 66f), place(button, below, above, right))
    }

    @Test fun avoidsAlreadyPlacedLabelsAndClampsTextNearTheCanvasEdge() {
        val earlierLabel = checkNotNull(place(button))
        assertEquals(LabelBounds(84f, 29f, 116f, 41f), place(button, earlierLabel))
        val edge = LabelBounds(0f, 20f, 24f, 52f)
        assertEquals(LabelBounds(0f, 56f, 32f, 68f),
            placeButtonSubtext(edge, area, listOf(size), 4f, listOf(edge))?.bounds)
    }

    @Test fun fitsCompactTextAboveBeforeTryingTheSides() {
        val nearTop = LabelBounds(80f, 14f, 120f, 38f)
        val below = LabelBounds(82f, 41f, 118f, 58f)
        assertEquals(SubtextSlot(1, LabelBounds(87f, 0f, 113f, 10f)),
            placeButtonSubtext(nearTop, area, listOf(size, SubtextSize(26f, 10f)), 4f, listOf(nearTop, below)))
    }

    @Test fun doesNotPlaceAClippedOrOverlappingLabelWhenThereIsNoSpace() {
        val tight = LabelBounds(50f, 25f, 150f, 95f)
        val edges = listOf(LabelBounds(120f, 40f, 150f, 80f), LabelBounds(50f, 40f, 80f, 80f))
        assertNull(placeButtonSubtext(button, tight, listOf(size), 4f, edges + listOf(button, below, above)))
        assertNull(placeButtonSubtext(button, area, listOf(SubtextSize(201f, 12f)), 4f, listOf(button)))
    }
}
