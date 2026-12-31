package io.github.nxnative.pad.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.input.TouchTracker
import io.github.nxnative.pad.layout.Insets
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.layout.Sz
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.tr

/** The controller itself, full screen. */
@Composable
fun ControllerScreen(model: AppModel, pages: Pages) {
    val settings = model.settings
    val theme = PadTheme.named(settings.theme)
    LaunchedEffect(settings) { model.applySettings() }
    val covered = pages.stack.isNotEmpty() || model.choosing != null
    LaunchedEffect(covered) { model.setCovered(covered) }
    BackHandler { pages.open(Page.Menu) }   // a swipe from the edge during a game must not end it
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val size = Sz(maxWidth.value.toDouble(), maxHeight.value.toDouble())
        val insets = cutout()
        val switcher = model.sessions.size > 1
        val layout = remember(model.mode, size, insets, settings, switcher, model.flying) {
            PadLayout.make(model.mode, size, insets, settings.scale, switcher, settings.custom(model.mode), flying = model.flying)
        }
        PadBackdrop(theme)
        PadBodies(layout, theme)
        PlayerLights(model.lights, theme, Modifier.centeredAt(layout.lightsCenter))
        StatusView(model, theme, layout.statusWidth.dp, Modifier.centeredAt(layout.statusCenter))
        PressedControls(model, layout, theme)   // over them: the touch screen area lies in the middle too
        AndroidView(::TouchSurfaceView, Modifier.fillMaxSize()) { view ->
            view.onFrame = model::update
            view.onAction = {
                when (it) {
                    PadAction.MENU -> pages.open(Page.Menu)
                    PadAction.LOCK -> model.toggleLock()
                    PadAction.SWITCH_GAME -> model.switchToNextGame()
                    PadAction.FLY -> model.toggleFlying()
                }
            }
            view.tracker.deadzone = settings.deadzone
            view.tracker.floating = settings.floatingSticks
            view.setLayout(layout)
        }
    }
}

@Composable
fun PadBackdrop(theme: PadTheme) = if (theme.light) WiiStripes() else Box(Modifier.fillMaxSize().background(theme.backdrop))

/** The notch or the camera hole, on whichever side it is now. */
@Composable
fun cutout(): Insets {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val cut = WindowInsets.displayCutout
    return with(density) {
        Insets(cut.getTop(this).toDp().value.toDouble(), cut.getLeft(this, direction).toDp().value.toDouble(), cut.getBottom(this).toDp().value.toDouble(), cut.getRight(this, direction).toDp().value.toDouble())
    }
}

fun Modifier.centeredAt(p: Pt) = absoluteOffset(p.x.dp, p.y.dp).layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(placeable.width, placeable.height) { placeable.place(-placeable.width / 2, -placeable.height / 2) }
}

/** Reads the pressed keys on its own, so only the controls redraw while the fingers move. */
@Composable
private fun PressedControls(model: AppModel, layout: PadLayout, theme: PadTheme) = PadControls(layout, theme, model.frame, model.flying)

@Composable
private fun StatusView(model: AppModel, theme: PadTheme, width: Dp, modifier: Modifier) = Column(
    // On a light theme the status sits on a white Wii channel, between the shells
    modifier.requiredWidth(width.coerceAtLeast(1.dp)).then(if (theme.light) Modifier.wiiChannel(radius = 16.dp).padding(horizontal = 8.dp, vertical = 12.dp) else Modifier),
    Arrangement.spacedBy(5.dp), androidx.compose.ui.Alignment.CenterHorizontally,
) {
    @Composable fun line(text: String, size: TextUnit = 11.sp, color: Color = theme.statusMuted, weight: FontWeight = FontWeight.Medium, lines: Int = 2, modifier: Modifier = Modifier, digits: Boolean = false) =
        Label(text, size, color, modifier, weight, lines = lines, align = TextAlign.Center, digits = digits)
    @Composable fun pill(text: String, dark: Float, color: Color, lines: Int, digits: Boolean = false) =
        line(text, color = color, weight = FontWeight.SemiBold, lines = lines, digits = digits,
             modifier = Modifier.background(if (theme.light) Wii.blueSoft else Color.White.copy(alpha = dark), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))

    Label(model.statusText, 15.sp, theme.statusText, Modifier.fillMaxWidth(), wii = true, lines = 2, align = TextAlign.Center)
    model.gameTitle.ifEmpty { model.hostLabel }.takeIf { it.isNotEmpty() }?.let { line(it) }
    model.playersText?.let { line(it, color = if (model.info?.use == GameInfo.Use.UNUSED) (if (theme.light) Wii.red else hex(0xFF9A8C)) else theme.statusMuted, lines = 4) }
    val notice = model.notice
    if (notice != null) pill(notice, 0.12f, if (theme.light) Wii.blueText else theme.statusText, 3)
    else if (model.sessions.size > 1) line(tr("%lld games open", model.sessions.size), 10.sp, weight = FontWeight.SemiBold)
    model.latencyMs?.let { pill("$it ms", 0.08f, if (theme.light) Wii.blueText else theme.statusMuted, 1, digits = true) }
}

/** The one view that takes touches on the controller screen: hands them to the TouchTracker, in dp, and its frames on. */
@SuppressLint("ViewConstructor")
class TouchSurfaceView(context: Context) : View(context) {
    val tracker = TouchTracker()
    var onFrame: ((InputFrame) -> Unit)? = null
    var onAction: ((PadAction) -> Unit)? = null
    private var last = InputFrame()
    private val density = resources.displayMetrics.density.toDouble()
    private val pulseOver = Runnable { publish() }

    init {
        contentDescription = tr("Controller")
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setLayout(layout: PadLayout) {
        tracker.layout = layout
        post { publish() }   // not during Compose's update of this view: the frame goes to observed state
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // The system's back and home swipes start where the sticks are
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        fun at(i: Int) = Pt(e.getX(i) / density, e.getY(i) / density)
        val i = e.actionIndex
        var action: PadAction? = null
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(e)   // moves as they come, not once a frame
                action = tracker.begin(e.getPointerId(i), at(i), e.eventTime)
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) tracker.move(e.getPointerId(k), at(k))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                action = tracker.end(e.getPointerId(i), e.eventTime, Build.VERSION.SDK_INT >= 33 && e.flags and MotionEvent.FLAG_CANCELED != 0)
            MotionEvent.ACTION_CANCEL -> for (k in 0 until e.pointerCount) tracker.end(e.getPointerId(k), e.eventTime, true)
        }
        publish()
        action?.let { onAction?.invoke(it) }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(pulseOver)
    }

    private fun publish() {
        val now = SystemClock.uptimeMillis()
        val frame = tracker.frame(now)
        removeCallbacks(pulseOver)
        tracker.nextPulse?.let { postDelayed(pulseOver, it - now + 1) }
        if (frame == last) return
        last = frame
        onFrame?.invoke(frame)
    }
}
