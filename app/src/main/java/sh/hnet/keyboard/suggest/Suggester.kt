package sh.hnet.keyboard.suggest

import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.dictionary.DictionaryFormatException
import sh.hnet.keyboard.dictionary.DictionaryWord
import sh.hnet.keyboard.dictionary.Folding
import sh.hnet.keyboard.glide.GlideDecoder
import sh.hnet.keyboard.glide.GlideKeys
import sh.hnet.keyboard.glide.GlideLexicon
import sh.hnet.keyboard.glide.GlidePoint
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.keyboard.learn.UserWords

/** One of the strip's three slots (SPEC §6.2): a word and what it is to the typed one; [learned] where it's one of the user's words and no dictionary's (a long press offers to forget it, SPEC §6.5). */
data class Suggestion(val word: String, val kind: Kind, val learned: Boolean = false) {
    enum class Kind {
        /** The word exactly as typed, to keep it. */
        TYPED,

        /** What space will put in place of the typed word: the pill. */
        CORRECTION,

        /** Another word, put in only by a tap. */
        ALTERNATIVE,

        /** A word predicted after the last one, from the user's pairs (no word being typed). */
        PREDICTION,

        /** The word a glide put in, or while gliding the best guess (SPEC §8.3–§8.4): the pill; its alternatives are [ALTERNATIVE]s. */
        GLIDE,
    }
}

/**
 * The strip's suggestions for a typed word (SPEC §6.2): left, middle and right, null where there is nothing to show. [correction] is what space puts in (the middle slot's pill), null when space keeps the word as typed.
 */
data class Suggestions(val typed: String, val left: Suggestion?, val middle: Suggestion?, val right: Suggestion?) {
    val correction: String? get() = middle?.takeIf { it.kind == Suggestion.Kind.CORRECTION }?.word

    companion object {
        val NONE = Suggestions("", null, null, null)
    }
}

/** A dictionary the suggester searches: its language ("pl"), the trie and the keys' neighbors of its layout. */
class Source(val language: String, val dictionary: BinaryDictionary, proximity: Proximity) {
    internal val measure = Measure(proximity)
    internal val search = TrieSearch(dictionary, measure)
}

/** The settings that change the suggestions (SPEC §16.2, Typing; stored with the Settings pages, 2e). */
data class SuggestOptions(
    /** Space puts in the marked suggestion when the keyboard is confident (SPEC §6.3). */
    val autocorrect: Boolean = true,
    /** The user's learned words are offered and taken as words; not in a field that asks for no learning, nor before the first unlock (SPEC §11). */
    val learned: Boolean = true,
)

/**
 * Suggestions and autocorrect for one keyboard (SPEC §6.2–§6.7): its own dictionary and, typed together with the phone's language, the partner's ([sources], the keyboard's own first). Pure; the keyboard asks it for every change of the composing word.
 *
 * - Each candidate's score is its frequency less its edit cost ([Costs]), plus the sentence's language weight where two dictionaries are searched: 70:30 towards the language of the last four words that only one of them knows (SPEC §6.6), the keyboard's own when none tells.
 * - The typed word, when it is a word (in any of the dictionaries, as typed or with only its first capital from Shift), is kept: no correction, other words beside it.
 * - A word that differs from the typed one only by diacritics or capitals ("zolw", "warszawa") is put in only when that is unambiguous (SPEC §6.7): one such word, or one at least 20× as frequent as the next. Otherwise it is only suggested.
 * - A typo is corrected when the best candidate is a whole word within the typed word's length's budget and the dictionary's whitelist (AOSP's "ill" → "I'll") always is.
 * - Capitals as typed carry over: a first capital, or all of them; a dictionary word's own capitals stay ("Warszawa").
 */
class Suggester(private val sources: List<Source>, private val locale: Locale, private val userWords: UserWords? = null, private val userPairs: UserPairs? = null, private val glideKeys: GlideKeys? = null) {
    /** The keyboard's own language has a dictionary: without one (learned words alone, SPEC §3.12) nothing is corrected. */
    val corrects: Boolean = sources.firstOrNull()?.dictionary !== BinaryDictionary.EMPTY

