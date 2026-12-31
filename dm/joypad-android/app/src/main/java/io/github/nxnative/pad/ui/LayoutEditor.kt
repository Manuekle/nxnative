package io.github.nxnative.pad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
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
import io.github.nxnative.pad.model.tr
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * The player's own controller for one game, to change: drag a control, make it bigger or smaller, hide it, give a key another button, a
 * name, a lock, a beat, a shift or more buttons, a stick its own ways, add keys, a camera area and the Switch's touch screen, and let
 * the phone move a stick. Every change is kept as it is made.
 */
@Composable
fun LayoutEditor(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = BoxWithConstraints(Modifier.fillMaxSize()) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    DisposableEffect(mode) {
        model.editing = mode
        onDispose { model.editing = null }
    }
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
    Box(Modifier.centeredAt(if (mode.upright) layout.statusCenter else Pt(layout.statusCenter.x, size.h * 0.42)).width(if (mode.upright) 270.dp else 150.dp).pointerInput(Unit) {}.wiiChannel(radius = 16.dp).padding(10.dp)) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally) {
            val control = layout.controls.firstOrNull { it.id == selected }
            val custom = settings.custom(mode)
            Box(Modifier.heightIn(min = 30.dp), Alignment.Center) {
                Label(control?.let(::controlName) ?: tr("Tap a button to change it, or drag it"), 13.sp, Wii.textStrong, wii = true, lines = 3, align = TextAlign.Center)
            }
            if (control != null) {
                optionsPage(control, scope, mode)?.let { page -> PanelButton(tr("What it does"), Icon.EDIT, primary = true) { pages.open(page) } }
                val scale = custom.layout[control.id]?.scale ?: 1.0
                fun step(by: Double) = change(control.id) { it.copy(scale = ((it.scale + by) * 10).roundToInt().coerceIn(6, 18) / 10.0) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(Icon.MINUS, tr("Smaller"), { step(-0.1) }, scale > 0.6)
                    Label("${(scale * 100).roundToInt()}%", 12.sp, Wii.blueText, weight = FontWeight.SemiBold, lines = 1, digits = true)
                    RoundButton(Icon.PLUS, tr("Bigger"), { step(0.1) }, scale < 1.8)
                }
                if (control.isArea) PanelButton(tr("Take it away"), Icon.TRASH) {
                    if (control.kind is Control.Kind.Screen) model.profiles.setTouchScreen(scope, mode, false) else model.profiles.setCamera(scope, mode, null)
                    change(control.id) { ControlTweak() }
                    selected = null
                } else if (control.id != "action.menu") PanelButton(if (control.hidden) tr("Show") else tr("Hide"), if (control.hidden) Icon.SHOW else Icon.HIDE) { change(control.id) { it.copy(hidden = !it.hidden) } }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Wii.line))
            fun add(shift: Boolean) {
                val key = newKey(layout(), custom).copy(shift = if (shift) true else null)
                model.profiles.setExtras(scope, mode, custom.extras + key)
                selected = "extra.${key.id}"
                pages.open(Page.Keys(scope, mode, KeyTarget.Extra(key.id)))
            }
            PanelButton(tr("Add and more"), Icon.PLUS) {
                pages.question = Pages.Question.Pick(tr("Add and more"), listOfNotNull(
                    "key" to tr("Another button"), "shift" to tr("A shift button"), ("camera" to tr("A camera area")).takeIf { custom.camera == null },
                    ("screen" to tr("The Switch's touch screen")).takeIf { !custom.touchScreen },
                    "gyro" to tr("Move a stick by tilting the phone"), "reset" to tr("Put everything back"),
                ), "") {
                    when (it) {
                        "screen" -> {
                            model.profiles.setTouchScreen(scope, mode, true)
                            selected = "touchscreen"
                        }
                        "camera" -> {
                            model.profiles.setCamera(scope, mode, CameraArea())
                            selected = "camera"
                        }
                        "gyro" -> pages.open(Page.Gyro(scope, mode))
                        "reset" -> pages.question = Pages.Question.Ask(tr("Put every control of this mode back?"), null, tr("Put them back")) {
                            model.profiles.resetLayout(scope, mode)
                            selected = null
                        }
                        else -> add(shift = it == "shift")
                    }
                }
            }
            WiiButton(tr("Done"), pages::back, kind = ButtonKind.PRIMARY)
        }
    }
}

