package io.github.nxnative.pad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.layout.Control
import io.github.nxnative.pad.layout.KeyLabel
import io.github.nxnative.pad.layout.PadAction
import io.github.nxnative.pad.layout.PadLayout
import io.github.nxnative.pad.layout.Place
import io.github.nxnative.pad.layout.Pt
import io.github.nxnative.pad.layout.Sz
import io.github.nxnative.pad.model.ButtonTweak
import io.github.nxnative.pad.model.CameraArea
import io.github.nxnative.pad.model.ControlTweak
import io.github.nxnative.pad.model.ExtraKey
import io.github.nxnative.pad.model.GyroStick
import io.github.nxnative.pad.model.InputFrame
import io.github.nxnative.pad.model.PadButton
import io.github.nxnative.pad.model.PadCustom
import io.github.nxnative.pad.model.PadKey
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.StickRule
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * The controller of one game, to change: drag a control, make it bigger or smaller, hide it, give a key another button, a name, a
 * hold, a beat, a shift or more buttons, a stick its own ways, add keys, a camera area and the Switch's touch screen, and let the phone
 * move a stick. Every change is kept as it is made.
 */
@Composable
fun LayoutEditor(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = BoxWithConstraints(Modifier.fillMaxSize()) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val settings = model.profiles.settings(scope)
    val theme = PadTheme.named(settings.theme)
    val size = Sz(maxWidth.value.toDouble(), maxHeight.value.toDouble())
    val insets = cutout()
    /** As it is now, also while a finger drags. */
    fun layout(): PadLayout = model.profiles.settings(scope).let { PadLayout.make(mode, size, insets, it.scale, custom = it.custom(mode), editing = true) }
    fun change(id: String, edit: (ControlTweak) -> ControlTweak) {
        val tweak = model.profiles.settings(scope).custom(mode).layout[id] ?: ControlTweak()
        model.profiles.setTweak(scope, mode, id, edit(tweak))
    }

    val layout = layout()
    PadBackdrop(theme)
    PadBodies(layout, theme)
    for (c in layout.controls) ControlView(c, theme, InputFrame(), Modifier.at(c.center, c.halfSize).drawWithContent {
        drawContent()
        val on = selected == c.id
        val out = 4.dp.toPx()
        drawRoundRect(
            if (on) Wii.blue else Wii.blue.copy(alpha = 0.35f), Offset(-out, -out), Size(this.size.width + 2 * out, this.size.height + 2 * out), CornerRadius(12.dp.toPx()),
            style = Stroke((if (on) 3 else 1).dp.toPx(), pathEffect = if (on) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
        )
    }.alpha(if (c.hidden) 0.25f else 1f))

    Box(Modifier.fillMaxSize().pointerInput(scope, mode, size, insets) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun at(o: Offset) = Pt((o.x / density).toDouble(), (o.y / density).toDouble())
            val start = at(down.position)
            val now = layout()
            val control = now.control(start) ?: return@awaitEachGesture
            selected = control.id
            val from = model.profiles.settings(scope).custom(mode).layout[control.id] ?: ControlTweak()
            // Where the layout alone puts it. What is kept is where the control is drawn: never off the screen
            val home = Pt(control.center.x - from.dx * now.unit, control.center.y - from.dy * now.unit)
            val half = control.halfSize
            var moving = false
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val p = at(change.position)
                moving = moving || hypot(p.x - start.x, p.y - start.y) > 4
                if (!moving) continue
                val x = PadLayout.within(control.center.x + p.x - start.x, half.w, now.size.w - half.w)
                val y = PadLayout.within(control.center.y + p.y - start.y, half.h, now.size.h - half.h)
                change(control.id) { it.copy(dx = round((x - home.x) / now.unit), dy = round((y - home.y) / now.unit)) }
                change.consume()
            }
        }
    })

    // The panel between the shells, narrow enough to leave the touch screen area's sides to drag it by
    Box(Modifier.centeredAt(Pt(layout.statusCenter.x, size.h * 0.42)).width(130.dp).pointerInput(Unit) {}.wiiChannel(radius = 16.dp).padding(10.dp)) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            val control = layout.controls.firstOrNull { it.id == selected }
            val custom = settings.custom(mode)
            Box(Modifier.heightIn(min = 30.dp), Alignment.Center) { Label(control?.let(::controlName) ?: "Drag a control, or tap one", 12.sp, Wii.textStrong, wii = true, lines = 2, align = TextAlign.Center) }
            if (control != null) {
                val scale = custom.layout[control.id]?.scale ?: 1.0
                fun step(by: Double) = change(control.id) { it.copy(scale = ((it.scale + by) * 10).roundToInt().coerceIn(6, 18) / 10.0) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Icon.MINUS, "Smaller", { step(-0.1) }, scale > 0.6)
                    Label("${(scale * 100).roundToInt()}%", 12.sp, Wii.blueText, weight = FontWeight.SemiBold, lines = 1, digits = true)
                    RoundButton(Icon.PLUS, "Bigger", { step(0.1) }, scale < 1.8)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (control.isArea) RoundButton(Icon.TRASH, "Take it away", {
                        if (control.kind is Control.Kind.Screen) model.profiles.setTouchScreen(scope, mode, false) else model.profiles.setCamera(scope, mode, null)
                        change(control.id) { ControlTweak() }
                        selected = null
                    }) else if (control.id != "action.menu") RoundButton(if (control.hidden) Icon.SHOW else Icon.HIDE, if (control.hidden) "Show" else "Hide", { change(control.id) { it.copy(hidden = !it.hidden) } })
                    optionsPage(control, scope, mode)?.let { page -> RoundButton(Icon.EDIT, "What it does", { pages.open(page) }) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Wii.line))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RoundButton(Icon.ADD_KEY, "Add", {
                    pages.question = Pages.Question.Pick("Add", listOfNotNull(
                        "key" to "A key", "shift" to "A shift key", ("camera" to "A camera area").takeIf { custom.camera == null },
                        ("screen" to "The Switch's touch screen").takeIf { !custom.touchScreen },
                    ), "") {
                        if (it == "screen") {
                            model.profiles.setTouchScreen(scope, mode, true)
                            selected = "touchscreen"
                        } else if (it == "camera") {
                            model.profiles.setCamera(scope, mode, CameraArea())
                            selected = "camera"
                        } else {
                            val key = newKey(layout(), custom).copy(shift = if (it == "shift") true else null)
                            model.profiles.setExtras(scope, mode, custom.extras + key)
                            selected = "extra.${key.id}"
                            pages.open(Page.Keys(scope, mode, KeyTarget.Extra(key.id)))
                        }
                    }
                })
                RoundButton(Icon.TURN, "Move a stick with the phone", { pages.open(Page.Gyro(scope, mode)) }, on = custom.gyro != null)
                RoundButton(Icon.UNDO, "Put everything back", {
                    pages.question = Pages.Question.Ask("Put every control of this mode back?", null, "Put them back") {
                        model.profiles.resetLayout(scope, mode)
                        selected = null
                    }
                })
            }
            WiiButton("Done", pages::back, kind = ButtonKind.PRIMARY)
        }
    }
}

