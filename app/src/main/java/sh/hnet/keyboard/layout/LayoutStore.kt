package sh.hnet.keyboard.layout

import java.util.Locale
import kotlinx.serialization.Serializable

/** One of the user's keyboards (SPEC §3.11): a language with its layout, named in its own language for the space bar; [partner] is the phone's language when this one is typed together with it. */
data class Keyboard(val tag: String, val locale: Locale, val name: String, val layout: LayoutSpec, val partner: Keyboard? = null)

/** A language on the user's list (SPEC §3.11): its layout (null: the language's first) and whether it is typed together with the phone's language; or Emoji ([LayoutStore.EMOJI]). */
@Serializable
data class LanguageChoice(val tag: String, val layout: String? = null, val together: Boolean = true)

/**
 * The layout files (`assets/layouts`), read once each through [read] (a file's name to its text), so the keyboard and the tests share one loader.
 */
class LayoutStore(private val read: (String) -> String) {
    val index: LanguageIndex by lazy { LayoutParser.parseIndex(read("languages.json")) }

    private val layouts = HashMap<String, LayoutSpec>()

    fun layout(id: String): LayoutSpec = layouts.getOrPut(id) { LayoutParser.parse(read("$id.json")) }

    /** The symbols' pages, the keypads and the editing panel, by name. */
    val extras: Map<String, LayoutSpec> by lazy { EXTRAS.associateWith(::layout) }

    /** The keyboard for a language alone: the shipped one whose tag matches [language], else English. */
    fun keyboardFor(language: String, layoutId: String? = null): Keyboard {
        val entry = index.languages.firstOrNull { it.tag == language } ?: index.languages.first { it.tag == FALLBACK }
        val locale = Locale.forLanguageTag(entry.tag)
        val name = entry.name ?: locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        return Keyboard(entry.tag, locale, name, layout(layoutId?.takeIf { it in entry.layouts } ?: entry.layouts.first()))
    }

    /**
     * The keyboards of the user's list, in its order (SPEC §3.11). The phone's language ([phone], read live) is typed alone; any other is typed together with it, unless turned off, and only while the phone's language is on the list too (owner, 4 Dec 2026). Languages without a layout are left out; an empty list gives English.
     */
    fun keyboards(choices: List<LanguageChoice>, phone: String): List<Keyboard> {
        val shipped = choices.filter { choice -> index.languages.any { it.tag == choice.tag } }.distinctBy { it.tag }.ifEmpty { listOf(LanguageChoice(FALLBACK)) }
        val alone = shipped.associate { it.tag to keyboardFor(it.tag, it.layout) }
        val partner = alone[phone]
        return shipped.map { choice ->
            val own = alone.getValue(choice.tag)
            if (partner != null && choice.tag != phone && choice.together) own.copy(partner = partner) else own
        }
    }

    companion object {
        val EXTRAS = listOf("symbols", "symbols_more", "number", "phone", "datetime", "pin", "editing")
        private const val FALLBACK = "en"

        /** Emoji on the user's list (owner, 7 Dec 2026): a keyboard of its own in Android's switch, no language, no layout; [keyboards] leaves it out. */
        const val EMOJI = "emoji"

        /** [languages] with Emoji at their end where they haven't it: a list from before Emoji (v0.1.0's, stored or backed up; owner, 7 Dec 2026). */
        fun withEmoji(languages: List<LanguageChoice>): List<LanguageChoice> =
            if (languages.any { it.tag == EMOJI }) languages else languages + LanguageChoice(EMOJI)
    }
}