/** A button of the panel, with its name on it. */
@Composable
private fun PanelButton(text: String, icon: Icon, primary: Boolean = false, onClick: () -> Unit) = Pressable(onClick, Modifier.fillMaxWidth()) {
    val color = if (primary) Color.White else Wii.textStrong
    Row(
        Modifier.heightIn(min = 32.dp).background(if (primary) Wii.primaryFill else Wii.buttonFill, CircleShape).border(1.5.dp, if (primary) Wii.blueDark else Wii.buttonRim, CircleShape).padding(horizontal = 8.dp),
        Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Sign(icon, 16.dp, color)
        Label(text, 13.sp, color, weight = FontWeight.SemiBold, lines = 1, shrink = 0.75f)
    }
}

/** A key more, where [layout] has room; the player moves it from there. */
fun newKey(layout: PadLayout, custom: PadCustom): ExtraKey {
    val n = generateSequence(1) { it + 1 }.first { n -> custom.extras.none { it.id == "key$n" } }
    val sends = StickRule.buttons(layout.mode.side ?: Side.RIGHT, layout.mode)[1]   // the one on the right
    val place = layout.freePlace() ?: Place("right", 150.0, 230.0)
    return ExtraKey("key$n", sends = sends.id, side = place.side, x = place.x, up = place.up)
}

fun controlName(control: Control): String = when (val kind = control.kind) {
    is Control.Kind.Key -> (kind.key as? PadKey.Button)?.button?.label ?: (kind.cap.label as? KeyLabel.Text)?.text.orEmpty()
    is Control.Kind.Keys -> if (PadButton.A in kind.cluster.keys) "A B X Y" else tr("Direction buttons")
    is Control.Kind.Stick -> stickName(kind.side)
    is Control.Kind.Action -> when (kind.action) {
        PadAction.MENU -> tr("Menu")
        PadAction.LOCK -> tr("Lock button")
        PadAction.SWITCH_GAME -> tr("Next game")
        PadAction.FLY -> tr("Wings button")
    }
    is Control.Kind.Screen -> tr("The Switch's touch screen")
    is Control.Kind.Camera -> tr("Camera area")
}

private fun stickName(side: Side) = if (side == Side.LEFT) tr("Left stick") else tr("Right stick")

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
    is Control.Kind.Action -> if (kind.action == PadAction.LOCK) Page.Lock(scope, mode) else null
    is Control.Kind.Screen -> null
}

/** What the keys of a control do: one key's page, or the list of the four of a cluster. */
@Composable
fun KeyOptionsPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode, target: KeyTarget) = Form {
    val custom = model.profiles.settings(scope).custom(mode)
    when (target) {
        is KeyTarget.Buttons -> {
            val button = target.list.singleOrNull()
            if (button == null) Group(tr("Which one?")) {
                for (b in target.list) FormRow(Modifier.clickable(role = Role.Button) { pages.open(Page.Keys(scope, mode, KeyTarget.Buttons(listOf(b)))) }) {
                    RowLabel(b.label)
                    Label(summary(b, custom), 14.sp, Wii.muted, Modifier.weight(1f), lines = 1, align = TextAlign.End)
                    Sign(Icon.NEXT, 20.dp, Wii.muted)
                }
            } else KeyGroups(pages, tr("Button %@", button.label), mode, custom, button.id, custom.buttons[button.id] ?: ButtonTweak()) { change ->
                val new = change(model.profiles.games[scope.key]?.buttons?.get(mode.id)?.get(button.id) ?: ButtonTweak())
                model.profiles.setButton(scope, mode, button, if (new.sends == button.id) new.copy(sends = null) else new)
            }
        }
        is KeyTarget.Extra -> custom.extras.firstOrNull { it.id == target.id }?.let { extra ->
            val shown = ButtonTweak(if (extra.shake == true) SHAKE else extra.sends, extra.label, extra.latch, extra.turbo, extra.also, extra.shift, extra.second)
            KeyGroups(pages, tr("Added button"), mode, custom, null, shown) { change ->
                val t = change(shown)
                val shake = t.sends == SHAKE
                val new = extra.copy(shake = if (shake) true else null, sends = t.sends.takeUnless { shake }, label = t.label?.ifEmpty { null }, latch = t.latch,
                                     turbo = t.turbo.takeUnless { shake }, also = t.also, shift = t.shift, second = t.second)
                model.profiles.setExtras(scope, mode, custom.extras.map { if (it.id == extra.id) new else it })
            }
            Group {
                ActionRow(tr("Take this button away"), color = Wii.red) {
                    model.profiles.setExtras(scope, mode, custom.extras.filter { it.id != extra.id })
                    model.profiles.setTweak(scope, mode, "extra.${extra.id}", ControlTweak())
                    pages.back()
                }
            }
        }
    }
}