/** A key more, where [layout] has room; the player moves it from there. */
fun newKey(layout: PadLayout, custom: PadCustom): ExtraKey {
    val n = generateSequence(1) { it + 1 }.first { n -> custom.extras.none { it.id == "key$n" } }
    val sends = when (layout.mode) { PadMode.PAIR -> PadButton.A; PadMode.LEFT -> PadButton.DOWN; PadMode.RIGHT -> PadButton.X }
    val place = layout.freePlace() ?: Place("right", 150.0, 230.0)
    return ExtraKey("key$n", sends = sends.id, side = place.side, x = place.x, up = place.up)
}

fun controlName(control: Control): String = when (val kind = control.kind) {
    is Control.Kind.Key -> (kind.key as? PadKey.Button)?.button?.label ?: (kind.cap.label as? KeyLabel.Text)?.text.orEmpty()
    is Control.Kind.Keys -> if (PadButton.A in kind.cluster.keys) "A B X Y" else "Direction buttons"
    is Control.Kind.Stick -> stickName(kind.side)
    is Control.Kind.Action -> if (kind.action == PadAction.MENU) "Menu" else "Next game"
    is Control.Kind.Screen -> "The Switch's touch screen"
    is Control.Kind.Camera -> "Camera area"
}

private fun stickName(side: Side) = if (side == Side.LEFT) "Left stick" else "Right stick"

/** The keys whose options are open: a control's own, or an added one. */
sealed interface KeyTarget {
    data class Buttons(val list: List<PadButton>) : KeyTarget
    data class Extra(val id: String) : KeyTarget
}

private fun optionsPage(control: Control, scope: ProfileScope.Game, mode: PadMode): Page? = when (val kind = control.kind) {
    is Control.Kind.Key, is Control.Kind.Keys ->
        Page.Keys(scope, mode, ((kind as? Control.Kind.Key)?.key as? PadKey.Extra)?.let { KeyTarget.Extra(it.id) } ?: KeyTarget.Buttons(control.buttons))
    is Control.Kind.Stick -> Page.Stick(scope, mode, kind.side)
    is Control.Kind.Camera -> Page.Camera(scope, mode)
    is Control.Kind.Action, is Control.Kind.Screen -> null
}

/**
 * What a key sends, its name in this game, whether a tap holds it, whether it beats, what it presses besides, and shift: whether it is
 * one, and what it does while another is held.
 */
