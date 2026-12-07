package sh.hnet.keyboard.emoji

import sh.hnet.keyboard.dictionary.Folding

/** One language's names of the emoji (CLDR's annotations, `emoji/build.py`): emoji -> its name and keywords. Pure. */
class EmojiNames(val names: Map<String, Pair<String, List<String>>>) {
    companion object {
        /** Reads `assets/emoji/names_<language>.txt`: an emoji, a tab, its name, a tab, its keywords separated by "|"; a line it can't use is left out. */
        fun parse(text: String): EmojiNames = EmojiNames(
            text.lineSequence().mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 2 || parts[0].isEmpty()) return@mapNotNull null
                parts[0] to (parts[1] to parts.getOrNull(2)?.split('|')?.filter { it.isNotBlank() }.orEmpty())
            }.toMap(),
        )
    }
}

/**
 * The emoji search (SPEC §12.3): [set]'s emoji found by the start of a word of their names and keywords in [languages] (owner, 7 Dec 2026: the user's list), whatever the case and the diacritics ("zolw" finds 🐢), every word of the query matching. Best first: a word of the name the query's word whole, then the start of a word of the name, then a keyword whole, then a keyword's start; among equals, the shorter names, then Unicode's order. Pure.
 */
class EmojiSearch(set: EmojiSet, languages: List<EmojiNames>) {
    private class Entry(val emoji: Emoji, val name: List<String>, val keywords: List<String>)

    /** A match: how well, how long the emoji's names are (the shorter, the closer: "red heart" before "heart with arrow"), its place in Unicode's order. */
    private class Hit(val score: Int, val length: Int, val order: Int, val emoji: Emoji)

    private val entries: List<Entry> = set.categories.values.flatten().distinctBy { it.text }.map { emoji ->
        val named = languages.mapNotNull { it.names[emoji.text] }
        Entry(
            emoji,
            named.flatMap { words(it.first) }.distinct(),
            named.flatMap { (_, keywords) -> keywords.flatMap(::words) }.distinct(),
        )
    }

    fun search(query: String, limit: Int = MAX_RESULTS): List<Emoji> {
        val wanted = words(query)
        if (wanted.isEmpty()) return emptyList()
        return entries.withIndex().mapNotNull { (order, entry) ->
            // The worst of the query's words decides: each must match somewhere
            val score = wanted.maxOf { word -> rank(word, entry) }
            if (score == NO_MATCH) null else Hit(score, entry.name.size, order, entry.emoji)
        }.sortedWith(compareBy(Hit::score, Hit::length, Hit::order)).take(limit).map { it.emoji }
    }

    private fun rank(word: String, entry: Entry): Int = when {
        word in entry.name -> 0
        entry.name.any { it.startsWith(word) } -> 1
        word in entry.keywords -> 2
        entry.keywords.any { it.startsWith(word) } -> 3
        else -> NO_MATCH
    }

    companion object {
        /** The results row's length: more scrolls sideways (SPEC §12.3). */
        const val MAX_RESULTS = 60
        private const val NO_MATCH = Int.MAX_VALUE

        /** [text]'s words, folded (lower case, no diacritics): letters and digits, anything else separating them. */
        fun words(text: String): List<String> = Folding.fold(text).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    }
}
