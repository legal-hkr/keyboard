package sh.hnet.keyboard.glide

import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import sh.hnet.keyboard.dictionary.Folding
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LayoutSpec

/** A point of a glide or a key's center, in the keys' own units (one key's width across). */
data class GlidePoint(val x: Float, val y: Float)

/**
 * Where each letter's key is (SPEC §8), in key widths: the letters of a layout by their search form ([Folding]) – a Polish "ż" glides over "z" – except where the layout has a key of its own for a letter with its diacritic (German ä, ö, ü). Pure.
 */
class GlideKeys(val centers: Map<Int, GlidePoint>, val held: Map<Int, Int> = emptyMap()) {
    /** The key a word's letter is typed on: its own, the one it's held on (German ß on s; review: "groß" was never found), or its bare letter's; null where the layout has none (a digit, an apostrophe: not on the path). */
    fun keyOf(codePoint: Int): Int? {
        val lower = Character.toLowerCase(codePoint)
        if (lower in centers) return lower
        held[lower]?.let { return it }
        val folded = Folding.fold(lower)
        return folded.takeIf { it in centers }
    }

    companion object {
        /** A row's height in key widths: a key is about this much taller than wide (the default height's 48 dp keys of about 34 dp). */
        const val ROW_HEIGHT = 1.4f

        /**
         * The keys area's units for [boxes] (pixels): across the letters' pitch, down the rows' pitch over [ROW_HEIGHT], so the rows stand 1.4 keys apart wherever they are (review: in landscape they stood 0.5 apart, the decoder's radii took in three rows); null without letters.
         */
        fun units(boxes: List<KeyBox>): Pair<Float, Float>? {
            val letters = boxes.filter { it.key.kind == KeyKind.CHAR }
            val across = letters.minOfOrNull { it.touch.width }?.takeIf { it > 0f } ?: return null
            val rows = letters.map { it.visual.centerY }.distinct().sorted()
            val steps = rows.zipWithNext { a, b -> b - a }.filter { it > across / 10 }.sorted()
            val down = steps.getOrNull(steps.size / 2)?.let { it / ROW_HEIGHT } ?: across
            return across to down
        }

        /** The letters' keys as the keys area places them ([boxes], in pixels), in units [across] and [down] ([units]): split halves and one-handed mode as they are on screen. */
        fun of(boxes: List<KeyBox>, across: Float, down: Float = across): GlideKeys {
            val centers = HashMap<Int, GlidePoint>()
            val held = HashMap<Int, Int>()
            for (box in boxes) {
                val text = box.key.text
                if (box.key.kind != KeyKind.CHAR || text.codePointCount(0, text.length) != 1 || !Character.isLetter(text.codePointAt(0))) continue
                val letter = Character.toLowerCase(text.codePointAt(0))
                centers[letter] = GlidePoint(box.visual.centerX / across, box.visual.centerY / down)
                for (row in box.key.popup.rows) for (cell in row) {
                    if (cell.text.codePointCount(0, cell.text.length) == 1 && Character.isLetter(cell.text.codePointAt(0))) held.putIfAbsent(Character.toLowerCase(cell.text.codePointAt(0)), letter)
                }
            }
            return GlideKeys(centers, held.filterKeys { it !in centers })
        }

        /** The letters' keys of [layout] as the keyboard draws it: rows centered, keys as wide as the file says. */
        fun of(layout: LayoutSpec, rowHeight: Float = ROW_HEIGHT): GlideKeys {
            val widest = layout.rows.maxOfOrNull { row -> row.sumOf { it.width.toDouble() } }?.toFloat() ?: return GlideKeys(emptyMap())
            val centers = HashMap<Int, GlidePoint>()
            val held = HashMap<Int, Int>()
            layout.rows.forEachIndexed { y, row ->
                var x = (widest - row.sumOf { it.width.toDouble() }.toFloat()) / 2
                for (key in row) {
                    if (key.kind == KeyKind.CHAR && key.text.codePointCount(0, key.text.length) == 1 && Character.isLetter(key.text.codePointAt(0))) {
                        val letter = Character.toLowerCase(key.text.codePointAt(0))
                        centers[letter] = GlidePoint(x + key.width / 2, (y + 0.5f) * rowHeight)
                        for (choice in key.popup) {
                            if (choice.codePointCount(0, choice.length) == 1 && Character.isLetter(choice.codePointAt(0))) held.putIfAbsent(Character.toLowerCase(choice.codePointAt(0)), letter)
                        }
                    }
                    x += key.width
                }
            }
            // A letter with a key of its own isn't one held elsewhere
            return GlideKeys(centers, held.filterKeys { it !in centers })
        }
    }
}

