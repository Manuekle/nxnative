package io.github.nxnative.pad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.input.MotionProbe
import io.github.nxnative.pad.input.MotionSource
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.tr
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The motion test: what the phone's sensors read, as the game gets it, four movements to try, and the vibration. It needs no game. */
@Composable
fun MotionTestPage(model: AppModel, scope: ProfileScope) {
    if (!model.motion.isAvailable) return Box(Modifier.fillMaxSize(), Alignment.Center) { Label(tr("This phone has no motion sensors."), 15.sp, Wii.muted, wii = true) }
    var probe by remember { mutableStateOf(MotionProbe()) }
    var reading by remember { mutableStateOf(MotionSource.Reading()) }
    var seen by remember { mutableStateOf(MotionProbe.Seen()) }
    DisposableEffect(Unit) {
        model.setTestingMotion(true)
        onDispose { model.setTestingMotion(false) }
    }
    LaunchedEffect(probe) {
        while (true) withFrameNanos { time ->
            reading = model.motion.reading()
            probe.add(reading, time / 1e9)
            seen = probe.seen
        }
    }
    MotionTestContent(model, scope, reading, seen) { probe = MotionProbe() }
}

@Composable
fun MotionTestContent(model: AppModel, scope: ProfileScope, reading: MotionSource.Reading, seen: MotionProbe.Seen, onAgain: () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        val steer = MotionProbe.steer(reading.acc)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(210.dp).wiiChannel().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                TiltView(steer, MotionProbe.pitch(reading.acc))
                Label("%+.0f°".format(Locale.ROOT, steer), 20.sp, Wii.textStrong, wii = true, digits = true)
                Label(tr("Steering"), 12.sp, Wii.muted)
            }
            Column(Modifier.weight(1f).wiiChannel().padding(12.dp), Arrangement.spacedBy(7.dp)) {
                val degrees = 180 / PI
                AxisBar("Gyro X", reading.rot.x * degrees, 360.0, "°/s")
                AxisBar("Gyro Y", reading.rot.y * degrees, 360.0, "°/s")
                AxisBar("Gyro Z", reading.rot.z * degrees, 360.0, "°/s")
                AxisBar("Accel X", reading.acc.x.toDouble(), 3.0, "G")
                AxisBar("Accel Y", reading.acc.y.toDouble(), 3.0, "G")
                AxisBar("Accel Z", reading.acc.z.toDouble(), 3.0, "G")
                Label(tr("%lld samples a second", seen.rate) + when {
                    model.motion.hasGyro -> ""
                    model.motion.hasCompass -> " · " + tr("no gyroscope: turns come from the compass")
                    else -> " · " + tr("this phone has no gyroscope: tilt and shake only")
                }, 12.sp, Wii.muted, digits = true)
                if (model.motion.hasGyro) Label(tr("If the aim drifts by itself, lay the phone down for a few seconds: NX Pad learns the gyroscope's error and takes it off."), 12.sp, Wii.muted)
            }
        }
        Column(Modifier.fillMaxWidth().wiiChannel().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Heading(tr("Try each movement"), 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MoveCheck(tr("Tilt left"), seen.left)
                MoveCheck(tr("Tilt right"), seen.right)
                MoveCheck(tr("Twist"), seen.twist)
                MoveCheck(tr("Shake"), seen.shake)
                Spacer(Modifier.weight(1f))
                WiiButton(tr("Again"), onAgain)
            }
            if (!model.profiles.settings(scope).motion) Label(tr("\"Send the phone's gyro\" is off: the game does not get any of this."), 12.sp, Wii.red, weight = FontWeight.Medium)
        }
        Column(Modifier.fillMaxWidth().wiiChannel().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Heading(tr("Feel the vibration"), 15.sp)
            if (model.canRumble) RumbleSamples(model, scope) else Label(tr("This phone cannot vibrate for games."), 12.sp, Wii.muted)
        }
    }

/** The phone as it is held: turned like a wheel, with a line for the horizon. */
@Composable
private fun TiltView(steer: Double, pitch: Double) = Box(Modifier.size(150.dp).background(vertical(hex(0xD3D9DF), hex(0xE8ECEF)), CircleShape).border(2.dp, Wii.line, CircleShape), Alignment.Center) {
    Box(Modifier.size(120.dp, 1.5.dp).background(Wii.line))
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.graphicsLayer { rotationZ = steer.toFloat() }) {
        Box(
            Modifier.graphicsLayer { rotationX = (pitch.coerceIn(-80.0, 80.0) * 0.6).toFloat() }.shade(shape, Wii.shadow.copy(alpha = 0.25f), 5.dp, 3.dp)
                .size(104.dp, 52.dp).background(Wii.buttonFill, shape).border(3.dp, Wii.blue, shape), Alignment.TopCenter,
        ) { Box(Modifier.padding(top = 6.dp).size(26.dp, 4.dp).background(Wii.blue, CircleShape)) }
    }
}

@Composable
private fun AxisBar(name: String, value: Double, full: Double, unit: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Label(name, 12.sp, Wii.text, Modifier.width(52.dp), FontWeight.Medium)
    Box(Modifier.weight(1f).size(10.dp).background(Wii.lineSoft, CircleShape).drawBehind {
        val half = size.width / 2
        val w = max(min(abs(value) / full, 1.0).toFloat() * half, 2.dp.toPx())
        drawRoundRect(Wii.blue, Offset(if (value < 0) half - w else half, 0f), Size(w, size.height), CornerRadius(size.height / 2))
    })
    Label((if (full > 10) "%+.0f %s" else "%+.2f %s").format(Locale.ROOT, value, unit), 12.sp, Wii.muted, Modifier.width(66.dp), lines = 1, align = TextAlign.End, digits = true)
}

@Composable
private fun MoveCheck(name: String, done: Boolean) = Row(
    Modifier.background(if (done) Wii.blueSoft else Wii.panel2, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    Sign(if (done) Icon.CHECK else Icon.EMPTY, 18.dp, if (done) Wii.green else Wii.muted)
    Label(name, 13.sp, if (done) Wii.blueText else Wii.text, wii = true)
}