    /**
     * The suggestions for [typed] after [previous] (the sentence's completed words, the last one last), with [options]. [context] is the word right before it in the same sentence (only spaces between), where there is one: the two-word model's context (owner, 7 Dec 2026; Mays, Damerau & Mercer's n-gram model, Gboard's).
     */
    fun suggest(typed: String, previous: List<String> = emptyList(), options: SuggestOptions = SuggestOptions(), context: String? = null): Suggestions {
        if (typed.isEmpty() || sources.isEmpty()) return Suggestions.NONE
        if (!corrects && options.autocorrect) return suggest(typed, previous, options.copy(autocorrect = false), context)
        return try {
            suggestIn(typed, previous, options, context)
        } catch (_: DictionaryFormatException) {
            // A damaged dictionary: typing goes on without suggestions
            Suggestions.NONE
        }
    }

    private fun suggestIn(typed: String, previous: List<String>, options: SuggestOptions, context: String?): Suggestions {
        val weights = languageWeights(previous)
        val casing = Casing.of(typed)
        val length = typed.codePointCount(0, typed.length)
        val budget = budgetFor(length)

        // Every source's candidates, scored with its language's weight; one entry per spelling, the best score kept
        val scored = HashMap<String, Scored>()
        for (source in sources) {
            val bonus = weights.getValue(source.language)
            for (candidate in source.search.search(typed, budget, completions = true, limit = PER_SOURCE)) {
                val score = candidate.frequency - candidate.cost + bonus
                val known = scored[candidate.word]
                if (known == null || known.score < score) scored[candidate.word] = Scored(candidate, score)
            }
            // The user's learned words of this language, measured one by one (a few thousand at most)
            if (options.learned && userWords != null) {
                val letters = typed.codePoints().map { Character.toLowerCase(it) }.toArray()
                val folded = IntArray(letters.size) { Folding.fold(letters[it]) }
                for (word in userWords.learned(source.language)) {
                    val candidate = source.measure.candidate(word.word, UserWords.frequencyOf(word), letters, folded, budget, completions = letters.size >= 2) ?: continue
                    // A dictionary's own word stays the dictionary's (nothing to forget)
                    val learned = candidate.copy(learned = sources.none { it.knows(word.word, word.word.lowercase(locale)) })
                    val score = learned.frequency - learned.cost + bonus
                    val known = scored[learned.word]
                    if (known == null || known.score < score) scored[learned.word] = Scored(learned, score)
                }
            }
        }
        // The word before raises what follows it: the user's pairs more than the dictionary's (owner, 7 Dec 2026)
        if (context != null) for ((word, entry) in scored) scored[word] = Scored(entry.candidate, entry.score + pairBonus(context, word, entry.candidate.frequency, options.learned))
        val ranked = scored.values.sortedByDescending { it.score }

        val valid = isWord(typed, options.learned)
        val lower = typed.lowercase(locale)
        // A dictionary's whitelist ("ill" → "I'll"), not for another dictionary's word (English's "i" → "I" leaves Polish "i" alone; review); for a word of its own only where it differs by an apostrophe or capitals (owner, 7 Dec 2026: 52 of AOSP's 99 English ones are real words, "hid" → "his"), never for a learned word or one typed in capitals ("ID" → "I'D")
        val typedLearnedWord = options.learned && userWords != null && sources.any { userWords.isLearned(typed, it.language) }
        val whitelisted = if (typedLearnedWord || casing == Casing.ALL) null else sources.firstNotNullOfOrNull { source ->
            source.dictionary.corrections(lower).firstOrNull()
                ?.takeIf { sources.none { other -> other !== source && other.knows(typed, lower) } }
                ?.takeIf { target -> !valid || bare(target) == bare(lower) }
        }
        // A real word and its whitelist form (lets / let's): a confusion set, decided by the word before (owner, 7 Dec 2026; Golding & Roth); at a sentence's start the whitelist form
        val confusable = whitelisted?.takeIf { valid }
        val decided = confusable?.let { other -> if (previous.isEmpty()) Form.OTHER else decide(context, typed, other, options.learned) }
        val correction = when {
            !options.autocorrect -> null
            confusable != null -> confusable.takeIf { decided == Form.OTHER }
            whitelisted != null -> whitelisted
            valid -> null
            else -> correctionFor(typed, length, ranked, options)
        }?.let { casing.apply(it, locale) }?.takeIf { it != typed }
        // Possibly offensive words only where the typed word is one of their forms (review)
        val folded = Folding.fold(typed)
        // The confusion set's other form, where it isn't put in, first among the others: one tap away, and the tap teaches the pair (owner, 7 Dec 2026)
        val waiting = confusable?.takeIf { correction == null }?.let { casing.apply(it, locale) to false }
        val shown = (listOfNotNull(waiting) + ranked.filter { !it.candidate.possiblyOffensive || Folding.fold(it.candidate.word) == folded }
            .map { casing.apply(it.candidate.word, locale) to it.candidate.learned }).filter { it.first != typed }.distinctBy { it.first }
        val learnedWords = shown.filter { it.second }.map { it.first }.toSet()
        fun alternative(word: String) = Suggestion(word, Suggestion.Kind.ALTERNATIVE, word in learnedWords)
        // The typed word is removable where it's one of the user's words only
        val typedLearned = options.learned && userWords != null && sources.any { userWords.isLearned(typed, it.language) } && sources.none { it.knows(typed, lower) }

        return if (correction != null) {
            // The pill only where space changes the word ("I" typed is no correction to "I")
            Suggestions(
                typed,
                left = Suggestion(typed, Suggestion.Kind.TYPED, typedLearned),
                middle = Suggestion(correction, Suggestion.Kind.CORRECTION, correction in learnedWords),
                right = shown.firstOrNull { it.first != correction }?.let { alternative(it.first) },
            )
        } else {
            Suggestions(
                typed,
                left = shown.getOrNull(0)?.let { alternative(it.first) },
                middle = Suggestion(typed, Suggestion.Kind.TYPED, typedLearned),
                right = shown.getOrNull(1)?.let { alternative(it.first) },
            )
        }
    }

