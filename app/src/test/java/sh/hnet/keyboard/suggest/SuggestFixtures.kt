package sh.hnet.keyboard.suggest

import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.layout.Fixtures

/** The bundled dictionaries with their layouts' neighbors, as the keyboard will search them. */
object SuggestFixtures {
    private fun dictionary(file: String) = BinaryDictionary.read(ByteBuffer.wrap(File("src/main/assets/dictionaries/$file").readBytes()))

    val polish by lazy { Source("pl", dictionary("main_pl.dict"), Proximity.of(Fixtures.layout("qwerty_pl"))) }
    val english by lazy { Source("en", dictionary("main_en_US.dict"), Proximity.of(Fixtures.layout("qwerty_us"))) }

    val polishAlone by lazy { Suggester(listOf(polish), Locale.forLanguageTag("pl")) }
    val englishAlone by lazy { Suggester(listOf(english), Locale.US) }

    /** English typed together with Polski (the phone's language), English first. */
    val englishWithPolish by lazy { Suggester(listOf(english, polish), Locale.US) }
}
