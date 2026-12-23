package io.github.davidggjg.patchwork

import io.github.davidggjg.patchwork.data.Translations
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.io.File

class TranslationsTest {
    /** `tools/translate.py` has a test of the same name with the same text. */
    @Test
    fun `texts are split the way they were translated`() {
        val text = "Adds an option\r\n  to hide ads.\n\n- First  thing\n• Second\u00a0thing:\nlast"
        assertEquals(listOf("Adds an option to hide ads.", "First thing", "Second thing:", "last"), Translations.lines(text))
        assertEquals("0bd2b26eeb2b", Translations.key("Hide ads"))
    }

    @Test
    fun `lines without a translation stay`() {
        val some = Translations(mapOf(Translations.key("Hide ads") to "הסתרת פרסומות", Translations.key("Bad") to ""))
        assertEquals("הסתרת פרסומות\nOther", some.of("Hide ads\nOther"))
        assertEquals(null, some.of("Bad"))
        assertEquals(null, some.of(null))
    }

    @Test
    fun `what matters most ships in Hebrew`() {
        val shipped = Translations(Json.decodeFromString(File("../catalog/he.json").readText()))
        val manual = Json.decodeFromString<Map<String, String>>(File("../tools/he.json").readText())
        assertTrue(manual.size > 400)
        manual.forEach { (english, hebrew) -> assertEquals(hebrew, shipped.of(english), english) }
    }
}