    /** What space puts in for [typed] (not a word), or null when the keyboard isn't confident. */
    private fun correctionFor(typed: String, length: Int, ranked: List<Scored>, options: SuggestOptions): String? {
        val lower = typed.lowercase(locale)
        // Diacritics and capitals only ("zolw", "warszawa"): unambiguous or not at all (SPEC §6.7). Every such word of every dictionary, not only the best candidates: a rarer second form must still make it ambiguous (review)
        val variants = sources.flatMap { source -> source.dictionary.matching(typed, Folding::fold) }.filter { !it.notAWord }
        if (variants.isNotEmpty()) {
            // The typed letters exactly, only capitals differing ("warszawa" → "Warszawa", though "Warszawą" folds the same): that word
            val capitals = variants.filter { it.word.lowercase(locale) == lower }.maxByOrNull { it.frequency }
            val chosen = capitals ?: run {
                val byFrequency = variants.sortedByDescending { it.frequency }
                val unambiguous = byFrequency.size == 1 || byFrequency[0].frequency - byFrequency[1].frequency >= STEPS_FOR_20X
                if (unambiguous) byFrequency[0] else return null
            }
            // The typos' safeguards hold here too (review)
            if (chosen.possiblyOffensive || chosen.frequency < MIN_VARIANT_FREQUENCY) return null
            return chosen.word
        }

        // A typo: the best whole word within the budget for a word this long
        val best = ranked.firstOrNull { !it.candidate.completion } ?: return null
        if (best.candidate.cost > correctionBudget(length)) return null
        if (best.candidate.frequency < MIN_CORRECTION_FREQUENCY) return null
        if (best.candidate.possiblyOffensive) return null
        // A word still being typed: the typed letters begin a word about as frequent ("dzięk" for "dzięki", not "dzień")
        val begun = ranked.firstOrNull { it.candidate.completion && it.candidate.typedCost <= Costs.MISSING_DIACRITIC * length }
        if (begun != null && begun.candidate.frequency >= best.candidate.frequency - STILL_TYPING_MARGIN) return null
        return best.candidate.word
    }

    /** [text] is a word of one of the dictionaries as typed, in lower case (a capital from Shift or automatic capitals), or as typed in capitals (all of them); or, with [learned], one of the user's learned words. */
    fun isWord(text: String, learned: Boolean = true): Boolean {
        val lower = text.lowercase(locale)
        return sources.any { it.knows(text, lower) || (learned && userWords?.isLearned(text, it.language) == true) }
    }