/** A word a glide may mean: its spelling, its frequency (the dictionary's 0–255 steps) and its keys in order, a key repeated at once counted once ("ll"). */
class GlideWord(val word: String, val frequency: Int, val keys: IntArray)

/**
 * A dictionary's words as glides (SPEC §8): each word's keys, grouped by its first and last key, so a glide looks only at the words that start and end near its ends. Built once for a dictionary and a layout (a few hundred milliseconds for Polish: off the main thread). Pure.
 */
class GlideLexicon(val keys: GlideKeys, words: Sequence<Pair<String, Int>>) {
    private val groups = HashMap<Long, MutableList<GlideWord>>()

    val size: Int

    init {
        var count = 0
        for ((word, frequency) in words) {
            val path = ArrayList<Int>()
            var usable = true
            word.codePoints().forEach { codePoint ->
                if (!usable) return@forEach
                val key = keys.keyOf(codePoint)
                when {
                    key != null -> if (path.lastOrNull() != key) path += key
                    // An apostrophe or a hyphen is no key on the way: "don't" glides as "dont"
                    codePoint == '\''.code || codePoint == '’'.code || codePoint == '-'.code -> Unit
                    else -> usable = false
                }
            }
            if (!usable || path.isEmpty()) continue
            groups.getOrPut(group(path.first(), path.last())) { ArrayList() } += GlideWord(word, frequency, path.toIntArray())
            count++
        }
        size = count
        // The most frequent first: a group cut short by the measuring limit loses its rarest words (review: it cut them in the trie's order)
        for (group in groups.values) group.sortByDescending { it.frequency }
    }

    /** The words starting at one of [starts] and ending at one of [ends]. */
    fun words(starts: Collection<Int>, ends: Collection<Int>): Sequence<GlideWord> = sequence {
        for (start in starts) for (end in ends) groups[group(start, end)]?.let { yieldAll(it) }
    }

    private fun group(first: Int, last: Int): Long = (first.toLong() shl 32) or (last.toLong() and 0xffffffffL)
}

/** A glide's candidate: the word and how far the glide is from its ideal path (0 is a perfect match; about 1 is a key off on average). */
data class GlideCandidate(val word: String, val frequency: Int, val distance: Float, val ends: Float = 0f, val turns: Float = 0f)

/**
 * The glide decoder (SPEC §8), after SHARK² (Kristensson & Zhai, 2004): a glide is compared with each candidate word's ideal path – straight lines through its keys' centers – by where it goes (location) and by its form wherever on the keys (shape), both on [SAMPLES] points spread evenly along each. The candidates are the words starting and ending near the glide's ends whose keys the glide passes near in their order. Ranking them with frequencies and the word before is the caller's ([sh.hnet.keyboard.suggest.Suggester]). Pure.
 */
object GlideDecoder {
    /** Points a glide and a word's path are compared on. */
    const val SAMPLES = 48

    /** How far (in key widths) a glide's end may be from a word's first or last key. */
    private const val END_RADIUS = 1.2f

    /** How near (in key widths) the glide must pass each key of a word, in order. */
    private const val PASS_RADIUS = 1.25f

    /** Points the pass-through check walks: finer than [SAMPLES], so a key passed between two samples isn't missed. */
    private const val PASS_SAMPLES = 120

    /** Shape counts this much of the distance, location the rest: where the finger went decides more than its form. */
    private const val SHAPE_WEIGHT = 0.4f

    /** At most this many candidates measured in full, the nearest by their ends first. */
    private const val MAX_MEASURED = 4000

    /** A turn: at least this many degrees within [CORNER_REACH] either side. */
    private const val CORNER_DEGREES = 30f

    /** How far either side of a point its turn is measured, in key widths. */
    private const val CORNER_REACH = 0.8f

