package io.github.nxnative.pad.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.nxnative.pad.layout.Cluster
import io.github.nxnative.pad.layout.Control
import io.github.nxnative.pad.layout.KeyCap
import io.github.nxnative.pad.layout.KeyLabel
import io.github.nxnative.pad.layout.KeyShape
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.layout.Symbol
import io.github.nxnative.pad.layout.Sz
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.TouchPoint
import io.github.nxnative.pad.model.Vec2

// What the controller looks like. None of these takes touches: TouchSurface lies over all of them.

/** At [center], [half] of its width and height to every side, in the layout's dp. */
fun Modifier.at(center: Pt, half: Sz) = absoluteOffset((center.x - half.w).dp, (center.y - half.h).dp).requiredSize((half.w * 2).dp, (half.h * 2).dp)

private fun DrawScope.round(brush: Brush, radius: Float, inset: Float = 0f, stroke: Float = 0f) {
    val r = (radius - inset).coerceAtLeast(0f)
    drawRoundRect(brush, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(r, r), style = if (stroke > 0) Stroke(stroke) else Fill)
}

@Composable
fun PadBodies(layout: PadLayout, theme: PadTheme) {
    for (piece in layout.bodies) {
        val (topLeft, bottomLeft, bottomRight, topRight) = piece.radii.map { it.dp }
        val shape = RoundedCornerShape(topLeft, topRight, bottomRight, bottomLeft)
        Box(
            Modifier.at(Pt(piece.rect.midX, piece.rect.midY), Sz(piece.rect.w / 2, piece.rect.h / 2))
                .shade(shape, if (theme.light) Wii.shadow.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.45f), 14.dp, 6.dp)
                .clip(shape).background(theme.body(piece.side)),
        ) {
            Box(Modifier.absoluteOffset((piece.rail.x - piece.rect.x).dp, (piece.rail.y - piece.rect.y).dp).requiredSize(piece.rail.w.dp, piece.rail.h.dp).background(theme.rail(piece.side)))
            // A light along the top edge, fading down, as on glossy plastic; then one thin, even edge all round
            Box(Modifier.fillMaxSize().padding(1.dp).border(1.5.dp, Brush.verticalGradient(0f to Color.White.copy(alpha = if (theme.light) 0.95f else 0.18f), 0.5f to Color.Transparent), shape))
            Box(Modifier.fillMaxSize().border(1.dp, theme.bodyEdge, shape))
        }
    }
}

@Composable
fun PadControls(layout: PadLayout, theme: PadTheme, frame: InputFrame, flying: Boolean = false) {
    for (c in layout.controls) ControlView(c, theme, frame, Modifier.at(c.center, c.halfSize), flying)
}

@Composable
fun ControlView(control: Control, theme: PadTheme, frame: InputFrame, modifier: Modifier = Modifier, flying: Boolean = false) = when (val kind = control.kind) {
    is Control.Kind.Key -> KeyView(kind.shape, kind.cap, kind.key in frame.keys, theme, modifier, frame.shifted, kind.key in frame.locked)
    is Control.Kind.Keys -> Box(modifier) {
        val c = kind.cluster
        c.keys.forEachIndexed { i, key ->
            val o = Cluster.OFFSETS[i]
            KeyView(KeyShape.Circle(c.keyRadius), c.caps[i], PadKey.Button(key) in frame.keys, theme, Modifier.at(Pt(c.reach + o.x * c.gap, c.reach + o.y * c.gap), Sz(c.keyRadius, c.keyRadius)), frame.shifted, PadKey.Button(key) in frame.locked)
        }
    }
    is Control.Kind.Stick -> {
        val left = kind.side == Side.LEFT
        StickView(kind.ring, kind.knob, frame[kind.side], PadKey.Button(if (left) PadButton.LS else PadButton.RS) in frame.keys, theme.accent(kind.side), theme, modifier)
    }
    is Control.Kind.Action -> when (kind.action) {
        PadAction.LOCK -> LockKey(kind.radius, control.caption, control.holds?.let { PadKey.Button(it) in frame.locked } ?: frame.locked.isNotEmpty(), frame.arming, theme, modifier)
        PadAction.MENU -> MenuKey(kind.radius, theme, Icon.GEAR, modifier)
        PadAction.SWITCH_GAME -> MenuKey(kind.radius, theme, Icon.SWITCH, modifier)
        PadAction.FLY -> MenuKey(kind.radius, theme, Icon.WINGS, modifier, on = flying)
    }
    is Control.Kind.Screen -> TouchScreenView(frame.touches, theme, modifier)
    is Control.Kind.Camera -> CameraAreaView(kind.size, frame[kind.side], theme, modifier)
}

