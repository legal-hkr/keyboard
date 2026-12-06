package sh.hnet.keyboard.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitTest {
    private val rows = Panels.build(Fixtures.input())
    private val halves = Split.halves(rows)

    private fun texts(row: PanelRow) = row.keys.map { if (it.kind == KeyKind.CHAR) it.text else it.kind.name }

    @Test
    fun `each key goes to the half its center is in (SPEC 10-2)`() {
        val (left, right) = halves
        assertEquals(listOf("q", "w", "e", "r", "t"), texts(left[0]))
        assertEquals(listOf("y", "u", "i", "o", "p"), texts(right[0]))
        assertEquals(listOf("a", "s", "d", "f", "g"), texts(left[1]))
        assertEquals(listOf("h", "j", "k", "l"), texts(right[1]))
        assertEquals(listOf("SHIFT", "z", "x", "c", "v"), texts(left[2]))
        assertEquals(listOf("b", "n", "m", "DELETE"), texts(right[2]))
    }

    @Test
    fun `German's eleven pitches split where German split keyboards do, the layout saying so (review)`() {
        val (left, right) = Split.halves(Panels.build(Fixtures.input(layout = "qwertz_de", numberRow = true)))
        assertEquals(listOf("1", "2", "3", "4", "5"), texts(left[0]))
        assertEquals(listOf("q", "w", "e", "r", "t"), texts(left[1]))
        assertEquals(listOf("z", "u", "i", "o", "p", "ü"), texts(right[1]))
        assertEquals(listOf("a", "s", "d", "f", "g"), texts(left[2]))
        assertEquals(listOf("h", "j", "k", "l", "ö", "ä"), texts(right[2]))
        assertEquals(listOf("SHIFT", "y", "x", "c", "v"), texts(left[3]))
        assertEquals(listOf("b", "n", "m", "DELETE"), texts(right[3]))
    }

    @Test
    fun `the halves keep the rows' stagger`() {
        val (left, right) = halves
        assertEquals(listOf(0f, 0.5f, 0f), left.take(3).map { it.start })
        assertEquals(listOf(0f, 0.5f, 0.5f), right.take(3).map { it.start })
        assertEquals(5.5f, Split.units(left), 0.001f)
        assertEquals(5f, Split.units(right), 0.001f)
    }

    @Test
    fun `the space bar is cut in two and both parts are the same key`() {
        val (left, right) = halves
        val leftSpace = left.last().keys.last()
        val rightSpace = right.last().keys.first()
        assertEquals(KeyKind.SPACE, leftSpace.kind)
        assertEquals(3f, leftSpace.width)
        assertEquals(2.5f, rightSpace.width)
        assertEquals(leftSpace.id, rightSpace.id)
        assertEquals(listOf(KeyKind.SYMBOLS, KeyKind.LANGUAGE, KeyKind.SPACE), left.last().keys.map { it.kind })
        assertEquals(listOf(KeyKind.SPACE, KeyKind.CHAR, KeyKind.ACTION), right.last().keys.map { it.kind })
    }

    @Test
    fun `the gap between the halves is no key`() {
        val (left, right) = halves
        val pitch = 56f
        val leftWidth = Split.units(left) * pitch + 8f
        val rightWidth = Split.units(right) * pitch + 8f
        val geometry = Geometry.placeBlocks(listOf(Block(left, 4f, leftWidth), Block(right, 840f - 4f - rightWidth, rightWidth)), 840f, Fixtures.METRICS)
        assertNull(geometry.hit(420f, 100f))
        val q = geometry.keys.first { it.key.text == "q" }
        assertEquals(pitch, q.visual.width + Fixtures.METRICS.gapX, 0.01f)
        val p = geometry.keys.first { it.key.text == "p" }
        assertTrue(p.touch.right <= 836.01f)
    }
}
