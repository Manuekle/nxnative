package io.github.nxnative.pad

import io.github.nxnative.pad.model.Words
import io.github.nxnative.pad.model.tr
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** What the app says, in the phone's language (dm/joypad/Resources/Localizable.xcstrings). */
@RunWith(RobolectricTestRunner::class)
class WordsTest {
    private val catalog = File("../../joypad/Resources/Localizable.xcstrings").readText()

    @After fun english() = Words.load(catalog, "en")

    @Test fun everyTextHasItsSpanish() {
        val strings = JSONObject(catalog).getJSONObject("strings")
        val spanish = strings.keys().asSequence().filter { strings.getJSONObject(it).optJSONObject("localizations")?.has("es") == true }.toSet()
        val call = Regex("""\btr\("((?:[^"\\]|\\.)*)"""")
        val said = File("src/main/java").walk().filter { it.extension == "kt" }.flatMap { f -> call.findAll(f.readText()).map { it.groupValues[1].replace("\\\"", "\"") } }.toSet()
        assertEquals(emptySet<String>(), said - spanish)
    }

    @Test fun placesAreFilled() {
        Words.load(catalog, "es")
        assertEquals("Mac mini \u00b7 jugador 2", tr("%@ \u00b7 player %lld", "Mac mini", 2))
        assertEquals("No such text 3", tr("No such text %lld", 3))
        Words.load(catalog, "fr")
        assertEquals("Settings", tr("Settings"))
    }
}
