package io.github.nxnative.pad.ui

import android.content.res.AssetManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun hex(rgb: Long) = Color(0xFF000000 or rgb)
fun vertical(top: Color, middle: Color, bottom: Color? = null) = Brush.verticalGradient(listOfNotNull(top, middle, bottom))

/**
 * The Wii Menu's look, as the iPhone app's WiiStyle.swift has it: a pearl background with fine grey stripes, white "channels" with soft
 * grey borders, glossy pill buttons with a sky-blue rim, and sky blue (#34BEED) for whatever is selected.
 */
object Wii {
    val panel2 = hex(0xF5F7F9)
    val line = hex(0xD5DAE0)
    val lineSoft = hex(0xE4E8EC)
    val text = hex(0x4A4F55)
    val textStrong = hex(0x33373C)
    val muted = hex(0x6B727A)
    val blue = hex(0x34BEED)
    val blueDark = hex(0x0E9AD6)
    val blueText = hex(0x0A6FA3)   // blue that stays readable on white
    val blueSoft = blue.copy(alpha = 0.16f)
    val red = hex(0xE5484D)
    val redSoft = hex(0xF3B4B6)
    val green = hex(0x3FB950)
    val buttonRim = hex(0x8FD6F0)
    val primaryRim = hex(0x1597CF)
    val shadow = Color(40, 70, 100)

    /** The white Wii Menu button: white at the top, a cool grey at the bottom. */
    val buttonFill = Brush.verticalGradient(0f to Color.White, 0.42f to hex(0xFDFEFF), 1f to hex(0xE6EDF2))
    /** The sky-blue button, with the hard shine line across its middle. */
    val primaryFill = Brush.verticalGradient(0f to hex(0x7FDCFC), 0.48f to hex(0x34BEED), 0.52f to hex(0x1AA9E2), 1f to hex(0x22B3EA))
}

/** FOT-Rodin, the Wii's typeface, when the build carries it (dm/joypad/Resources/Fonts, which git ignores: a commercial font); otherwise the phone's own. */
object AppFont {
    var wii: FontFamily = FontFamily.Default
        private set

    fun load(assets: AssetManager) {
        val file = assets.list("")?.firstOrNull { it.startsWith("RodinPro-DB") || it.contains("Rodin") && (it.endsWith(".otf") || it.endsWith(".ttf")) } ?: return
        wii = FontFamily(Font(file, assets, FontWeight.SemiBold))
    }
}

/** Text in the phone's typeface; [wii] for titles, buttons and key labels. [shrink]: made smaller rather than cut. */
@Composable
fun Label(
    text: String, size: TextUnit = 13.sp, color: Color = Wii.text, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal, wii: Boolean = false,
    lines: Int = Int.MAX_VALUE, align: TextAlign = TextAlign.Start, digits: Boolean = false, shrink: Float = 1f,
) = BasicText(
    text, modifier,
    TextStyle(color, size, if (wii) FontWeight.SemiBold else weight, fontFamily = if (wii) AppFont.wii else FontFamily.Default, textAlign = align, fontFeatureSettings = if (digits) "tnum" else null),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
    autoSize = if (shrink < 1f) TextAutoSize.StepBased(size * shrink, size, 0.25.sp) else null,
)

/** A title inside a panel. */
@Composable
fun Heading(text: String, size: TextUnit = 17.sp) = Label(text, size, Wii.textStrong, Modifier.semantics { heading() }, wii = true)

// Shadows are given as SwiftUI has them; its radius is half of Android's.
fun Modifier.shade(shape: Shape, color: Color, radius: Dp, y: Dp) = dropShadow(shape, Shadow(radius * 2, color, offset = DpOffset(0.dp, y)))

/** The Wii Menu's background: a pearl gradient under fine horizontal stripes. [soft]: a panel's, instead of the page's. */
@Composable
fun WiiStripes(modifier: Modifier = Modifier, soft: Boolean = false) = Canvas(modifier.fillMaxSize()) {
    drawRect(if (soft) vertical(Color.White, hex(0xF6F7F8)) else vertical(hex(0xF3F4F5), hex(0xE9EAEC), hex(0xE1E3E6)))
    val band = Color(120, 128, 138).copy(alpha = if (soft) 0.04f else 0.09f)
    val thick = (if (soft) 1 else 1.5f).toFloat() * density
    var y = 0f
    while (y < size.height) {
        drawRect(band, Offset(0f, y), Size(size.width, thick))
        if (!soft) drawRect(Color.White.copy(alpha = 0.4f), Offset(0f, y + thick), Size(size.width, 0.75f * density))
        y += 4 * density
    }
}

/** A Wii channel: a white rounded tile with a grey border, sky blue with a soft halo when selected. */
fun Modifier.wiiChannel(selected: Boolean = false, radius: Dp = 18.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return (if (selected) dropShadow(shape, Shadow(0.dp, Wii.blueSoft, spread = 4.5.dp)).shade(shape, Wii.blueDark.copy(alpha = 0.18f), 9.dp, 5.dp)
    else shade(shape, Wii.shadow.copy(alpha = 0.08f), 4.dp, 2.dp))
        .background(Color.White, shape).border(2.dp, if (selected) Wii.blue else Wii.line, shape)
}