    /** A turn missed by more than this counts as this (key widths). */
    private const val TURN_CAP = 1.5f

    /** From Shift every key passed may start the word: the words measured for each. */
    private const val MAX_MEASURED_START = 3000

    /** From Shift, a start key whose way there turns away from a straight line by more than this (key widths) isn't tried: its cost outweighs any word's frequency (review: 1.7² over 2 × 0.35² is about 12 log units). */
    private const val MAX_DETOUR = 1.7f

    /** The spread of a glide's mean distance from a word's path (key widths; tuned on synthetic glides: 0.15–0.2 best, the safer end): the ranking's Gaussians, here for the cut to the best candidates too (review: the cut weighed them otherwise). */
    const val SIGMA = 0.2f

    /** The spread of a glide's ends around a word's first and last keys (key widths). */
    const val END_SIGMA = 0.35f

    /** The spread of a glide's turns around a word's (key widths). */
    const val TURN_SIGMA = 0.7f

    /** A candidate's geometric cost in log units: what the ranking subtracts before frequencies and the word before. */
    fun cost(candidate: GlideCandidate): Float =
        candidate.distance * candidate.distance / (2 * SIGMA * SIGMA) + candidate.ends / (2 * END_SIGMA * END_SIGMA) + candidate.turns / (2 * TURN_SIGMA * TURN_SIGMA)

    /**
     * [keys]: where the keys are now (the lexicon's letters, placed as on screen); the lexicon's own places by default. [freeStart]: a glide from Shift (owner, 7 Dec 2026: its first letter was always the z or a it passed first) – a word may start at any key the glide passes, the glide compared from the point nearest that key on. Each candidate's [GlideCandidate.ends] is how far the glide's ends are from the word's first and last keys (squared, key widths): the finger starts and ends on purpose (owner: "hello" came out "help", o and p side by side).
     */
    fun decode(glide: List<GlidePoint>, lexicon: GlideLexicon, limit: Int = 20, keys: GlideKeys = lexicon.keys, freeStart: Boolean = false): List<GlideCandidate> {
        if (glide.isEmpty()) return emptyList()
        val fine = resample(glide, PASS_SAMPLES)
        val starts = if (freeStart) passed(keys, fine) else near(keys, glide.first())
        val ends = near(keys, glide.last())
        val sampled = resample(glide, SAMPLES)
        val shape = normalized(sampled)
        val last = glide.last()
        val corners = corners(fine)
        val found = ArrayList<GlideCandidate>()
        // From Shift each key passed has a budget of its own (review: the keys by Shift, z and a, used it all up before the word's)
        for (group in if (freeStart) starts.map { listOf(it) } else listOf(starts)) {
            var measured = 0
            // From Shift: the glide from where it comes nearest the word's first key, the same for the whole group (one first key), worked out once (review)
            var lead: Lead? = null
            for (word in lexicon.words(group, ends)) {
                if (word.keys.any { it !in keys.centers }) continue
                val from = passes(word.keys, keys, fine)
                if (from < 0) continue
                if (++measured > (if (freeStart) MAX_MEASURED_START else MAX_MEASURED)) break
                val first = keys.centers.getValue(word.keys.first())
                val lastKey = keys.centers.getValue(word.keys.last())
                // Always trimmed from Shift, a word starting at the first key passed too (review: compared with the lead, "znana" lost to "nana")
                val trimmed = if (freeStart) (lead?.takeIf { it.from == from } ?: lead(fine, from, first, corners).also { lead = it }) else null
                // A start whose way there is far from straight can't win: the rest of the group goes too (review)
                if (trimmed != null && trimmed.detour > MAX_DETOUR) break
                val ideal = resample(word.keys.map { keys.centers.getValue(it) }, SAMPLES)
                val location = meanDistance(trimmed?.path ?: sampled, ideal)
                val form = meanDistance(trimmed?.outline ?: shape, normalized(ideal))
                val endMiss = hypot(last.x - lastKey.x, last.y - lastKey.y)
                val startMiss = if (freeStart) 0f else hypot(glide.first().x - first.x, glide.first().y - first.y)
                val detour = trimmed?.detour ?: 0f
                val turns = turns(word.keys, keys, trimmed?.corners ?: corners, fine)
                found += GlideCandidate(word.word, word.frequency, location * (1 - SHAPE_WEIGHT) + form * SHAPE_WEIGHT, endMiss * endMiss + startMiss * startMiss + detour * detour, turns)
            }
        }
        // The best by the ranking's own geometry (review)
        return found.sortedBy { cost(it) }.take(limit)
    }

