package sh.hnet.keyboard.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** At 1 px per dp on a 360 dp phone (SPEC §2.1, §3.1, Board 01). */
class GeometryTest {
    private val geometry = Geometry.place(Panels.build(Fixtures.input()), 360f, Fixtures.METRICS)

    private fun box(text: String) = geometry.keys.first { it.key.text == text }

    private fun kind(kind: KeyKind) = geometry.keys.first { it.key.kind == kind }

    @Test
    fun `the keys area is 224 tall at the default height`() {
        assertEquals(224f, geometry.height, 0.01f)
    }

    @Test
    fun `ten columns of 35-2 with key shapes of 31-2 x 46`() {
        val q = box("q")
        assertEquals(4f + 2f, q.visual.left, 0.01f)
        assertEquals(31.2f, q.visual.width, 0.01f)
        assertEquals(46f, q.visual.height, 0.01f)
        assertEquals(35.2f, box("w").touch.width, 0.01f)
    }

    @Test
    fun `touch cells tile the area, the outer cells reach the edges, the top row the top`() {
        assertEquals(0f, box("q").touch.left)
        assertEquals(0f, box("q").touch.top)
        assertEquals(360f, box("p").touch.right)
        // Row 2 is offset by half a pitch; a and l still reach the edges
        assertEquals(4f + 35.2f / 2, box("s").touch.left - 35.2f, 0.01f)
        assertEquals(0f, box("a").touch.left)
        assertEquals(360f, box("l").touch.right)
        assertEquals(224f, kind(KeyKind.SPACE).touch.bottom)
    }

    @Test
    fun `a touch in a gap or the padding goes to the key whose cell holds it`() {
        // Between q's and w's shapes
        assertEquals("q", geometry.hit(4f + 35.2f - 1f, 30f)?.key?.text)
        assertEquals("w", geometry.hit(4f + 35.2f + 1f, 30f)?.key?.text)
        // The side padding and the band above the top row
        assertEquals("q", geometry.hit(1f, 1f)?.key?.text)
        // Below the last row's shapes
        assertEquals(KeyKind.SPACE, geometry.hit(180f, 223f)?.key?.kind)
    }

    @Test
    fun `the space bar's left end is the space bar, not the language key (handoff review)`() {
        val space = kind(KeyKind.SPACE)
        assertEquals(KeyKind.SPACE, geometry.hit(space.touch.left + 2f, space.touch.centerY)?.key?.kind)
        assertEquals(KeyKind.LANGUAGE, geometry.hit(space.touch.left - 2f, space.touch.centerY)?.key?.kind)
    }

    @Test
    fun `the bottom row fills the width with its own pitch, the space bar 5 pitches`() {
        assertEquals(176f, kind(KeyKind.SPACE).touch.width, 0.01f)
        assertEquals(360f, kind(KeyKind.ACTION).touch.right)
    }

    @Test
    fun `the number row is 0-8 of the pitch and pushes the letters down`() {
        val withRow = Geometry.place(Panels.build(Fixtures.input(numberRow = true)), 360f, Fixtures.METRICS)
        assertEquals(224f + 54f * 0.8f, withRow.height, 0.01f)
        val one = withRow.keys.first { it.key.text == "1" }
        assertEquals(54f * 0.8f - 8f, one.visual.height, 0.01f)
    }

    @Test
    fun `blocks side by side leave the gap between them to no key`() {
        val rows = Panels.build(Fixtures.input())
        val split = Geometry.placeBlocks(listOf(Block(rows, 8f, 300f), Block(rows, 532f, 300f)), 840f, Fixtures.METRICS)
        assertNull(split.hit(420f, 100f))
        assertEquals("q", split.hit(9f, 30f)?.key?.text)
        assertEquals("q", split.hit(533f, 30f)?.key?.text)
        assertNull(split.hit(2f, 30f))
    }
}
