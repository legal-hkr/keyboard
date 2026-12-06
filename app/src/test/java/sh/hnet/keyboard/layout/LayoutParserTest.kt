package sh.hnet.keyboard.layout

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutParserTest {
    @Test
    fun `every shipped layout file reads`() {
        val files = File("src/main/assets/layouts").listFiles { f -> f.extension == "json" && f.name != "languages.json" }!!
        assertTrue(files.size >= 8)
        files.forEach { file ->
            val layout = LayoutParser.parse(file.readText())
            assertEquals(file.nameWithoutExtension, layout.id)
            assertTrue(file.name, layout.rows.isNotEmpty())
            assertTrue(file.name, layout.rows.flatten().none { it.kind == KeyKind.EMPTY && it.condition == null && file.name.startsWith("qwerty") })
        }
    }

    @Test
    fun `the language index names existing layouts with unique subtypes`() {
        val index = LayoutParser.parseIndex(File("src/main/assets/layouts/languages.json").readText())
        assertEquals(listOf("pl", "en", "de"), index.languages.map { it.tag })
        index.languages.flatMap { it.layouts }.forEach { assertTrue(it, File("src/main/assets/layouts/$it.json").exists()) }
        assertEquals(index.languages.size, index.languages.map { it.subtypeId }.toSet().size)
    }

    @Test
    fun `keys as strings and objects, unknown kinds become empty slots`() {
        val layout = LayoutParser.parse("""{"id":"x","rows":[["a",{"c":"zł","l":"ZŁ","p":["€"],"w":1.5,"st":"function"},{"t":"shift"},{"t":"later_kind"},{"t":"letters","if":"text"}]]}""")
        val row = layout.rows.single()
        assertEquals(KeySpec(KeyKind.CHAR, "a"), row[0])
        assertEquals(KeySpec(KeyKind.CHAR, "zł", "ZŁ", listOf("€"), width = 1.5f, function = true), row[1])
        assertEquals(KeyKind.SHIFT, row[2].kind)
        assertEquals(KeyKind.EMPTY, row[3].kind)
        assertEquals("text", row[4].condition)
        assertEquals("", layout.name)
    }

    @Test
    fun `the polish layout holds the polish letters first`() {
        val keys = Fixtures.layout("qwerty_pl").rows.flatten().associateBy { it.text }
        val first = listOf("a", "c", "e", "l", "n", "o", "s", "z").associateWith { keys.getValue(it).popup.first() }
        assertEquals(mapOf("a" to "ą", "c" to "ć", "e" to "ę", "l" to "ł", "n" to "ń", "o" to "ó", "s" to "ś", "z" to "ż"), first)
        assertEquals(listOf("ż", "ź", "ž"), keys.getValue("z").popup)
    }

    @Test
    fun `the US layout has no polish letters`() {
        // ó is Spanish, Portuguese and more as well, and stays
        val polish = "ąćęłńśźż".toSet()
        val letters = Fixtures.layout("qwerty_us").rows.flatten().flatMap { it.popup }.joinToString("")
        assertTrue(letters, letters.none { it in polish })
    }
}
