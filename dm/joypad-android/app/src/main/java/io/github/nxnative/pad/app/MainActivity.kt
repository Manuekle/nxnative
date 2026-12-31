package io.github.nxnative.pad.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.nxnative.pad.ui.ConnectScreen
import io.github.nxnative.pad.ui.ControllerScreen
import io.github.nxnative.pad.ui.Pages
import io.github.nxnative.pad.ui.PagesView
import io.github.nxnative.pad.ui.PairScreen
import io.github.nxnative.pad.ui.ProfileChooser
import io.github.nxnative.pad.ui.UpdateView

/** The app's one window: landscape, or standing up for an upright Joy-Con, without the system's bars. The state is AppModel's, which outlives it. */
class MainActivity : ComponentActivity(), DisplayManager.DisplayListener {
    private val app get() = application as PadApplication
    private val askNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { app.model.browser.start() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent { RootView(app.model, ::playing, ::stand) }
        if (savedInstanceState == null) {
            app.phone.networkPermission?.takeIf { !app.phone.mayUseNetwork() }?.let(askNetwork::launch)
            openLink(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    /** The Mac's QR code, scanned with the phone's camera: nxpad://pair?… */
    private fun openLink(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) intent.data?.let(app.model::pair)
    }

    override fun onStart() {
        super.onStart()
        getSystemService(DisplayManager::class.java).registerDisplayListener(this, null)
        turned()
        app.model.setVisible(true)
        app.model.updates.look()
        app.phone.setFastWifi(app.model.screen == AppModel.Screen.CONTROLLER)
    }

    override fun onStop() {
        app.phone.setFastWifi(false)
        app.model.setVisible(false)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(this)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** The controller shows, or no longer: the screen stays on, and the Wi-Fi awake. */
    private fun playing(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        app.phone.setFastWifi(on)
    }

    /** An upright Joy-Con is on the screen, which stands up with it. */
    private fun stand(upright: Boolean) {
        requestedOrientation = if (upright) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    // Which way the screen is turned: the sensors' frame depends on it, and from one landscape to the other nothing else tells

    override fun onDisplayChanged(displayId: Int) = turned()
    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit

    private fun turned() {
        val display = if (Build.VERSION.SDK_INT >= 30) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
        display?.let { app.model.motion.setRotation(it.rotation) }
    }
}

@Composable
fun RootView(model: AppModel, onPlaying: (Boolean) -> Unit = {}, onStand: (Boolean) -> Unit = {}, pages: Pages = remember { Pages() }) = Box(Modifier.fillMaxSize()) {
    LaunchedEffect(model.upright) { onStand(model.upright) }
    LaunchedEffect(Unit) {
        var last = model.screen
        snapshotFlow { model.screen }.collect {
            onPlaying(it == AppModel.Screen.CONTROLLER)
            if (it != last) {   // a game joined by itself, or the last one closed
                pages.close()
                model.updates.stepBack()
            }
            last = it
        }
    }
    Crossfade(model.screen, animationSpec = tween(200), label = "screen") {
        when (it) {
            AppModel.Screen.CONNECT -> ConnectScreen(model, pages)
            AppModel.Screen.CONTROLLER -> ControllerScreen(model, pages)
        }
    }
    model.choosing?.takeIf { model.screen == AppModel.Screen.CONTROLLER }?.let { ProfileChooser(model, pages, it) }
    PagesView(model, pages)
    if (model.showPairing) PairScreen(model)
    val free = model.screen == AppModel.Screen.CONNECT && pages.stack.isEmpty() && pages.question == null && !model.showPairing
    if (model.updates.run { wanted && (asked || free) }) UpdateView(model.updates)
}
