package dev.droidoller

internal data class LabelBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX get() = (left + right) * .5f
    val centerY get() = (top + bottom) * .5f

    fun overlaps(other: LabelBounds) =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    companion object {
        fun centered(x: Float, y: Float, halfWidth: Float, halfHeight: Float) =
            LabelBounds(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
    }
}

internal data class SubtextSize(val width: Float, val height: Float)
internal data class SubtextSlot(val sizeIndex: Int, val bounds: LabelBounds)

/** Finds the first available position while keeping the text inside the controller surface. */
internal fun placeButtonSubtext(
    button: LabelBounds,
    area: LabelBounds,
    sizes: List<SubtextSize>,
    gap: Float,
    occupied: List<LabelBounds>,
): SubtextSlot? {
    // A compact label above or below is preferable to moving it beside the button.
    for (vertical in listOf(true, false)) {
        for ((index, size) in sizes.withIndex()) {
            val maxLeft = area.right - size.width
            val maxTop = area.bottom - size.height
            if (maxLeft < area.left || maxTop < area.top) continue

            fun candidate(x: Float, y: Float): LabelBounds? {
                if (x !in area.left..maxLeft || y !in area.top..maxTop) return null
                val bounds = LabelBounds(x, y, x + size.width, y + size.height)
                return bounds.takeUnless { occupied.any(bounds::overlaps) }
            }

            val bounds = if (vertical) {
                val left = (button.centerX - size.width / 2f).coerceIn(area.left, maxLeft)
                candidate(left, button.bottom + gap) ?: candidate(left, button.top - gap - size.height)
            } else {
                val top = (button.centerY - size.height / 2f).coerceIn(area.top, maxTop)
                candidate(button.right + gap, top) ?: candidate(button.left - gap - size.width, top)
            }
            if (bounds != null) return SubtextSlot(index, bounds)
        }
    }
    return null
}