/** The area that steers a stick: a faint pad with arrows every way, that go where the stick does. */
@Composable
private fun CameraAreaView(size: Sz, value: Vec2, theme: PadTheme, modifier: Modifier) {
    val ink = if (theme.light) Wii.blue else Color.White
    val on = value != Vec2.ZERO
    val shape = RoundedCornerShape((size.h * 0.1).dp)
    Box(modifier.background(ink.copy(alpha = if (on) 0.16f else 0.06f), shape).border(1.5.dp, ink.copy(alpha = if (on) 0.8f else 0.4f), shape), Alignment.Center) {
        Sign(Icon.MOVE, (size.h * 0.24).dp, ink.copy(alpha = if (on) 0.7f else 0.35f), Modifier.graphicsLayer {
            val travel = (size.h * 0.25).dp.toPx()
            translationX = value.x * travel
            translationY = -value.y * travel
        })
    }
}

/** The Switch's touch screen: a faint pad of its shape, with a dot under each finger. */
@Composable
private fun TouchScreenView(touches: List<TouchPoint>, theme: PadTheme, modifier: Modifier) = Canvas(modifier) {
    val ink = if (theme.light) Wii.blue else Color.White
    val r = size.height * 0.1f
    val line = 1.5.dp.toPx()
    drawRoundRect(ink.copy(alpha = if (touches.isEmpty()) 0.06f else 0.16f), cornerRadius = CornerRadius(r))
    drawRoundRect(
        ink.copy(alpha = if (touches.isEmpty()) 0.4f else 0.8f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(r - line / 2),
        style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
    )
    for (t in touches) drawCircle(ink.copy(alpha = 0.85f), 9.dp.toPx(), Offset(t.x / 65536f * size.width, t.y / 65536f * size.height))
}

/** The label, and under it what the key does in this game; a lock on the rim marks a key that is locked, an open one inside a key a tap locks, a bolt a turbo one. */
@Composable
fun KeyView(shape: KeyShape, cap: KeyCap, pressed: Boolean, theme: PadTheme, modifier: Modifier = Modifier, shifted: Boolean = false, locked: Boolean = false) {
    val caption = if (shifted) cap.second ?: cap.caption else cap.caption   // what it does now
    val size = shape.size
    val short = minOf(size.w, size.h)
    val radius = (if (shape is KeyShape.Square) shape.side * 0.24 else short / 2).dp
    val outline = RoundedCornerShape(radius)
    val edge = if (theme.light) maxOf(1.5, short * 0.042) else 1.0
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, tween(60), label = "key")
    val shadow = if (theme.light) Wii.shadow else Color.Black
    val color = if (pressed) theme.labelPressed else theme.label
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (pressed && theme.light) Modifier.dropShadow(outline, Shadow(0.dp, Wii.blueSoft, spread = 4.dp)) else Modifier)
            .shade(outline, shadow.copy(alpha = if (pressed) 0.12f else if (theme.light) 0.22f else 0.5f), if (pressed) 1.dp else 3.dp, if (pressed) 0.5.dp else 2.dp),
        Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = radius.toPx()
            val line = edge.dp.toPx()
            round(if (pressed) theme.keyPressed else theme.key, r)
            // The white inner rim of a Wii Menu button
            if (theme.light && !pressed) round(SolidColor(Color.White.copy(alpha = 0.9f)), r, line + 0.5.dp.toPx(), 1.dp.toPx())
            round(SolidColor(if (pressed) theme.keyPressedEdge else theme.keyEdge), r, stroke = line)
        }
        val mark = if (pressed) theme.labelPressed else theme.led
        if (cap.latch && !locked || cap.turbo) Row(Modifier.align(Alignment.TopCenter).padding(top = (short * 0.09).dp).height(5.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            if (cap.latch && !locked) Sign(Icon.UNLOCKED, 9.dp, mark, Modifier.requiredSize(9.dp))
            if (cap.turbo) Sign(Icon.BOLT, 9.dp, mark, Modifier.requiredSize(9.dp))
        }
        if (locked) Box(
            Modifier.align(Alignment.TopCenter).offset(y = (-7).dp).size(18.dp).background(theme.keyPressedEdge, CircleShape).border(1.dp, Color.White.copy(alpha = 0.9f), CircleShape),
            Alignment.Center,
        ) { Sign(Icon.LOCK, 12.dp, theme.labelPressed) }
        // A circle is narrower where the caption is
        Column(Modifier.width((size.w * if (shape is KeyShape.Circle) 0.72 else 0.86).dp), Arrangement.Center, Alignment.CenterHorizontally) {
            KeyFace(cap.label, short * (if (caption == null) 0.42 else 0.36), color)
            caption?.let { KeyText(it, maxOf(7.5, short * 0.2), color.copy(alpha = if (pressed) 1f else 0.75f)) }
        }
    }
}

