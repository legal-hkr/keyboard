package sh.hnet.keyboard.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipHistoryTest {
    @Test
    fun `newest first, a text copied again moves up and stays pinned, at most 50 recent (SPEC 13-2)`() {
        val history = ClipHistory()
        history.add("a", 1)
        history.add("b", 2)
        history.pin("a", true)
        history.add("a", 3)
        assertEquals(listOf("a", "b"), history.all().map { it.text })
        assertTrue(history.all().first().pinned)
        repeat(60) { history.add("x$it", 10L + it) }
        assertEquals(ClipHistory.MAX_RECENT, history.recent().size)
        assertEquals("x59", history.recent().first().text)
        assertEquals(listOf("a"), history.pinned().map { it.text })
        // Empty and huge texts aren't kept
        history.add("", 100)
        history.add("y".repeat(ClipHistory.MAX_LENGTH + 1), 100)
        assertEquals("x59", history.recent().first().text)
    }

    @Test
    fun `at most 20 pinned, pinned never expire, the recent ones do`() {
        val history = ClipHistory()
        repeat(21) { history.add("p$it", it.toLong()) }
        repeat(20) { assertTrue(history.pin("p$it", true)) }
        assertFalse(history.pin("p20", true))
        history.expire(now = ClipKeep.HOUR_1.millis + 100, keep = ClipKeep.HOUR_1)
        assertEquals(20, history.all().size)
        assertTrue(history.all().all { it.pinned })
    }

    @Test
    fun `Clear all takes the recent ones and Undo puts them back in their order (SPEC 13-1)`() {
        val history = ClipHistory()
        history.add("old", 1)
        history.add("pin", 2)
        history.pin("pin", true)
        history.add("new", 3)
        val removed = history.clearRecent()
        assertEquals(listOf("pin"), history.all().map { it.text })
        history.restore(removed)
        assertEquals(listOf("new", "pin", "old"), history.all().map { it.text })
        val changes = history.changes
        history.restore(removed)
        assertEquals(changes, history.changes)
    }

    @Test
    fun `an unpinned clip is a recent one of now, not of its first copy (owner, 7 Dec 2026)`() {
        val history = ClipHistory()
        history.add("old", 1)
        history.pin("old", true)
        history.add("new", 100)
        history.pin("old", false, now = 1_000)
        assertEquals(listOf("old", "new"), history.all().map { it.text })
        history.expire(now = 1_000 + ClipKeep.MINUTES_15.millis, keep = ClipKeep.MINUTES_15)
        assertEquals(listOf("old"), history.all().map { it.text })
    }
}
