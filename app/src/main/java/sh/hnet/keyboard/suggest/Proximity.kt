package sh.hnet.keyboard.suggest

import sh.hnet.keyboard.dictionary.Folding
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LayoutSpec
import kotlin.math.abs

/**
 * Which letters sit next to each other on a layout: a slip of the finger lands on a neighbor, so typing one for the other is a cheap typo (SPEC §6.2). Worked out from the layout file's rows as the keyboard draws them (rows centered, keys as wide as the file says), in search form ([Folding]): "ą" is its "a" key.
 */
class Proximity private constructor(private val neighbors: Map<Int, Set<Int>>) {
    /** [a] and [b] (search forms) are different keys side by side or one row apart. */
    fun adjacent(a: Int, b: Int): Boolean = neighbors[a]?.contains(b) == true

    companion object {
        /** No layout known: no letters are neighbors. */
        val NONE = Proximity(emptyMap())

        /** Keys whose centers are less than this far apart across (in pitches) and a row apart at most. */
        private const val ACROSS = 1.1f

        fun of(layout: LayoutSpec): Proximity {
            val widest = layout.rows.maxOfOrNull { row -> row.sumOf { it.width.toDouble() } }?.toFloat() ?: return NONE
            // Each letter's center: x in pitches from the left, y its row
            val centers = ArrayList<Triple<Int, Float, Int>>()
            layout.rows.forEachIndexed { y, row ->
                var x = (widest - row.sumOf { it.width.toDouble() }.toFloat()) / 2
                for (key in row) {
                    // A key of a letter with its diacritic (German ü, ö, ä) isn't where the bare letter is: it would make u a neighbor of p and a of ü (review)
                    if (key.kind == KeyKind.CHAR && key.text.codePointCount(0, key.text.length) == 1 && Folding.fold(key.text.codePointAt(0)) == key.text.lowercase().codePointAt(0)) {
                        centers += Triple(Folding.fold(key.text.codePointAt(0)), x + key.width / 2, y)
                    }
                    x += key.width
                }
            }
            val neighbors = HashMap<Int, MutableSet<Int>>()
            for ((a, ax, ay) in centers) {
                for ((b, bx, by) in centers) {
                    if (a != b && abs(ax - bx) < ACROSS && abs(ay - by) <= 1) neighbors.getOrPut(a) { HashSet() } += b
                }
            }
            return Proximity(neighbors)
        }
    }
}