/** One line in the controller's own size, whatever the phone's text size, and smaller when it does not fit. */
@Composable
private fun KeyText(text: String, size: Double, color: Color) {
    val sp = with(LocalDensity.current) { size.dp.toSp() }
    BasicText(
        text, style = TextStyle(color, sp, FontWeight.SemiBold, fontFamily = AppFont.wii, lineHeight = sp * 1.15f),
        maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(sp * 0.5f, sp, sp * 0.04f),
    )
}

@Composable
private fun KeyFace(label: KeyLabel, size: Double, color: Color) = when (label) {
    is KeyLabel.Text -> KeyText(label.text, size, color)
    is KeyLabel.Sign -> Canvas(Modifier.size((size * 0.85).dp)) { symbol(label.symbol, color) }
}

private fun DrawScope.symbol(symbol: Symbol, color: Color) {
    val w = size.width
    fun corners(vararg points: Pair<Float, Float>) = drawPath(Path().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * w, y * w) else lineTo(x * w, y * w) }
        close()
    }.also { drawPath(it, color, style = Stroke(w * 0.14f, join = StrokeJoin.Round)) }, color)
    when (symbol) {
        Symbol.UP -> corners(0.5f to 0.18f, 0.88f to 0.8f, 0.12f to 0.8f)
        Symbol.DOWN -> corners(0.5f to 0.82f, 0.88f to 0.2f, 0.12f to 0.2f)
        Symbol.LEFT -> corners(0.18f to 0.5f, 0.8f to 0.12f, 0.8f to 0.88f)
        Symbol.RIGHT -> corners(0.82f to 0.5f, 0.2f to 0.12f, 0.2f to 0.88f)
        Symbol.MINUS, Symbol.PLUS -> {
            val t = w * 0.18f
            drawRoundRect(color, Offset(0f, (w - t) / 2), Size(w, t), CornerRadius(t / 2))
            if (symbol == Symbol.PLUS) drawRoundRect(color, Offset((w - t) / 2, 0f), Size(t, w), CornerRadius(t / 2))
        }
        Symbol.FLAP -> {
            corners(0.5f to 0.02f, 0.8f to 0.38f, 0.2f to 0.38f)
            corners(0.5f to 0.98f, 0.8f to 0.62f, 0.2f to 0.62f)
        }
        Symbol.DOT -> drawCircle(color, w * 0.56f)
        Symbol.HOUSE -> {
            corners(0.5f to 0.06f, 0.98f to 0.5f, 0.02f to 0.5f)
            drawPath(Path().apply {
                moveTo(w * 0.16f, w * 0.5f); lineTo(w * 0.84f, w * 0.5f); lineTo(w * 0.84f, w); lineTo(w * 0.6f, w)
                lineTo(w * 0.6f, w * 0.68f); lineTo(w * 0.4f, w * 0.68f); lineTo(w * 0.4f, w); lineTo(w * 0.16f, w); close()
            }, color)
        }
    }
}

@Composable
private fun StickView(ring: Double, knob: Double, value: Vec2, clicked: Boolean, accent: Color, theme: PadTheme, modifier: Modifier) {
    val scale by animateFloatAsState(if (clicked) 0.9f else 1f, tween(60), label = "stick")
    Box(modifier, Alignment.Center) {
        // The well the knob sits in: sunk into the shell
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(theme.well)
            drawCircle(Brush.radialGradient(0.88f to Color.Transparent, 1f to Color.Black.copy(alpha = if (theme.light) 0.06f else 0.3f)))
            drawCircle(theme.wellEdge, style = Stroke(2.dp.toPx()))
        }
        Box(
            Modifier.graphicsLayer {
                val travel = (ring - knob * 0.85).dp.toPx()
                translationX = value.x * travel
                translationY = -value.y * travel
                scaleX = scale
                scaleY = scale
            }.shade(CircleShape, if (theme.light) Wii.shadow.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.55f), 5.dp, 3.dp).requiredSize((knob * 2).dp),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.width / 2
                drawCircle(theme.knob)
                if (theme.light) drawCircle(Wii.line, style = Stroke(1.5.dp.toPx()))
                drawCircle(accent, r - (knob * 0.13).dp.toPx(), style = Stroke(maxOf(2.5, knob * 0.1).dp.toPx()))
                val middle = if (clicked) (if (theme.light) Wii.primaryFill else SolidColor(Color.White.copy(alpha = 0.25f))) else SolidColor(Color.Black.copy(alpha = if (theme.light) 0.04f else 0f))
                drawCircle(middle, r - (knob * 0.36).dp.toPx())
            }
        }
    }
}

