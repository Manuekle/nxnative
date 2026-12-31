package io.github.nxnative.pad

import android.content.pm.ActivityInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.github.nxnative.pad.app.MainActivity
import io.github.nxnative.pad.app.PadApplication
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which way the screen may turn: a phone that is tilted to play must not turn the picture over, and the sensors' sides with it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w844dp-h390dp-land-xhdpi")
class TurnTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val model get() = (compose.activity.application as PadApplication).model

    private fun turns(what: String, expected: Int, f: () -> Unit) {
        compose.runOnUiThread(f)
        compose.waitForIdle()
        assertEquals(what, expected, compose.activity.requestedOrientation)
    }

    @Test fun thePictureStaysWhileThePhoneIsPlayed() {
        val free = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val locked = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val press = InputFrame(setOf(PadKey.Button(PadButton.A)))
        turns("the controller comes up", free) { model.startOffline() }
        turns("a key is pressed", locked) { model.update(press) }
        turns("and let go", locked) { model.update(InputFrame()) }
        turns("the menu is open", free) { model.setCovered(true) }
        turns("and closed", free) { model.setCovered(false) }
        turns("played again", locked) { model.update(press) }
        turns("the app is away", free) { model.setVisible(false) }
        turns("and back", free) { model.setVisible(true) }
        turns("the motion test", locked) { model.setTestingMotion(true) }
        turns("and its end", free) { model.setTestingMotion(false) }
        turns("played once more", locked) { model.update(press) }
        turns("an upright Joy-Con", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) { model.choose(PadMode.RIGHT_UP) }
        turns("back to the pair", free) { model.choose(PadMode.PAIR) }
        turns("played", locked) { model.update(press) }
        turns("back to the games", free) { model.leave() }
    }
}
