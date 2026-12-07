package sh.hnet.keyboard.dictionary

import java.text.Normalizer

/**
 * Characters in their search form: lower case and without diacritics, so "zolw" finds "żółw" and "warszawa" finds "Warszawa" (SPEC §6.7). Letters whose stroke isn't a combining mark (ł, đ, ø, ħ, ı) are mapped by hand; the rest of Latin through Unicode's decomposition, worked out once.
 */
object Folding {
    /** [codePoint] in its search form. */
    fun fold(codePoint: Int): Int = when (codePoint) {
        in 0 until TABLE_SIZE -> table[codePoint]
        in ADDITIONAL -> additional[codePoint - ADDITIONAL.first]
        else -> Character.toLowerCase(codePoint)
    }

    /** [text] in its search form. */
    fun fold(text: String): String = buildString { text.codePoints().forEach { appendCodePoint(fold(it)) } }

    private const val TABLE_SIZE = 0x250

    /** Latin Extended Additional (Vietnamese "ế", "ộ"; review: a dictionary added for such a language had its diacritics at full price). */
    private val ADDITIONAL = 0x1E00..0x1EFF

    private val strokes = mapOf('ł' to 'l', 'đ' to 'd', 'ø' to 'o', 'ħ' to 'h', 'ı' to 'i', 'ŧ' to 't', 'ƀ' to 'b', 'ƶ' to 'z')

    private val table = IntArray(TABLE_SIZE, ::compute)

    private val additional = IntArray(ADDITIONAL.last - ADDITIONAL.first + 1) { compute(ADDITIONAL.first + it) }

    private fun compute(codePoint: Int): Int {
        val lower = Character.toLowerCase(codePoint)
        return strokes[lower.toChar()]?.code ?: run {
            val decomposed = Normalizer.normalize(String(Character.toChars(lower)), Normalizer.Form.NFD)
            // The base letter, where the rest are combining marks
            if (decomposed.length > 1 && decomposed.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) decomposed[0].code else lower
        }
    }
}