    /** This dictionary has [text] as a word (not one of AOSP's "not a word" entries): as typed, in lower case ([lower]), or in capitals as a capitalized word. */
    private fun Source.knows(text: String, lower: String): Boolean = try {
        fun word(spelled: String) = dictionary.word(spelled)?.takeIf { !it.notAWord } != null
        word(text) || word(lower) || (text == text.uppercase(locale) && word(lower.replaceFirstChar { it.titlecase(locale) }))
    } catch (_: DictionaryFormatException) {
        // A file added by the user, damaged past what was checked when it was added: not a word there, no crash at the word's end (review)
        false
    }

    /**
     * The sources' weights for the sentence (SPEC §6.6), in frequency steps: one source, nothing; two, 70:30 towards the language of the last four completed words that only one dictionary knows (a word both know, "to", "a", "na", never moves it), the keyboard's own when none tells.
     */
    fun languageWeights(previous: List<String>): Map<String, Int> {
        if (sources.size < 2) return sources.associate { it.language to 0 }
        val votes = HashMap<String, Int>()
        for (word in previous.takeLast(SENTENCE_WORDS)) {
            val knowing = sources.filter { source -> source.knows(word, word.lowercase(locale)) }
            if (knowing.size == 1) votes.merge(knowing.single().language, 1, Int::plus)
        }
        val leading = votes.entries.sortedByDescending { it.value }.let { entries ->
            if (entries.isEmpty() || (entries.size > 1 && entries[0].value == entries[1].value)) sources.first().language else entries[0].key
        }
        return sources.associate { it.language to (if (it.language == leading) LEADING_BONUS else TRAILING_BONUS) }
    }

    private class Scored(val candidate: Candidate, val score: Int)

    /** A confusion set's two forms: the typed one, or the other. */
    private enum class Form { TYPED, OTHER, UNKNOWN }

    /**
     * Which of [typed] and [other] the word before ([context]) favors: the user's pairs first (their own way of writing), else the dictionary's pairs, each only with a clear margin (Wilcox-O'Hearn: detecting is the hard part; no change where it's unsure); no word before (after a comma, say): unknown.
     */
    private fun decide(context: String?, typed: String, other: String, learned: Boolean): Form {
        context ?: return Form.UNKNOWN
        val languages = sources.map { it.language }
        if (learned && userPairs != null) {
            val typedCount = userPairs.count(context, typed, languages)
            val otherCount = userPairs.count(context, other, languages)
            if (typedCount + otherCount > 0) return when {
                otherCount > typedCount -> Form.OTHER
                typedCount > otherCount -> Form.TYPED
                else -> Form.UNKNOWN
            }
        }
        val typedPair = dictionaryPair(context, typed)
        val otherPair = dictionaryPair(context, other)
        return when {
            otherPair != null && (typedPair == null || otherPair - typedPair >= PAIR_MARGIN) -> Form.OTHER
            typedPair != null && (otherPair == null || typedPair - otherPair >= PAIR_MARGIN) -> Form.TYPED
            else -> Form.UNKNOWN
        }
    }

    /**
     * Whether [other] fits before [next] clearly better than [typed] did, with the word before ([context]) too: the context after a word (owner, 7 Dec 2026: "lets go" → "let's go"). The user's pairs first, then the dictionary's, with the same margin.
     */
    fun prefersBefore(typed: String, other: String, next: String, context: String?, learned: Boolean): Boolean {
        val languages = sources.map { it.language }
        if (learned && userPairs != null) {
            val typedCount = userPairs.count(typed, next, languages) + (context?.let { userPairs.count(it, typed, languages) } ?: 0)
            val otherCount = userPairs.count(other, next, languages) + (context?.let { userPairs.count(it, other, languages) } ?: 0)
            if (typedCount + otherCount > 0) return otherCount > typedCount
        }
        val typedPair = dictionaryPair(typed, next)
        val otherPair = dictionaryPair(other, next) ?: return false
        return typedPair == null || otherPair - typedPair >= PAIR_MARGIN
    }

