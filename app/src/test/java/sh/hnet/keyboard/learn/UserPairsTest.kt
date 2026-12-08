package sh.hnet.keyboard.learn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserPairsTest {
    @Test
    fun `a pair is predicted from its second time, the most frequent first`() {
        val pairs = UserPairs()
        pairs.record("dzień", "dobry", "pl", 1)
        assertTrue(pairs.next("dzień", listOf("pl"), 3).isEmpty())
        pairs.record("Dzień", "dobry", "pl", 2)
        pairs.record("dzień", "później", "pl", 3)
        pairs.record("dzień", "później", "pl", 4)
        pairs.record("dzień", "później", "pl", 5)
        assertEquals(listOf("później", "dobry"), pairs.next("DZIEŃ", listOf("pl"), 3))
        assertTrue(pairs.next("dzień", listOf("en"), 3).isEmpty())
    }

    @Test
    fun `pairs go one by one or with their word, and keep within a limit`() {
        val pairs = UserPairs()
        repeat(2) { pairs.record("a", "b", "pl", it.toLong()); pairs.record("b", "c", "pl", it.toLong()) }
        pairs.remove("a", "b", listOf("pl"))
        assertTrue(pairs.next("a", listOf("pl"), 3).isEmpty())
        pairs.removeWord("c", "pl")
        assertTrue(pairs.next("b", listOf("pl"), 3).isEmpty())
        repeat(UserPairs.MAX_PAIRS + 5) { pairs.record("w$it", "x", "pl", it.toLong()) }
        assertEquals(UserPairs.MAX_PAIRS, pairs.all().size)
        val copy = UserPairs().apply { replace(pairs.all()) }
        assertEquals(pairs.all().toSet(), copy.all().toSet())
    }

    @Test
    fun `a count taken back may restore the pair's time before it (review)`() {
        val pairs = UserPairs()
        pairs.record("she", "lets", "en", 10)
        pairs.record("she", "lets", "en", 20)
        val before = pairs.lastUsed("she", "lets", "en")
        pairs.record("she", "lets", "en", 30)
        pairs.unrecord("she", "lets", "en", before)
        assertEquals(20L, pairs.lastUsed("she", "lets", "en"))
        assertEquals(2, pairs.count("she", "lets", listOf("en")))
    }
}
