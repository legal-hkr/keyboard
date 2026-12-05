package sh.hnet.keyboard.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupLayoutTest {
    private val metrics = PopupMetrics(cellHeight = 48f, padding = 4f, gap = 2f, margin = 4f)
    private val cell: (List<PopupCell>) -> Float = { 36f }

    private fun place(popup: Popup, anchor: Box) = PopupLayout.place(popup, anchor, 360f, metrics, cellWidth = cell)!!

    @Test
    fun `the first choice sits over the key, the others toward the center`() {
        // e on the left half: the choices go right
        val e = place(Popup.of(listOf("ę", "é", "è")), Box(76f, 100f, 107f, 146f))
        assertEquals(91.5f, e.cells[0][0].centerX, 0.01f)
        assertEquals(e.cells[0][0].right, e.cells[0][1].left, 0.01f)
        assertEquals(98f, e.container.bottom, 0.01f)
        // o on the right half: they go left
        val o = place(Popup.of(listOf("ó", "ö")), Box(287f, 100f, 318f, 146f))
        assertEquals(302.5f, o.cells[0][0].centerX, 0.01f)
        assertEquals(o.cells[0][0].left, o.cells[0][1].right, 0.01f)
    }

    @Test
    fun `further rows stand above the first`() {
        val period = place(Popup(listOf(listOf(PopupCell(",")), listOf(PopupCell("/")))), Box(290f, 200f, 321f, 246f))
        assertEquals(period.cells[0][0].top, period.cells[1][0].bottom, 0.01f)
        assertEquals(period.cells[1][0].top - 4f, period.container.top, 0.01f)
    }

    @Test
    fun `a popup is kept inside the window by the margin`() {
        val q = place(Popup.of(listOf("1")), Box(2f, 100f, 33f, 146f))
        assertEquals(4f, q.container.left, 0.01f)
        val p = place(Popup.of(listOf("0", "x")), Box(327f, 100f, 358f, 146f))
        assertEquals(356f, p.container.right, 0.01f)
    }

    @Test
    fun `the cell under a finger, its row by height, the nearest cell across`() {
        val popup = place(Popup(listOf(listOf(PopupCell("a"), PopupCell("b")), listOf(PopupCell("c")))), Box(76f, 200f, 107f, 246f))
        val row0 = popup.cells[0]
        // On the key itself, under the popup: the first row
        assertEquals(0 to 0, popup.cellAt(row0[0].centerX, 220f, 54f))
        assertEquals(0 to 1, popup.cellAt(row0[1].centerX + 100f, 220f, 54f))
        // Above the top row: the top row
        assertEquals(1 to 0, popup.cellAt(row0[0].centerX, 0f, 54f))
        // More than a row below the popup: cancel
        assertNull(popup.cellAt(row0[0].centerX, popup.container.bottom + 55f, 54f))
    }

    @Test
    fun `empty rows are left out of the cells and the choices alike, an empty popup isn't placed`() {
        val english = PopupCell("English")
        val polski = PopupCell("Polski")
        val list = place(Popup(listOf(emptyList(), listOf(english), listOf(polski))), Box(76f, 200f, 107f, 246f))
        assertEquals(2, list.cells.size)
        assertEquals(english, list.popup.rows[0][0])
        assertEquals(polski, list.popup.rows[1][0])
        assertNull(PopupLayout.place(Popup(listOf(emptyList())), Box(76f, 200f, 107f, 246f), 360f, metrics, cellWidth = cell))
    }

    @Test
    fun `a popup wider than the window keeps its first choice in view`() {
        val wide = Popup.of((1..12).map { it.toString() })
        // From a key at the right edge the row extends left: its first choice stays at the right
        val right = PopupLayout.place(Popup(listOf(wide.rows.flatten())), Box(327f, 200f, 358f, 246f), 360f, metrics, cellWidth = cell)!!
        assertEquals(356f, right.container.right, 0.01f)
        assertEquals(356f - 4f, right.cells[0][0].right, 0.01f)
        val left = PopupLayout.place(Popup(listOf(wide.rows.flatten())), Box(2f, 200f, 33f, 246f), 360f, metrics, cellWidth = cell)!!
        assertEquals(4f, left.container.left, 0.01f)
    }

    @Test
    fun `a popup may rise over the strip, down to the window's top`() {
        // The keys area's top row, 72 px under the window's top (preview zone and strip)
        val high = PopupLayout.place(Popup(listOf(listOf(PopupCell("a")), listOf(PopupCell("b")), listOf(PopupCell("c")))), Box(76f, 8f, 107f, 54f), 360f, metrics, windowTop = -72f, cellWidth = cell)!!
        assertTrue(high.container.top < 0f)
        assertEquals(-72f, high.container.top, 0.01f)
    }

    @Test
    fun `the preview bubble sits over its key and stays inside the window`() {
        val bubble = BubbleMetrics(width = 56f, height = 72f, gap = 2f, margin = 4f)
        val g = Bubble.place(Box(146f, 66f, 177f, 112f), 360f, bubble, windowTop = -72f)
        assertEquals(161.5f, g.centerX, 0.01f)
        assertEquals(64f, g.bottom, 0.01f)
        assertEquals(72f, g.height, 0.01f)
        assertEquals(4f, Bubble.place(Box(2f, 8f, 33f, 54f), 360f, bubble).left, 0.01f)
        assertEquals(356f, Bubble.place(Box(327f, 8f, 358f, 54f), 360f, bubble).right, 0.01f)
        // Landscape's shorter strip: the bubble stays inside the window, over its key
        assertEquals(-64f, Bubble.place(Box(146f, 8f, 177f, 38f), 360f, bubble, windowTop = -64f).top, 0.01f)
    }
}