    /** The confusion set's other form of [word], where it has one (a real word whose whitelist form differs by an apostrophe or capitals); null else. */
    fun otherForm(word: String): String? {
        val lower = word.lowercase(locale)
        if (Casing.of(word) == Casing.ALL || !isWord(word, learned = false)) return null
        // Not another dictionary's word (review: English's "i" → "I" made Polish "i do" "I do" afterwards), as for the whitelist while typing
        val other = sources.firstNotNullOfOrNull { source ->
            source.dictionary.corrections(lower).firstOrNull()?.takeIf { sources.none { it !== source && it.knows(word, lower) } }
        } ?: return null
        return other.takeIf { bare(it) == bare(lower) }?.let { Casing.of(word).apply(it, locale) }
    }

    /** The words the dictionaries predict after [word] (their pairs, the likeliest first as each file keeps them), the keyboard's own first; none of their "not a word" or possibly offensive ones. */
    fun nextWords(word: String, limit: Int): List<String> = try {
        // Read until enough pass (review: the first few, filtered, could leave the strip short)
        sources.flatMap { source ->
            val usable = { next: DictionaryWord -> !next.notAWord && !next.possiblyOffensive }
            source.dictionary.nextWords(word, limit * 2, usable).ifEmpty { source.dictionary.nextWords(word.lowercase(locale), limit * 2, usable) }
        }
            .map { it.word }
            .distinctBy { it.lowercase(locale) }
            .take(limit)
    } catch (_: DictionaryFormatException) {
        emptyList()
    }

    /** [second]'s frequency after [first] in the dictionaries (their pairs; [first] as typed or in lower case, [second] as spelled or in lower case); null where none has it. */
    private fun dictionaryPair(first: String, second: String): Int? = try {
        val tables = pairTables(first)
        sources.indices.mapNotNull { index ->
            listOf(second, second.lowercase(locale)).distinct().firstNotNullOfOrNull { sources[index].dictionary.pairFrequency(tables[index], it) }
        }.maxOrNull()
    } catch (_: DictionaryFormatException) {
        null
    }

    /** Each source's pairs of [first] (as typed, else in lower case), kept for the last first word: asked for every candidate at every letter with the same one (review of the pairs' speed: 9 ms a word after "i"). */
    private fun pairTables(first: String): List<Map<Int, Int>> {
        pairCache?.takeIf { it.first == first }?.let { return it.second }
        val tables = sources.map { source -> source.dictionary.pairsOf(first).ifEmpty { source.dictionary.pairsOf(first.lowercase(locale)) } }
        pairCache = first to tables
        return tables
    }

    @Volatile
    private var pairCache: Pair<String, List<Map<Int, Int>>>? = null

    /** Each source's words as glides over the keyboard's layout (SPEC §8), built at the first glide (some 50 ms a dictionary); none without [glideKeys]. */
    /** Not held here: the shared cache keeps them (a lexicon that ran out of memory is tried again at the next glide; review). */
    private val glideLexicons: List<GlideLexicon>
        get() {
            val keys = glideKeys ?: return emptyList()
            return sources.map { source -> lexiconOf(source.dictionary, keys) }
        }

    /** The glide's lexicons built ahead (off the main thread), so the first glide doesn't wait for them. */
    fun prepareGlide() {
        glideLexicons.size
    }

    /** The learned words as glides, built again when they change: the lists they came from, their words, the lexicon. */
    @Volatile
    private var learnedGlides: Triple<List<List<UserWord>>, List<Triple<String, Int, String>>, GlideLexicon>? = null

    private fun learnedLexicon(): GlideLexicon? {
        val keys = glideKeys ?: return null
        val words = userWords ?: return null
        val lists = sources.map { words.learned(it.language) }
        val cached = learnedGlides
        // The same lists as last time (UserWords keeps one until a change): nothing to compare (review: every guess built up to 40,000 entries)
        if (cached != null && cached.first.size == lists.size && cached.first.indices.all { cached.first[it] === lists[it] }) return cached.third
        // Built again only where the learned words changed, not at every seen-once use (review); the words read once, so the cache matches them
        val learned = sources.indices.flatMap { i -> lists[i].map { Triple(it.word, UserWords.frequencyOf(it), sources[i].language) } }
        if (cached != null && cached.second == learned) {
            learnedGlides = Triple(lists, learned, cached.third)
            return cached.third
        }
        return GlideLexicon(keys, learned.asSequence().map { it.first to it.second }).also { learnedGlides = Triple(lists, learned, it) }
    }

