package sh.hnet.keyboard.glide

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import sh.hnet.keyboard.dictionary.Folding
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LayoutSpec

/** A point of a glide or a key's center, in the keys' own units (one key's width across). */
data class GlidePoint(val x: Float, val y: Float)

/**
 * Where each letter's key is (SPEC §8), in key widths: the letters of a layout by their search form ([Folding]) – a Polish "ż" glides over "z" – except where the layout has a key of its own for a letter with its diacritic (German ä, ö, ü). Pure.
 */
class GlideKeys(val centers: Map<Int, GlidePoint>, private val held: Map<Int, Int> = emptyMap()) {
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
    }

    /** The words starting at one of [starts] and ending at one of [ends]. */
    fun words(starts: Collection<Int>, ends: Collection<Int>): Sequence<GlideWord> = sequence {
        for (start in starts) for (end in ends) groups[group(start, end)]?.let { yieldAll(it) }
    }

    private fun group(first: Int, last: Int): Long = (first.toLong() shl 32) or (last.toLong() and 0xffffffffL)
}

/** A glide's candidate: the word and how far the glide is from its ideal path (0 is a perfect match; about 1 is a key off on average). */
data class GlideCandidate(val word: String, val frequency: Int, val distance: Float)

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

    fun decode(glide: List<GlidePoint>, lexicon: GlideLexicon, limit: Int = 20): List<GlideCandidate> {
        if (glide.isEmpty()) return emptyList()
        val keys = lexicon.keys
        val starts = near(keys, glide.first())
        val ends = near(keys, glide.last())
        val fine = resample(glide, PASS_SAMPLES)
        val sampled = resample(glide, SAMPLES)
        val shape = normalized(sampled)
        val found = ArrayList<GlideCandidate>()
        var measured = 0
        for (word in lexicon.words(starts, ends)) {
            if (!passes(word.keys, keys, fine)) continue
            if (++measured > MAX_MEASURED) break
            val ideal = resample(word.keys.map { keys.centers.getValue(it) }, SAMPLES)
            val location = meanDistance(sampled, ideal)
            val form = meanDistance(shape, normalized(ideal))
            found += GlideCandidate(word.word, word.frequency, location * (1 - SHAPE_WEIGHT) + form * SHAPE_WEIGHT)
        }
        return found.sortedBy { it.distance }.take(limit)
    }

    /** The keys within [END_RADIUS] of [point], the nearest first (the words measured are the nearest groups' first; review), the nearest always. */
    private fun near(keys: GlideKeys, point: GlidePoint): List<Int> {
        val distances = keys.centers.map { (key, center) -> key to hypot(center.x - point.x, center.y - point.y) }.sortedBy { it.second }
        val nearest = distances.firstOrNull() ?: return emptyList()
        return distances.filter { it.second <= END_RADIUS }.map { it.first }.ifEmpty { listOf(nearest.first) }
    }

    /** The glide passes within [PASS_RADIUS] of each of [word]'s keys, in their order. */
    private fun passes(word: IntArray, keys: GlideKeys, fine: List<GlidePoint>): Boolean {
        var at = 0
        for (key in word) {
            val center = keys.centers.getValue(key)
            while (at < fine.size && hypot(fine[at].x - center.x, fine[at].y - center.y) > PASS_RADIUS) at++
            if (at == fine.size) return false
        }
        return true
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
