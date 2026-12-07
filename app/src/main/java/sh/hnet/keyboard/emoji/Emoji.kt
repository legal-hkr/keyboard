package sh.hnet.keyboard.emoji

/** The emoji panel's categories in their order (SPEC §12.1); [RECENT] first, the others as Unicode groups them (`emoji/build.py`). */
enum class EmojiCategory(val id: String) {
    RECENT("recent"),
    SMILEYS("smileys"),
    PEOPLE("people"),
    NATURE("nature"),
    FOOD("food"),
    TRAVEL("travel"),
    ACTIVITIES("activities"),
    OBJECTS("objects"),
    SYMBOLS("symbols"),
    FLAGS("flags"),
}

/** An emoji and its five skin tones, light to dark, where it has them (SPEC §12.2). */
data class Emoji(val text: String, val tones: List<String> = emptyList()) {
    /** The emoji in [tone] where it has tones, else itself. */
    fun inTone(tone: SkinTone): String = if (tone == SkinTone.NONE) text else tones.getOrNull(tone.ordinal - 1) ?: text

    /** Its six choices for the long press (SPEC §12.2): itself, then the tones light to dark; empty without tones. */
    val choices: List<String> get() = if (tones.size == SkinTone.entries.size - 1) listOf(text) + tones else emptyList()
}

/** The skin tone of every emoji that has tones (owner, 7 Dec 2026: one for all, chosen at any of them); [NONE] is Unicode's default yellow. */
enum class SkinTone { NONE, LIGHT, MEDIUM_LIGHT, MEDIUM, MEDIUM_DARK, DARK }

/** The emoji of each category, in Unicode's order. */
class EmojiSet(val categories: Map<EmojiCategory, List<Emoji>>) {
    val size: Int get() = categories.values.sumOf { it.size }

    /** Only the emoji [drawable] says the phone's font can draw (SPEC §12.1: `Paint.hasGlyph`); a tone it can't draw is left out of its emoji's tones, all of them where one is missing. */
    fun filter(drawable: (String) -> Boolean): EmojiSet = EmojiSet(
        categories.mapValues { (_, emoji) ->
            emoji.filter { drawable(it.text) }.map { it.copy(tones = it.tones.takeIf { tones -> tones.all(drawable) }.orEmpty()) }
        }.filterValues { it.isNotEmpty() },
    )

    companion object {
        /**
         * Reads `assets/emoji/emoji.txt` (`emoji/build.py`): a line "@category" starts a category, each line after it an emoji, after a tab its skin tones separated by spaces. Unknown categories and empty lines are left out.
         */
        fun parse(text: String): EmojiSet {
            val categories = LinkedHashMap<EmojiCategory, MutableList<Emoji>>()
            var current: MutableList<Emoji>? = null
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                if (line.startsWith("@")) {
                    current = EmojiCategory.entries.firstOrNull { it.id == line.substring(1).trim() && it != EmojiCategory.RECENT }?.let { categories.getOrPut(it) { mutableListOf() } }
                    continue
                }
                val (emoji, tones) = line.split('\t', limit = 2).let { it[0] to it.getOrNull(1) }
                current?.add(Emoji(emoji, tones?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()))
            }
            return EmojiSet(categories)
        }
    }
}

/** The emoji typed last, most recent first, at most [MAX] (SPEC §12.1); stored as lines of text. Pure. */
class EmojiRecents(initial: List<String> = emptyList()) {
    private val items = ArrayDeque(initial.filter { it.isNotEmpty() && '\n' !in it }.distinct().take(MAX))

    val all: List<String> get() = items.toList()

    fun add(emoji: String) {
        if (emoji.isEmpty() || '\n' in emoji) return
        items.remove(emoji)
        items.addFirst(emoji)
        while (items.size > MAX) items.removeLast()
    }

    fun encode(): String = items.joinToString("\n")

    fun clear() = items.clear()

    companion object {
        const val MAX = 32

        fun decode(text: String?): EmojiRecents = EmojiRecents(text?.lines().orEmpty())
    }
}