    /** A glide from Shift as a word starting at one key sees it: from [from] (where it first nears the key), the path, its outline, its turns and the detour of the way there. */
    private class Lead(val from: Int, val path: List<GlidePoint>, val outline: List<GlidePoint>, val corners: List<Int>, val detour: Float)

    /** The glide [fine] from the point nearest [first] on (reached first at [from]); the way there's length over the straight line is its detour ("day" isn't in "monday"). */
    private fun lead(fine: List<GlidePoint>, from: Int, first: GlidePoint, corners: List<Int>): Lead {
        val start = nearest(fine, from, first)
        var length = 0f
        for (i in 1..start) length += hypot(fine[i].x - fine[i - 1].x, fine[i].y - fine[i - 1].y)
        val detour = length - hypot(fine[start].x - fine[0].x, fine[start].y - fine[0].y)
        val path = resample(fine.subList(start, fine.size), SAMPLES)
        return Lead(from, path, normalized(path), corners.filter { it > start }, detour)
    }

    /**
     * Where [fine] turns (owner, 8 Dec 2026: "Kraków" always came out "krajów", "a-k-o" and "a-j-o" a key apart only at the turn, which the mean distance dilutes): the points turning most within [CORNER_REACH] either side, by at least [CORNER_DEGREES].
     */
    private fun corners(fine: List<GlidePoint>): List<Int> {
        if (fine.size < 3) return emptyList()
        var length = 0f
        for (i in 1 until fine.size) length += hypot(fine[i].x - fine[i - 1].x, fine[i].y - fine[i - 1].y)
        val step = length / (fine.size - 1)
        if (step <= 0f) return emptyList()
        val k = maxOf(2, (CORNER_REACH / step).toInt())
        val angles = FloatArray(fine.size)
        for (i in k until fine.size - k) angles[i] = turn(fine[i - k], fine[i], fine[i + k])
        val found = ArrayList<Int>()
        for (i in k until fine.size - k) {
            if (angles[i] < CORNER_DEGREES) continue
            var peak = true
            for (j in maxOf(k, i - k)..minOf(fine.size - k - 1, i + k)) if (angles[j] > angles[i] || (angles[j] == angles[i] && j < i)) peak = false
            if (peak) found += i
        }
        return found
    }

    /** The turn at [b] from [a] to [c], in degrees (0 straight on). */
    private fun turn(a: GlidePoint, b: GlidePoint, c: GlidePoint): Float {
        val ux = b.x - a.x
        val uy = b.y - a.y
        val vx = c.x - b.x
        val vy = c.y - b.y
        val lengths = hypot(ux, uy) * hypot(vx, vy)
        if (lengths <= 0f) return 0f
        return Math.toDegrees(acos(((ux * vx + uy * vy) / lengths).coerceIn(-1f, 1f).toDouble())).toFloat()
    }

    /**
     * How far the glide's turns ([corners], places in [fine]; from Shift only those after the word's start) are from the word's (squared, key widths, each at most [TURN_CAP] keys): each key where the word turns from the glide's nearest turn, each turn of the glide from the word's nearest key (a wobble by a key the word has costs little).
     */
    private fun turns(word: IntArray, keys: GlideKeys, corners: List<Int>, fine: List<GlidePoint>): Float {
        val centers = word.map { keys.centers.getValue(it) }
        val glideTurns = corners.map { fine[it] }
        var sum = 0f
        for (i in 1 until centers.size - 1) {
            if (turn(centers[i - 1], centers[i], centers[i + 1]) < CORNER_DEGREES) continue
            val miss = glideTurns.minOfOrNull { hypot(it.x - centers[i].x, it.y - centers[i].y) } ?: TURN_CAP
            sum += minOf(miss, TURN_CAP).let { it * it }
        }
        for (corner in glideTurns) {
            val miss = centers.minOf { hypot(it.x - corner.x, it.y - corner.y) }
            sum += minOf(miss, TURN_CAP).let { it * it }
        }
        return sum
    }

