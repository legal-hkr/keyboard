package sh.hnet.keyboard.layout


/** A rectangle in pixels of the keys area (or of the window, for popups). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2
    val centerY: Float get() = (top + bottom) / 2

    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom

    fun offset(dx: Float, dy: Float) = Box(left + dx, top + dy, right + dx, bottom + dy)
}

/** A key with its touch cell (the pitch: the keys area is tiled with no gaps, SPEC §3.1) and the shape drawn inside it. */
data class KeyBox(val key: Key, val touch: Box, val visual: Box)

/**
 * The keys area's measures in pixels (SPEC §2.4, §3.1): the row pitch, the padding around the rows and the gaps between keys' shapes (4 across, 8 down at every height).
 */
data class Metrics(
    val rowPitch: Float,
    val sidePadding: Float,
    val topPadding: Float,
    val bottomPadding: Float,
    val gapX: Float,
    val gapY: Float,
)

/** Rows placed side by side with other blocks (the split keyboard's halves, the one-handed keys, SPEC §10): [left] and [width] in the keys area. The outer keys' touch cells reach out to [touchLeft] and [touchRight] (a split half's to the screen's side). */
data class Block(val rows: List<PanelRow>, val left: Float, val width: Float, val touchLeft: Float = left, val touchRight: Float = left + width)

/** Every key's place, and the keys area's size. */
class KeyGeometry(val keys: List<KeyBox>, val width: Float, val height: Float) {
    /** The key whose touch cell holds the point; null outside every block (the split keyboard's gap, the one-handed keys' free side). */
    fun hit(x: Float, y: Float): KeyBox? = keys.firstOrNull { it.touch.contains(x, y) }

    fun byId(id: Int): KeyBox? = keys.firstOrNull { it.key.id == id }
}

/**
 * Places a panel's rows (SPEC §3.1): the letters' rows share one pitch, the widest row filling the block; a narrower row is centered (row 2's half-pitch offset) and its outer cells reach the block's edges; a stretch row (the bottom row, keypads) fills the width with its own pitch. Touch cells tile the block with no gaps, the top row's reaching up over the padding and the bottom row's down; the shape drawn is the cell less the gaps. Pure.
 */
object Geometry {
    fun placeBlocks(blocks: List<Block>, totalWidth: Float, metrics: Metrics): KeyGeometry {
        val rowCount = blocks.maxOfOrNull { it.rows.size } ?: 0
        // Rows of every block line up: each row as tall as its tallest share of the pitch
        val heights = (0 until rowCount).map { index -> blocks.maxOf { block -> block.rows.getOrNull(index)?.height ?: 0f } * metrics.rowPitch }
        val tops = heights.runningFold(metrics.topPadding) { top, height -> top + height }
        val total = tops.last() + metrics.bottomPadding
        val keys = mutableListOf<KeyBox>()
        for (block in blocks) {
            val inner = block.width - 2 * metrics.sidePadding
            val shared = block.rows.filter { !it.stretch }.maxOfOrNull { row -> (row.start ?: 0f) + row.keys.sumOf { it.width.toDouble() }.toFloat() }
                ?: block.rows.maxOfOrNull { row -> row.keys.sumOf { it.width.toDouble() }.toFloat() } ?: 1f
            block.rows.forEachIndexed { index, row ->
                val units = row.keys.sumOf { it.width.toDouble() }.toFloat()
                if (units <= 0f) return@forEachIndexed
                val pitch = if (row.stretch) inner / units else inner / shared
                var x = block.left + metrics.sidePadding + (row.start?.takeIf { !row.stretch }?.times(pitch) ?: ((inner - units * pitch) / 2))
                val top = tops[index]
                val bottom = top + heights[index]
                val touchTop = if (index == 0) 0f else top
                val touchBottom = if (index == block.rows.lastIndex) total else bottom
                val visualHeight = row.height * metrics.rowPitch - metrics.gapY
                val visualTop = top + (heights[index] - visualHeight) / 2
                row.keys.forEachIndexed { column, key ->
                    val cellWidth = key.width * pitch
                    val touchLeft = if (column == 0) block.touchLeft else x
                    val touchRight = if (column == row.keys.lastIndex) block.touchRight else x + cellWidth
                    keys += KeyBox(
                        key,
                        Box(touchLeft, touchTop, touchRight, touchBottom),
                        Box(x + metrics.gapX / 2, visualTop, x + cellWidth - metrics.gapX / 2, visualTop + visualHeight),
                    )
                    x += cellWidth
                }
            }
        }
        return KeyGeometry(keys, totalWidth, total)
    }