    /**
     * The words a glide may mean (its [points] in the units of [keys], the keys as on screen; the layout's own without), the likeliest first (SPEC §8; owner, 7 Dec 2026: the decoder after SHARK², the word before counted): each candidate's distance from the glide as Gaussians of the decoder's spreads ([GlideDecoder.cost]), its frequency and the pair with [context] (the user's or the dictionary's, as the typing's suggestions have it) as log-likelihoods; the learned words too where [options] allows.
     */
    fun glide(points: List<GlidePoint>, context: String?, options: SuggestOptions, previous: List<String> = emptyList(), limit: Int = 3, keys: GlideKeys? = null, freeStart: Boolean = false): List<String> {
        if (points.isEmpty() || glideKeys == null) return emptyList()
        // Each dictionary with its language's weight in a pair typed together (SPEC §6.6; review), the learned words with the keyboard's own
        val weights = languageWeights(previous)
        val lexicons = glideLexicons.mapIndexed { index, lexicon -> lexicon to (weights[sources[index].language] ?: 0) } +
            listOfNotNull(if (options.learned) learnedLexicon()?.let { it to (weights[sources.first().language] ?: 0) } else null)
        // One spelling a word: "us" and "US" are one path (review), the likeliest kept
        val best = HashMap<String, Pair<String, Float>>()
        for ((lexicon, weight) in lexicons) {
            for (candidate in GlideDecoder.decode(points, lexicon, GLIDE_CANDIDATES, keys ?: lexicon.keys, freeStart)) {
                val bonus = context?.let { pairBonus(it, candidate.word, candidate.frequency, options.learned) } ?: 0
                // The ends as a Gaussian of their own: a word ending a key away from where the finger lifted loses about 118 frequency steps (owner, 8 Dec 2026: "hello" came out "help"; synthetic glides: 20 of 20 before, 0 now)
                // The geometry as Gaussians of the decoder's spreads (GlideDecoder.cost), then the frequency, the pair and the language as log-likelihoods
                val score = -GlideDecoder.cost(candidate) + (candidate.frequency + bonus + weight) * STEP_LOG
                val key = candidate.word.lowercase(locale)
                if (score > (best[key]?.second ?: -Float.MAX_VALUE)) best[key] = candidate.word to score
            }
        }
        return best.values.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** What the word before adds to [word]'s score: a pair the user typed (up to 4 counts), or the dictionary's pair above the word's own frequency, the larger. */
    private fun pairBonus(context: String, word: String, frequency: Int, learned: Boolean): Int {
        val user = if (learned && userPairs != null) minOf(userPairs.count(context, word, sources.map { it.language }), 4) * USER_PAIR_STEPS else 0
        val dictionary = dictionaryPair(context, word)?.let { (it - frequency).coerceIn(0, MAX_PAIR_BONUS) } ?: 0
        return maxOf(user, dictionary)
    }

    /** A word without its apostrophes, in lower case: "I'll" and "ill" are the same letters. */
    private fun bare(word: String): String = word.filter { it != '\'' && it != '’' }.lowercase(locale)

    /** How the typed word was capitalized, to give the suggestions the same (a dictionary word's own capitals stay). */
    private enum class Casing {
        LOWER,
        FIRST,
        ALL;

        fun apply(word: String, locale: Locale): String = when (this) {
            LOWER -> word
            // A word with capitals of its own inside ("iPhone", "eBay") keeps them at a sentence's start (review: "IPhone")
            FIRST -> if (word.drop(1).any { it.isUpperCase() }) word else word.replaceFirstChar { it.titlecase(locale) }
            ALL -> word.uppercase(locale)
        }

        companion object {
            fun of(typed: String): Casing {
                val letters = typed.filter { it.isLetter() }
                return when {
                    letters.isEmpty() || !letters.first().isUpperCase() -> LOWER
                    letters.length > 1 && letters.all { it.isUpperCase() } -> ALL
                    else -> FIRST
                }
            }
        }
    }

    private companion object {
        /** Each dictionary's lexicon for a placement of the letters, shared by the suggesters (review: Polski+English and English+Polski built both twice, some 80 MB); the [MAX_LEXICONS] used last only (review: every layout's stayed for the process). */
        private val lexicons = object : LinkedHashMap<Triple<BinaryDictionary, Map<Int, GlidePoint>, Map<Int, Int>>, GlideLexicon>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<BinaryDictionary, Map<Int, GlidePoint>, Map<Int, Int>>, GlideLexicon>?): Boolean = size > MAX_LEXICONS
        }