@Composable
private fun MenuKey(radius: Double, theme: PadTheme, icon: Icon, modifier: Modifier, on: Boolean = false) = Box(
    modifier.shade(CircleShape, (if (theme.light) Wii.shadow else Color.Black).copy(alpha = 0.2f), 3.dp, 2.dp)
        .background(if (on) theme.keyPressed else theme.key, CircleShape).border(if (theme.light) 2.dp else 1.dp, if (on) theme.keyPressedEdge else theme.keyEdge, CircleShape), Alignment.Center,
) { Sign(icon, (radius * 1.15).dp, if (on) theme.labelPressed else if (theme.light) Wii.textStrong else theme.label.copy(alpha = 0.85f)) }

/** The lock key: lit while a key is locked, ringed while it waits for the key to lock. Its caption says what it holds. */
@Composable
private fun LockKey(radius: Double, caption: String?, locked: Boolean, arming: Boolean, theme: PadTheme, modifier: Modifier) {
    val color = if (locked) theme.labelPressed else theme.label
    Box(
        modifier.then(if (arming) Modifier.dropShadow(CircleShape, Shadow(0.dp, theme.led, spread = 4.dp)) else Modifier)
            .shade(CircleShape, (if (theme.light) Wii.shadow else Color.Black).copy(alpha = 0.2f), 3.dp, 2.dp)
            .background(if (locked) theme.keyPressed else theme.key, CircleShape)
            .border(if (theme.light) 2.dp else 1.dp, if (locked) theme.keyPressedEdge else theme.keyEdge, CircleShape),
        Alignment.Center,
    ) {
        Column(Modifier.width((radius * 1.6).dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Sign(if (locked) Icon.LOCK else Icon.UNLOCKED, (radius * if (caption == null) 1.1 else 0.85).dp, color)
            caption?.let { KeyText(it, maxOf(7.5, radius * 0.4), color) }
        }
    }
}

/** The four player lights, lit as the game sets them (bit 0 is the first light). */
@Composable
fun PlayerLights(lights: Int, theme: PadTheme, modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(6.dp)) {
    repeat(4) { i ->
        val on = (lights shr i) and 1 == 1
        Box(Modifier.then(if (on) Modifier.shade(CircleShape, theme.led.copy(alpha = 0.8f), 3.dp, 0.dp) else Modifier).size(12.dp, 5.dp)
            .background(if (on) theme.led else if (theme.light) Wii.line else Color.White.copy(alpha = 0.12f), CircleShape))
    }
}

/** Small silhouettes of a mode, for the mode picker. */
@Composable
fun MiniPad(mode: PadMode, theme: PadTheme) = when (mode) {
    PadMode.PAIR -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (side in Side.entries) MiniHalf(side, theme)
    }
    PadMode.LEFT_UP -> MiniHalf(Side.LEFT, theme)
    PadMode.RIGHT_UP -> MiniHalf(Side.RIGHT, theme)
    PadMode.LEFT, PadMode.RIGHT -> {
        val side = if (mode == PadMode.LEFT) Side.LEFT else Side.RIGHT
        val shape = RoundedCornerShape(3.dp, 3.dp, 14.dp, 14.dp)
        Box(Modifier.size(62.dp, 30.dp).clip(shape).background(theme.body(side)).border(1.dp, theme.bodyEdge, shape)) {
            Box(Modifier.height(3.dp).fillMaxWidth().background(theme.rail(side)))
            Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Dot(theme, 10.dp)
                Dot(theme, 7.dp)
            }
        }
    }
}

@Composable
private fun MiniHalf(side: Side, theme: PadTheme) {
    val left = side == Side.LEFT
    val shape = if (left) RoundedCornerShape(14.dp, 3.dp, 3.dp, 14.dp) else RoundedCornerShape(3.dp, 14.dp, 14.dp, 3.dp)
    Box(Modifier.size(26.dp, 56.dp).clip(shape).background(theme.body(side)).border(1.dp, theme.bodyEdge, shape)) {
        Box(Modifier.align(if (left) Alignment.CenterEnd else Alignment.CenterStart).width(3.dp).fillMaxHeight().background(theme.rail(side)))
        Dot(theme, 10.dp, Modifier.align(Alignment.Center).offset(y = if (left) (-9).dp else 9.dp))
    }
}

@Composable
private fun Dot(theme: PadTheme, size: Dp, modifier: Modifier = Modifier) = Box(modifier.size(size).background(theme.key, CircleShape).border(1.dp, theme.keyEdge, CircleShape))

@Composable
fun ThemeSwatch(theme: PadTheme, modifier: Modifier = Modifier) = Row(modifier.size(30.dp, 22.dp).border(1.dp, Wii.line, RoundedCornerShape(7.dp)), Arrangement.spacedBy(2.dp)) {
    Box(Modifier.weight(1f).fillMaxHeight().background(theme.swatch.first, RoundedCornerShape(7.dp, 2.dp, 2.dp, 7.dp)))
    Box(Modifier.weight(1f).fillMaxHeight().background(theme.swatch.second, RoundedCornerShape(2.dp, 7.dp, 7.dp, 2.dp)))
}