/** A Wii Menu window: a light border and a deep soft shadow around its content, softly striped. */
@Composable
fun WiiPanel(modifier: Modifier = Modifier, radius: Dp = 26.dp, padding: Dp = 16.dp, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(radius)
    Box(modifier.shade(shape, Wii.shadow.copy(alpha = 0.14f), 18.dp, 10.dp).clip(shape)) {
        WiiStripes(Modifier.matchParentSize(), soft = true)
        Box(Modifier.matchParentSize().border(3.dp, Wii.lineSoft, shape))
        Box(Modifier.padding(padding)) { content() }
    }
}

enum class ButtonKind { SECONDARY, PRIMARY, DANGER }

/** Something that shrinks a little and answers at once while a finger is on it. */
@Composable
fun Pressable(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, small: Float = 0.97f, content: @Composable (Boolean) -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) small else 1f, tween(120), label = "press")
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clickable(touches, null, enabled, role = Role.Button, onClick = onClick), propagateMinConstraints = true) { content(pressed) }
}

/** A Wii Menu pill button: white with a sky-blue rim, sky blue for the main action, or a red rim for leaving. */
@Composable
fun WiiButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Icon? = null, kind: ButtonKind = ButtonKind.SECONDARY, enabled: Boolean = true) =
    Pressable(onClick, modifier.alpha(if (enabled) 1f else 0.5f), enabled, 0.96f) { pressed ->
        val rim = when (kind) {
            ButtonKind.SECONDARY -> if (pressed) Wii.blue else Wii.buttonRim
            ButtonKind.PRIMARY -> Wii.primaryRim
            ButtonKind.DANGER -> if (pressed) Wii.red else Wii.redSoft
        }
        val color = when (kind) { ButtonKind.PRIMARY -> Color.White; ButtonKind.DANGER -> Wii.red; ButtonKind.SECONDARY -> Wii.textStrong }
        Row(
            Modifier.shade(CircleShape, Wii.shadow.copy(alpha = 0.14f), 4.dp, 2.dp)
                .then(if (pressed) Modifier.dropShadow(CircleShape, Shadow(0.dp, Wii.blueSoft, spread = 4.dp)) else Modifier)
                .background(if (kind == ButtonKind.PRIMARY) Wii.primaryFill else Wii.buttonFill, CircleShape).border(2.dp, rim, CircleShape)
                .padding(2.dp).border(1.5.dp, Color.White.copy(alpha = if (kind == ButtonKind.PRIMARY) 0.35f else 0.95f), CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            if (icon != null) Sign(icon, 17.dp, color)
            Label(text, 14.sp, color, wii = true, lines = 1)
        }
    }

/** A small round button with a picture. */
@Composable
fun RoundButton(icon: Icon, name: String, onClick: () -> Unit, enabled: Boolean = true, plain: Boolean = false, on: Boolean = false) = Pressable(onClick, Modifier.alpha(if (enabled) 1f else 0.4f), enabled, 0.94f) {
    val fill = if (on) Wii.primaryFill else if (plain) SolidColor(Wii.panel2) else Wii.buttonFill
    Box(Modifier.size(34.dp).background(fill, CircleShape).border(if (plain) 1.5.dp else 2.dp, if (on) Wii.blueDark else if (plain) Wii.line else Wii.buttonRim, CircleShape), Alignment.Center) {
        Sign(icon, 18.dp, if (on) Color.White else if (plain) Wii.blueText else Wii.textStrong, name = name)
    }
}

/** The round sky-blue badge an icon sits in, as on the Wii Menu's buttons. */
@Composable
fun WiiIconBadge(icon: Icon, size: Dp = 38.dp) = Box(
    Modifier.shade(CircleShape, Wii.blueDark.copy(alpha = 0.3f), 3.dp, 2.dp).size(size).background(Wii.primaryFill, CircleShape).border(1.5.dp, Wii.primaryRim, CircleShape), Alignment.Center,
) { Sign(icon, size * 0.6f, Color.White) }

/** A Wii text field: a white pill, sky blue when it has the focus. */
@Composable
fun WiiField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: () -> Unit = {}, align: TextAlign = TextAlign.Start) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value, onChange, modifier.onFocusChanged { focused = it.isFocused }, singleLine = true, keyboardOptions = keyboard, cursorBrush = SolidColor(Wii.blue),
        keyboardActions = KeyboardActions { onDone() }, textStyle = TextStyle(Wii.textStrong, 15.sp, textAlign = align),
        decorationBox = { field ->
            Box(
                Modifier.then(if (focused) Modifier.dropShadow(CircleShape, Shadow(0.dp, Wii.blueSoft, spread = 3.5.dp)) else Modifier)
                    .background(Color.White, CircleShape).border(2.dp, if (focused) Wii.blue else Wii.line, CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
                if (align == TextAlign.End) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Label(hint, 15.sp, Wii.muted.copy(alpha = 0.7f), lines = 1)
                field()
            }
        },
    )
}
