package sh.hnet.keyboard.dictionary

import java.text.Normalizer

/**
 * Characters in their search form: lower case and without diacritics, so "zolw" finds "żółw" and "warszawa" finds "Warszawa" (SPEC §6.7). Letters whose stroke isn't a combining mark (ł, đ, ø, ħ, ı) are mapped by hand; the rest of Latin through Unicode's decomposition, worked out once.
 */
object Folding {
    /** [codePoint] in its search form. */
    fun fold(codePoint: Int): Int = if (codePoint in 0 until TABLE_SIZE) table[codePoint] else Character.toLowerCase(codePoint)

    /** [text] in its search form. */
    fun fold(text: String): String = buildString { text.codePoints().forEach { appendCodePoint(fold(it)) } }

    private const val TABLE_SIZE = 0x250

    private val strokes = mapOf('ł' to 'l', 'đ' to 'd', 'ø' to 'o', 'ħ' to 'h', 'ı' to 'i', 'ŧ' to 't', 'ƀ' to 'b', 'ƶ' to 'z')

    private val table = IntArray(TABLE_SIZE) { codePoint ->
        val lower = Character.toLowerCase(codePoint)
        strokes[lower.toChar()]?.code ?: run {
            val decomposed = Normalizer.normalize(String(Character.toChars(lower)), Normalizer.Form.NFD)
            // The base letter, where the rest are combining marks
            if (decomposed.length > 1 && decomposed.drop(1).all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) decomposed[0].code else lower
        }
    }
}
