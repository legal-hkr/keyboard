package sh.hnet.keyboard.ime

import android.content.Context
import android.util.Log
import android.view.inputmethod.InputMethodManager
import java.util.Locale
import sh.hnet.keyboard.layout.LayoutStore

/**
 * Android's list of this keyboard's enabled languages (its subtypes) kept as the user's list in Languages and layouts (owner, 7 Dec 2026): the system's own switch button then cycles exactly them (a tap the one before, again the rest, a long press the list) and the keyboard has no language key of its own. Without it Android enables its defaults (the phone's language and English (US)), whatever the user's list. Android orders them its own way (the subtypes' order in `method.xml`); a language it switches to reaches the keyboard as its own switch (`onCurrentInputMethodSubtypeChanged`).
 */
object EnabledSubtypes {
    /** The list's tag of a subtype's language tag: its language, Emoji's for "zxx" (no linguistic content). */
    fun tagOf(languageTag: String): String = Locale.forLanguageTag(languageTag).language.let { if (it == EMOJI_LANGUAGE) LayoutStore.EMOJI else it }

    private const val EMOJI_LANGUAGE = "zxx"

    /** Enables the subtypes of [tags] (their languages) and only those; nothing where the keyboard isn't installed as an input method yet or the list has none of them. */
    fun sync(context: Context, tags: List<String>) {
        val manager = context.getSystemService(InputMethodManager::class.java) ?: return
        val method = manager.inputMethodList.firstOrNull { it.packageName == context.packageName } ?: return
        val wanted = tags.toSet()
        val subtypes = (0 until method.subtypeCount).map(method::getSubtypeAt).filter { tagOf(it.languageTag) in wanted }
        if (subtypes.isEmpty()) return
        try {
            manager.setExplicitlyEnabledInputMethodSubtypes(method.id, subtypes.map { it.hashCode() }.toIntArray())
        } catch (e: RuntimeException) {
            // Android refusing (a keyboard not enabled yet on some versions): the next change or the keyboard's start tries again
            Log.w("Keyboard", "Enabled languages not set: ${e.javaClass.simpleName}")
        }
    }
}
