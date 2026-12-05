package sh.hnet.keyboard.layout

import java.io.File
import java.util.Locale
import sh.hnet.keyboard.input.Field

/** The shipped layout files, read from the sources (tests run in the app module's directory). */
object Fixtures {
    fun layout(id: String): LayoutSpec = LayoutParser.parse(File("src/main/assets/layouts/$id.json").readText())

    val extras: Map<String, LayoutSpec> by lazy {
        listOf("symbols", "symbols_more", "number", "phone", "datetime", "pin").associateWith { layout(it) }
    }

    fun input(
        kind: PanelKind = PanelKind.LETTERS,
        layout: String = "qwerty_pl",
        partner: String? = null,
        field: Field = Field.DEFAULT,
        upper: Boolean = false,
        numberRow: Boolean = false,
        hints: Boolean = true,
        languageKey: Boolean = true,
    ) = PanelInput(kind, layout(layout), partner?.let { layout(it) }, field, upper, numberRow, hints, languageKey, Locale.ROOT, extras)

    /** The default height's measures at 1 px per dp (SPEC §2.1, §3.1). */
    val METRICS = Metrics(rowPitch = 54f, sidePadding = 4f, topPadding = 4f, bottomPadding = 4f, gapX = 4f, gapY = 8f)
}