        /** A keyboard and its partner, in two placements (a switch between them). */
        private const val MAX_LEXICONS = 4

        /** [dictionary]'s words as glides over [keys]: not what isn't a word ("alot"), nor what may offend (a glide puts its word in without asking); none where it can't be read or doesn't fit in memory (review). */
        fun lexiconOf(dictionary: BinaryDictionary, keys: GlideKeys): GlideLexicon {
            val key = Triple(dictionary, keys.centers, keys.held)
            synchronized(lexicons) { lexicons[key]?.let { return it } }
            val lexicon = try {
                val words = ArrayList<Pair<String, Int>>()
                dictionary.forEachWord { if (!it.notAWord && !it.possiblyOffensive) words += it.word to it.frequency }
                GlideLexicon(keys, words.asSequence())
            } catch (_: DictionaryFormatException) {
                GlideLexicon(keys, emptySequence())
            } catch (_: OutOfMemoryError) {
                // Not kept: tried again when memory may be free (review)
                return GlideLexicon(keys, emptySequence())
            }
            synchronized(lexicons) { lexicons[key] = lexicon }
            return lexicon
        }

        /** Candidates each lexicon gives a glide before the ranking. */
        const val GLIDE_CANDIDATES = 30

        /** A frequency step as a natural log: 20 steps a doubling. */
        const val STEP_LOG = 0.0347f

        /** Candidates taken from each dictionary. */
        const val PER_SOURCE = 12

        /** The sentence's last words that set its language (SPEC §6.6). */
        const val SENTENCE_WORDS = 4

        /**
         * The dictionaries' frequencies are logarithmic, about 20 steps for each doubling of a word's use (AOSP's lists: "w" at 218 and "się" at 202 are used about 2.2 times apart in Polish); 20× is 86 steps. An estimate, checked by the tests' examples (SPEC §6.7: "sad" and "sąd", "laka" and "łąka").
         */
        const val STEPS_FOR_20X = 86

        /** A clear margin between a confusion set's two forms in the dictionary's pairs: about twice as likely (20 steps a doubling). */
        const val PAIR_MARGIN = 20

        /** What each time the user typed a pair adds to its second word after its first (at most four times). */
        const val USER_PAIR_STEPS = 12

        /** The most a dictionary's pair adds to a word's score. */
        const val MAX_PAIR_BONUS = 40

        /** 70:30 in frequency steps (the same scale): ln(0.7) and ln(0.3) at 20 steps a doubling, the difference about 24. */
        val LEADING_BONUS = (ln(0.7) / ln(2.0) * 20).roundToInt()
        val TRAILING_BONUS = (ln(0.3) / ln(2.0) * 20).roundToInt()

        /** A word the typed letters begin, this much less frequent than a correction or more, keeps the typed word. */
        const val STILL_TYPING_MARGIN = 20

        /** A word put in for one typed without its diacritics or capitals is at least this frequent. */
        const val MIN_VARIANT_FREQUENCY = 30

        /** A correction is a word at least this frequent: rare words aren't forced on anyone. */
        const val MIN_CORRECTION_FREQUENCY = 60

        /** How far a search looks from a word of [length] letters: one slip in short words, two in long ones. */
        fun budgetFor(length: Int): Int = when {
            length <= 2 -> Costs.NEIGHBOR
            length <= 4 -> Costs.SUBSTITUTION
            else -> Costs.SUBSTITUTION + Costs.NEIGHBOR
        }


        /** How far a correction may be from the typed word: a neighboring key or a swap in short words, more in long ones. */
        fun correctionBudget(length: Int): Int = when {
            length <= 3 -> Costs.NEIGHBOR
            length <= 5 -> Costs.SUBSTITUTION
            else -> Costs.SUBSTITUTION + Costs.NEIGHBOR
        }
    }
}
