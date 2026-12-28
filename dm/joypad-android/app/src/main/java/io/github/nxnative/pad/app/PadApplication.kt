package io.github.nxnative.pad.app

import android.app.Application
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.ui.AppFont

class PadApplication : Application() {
    lateinit var phone: Phone
        private set
    lateinit var model: AppModel
        private set

    override fun onCreate() {
        super.onCreate()
        BuiltInProfile.all = BuiltInProfile.load(assets.open("games.json").use { it.readBytes().toString(Charsets.UTF_8) })
        AppFont.load(assets)
        phone = Phone(this)
        model = AppModel(this, phone)
    }
}