    /** The keys [fine] passes within [PASS_RADIUS] of, in the order it reaches them. */
    private fun passed(keys: GlideKeys, fine: List<GlidePoint>): List<Int> {
        val found = LinkedHashSet<Int>()
        for (point in fine) for ((key, center) in keys.centers) if (hypot(center.x - point.x, center.y - point.y) <= PASS_RADIUS) found += key
        return found.toList()
    }

    /** From [from] on, the point of [fine] nearest [center] while it keeps coming nearer. */
    private fun nearest(fine: List<GlidePoint>, from: Int, center: GlidePoint): Int {
        var best = from
        var distance = hypot(fine[from].x - center.x, fine[from].y - center.y)
        var i = from + 1
        while (i < fine.size) {
            val next = hypot(fine[i].x - center.x, fine[i].y - center.y)
            if (next > distance) break
            best = i
            distance = next
            i++
        }
        return best
    }

    /** The keys within [END_RADIUS] of [point], the nearest first (the words measured are the nearest groups' first; review), the nearest always. */
    private fun near(keys: GlideKeys, point: GlidePoint): List<Int> {
        val distances = keys.centers.map { (key, center) -> key to hypot(center.x - point.x, center.y - point.y) }.sortedBy { it.second }
        val nearest = distances.firstOrNull() ?: return emptyList()
        return distances.filter { it.second <= END_RADIUS }.map { it.first }.ifEmpty { listOf(nearest.first) }
    }

    /** Where the glide first comes within [PASS_RADIUS] of [word]'s first key, where it passes each of its keys in order; -1 where it doesn't. */
    private fun passes(word: IntArray, keys: GlideKeys, fine: List<GlidePoint>): Int {
        var at = 0
        var first = -1
        for (key in word) {
            val center = keys.centers.getValue(key)
            while (at < fine.size && hypot(fine[at].x - center.x, fine[at].y - center.y) > PASS_RADIUS) at++
            if (at == fine.size) return -1
            if (first < 0) first = at
        }
        return first
    }

    /** [points] as [count] points spread evenly along their path (a single point repeated). */
    fun resample(points: List<GlidePoint>, count: Int): List<GlidePoint> {
        require(count >= 2) { "At least two points: $count" }
        if (points.isEmpty()) return emptyList()
        if (points.size == 1) return List(count) { points[0] }
        val lengths = FloatArray(points.size)
        for (i in 1 until points.size) lengths[i] = lengths[i - 1] + hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        val total = lengths.last()
        if (total == 0f) return List(count) { points[0] }
        val result = ArrayList<GlidePoint>(count)
        var segment = 1
        for (i in 0 until count) {
            val target = total * i / (count - 1)
            while (segment < points.size - 1 && lengths[segment] < target) segment++
            val span = lengths[segment] - lengths[segment - 1]
            val t = if (span == 0f) 0f else ((target - lengths[segment - 1]) / span).coerceIn(0f, 1f)
            val a = points[segment - 1]
            val b = points[segment]
            result += GlidePoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }
        return result
    }

    /** [points] around their center, the larger of their width and height scaled to 1: the shape alone. */
    private fun normalized(points: List<GlidePoint>): List<GlidePoint> {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var sumX = 0f
        var sumY = 0f
        for (p in points) {
            minX = min(minX, p.x); maxX = max(maxX, p.x); minY = min(minY, p.y); maxY = max(maxY, p.y)
            sumX += p.x; sumY += p.y
        }
        val scale = max(max(maxX - minX, maxY - minY), 1e-3f)
        val cx = sumX / points.size
        val cy = sumY / points.size
        return points.map { GlidePoint((it.x - cx) / scale, (it.y - cy) / scale) }
    }

    private fun meanDistance(a: List<GlidePoint>, b: List<GlidePoint>): Float {
        var sum = 0f
        for (i in a.indices) sum += sqrt((a[i].x - b[i].x) * (a[i].x - b[i].x) + (a[i].y - b[i].y) * (a[i].y - b[i].y))
        return sum / a.size
    }
}