private const val SHAKE = "shake"

/** What a key does now, in a few words. */
private fun summary(button: PadButton, custom: PadCustom): String {
    val t = custom.buttons[button.id] ?: return ""
    return listOfNotNull(
        t.label?.ifEmpty { null }, PadButton.of(t.sends)?.takeIf { it != button }?.let { tr("presses %@", it.label) },
        tr("Shift").takeIf { t.shift == true }, tr("locks").takeIf { t.latch == true }, tr("turbo").takeIf { t.turbo == true },
    ).joinToString(" · ")
}

/**
 * What a key presses, its name in this game and how it takes a tap; and, for who wants more, the buttons it presses besides and shift:
 * whether it is one, and what it does while another is held. [own]: its own button; null for an added key, which may shake too.
 */
@Composable
private fun KeyGroups(pages: Pages, title: String, mode: PadMode, custom: PadCustom, own: String?, shown: ButtonTweak, edit: ((ButtonTweak) -> ButtonTweak) -> Unit) {
    val sendable = PadButton.entries.filter(mode::has).map { it.id to it.label }
    /** Some key of this mode is a shift key: the others can have a second function. */
    val hasShift = custom.buttons.values.any { it.shift == true } || custom.extras.any { it.shift == true }
    val shift = shown.shift == true
    Group(title, listOf(tr("Locks with a tap: it stays pressed when you lift your finger, until you tap it again. Turbo: ten presses a second."))) {
        if (!shift) PickRow(pages, tr("Presses"), listOfNotNull((SHAKE to tr("Shake the controller")).takeIf { own == null }) + sendable, shown.sends ?: own.orEmpty()) { new -> edit { it.copy(sends = new) } }
        FieldRow(tr("Name on the button"), shown.label.orEmpty(), tr("Name")) { new -> edit { it.copy(label = new.take(12)) } }
        val ways = listOf("" to tr("Only while you press it"), "lock" to tr("Locks with a tap"), tr("turbo") to tr("Turbo"), "both" to tr("Turbo, locks with a tap"))
        PickRow(pages, tr("It works"), if (shift || shown.sends == SHAKE) ways.take(2) else ways,
                if (shown.latch == true) (if (shown.turbo == true) "both" else "lock") else if (shown.turbo == true) tr("turbo") else "") { new ->
            edit { it.copy(latch = if (new == "lock" || new == "both") true else null, turbo = if (new == tr("turbo") || new == "both") true else null) }
        }
    }
    Group(tr("More"), listOf(tr("A shift button presses nothing by itself: while you hold it, the other buttons do what you pick for them under While Shift is held."))) {
        PickSomeRow(pages, tr("Presses with it"), sendable.filter { it.first != (if (shift) null else shown.sends ?: own) }, shown.also.orEmpty(), tr("Nothing else")) { new -> edit { it.copy(also = new.ifEmpty { null }) } }
        if (hasShift && !shift) PickRow(pages, tr("While Shift is held"), listOf("" to tr("The same"), ButtonTweak.NOTHING to tr("Nothing")) + sendable, shown.second.orEmpty()) { new -> edit { it.copy(second = new.ifEmpty { null }) } }
        ToggleRow(tr("Make it a shift button"), shift) { on -> edit { if (on) it.copy(shift = true, turbo = null, second = null) else it.copy(shift = null) } }
    }
}

/** What the lock key holds, in one game and mode. */
@Composable
fun LockPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = Form {
    Group(tr("Lock button"), listOf(tr("It keeps a button pressed without your finger, such as the one that accelerates. With a button picked here, one tap locks it and another lets it go. With The one I press: hold a button and tap the lock, or tap the lock and then the button. A tap on the locked button lets it go too."))) {
        PickRow(pages, tr("Locks"), listOf("" to tr("The one I press")) + PadButton.entries.filter(mode::has).map { it.id to it.label }, model.profiles.settings(scope).custom(mode).lock?.id.orEmpty()) {
            model.profiles.setLock(scope, mode, PadButton.of(it))
        }
    }
}

