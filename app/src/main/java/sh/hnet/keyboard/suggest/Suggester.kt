package sh.hnet.keyboard.suggest

import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.dictionary.DictionaryFormatException
import sh.hnet.keyboard.dictionary.Folding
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
    internal val search = TrieSearch(dictionary, proximity)
    internal val measure = Measure(proximity)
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
class Suggester(private val sources: List<Source>, private val locale: Locale, private val userWords: UserWords? = null) {
    /** The keyboard's own language has a dictionary: without one (learned words alone, SPEC §3.12) nothing is corrected. */
    val corrects: Boolean = sources.firstOrNull()?.dictionary !== BinaryDictionary.EMPTY

    /** The suggestions for [typed] after [previous] (the sentence's completed words, the last one last), with [options]. */
    fun suggest(typed: String, previous: List<String> = emptyList(), options: SuggestOptions = SuggestOptions()): Suggestions {
        if (typed.isEmpty() || sources.isEmpty()) return Suggestions.NONE
        if (!corrects && options.autocorrect) return suggest(typed, previous, options.copy(autocorrect = false))
        return try {
            suggestIn(typed, previous, options)
        } catch (_: DictionaryFormatException) {
            // A damaged dictionary: typing goes on without suggestions
            Suggestions.NONE
        }
    }

    private fun suggestIn(typed: String, previous: List<String>, options: SuggestOptions): Suggestions {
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
        val ranked = scored.values.sortedByDescending { it.score }

        val valid = isWord(typed, options.learned)
        val lower = typed.lowercase(locale)
        // A dictionary's whitelist ("ill" → "I'll") even for its own word, but not for another dictionary's word: English's "i" → "I" leaves Polish "i" alone (review)
        val whitelisted = sources.firstNotNullOfOrNull { source ->
            source.dictionary.corrections(lower).firstOrNull()?.takeIf { sources.none { other -> other !== source && other.knows(typed, lower) } }
        }
        val correction = when {
            !options.autocorrect -> null
            whitelisted != null -> whitelisted
            valid -> null
            else -> correctionFor(typed, length, ranked, options)
        }?.let { casing.apply(it, locale) }?.takeIf { it != typed }
        // Possibly offensive words only where the typed word is one of their forms (review)
        val folded = Folding.fold(typed)
        val shown = ranked.filter { !it.candidate.possiblyOffensive || Folding.fold(it.candidate.word) == folded }
            .map { casing.apply(it.candidate.word, locale) to it.candidate.learned }.filter { it.first != typed }.distinctBy { it.first }
        val learnedWords = shown.filter { it.second }.map { it.first }.toSet()
        fun alternative(word: String) = Suggestion(word, Suggestion.Kind.ALTERNATIVE, word in learnedWords)
        // The typed word is removable where it's one of the user's words only
        val typedLearned = options.learned && userWords != null && sources.any { userWords.isLearned(typed, it.language) } && sources.none { it.knows(typed, lower) }

        return if (correction != null) {
            // The pill only where space changes the word ("I" typed is no correction to "I")
            val fixed = correction
            Suggestions(
                typed,
                left = Suggestion(typed, Suggestion.Kind.TYPED, typedLearned),
                middle = Suggestion(fixed, Suggestion.Kind.CORRECTION, fixed in learnedWords),
                right = shown.firstOrNull { it.first != fixed }?.let { alternative(it.first) },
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

    /** How the typed word was capitalized, to give the suggestions the same (a dictionary word's own capitals stay). */
    private enum class Casing {
        LOWER,
        FIRST,
        ALL;

        fun apply(word: String, locale: Locale): String = when (this) {
            LOWER -> word
            FIRST -> word.replaceFirstChar { it.titlecase(locale) }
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
        /** Candidates taken from each dictionary. */
        const val PER_SOURCE = 12

        /** The sentence's last words that set its language (SPEC §6.6). */
        const val SENTENCE_WORDS = 4

        /**
         * The dictionaries' frequencies are logarithmic, about 20 steps for each doubling of a word's use (AOSP's lists: "w" at 218 and "się" at 202 are used about 2.2 times apart in Polish); 20× is 86 steps. An estimate, checked by the tests' examples (SPEC §6.7: "sad" and "sąd", "laka" and "łąka").
         */
        const val STEPS_FOR_20X = 86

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