    /** One block over the whole width. */
    fun place(rows: List<PanelRow>, width: Float, metrics: Metrics): KeyGeometry = placeBlocks(listOf(Block(rows, 0f, width)), width, metrics)
}

/**
 * The split keyboard's halves (SPEC §10.2): each key goes to the half its center is in, the rows keeping their stagger ([PanelRow.start]); the bottom row's space bar is cut in two, 3 pitches on the left and 2.5 on the right, the keys before it on the left and after it on the right. Both halves' space bars are the same key and act as one. Pure.
 */
object Split {
    fun halves(rows: List<PanelRow>): Pair<List<PanelRow>, List<PanelRow>> {
        val shared = rows.filter { !it.stretch }.maxOfOrNull { units(it) } ?: 0f
        val middle = shared / 2
        val left = mutableListOf<PanelRow>()
        val right = mutableListOf<Pair<PanelRow, Float>>()
        for (row in rows) {
            if (row.stretch) {
                val space = row.keys.indexOfFirst { it.kind == KeyKind.SPACE }
                if (space < 0) {
                    left += row
                    right += row to 0f
                } else {
                    left += row.copy(keys = row.keys.subList(0, space) + row.keys[space].copy(width = LEFT_SPACE))
                    right += row.copy(keys = listOf(row.keys[space].copy(width = RIGHT_SPACE)) + row.keys.subList(space + 1, row.keys.size)) to 0f
                }
                continue
            }
            val offset = (shared - units(row)) / 2
            var x = offset
            val leftKeys = mutableListOf<Key>()
            val rightKeys = mutableListOf<Key>()
            var rightStart = Float.NaN
            row.keys.forEachIndexed { index, key ->
                val leftHalf = row.splitAt?.let { index < it } ?: (x + key.width / 2 <= middle + EPSILON)
                if (leftHalf) {
                    leftKeys += key
                } else {
                    if (rightStart.isNaN()) rightStart = x
                    rightKeys += key
                }
                x += key.width
            }
            left += row.copy(keys = leftKeys, start = offset)
            right += row.copy(keys = rightKeys) to (if (rightStart.isNaN()) shared else rightStart)
        }
        // The right half starts where its leftmost row does
        val origin = right.filter { !it.first.stretch }.minOfOrNull { it.second } ?: 0f
        return left to right.map { (row, start) -> if (row.stretch) row else row.copy(start = start - origin) }
    }

    /** A half's width in pitches: its widest row with its start. */
    fun units(rows: List<PanelRow>): Float = rows.filter { !it.stretch }.maxOfOrNull { (it.start ?: 0f) + units(it) } ?: 0f

    private fun units(row: PanelRow): Float = row.keys.sumOf { it.width.toDouble() }.toFloat()

    private const val LEFT_SPACE = 3f
    private const val RIGHT_SPACE = 2.5f
    private const val EPSILON = 0.001f
}

/** A popup's measures in pixels (SPEC §3.4): cells, the container's inner padding, its distance from the key and from the window's edges. */
data class PopupMetrics(val cellHeight: Float, val padding: Float, val gap: Float, val margin: Float)

/**
 * A long-press popup placed in the window (SPEC §3.4, §3.6): the first choice directly above the pressed key, the rest extending toward the keyboard's center, further rows above, clamped to the window. Pure; [cells] follow [Popup.rows] row by row.
 */
