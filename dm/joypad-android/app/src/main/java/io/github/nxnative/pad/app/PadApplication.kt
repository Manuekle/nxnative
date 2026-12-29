package io.github.nxnative.pad.app

import android.app.Application
import android.content.res.Configuration
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.Words
import io.github.nxnative.pad.ui.AppFont

class PadApplication : Application() {
    lateinit var phone: Phone
        private set
    lateinit var model: AppModel
        private set

    override fun onCreate() {
        super.onCreate()
        speak()
        AppFont.load(assets)
        phone = Phone(this)
        model = AppModel(this, phone)
    }

    /** The words, in the phone's first language when the app has it. */
    private fun speak() {
        val language = resources.configuration.locales[0].language
        fun asset(name: String) = assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }
        Words.load(asset("Localizable.xcstrings"), language)
        BuiltInProfile.all = BuiltInProfile.load(asset("games.json"), language)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.locales[0].language != Words.language) speak()   // the activity starts over and reads them
    }
}