@Composable
fun KeyOptionsPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode, target: KeyTarget) = Form {
    val sendable = PadButton.entries.filter(mode::has).map { it.id to it.label }
    val custom = model.profiles.settings(scope).custom(mode)
    /** Some key of this mode is a shift key: the others can have a second function. */
    val hasShift = custom.buttons.values.any { it.shift == true } || custom.extras.any { it.shift == true }
    @Composable fun shift(on: Boolean, second: String?, set: (Boolean) -> Unit, change: (String?) -> Unit) {
        if (hasShift && !on) PickRow(pages, "While Shift is held", listOf("" to "The same", ButtonTweak.NOTHING to "Nothing") + sendable, second.orEmpty()) { change(it.ifEmpty { null }) }
        ToggleRow("Shift for the other keys", on, set)
    }
    fun notes(shift: Boolean) = if (shift) listOf("Presses nothing by itself. While you hold it, the other keys do what you pick for them under While Shift is held.") else emptyList()
    /** The buttons the key presses at once with its own. */
    @Composable fun also(list: List<String>?, own: String?, change: (List<String>?) -> Unit) =
        PickSomeRow(pages, "Presses with it", sendable.filter { it.first != own }, list.orEmpty(), "Nothing else") { change(it.ifEmpty { null }) }
    when (target) {
        is KeyTarget.Buttons -> for (button in target.list) {
            val shown = custom.buttons[button.id] ?: ButtonTweak()
            fun edit(change: (ButtonTweak) -> ButtonTweak) =
                model.profiles.setButton(scope, mode, button, change(model.profiles.games[scope.key]?.buttons?.get(mode.id)?.get(button.id) ?: ButtonTweak()))
            val shift = shown.shift == true
            Group("Key ${button.label}", notes(shift)) {
                if (!shift) PickRow(pages, "Presses", sendable, shown.sends ?: button.id) { new -> edit { it.copy(sends = new.takeIf { n -> n != button.id }) } }
                FieldRow("What it does in this game", shown.label.orEmpty(), "Name") { new -> edit { it.copy(label = new.take(12)) } }
                ToggleRow("A tap holds it, the next lets go", shown.latch == true) { on -> edit { it.copy(latch = if (on) true else null) } }
                if (!shift) ToggleRow("Turbo: ten presses a second", shown.turbo == true) { on -> edit { it.copy(turbo = if (on) true else null) } }
                also(shown.also, if (shift) null else shown.sends ?: button.id) { new -> edit { it.copy(also = new) } }
                shift(shift, shown.second, { on -> edit { if (on) it.copy(shift = true, turbo = null, second = null) else it.copy(shift = null) } }) { new -> edit { it.copy(second = new) } }
            }
        }
        is KeyTarget.Extra -> custom.extras.firstOrNull { it.id == target.id }?.let { extra ->
            fun edit(change: (ExtraKey) -> ExtraKey) = model.profiles.setExtras(scope, mode, model.profiles.settings(scope).custom(mode).extras.map { if (it.id == extra.id) change(it) else it })
            val shift = extra.shift == true
            Group("Added key", notes(shift)) {
                if (!shift) PickRow(pages, "Presses", listOf("shake" to "Shake the controller") + sendable, if (extra.shake == true) "shake" else extra.sends.orEmpty()) { new ->
                    edit { if (new == "shake") it.copy(shake = true, sends = null, turbo = null) else it.copy(shake = null, sends = new) }
                }
                FieldRow("What it does in this game", extra.label.orEmpty(), "Name") { new -> edit { it.copy(label = new.take(12).ifEmpty { null }) } }
                ToggleRow("A tap holds it, the next lets go", extra.latch == true) { on -> edit { it.copy(latch = if (on) true else null) } }
                if (extra.shake != true && !shift) ToggleRow("Turbo: ten presses a second", extra.turbo == true) { on -> edit { it.copy(turbo = if (on) true else null) } }
                also(extra.also, if (shift) null else extra.sends) { new -> edit { it.copy(also = new) } }
                shift(shift, extra.second, { on -> edit { if (on) it.copy(shift = true, turbo = null, second = null) else it.copy(shift = null) } }) { new -> edit { it.copy(second = new) } }
                ActionRow("Take this key away", color = Wii.red) {
                    model.profiles.setExtras(scope, mode, custom.extras.filter { it.id != extra.id })
                    model.profiles.setTweak(scope, mode, "extra.${extra.id}", ControlTweak())
                    pages.back()
                }
            }
        }
    }
}