class PopupLayout(val popup: Popup, val container: Box, val cells: List<List<Box>>) {
    /** The cell under a finger at ([x], [y]): the row by height (the nearest row extended down to the finger's row, the top one up), then the nearest cell across; null when the finger went further below the popup than [cancelBelow] (releasing there types nothing). */
    fun cellAt(x: Float, y: Float, cancelBelow: Float): Pair<Int, Int>? {
        if (y > container.bottom + cancelBelow) return null
        val row = cells.indices.firstOrNull { y >= cells[it].first().top } ?: cells.lastIndex
        val col = cells[row].indices.minBy { col ->
            val box = cells[row][col]
            when {
                x < box.left -> box.left - x
                x >= box.right -> x - box.right
                else -> 0f
            }
        }
        return row to col
    }

    companion object {
        /**
         * Lays [popup] out over [anchor] (the pressed key's shape) in a window [windowWidth] wide whose top is at [windowTop] (the keys area's coordinates reach up over the strip and the preview zone). [cellWidth] gives a row's cell width (36 dp, the domains' 44, a language list's longest name); rows are as wide as their cells.
         */
        fun place(popup: Popup, anchor: Box, windowWidth: Float, metrics: PopupMetrics, windowTop: Float = 0f, cellWidth: (List<PopupCell>) -> Float): PopupLayout? {
            // Empty rows are left out of the layout and of the choices alike, so a cell's (row, column) names its choice (review)
            val rows = popup.rows.filter { it.isNotEmpty() }
            if (rows.isEmpty()) return null
            val rightwards = anchor.centerX < windowWidth / 2
            val bottom = anchor.top - metrics.gap
            var rowBottom = bottom - metrics.padding
            val placed = rows.map { row ->
                val width = cellWidth(row)
                val top = rowBottom - metrics.cellHeight
                // The first cell's center over the key's; the others toward the center of the keyboard
                val start = anchor.centerX - width / 2
                val boxes = row.indices.map { i ->
                    val left = if (rightwards) start + i * width else start - i * width
                    Box(left, top, left + width, rowBottom)
                }
                rowBottom = top
                boxes
            }
            val left = placed.minOf { row -> row.minOf { it.left } } - metrics.padding
            val right = placed.maxOf { row -> row.maxOf { it.right } } + metrics.padding
            val top = rowBottom - metrics.padding
            // Inside the window by the margin; a popup wider than the window keeps the side with its first choice in view (review)
            val dx = when {
                right - left > windowWidth - 2 * metrics.margin -> if (rightwards) metrics.margin - left else windowWidth - metrics.margin - right
                left < metrics.margin -> metrics.margin - left
                right > windowWidth - metrics.margin -> windowWidth - metrics.margin - right
                else -> 0f
            }
            val dy = if (top < windowTop) windowTop - top else 0f
            return PopupLayout(
                Popup(rows, popup.vertical),
                Box(left + dx, top + dy, right + dx, bottom + dy),
                placed.map { row -> row.map { it.offset(dx, dy) } },
            )
        }
    }
}

/** The key preview's bubble (SPEC §3.5): its size, its distance above the key and from the window's sides. */
data class BubbleMetrics(val width: Float, val height: Float, val gap: Float, val margin: Float)

/** Where the key preview's bubble goes (SPEC §3.5). Pure. */
object Bubble {
    /** Centered over [anchor] (the key's shape), its bottom [BubbleMetrics.gap] above the key's top; shifted inward to stay [BubbleMetrics.margin] inside a window [windowWidth] wide, and down to stay below its top at [windowTop] (landscape's shorter strip). */
    fun place(anchor: Box, windowWidth: Float, metrics: BubbleMetrics, windowTop: Float = 0f): Box {
        val left = (anchor.centerX - metrics.width / 2).coerceIn(metrics.margin, (windowWidth - metrics.margin - metrics.width).coerceAtLeast(metrics.margin))
        val top = (anchor.top - metrics.gap - metrics.height).coerceAtLeast(windowTop)
        return Box(left, top, left + metrics.width, top + metrics.height)
    }
}
