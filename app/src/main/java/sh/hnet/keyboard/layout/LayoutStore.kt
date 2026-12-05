package sh.hnet.keyboard.layout

import java.util.Locale

/** A keyboard the language key cycles through (SPEC §3.11): a language with its layout, named in its own language for the space bar. */
data class Keyboard(val tag: String, val locale: Locale, val name: String, val layout: LayoutSpec)

/**
 * The layout files (`assets/layouts`), read once each through [read] (a file's name to its text), so the keyboard and the tests share one loader.
 */
class LayoutStore(private val read: (String) -> String) {
    val index: LanguageIndex by lazy { LayoutParser.parseIndex(read("languages.json")) }

    private val layouts = HashMap<String, LayoutSpec>()

    fun layout(id: String): LayoutSpec = layouts.getOrPut(id) { LayoutParser.parse(read("$id.json")) }

    /** The symbols' pages, the keypads and the editing panel, by name. */
    val extras: Map<String, LayoutSpec> by lazy { EXTRAS.associateWith(::layout) }

    /** The keyboard for a language: the shipped one whose tag matches [language], else English (SPEC §3.11; the user's own list comes with the languages' stage). */
    fun keyboardFor(language: String): Keyboard {
        val entry = index.languages.firstOrNull { it.tag == language } ?: index.languages.first { it.tag == FALLBACK }
        val locale = Locale.forLanguageTag(entry.tag)
        val name = locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        return Keyboard(entry.tag, locale, name, layout(entry.layouts.first()))
    }

    companion object {
        val EXTRAS = listOf("symbols", "symbols_more", "number", "phone", "datetime", "pin", "editing")
        private const val FALLBACK = "en"
    }
}