/** The stick the phone itself moves in one game and mode. */
@Composable
fun GyroStickPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = Form {
    val gyro = model.profiles.settings(scope).custom(mode).gyro
    fun set(new: GyroStick?) = model.profiles.setGyro(scope, mode, new)
    Group(tr("Motion as a stick"), listOf(
        tr("For a game that reads no motion. Steering wheel: turn the phone and the stick goes that way, level is straight. Aim: sweep the phone and the stick follows while it moves. Your thumb still works. If the game reads motion too, turn off Send the phone's gyro in its profile."),
    ) + noGyroNote(model)) {
        PickRow(pages, tr("Move a stick with the phone"), listOf("" to tr("Off"), "wheel" to tr("Steering wheel"), "aim" to tr("Aim")), gyro?.style?.id.orEmpty()) { new ->
            set(GyroStick.Style.entries.firstOrNull { it.id == new }?.let { (gyro ?: GyroStick()).copy(style = it) })
        }
        if (gyro == null) return@Group
        if (mode == PadMode.PAIR) PickRow(pages, tr("Stick"), listOf("left" to tr("Left stick"), "right" to tr("Right stick")), if (gyro.right) "right" else "left") { set(gyro.copy(right = it == "right")) }
        PercentRow(tr("Sensitivity"), gyro.sensitivity, 0.5..3.0, 0.1) { set(gyro.copy(sensitivity = it)) }
        PickRow(pages, tr("When"), listOf("" to tr("Always")) + PadButton.entries.filter(mode::has).map { it.id to tr("While %@ is held", it.label) }, gyro.hold.orEmpty()) { set(gyro.copy(hold = it.ifEmpty { null })) }
        ToggleRow(tr("Flip left and right"), gyro.flipX) { set(gyro.copy(flipX = it)) }
        if (gyro.style == GyroStick.Style.AIM) ToggleRow(tr("Flip up and down"), gyro.flipY) { set(gyro.copy(flipY = it)) }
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
    Group(stickName(side), listOf(tr("Stays tilted: lift your thumb and the stick keeps going that way. A tap on it lets it go."))) {
        PickRow(pages, tr("Goes"), listOf("" to tr("Every way"), "x" to tr("Side to side"), "y" to tr("Up and down")), rule.axis?.id.orEmpty()) { new -> set(rule.copy(axis = StickRule.Axis.entries.firstOrNull { it.id == new })) }
        ToggleRow(tr("One direction at a time"), rule.four) { set(rule.copy(four = it)) }
        ToggleRow(tr("Stays tilted until a tap"), rule.keep) { set(rule.copy(keep = it)) }
    }
    Group(tr("Buttons it holds"), listOf(tr("A direction with a button no longer moves the game's stick that way. All the way: a button more at full tilt, to run for example."))) {
        val keys = StickRule.buttons(side, mode)
        ActionRow(if (PadButton.A in keys) tr("Make it A B X Y") else tr("Make it the direction buttons"), color = Wii.blueText) {
            set(rule.copy(up = keys[0].id, right = keys[1].id, down = keys[2].id, left = keys[3].id))
        }
        button(tr("Up"), rule.up, tr("Moves the stick")) { rule.copy(up = it) }
        button(tr("Down"), rule.down, tr("Moves the stick")) { rule.copy(down = it) }
        button(tr("Left"), rule.left, tr("Moves the stick")) { rule.copy(left = it) }
        button(tr("Right"), rule.right, tr("Moves the stick")) { rule.copy(right = it) }
        if (rule.pressesDirections) PercentRow(tr("Presses from"), rule.reach, 0.2..0.9, 0.05) { set(rule.copy(reach = it)) }
        button(tr("All the way"), rule.full, tr("Nothing more")) { rule.copy(full = it) }
    }
    if (!rule.isDefault) Group { ActionRow(tr("Back to a plain stick"), color = Wii.red) { set(StickRule()) } }
}

/** The area that steers a stick, in one game and mode. */
@Composable
fun CameraAreaPage(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) = Form {
    val area = model.profiles.settings(scope).custom(mode).camera ?: return@Form
    fun set(new: CameraArea) = model.profiles.setCamera(scope, mode, new)
    Group(tr("Camera area"), listOf(tr("Put a finger anywhere on it and slide: the stick goes that way for as long as you hold, and never clicks. More sensitivity needs less of a slide."))) {
        if (mode == PadMode.PAIR) PickRow(pages, tr("Stick"), listOf("right" to tr("Right stick"), "left" to tr("Left stick")), if (area.left) "left" else "right") { set(area.copy(left = it == "left")) }
        PercentRow(tr("Sensitivity"), area.sensitivity, 0.5..3.0, 0.1) { set(area.copy(sensitivity = it)) }
        ToggleRow(tr("Flip left and right"), area.flipX) { set(area.copy(flipX = it)) }
        ToggleRow(tr("Flip up and down"), area.flipY) { set(area.copy(flipY = it)) }
    }
}
