package io.github.nxnative.pad.model

import org.json.JSONObject

/**
 * The app's words in the phone's language: the iPhone app's string catalog (dm/joypad/Resources/Localizable.xcstrings), which has
 * them by the English text, so the two apps say the same. English for a language it does not have.
 */
object Words {
    /** The phone's language ("es"), as the profiles have it too (BuiltInProfile.load). */
    var language = "en"
        private set
    private var words: Map<String, String> = emptyMap()

    fun load(catalog: String, language: String) {
        this.language = language
        val strings = JSONObject(catalog).getJSONObject("strings")
        words = strings.keys().asSequence().mapNotNull { key ->
            strings.getJSONObject(key).optJSONObject("localizations")?.optJSONObject(language)?.optJSONObject("stringUnit")?.text("value")?.let { key to it }
        }.toMap()
    }

    private val PLACE = Regex("%(?:(\\d+)\\$)?(?:@|lld)")

    /** [text] in the phone's language, with [args] where it has %@ or %lld, in their order or by number (%2$@). */
    fun say(text: String, vararg args: Any): String {
        var next = 0
        return PLACE.replace(words[text] ?: text) { m -> args[m.groupValues[1].toIntOrNull()?.minus(1) ?: next++].toString() }
    }
}

fun tr(text: String, vararg args: Any): String = Words.say(text, *args)
