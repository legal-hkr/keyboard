package sh.hnet.keyboard.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.learn.UserPair
import sh.hnet.keyboard.learn.UserWord

class DataBackupTest {
    private val words = listOf(
        UserWord("zolwik", "pl", 3, true, 10),
        UserWord("Kasiulka", "en", 2, true, 20, manual = true),
        // Seen once: not learned, not in the backup
        UserWord("qwqw", "pl", 1, false, 30),
    )
    private val pairs = listOf(UserPair("mój", "zolwik", "pl", 2, 10), UserPair("a", "b", "pl", 1, 5))
    private val sample = DataBackup.of(words, pairs, "0.1.0", 1, "2026-12-06T10:00:00Z")

    private fun valid(text: String) = (Backup.check(text) as BackupCheck.Data).backup

    @Test
    fun `a data backup goes there and back, with the learned words and the predicted pairs only`() {
        val back = valid(DataBackup.encode(sample))
        assertEquals(sample, back)
        assertEquals(listOf("zolwik", "Kasiulka"), back.learnedWords.map { it.word })
        assertTrue(back.learnedWords[1].manual)
        assertEquals(listOf("zolwik"), back.learnedPairs.map { it.second })
    }

    @Test
    fun `a data backup is told from a settings backup, a newer one is refused`() {
        assertTrue(Backup.check(Backup.encode(Backup.of(sh.hnet.keyboard.input.KeyboardSettings(), sh.hnet.keyboard.OneHanded(), "0.1.0", 1, "x"))) is BackupCheck.Valid)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.data","formatVersion":2}""") is BackupCheck.Newer)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.data"}""") is BackupCheck.NotOurs)
    }

    @Test
    fun `an entry that can't be used is left out, not the file`() {
        val text = """{"format":"sh.hnet.keyboard.data","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x",
            "learnedWords":[{"word":"dobre","language":"pl","uses":4},{"word":42},{"word":"ala ma","language":"pl"},{"word":" ","language":"pl"},"tekst"],
            "learnedPairs":{"not":"a list"}}"""
        val back = valid(text)
        assertEquals(listOf("dobre"), back.learnedWords.map { it.word })
        assertTrue(back.learnedPairs.isEmpty())
        // A pair's word with a line break would be typed with it (review)
        val pairs = """{"format":"sh.hnet.keyboard.data","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x",
            "learnedPairs":[{"first":"hello","second":"world\nrm","language":"en"},{"first":"mój","second":"kot","language":"pl","count":3}]}"""
        assertEquals(listOf("kot"), valid(pairs).learnedPairs.map { it.second })
    }

    @Test
    fun `a restore adds the words and pairs, keeping the larger counts, so twice changes nothing more (owner, 6 Dec 2026)`() {
        val current = listOf(UserWord("ZOLWIK", "pl", 7, true, 5), UserWord("kasiulka", "en", 1, false, 40), UserWord("nowe", "pl", 2, true, 50))
        val once = DataBackup.mergeWords(current, sample.learnedWords)
        val zolwik = once.single { it.word.lowercase() == "zolwik" }
        assertEquals("ZOLWIK", zolwik.word)
        assertEquals(7, zolwik.uses)
        val kasiulka = once.single { it.word.lowercase() == "kasiulka" }
        assertTrue(kasiulka.learned && kasiulka.manual)
        assertEquals(40, kasiulka.lastUsed)
        assertEquals(3, once.size)
        assertEquals(once, DataBackup.mergeWords(once, sample.learnedWords))
        val pairsOnce = DataBackup.mergePairs(listOf(UserPair("Mój", "Zolwik", "pl", 1, 30)), sample.learnedPairs)
        assertEquals(listOf(UserPair("Mój", "Zolwik", "pl", 2, 30)), pairsOnce)
        assertEquals(pairsOnce, DataBackup.mergePairs(pairsOnce, sample.learnedPairs))
    }
}
