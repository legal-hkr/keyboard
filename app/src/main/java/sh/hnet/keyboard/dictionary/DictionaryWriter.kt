package sh.hnet.keyboard.dictionary

import java.io.ByteArrayOutputStream

/**
 * Writes words with their frequencies as an AOSP binary dictionary, format version 2 (202), the one [BinaryDictionary] reads: `dictionaries/build.py`'s writer (after LatinIME's FormatSpec, Apache License 2.0) without pairs and shortcuts, for a word list added from a file (SPEC §3.12). A header of attributes, then the words as a Patricia trie of PtNode arrays, each array before all of its descendants; characters from 0x20 to 0xFF take one byte, the rest three. Pure.
 */
object DictionaryWriter {
    private const val FLAG_MULTIPLE_CHARS = 0x20
    private const val FLAG_TERMINAL = 0x10
    private const val CHARACTERS_TERMINATOR = 0x1F
    private val CHILDREN_SIZE_FLAGS = intArrayOf(0x00, 0x40, 0x80, 0xC0)

    private class Node(var chars: IntArray) {
        val children = ArrayList<Node>()
        var frequency = -1
        var flags = 0
        var address = 0
        var size = 0
        var childrenAddress = 0
        val isWord get() = frequency >= 0
    }

    /** A word's flag: possibly offensive (offered only for its own forms). */
    const val POSSIBLY_OFFENSIVE = 0x01

    /** A word's flag: AOSP's "not a word" (a misspelling kept for its whitelist), never offered nor taken as a word. */
    const val NOT_A_WORD = 0x02

    /** [words] (word to its frequency, 0 to 255) with their [flags] where they have any, and [attributes] in the header ("locale", "description", "date"…). */
    fun write(words: Map<String, Int>, attributes: Map<String, String>, flags: Map<String, Int> = emptyMap()): ByteArray {
        val root = Node(IntArray(0))
        for ((word, frequency) in words) {
            var node = root
            for (codePoint in word.codePoints().toArray()) {
                node = node.children.firstOrNull { it.chars[0] == codePoint } ?: Node(intArrayOf(codePoint)).also { node.children += it }
            }
            node.frequency = frequency.coerceIn(0, 255)
            node.flags = (flags[word] ?: 0) and (POSSIBLY_OFFENSIVE or NOT_A_WORD)
        }
        compress(root)
        sort(root)
        val arrays = ArrayList<Node>()
        fun order(node: Node) {
            if (node.children.isEmpty()) return
            arrays += node
            node.children.forEach(::order)
        }
        order(root)
        val head = header(attributes)
        val start = head.size
        place(arrays, start) { node -> headSize(node) + if (node.children.isNotEmpty()) 3 else 0 }
        // Sizes from the addresses, again until nothing changes (they only shrink)
        while (true) {
            val sizes = HashMap<Node, Int>()
            for (parent in arrays) for (node in parent.children) {
                sizes[node] = headSize(node) + if (node.children.isNotEmpty()) offsetSize(node.childrenAddress - (node.address + headSize(node))) else 0
            }
            val changed = arrays.any { parent -> parent.children.any { sizes.getValue(it) != it.size } }
            place(arrays, start) { sizes.getValue(it) }
            if (!changed) break
        }
        val out = ByteArrayOutputStream()
        out.write(head)
        for (parent in arrays) {
            check(out.size() == parent.childrenAddress) { "Array address" }
            val count = parent.children.size
            // The format's limit (review: a larger count lost its high bit)
            require(count <= 0x7FFF) { "More than 32767 nodes in one array" }
            uint(out, if (count > 0x7F) count or 0x8000 else count, countSize(count))
            for (node in parent.children) {
                val begin = out.size()
                check(begin == node.address) { "Node address" }
                val children = if (node.children.isNotEmpty()) node.childrenAddress - (node.address + headSize(node)) else 0
                val childrenSize = if (node.children.isNotEmpty()) offsetSize(children) else 0
                var flags = CHILDREN_SIZE_FLAGS[childrenSize] or node.flags
                if (node.chars.size > 1) flags = flags or FLAG_MULTIPLE_CHARS
                if (node.isWord) flags = flags or FLAG_TERMINAL
                out.write(flags)
                node.chars.forEach { char(out, it) }
                if (node.chars.size > 1) out.write(CHARACTERS_TERMINATOR)
                if (node.isWord) out.write(node.frequency)
                if (childrenSize > 0) uint(out, children, childrenSize)
                check(out.size() - begin == node.size) { "Node size" }
            }
        }
        return out.toByteArray()
    }

    /** Each chain of nodes without words and with one child merged into one node (Patricia). */
    private fun compress(node: Node) {
        for (child in node.children) {
            while (!child.isWord && child.children.size == 1) {
                val only = child.children[0]
                child.chars += only.chars
                child.children.clear()
                child.children += only.children
                child.frequency = only.frequency
                child.flags = only.flags
            }
            compress(child)
        }
    }

    private fun sort(node: Node) {
        node.children.sortBy { it.chars[0] }
        node.children.forEach(::sort)
    }

    private fun place(arrays: List<Node>, start: Int, size: (Node) -> Int) {
        var address = start
        for (parent in arrays) {
            parent.childrenAddress = address
            address += countSize(parent.children.size)
            for (node in parent.children) {
                node.address = address
                node.size = size(node)
                address += node.size
            }
        }
    }

    /** Flags, characters and frequency: the part before the children address. */
    private fun headSize(node: Node): Int = 1 + node.chars.sumOf { charSize(it) } + (if (node.chars.size > 1) 1 else 0) + (if (node.isWord) 1 else 0)

    private fun charSize(codePoint: Int) = if (codePoint in 0x20..0xFF) 1 else 3

    private fun countSize(count: Int) = if (count <= 0x7F) 1 else 2

    private fun offsetSize(offset: Int): Int = when {
        offset <= 0xFF -> 1
        offset <= 0xFFFF -> 2
        offset <= 0xFFFFFF -> 3
        else -> throw IllegalArgumentException("Offset too large: $offset")
    }

    private fun uint(out: ByteArrayOutputStream, value: Int, size: Int) {
        for (shift in (size - 1) downTo 0) out.write((value ushr (8 * shift)) and 0xFF)
    }

    private fun char(out: ByteArrayOutputStream, codePoint: Int) = if (charSize(codePoint) == 1) out.write(codePoint) else uint(out, codePoint, 3)

    private fun header(attributes: Map<String, String>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((key, value) in attributes) {
            for (text in listOf(key, value)) {
                text.codePoints().forEach { char(body, it) }
                body.write(CHARACTERS_TERMINATOR)
            }
        }
        val out = ByteArrayOutputStream()
        uint(out, BinaryDictionary.MAGIC, 4)
        uint(out, BinaryDictionary.VERSION, 2)
        uint(out, 0, 2)
        uint(out, 12 + body.size(), 4)
        out.write(body.toByteArray())
        return out.toByteArray()
    }
}