/** The stick the phone itself moves in one game and mode. */
@Composable
fun GyroStickPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = Form {
    val gyro = model.profiles.settings(scope).custom(mode).gyro
    fun set(new: GyroStick?) = model.profiles.setGyro(scope, mode, new)
    Group("Motion as a stick", listOf(
        "For a game that reads no motion. Steering wheel: turn the phone and the stick goes that way, level is straight. Aim: sweep the phone and the stick follows while it moves. Your thumb still works. If the game reads motion too, turn off Send the phone's gyro in its profile.",
    )) {
        PickRow(pages, "Move a stick with the phone", listOf("" to "Off", "wheel" to "Steering wheel", "aim" to "Aim"), gyro?.style?.id.orEmpty()) { new ->
            set(GyroStick.Style.entries.firstOrNull { it.id == new }?.let { (gyro ?: GyroStick()).copy(style = it) })
        }
        if (gyro == null) return@Group
        if (mode == PadMode.PAIR) PickRow(pages, "Stick", listOf("left" to "Left stick", "right" to "Right stick"), if (gyro.right) "right" else "left") { set(gyro.copy(right = it == "right")) }
        PercentRow("Sensitivity", gyro.sensitivity, 0.5..3.0, 0.1) { set(gyro.copy(sensitivity = it)) }
        PickRow(pages, "When", listOf("" to "Always") + PadButton.entries.filter(mode::has).map { it.id to "While ${it.label} is held" }, gyro.hold.orEmpty()) { set(gyro.copy(hold = it.ifEmpty { null })) }
        ToggleRow("Flip left and right", gyro.flipX) { set(gyro.copy(flipX = it)) }
        if (gyro.style == GyroStick.Style.AIM) ToggleRow("Flip up and down", gyro.flipY) { set(gyro.copy(flipY = it)) }
    }
}

/** What one stick does besides tilting, in one game and mode. */
@Composable
fun StickRulePage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode, side: Side) = Form {
    val rule = model.profiles.settings(scope).custom(mode).sticks[side.id] ?: StickRule()
    fun set(new: StickRule) = model.profiles.setStick(scope, mode, side, new)
    val sendable = PadButton.entries.filter(mode::has).map { it.id to it.label }
    @Composable fun button(name: String, now: String?, none: String, change: (String?) -> StickRule) =
        PickRow(pages, name, listOf("" to none) + sendable, now.orEmpty()) { set(change(it.ifEmpty { null })) }
    Group(stickName(side), listOf("Stays tilted: lift your thumb and the stick keeps going that way. A tap on it lets it go.")) {
        PickRow(pages, "Goes", listOf("" to "Every way", "x" to "Side to side", "y" to "Up and down"), rule.axis?.id.orEmpty()) { new -> set(rule.copy(axis = StickRule.Axis.entries.firstOrNull { it.id == new })) }
        ToggleRow("One direction at a time", rule.four) { set(rule.copy(four = it)) }
        ToggleRow("Stays tilted until a tap", rule.keep) { set(rule.copy(keep = it)) }
    }
    Group("Buttons it holds", listOf("A direction with a button no longer moves the game's stick that way. All the way: a button more at full tilt, to run for example.")) {
        val keys = StickRule.buttons(side, mode)
        ActionRow(if (PadButton.A in keys) "Make it A B X Y" else "Make it the direction buttons", color = Wii.blueText) {
            set(rule.copy(up = keys[0].id, right = keys[1].id, down = keys[2].id, left = keys[3].id))
        }
        button("Up", rule.up, "Moves the stick") { rule.copy(up = it) }
        button("Down", rule.down, "Moves the stick") { rule.copy(down = it) }
        button("Left", rule.left, "Moves the stick") { rule.copy(left = it) }
        button("Right", rule.right, "Moves the stick") { rule.copy(right = it) }
        if (rule.pressesDirections) PercentRow("Presses from", rule.reach, 0.2..0.9, 0.05) { set(rule.copy(reach = it)) }
        button("All the way", rule.full, "Nothing more") { rule.copy(full = it) }
    }
    if (!rule.isDefault) Group { ActionRow("Back to a plain stick", color = Wii.red) { set(StickRule()) } }
}

/** The area that steers a stick, in one game and mode. */
@Composable
fun CameraAreaPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = Form {
    val area = model.profiles.settings(scope).custom(mode).camera ?: return@Form
    fun set(new: CameraArea) = model.profiles.setCamera(scope, mode, new)
    Group("Camera area", listOf("Put a finger anywhere on it and slide: the stick goes that way for as long as you hold, and never clicks. More sensitivity needs less of a slide.")) {
        if (mode == PadMode.PAIR) PickRow(pages, "Stick", listOf("right" to "Right stick", "left" to "Left stick"), if (area.left) "left" else "right") { set(area.copy(left = it == "left")) }
        PercentRow("Sensitivity", area.sensitivity, 0.5..3.0, 0.1) { set(area.copy(sensitivity = it)) }
        ToggleRow("Flip left and right", area.flipX) { set(area.copy(flipX = it)) }
        ToggleRow("Flip up and down", area.flipY) { set(area.copy(flipY = it)) }
    }
}
