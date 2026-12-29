package io.github.nxnative.pad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.Side
import io.github.nxnative.pad.model.tr
import kotlin.math.roundToInt

/** What lies over the games screen or the controller. */
sealed interface Page {
    data object Menu : Page
    data object Settings : Page
    data object Profiles : Page
    /** [playing]: opened from the controller, during the game. */
    data class Profile(val scope: ProfileScope.Game, val playing: Boolean = false) : Page
    data class Motion(val scope: ProfileScope) : Page
    data class Editor(val scope: ProfileScope.Game, val mode: PadMode) : Page
    data class Keys(val scope: ProfileScope.Game, val mode: PadMode, val target: KeyTarget) : Page
    data class Gyro(val scope: ProfileScope.Game, val mode: PadMode) : Page
    data class Stick(val scope: ProfileScope.Game, val mode: PadMode, val side: Side) : Page
    data class Camera(val scope: ProfileScope.Game, val mode: PadMode) : Page
    data class Lock(val scope: ProfileScope.Game, val mode: PadMode) : Page
}

/** The open pages, the newest on top, and a question over them. All in the app's one window: another one would bring the system's bars back. */
class Pages {
    sealed interface Question {
        val title: String
        /** Yes or no. */
        data class Ask(override val title: String, val message: String?, val button: String, val onYes: () -> Unit) : Question
        /** One of two things to do. */
        data class Either(override val title: String, val first: String, val onFirst: () -> Unit, val second: String, val onSecond: () -> Unit) : Question
        /** One of a few. */
        data class Pick(override val title: String, val options: List<Pair<String, String>>, val selected: String, val onPick: (String) -> Unit) : Question
        /** Any of a few. */
        data class PickSome(override val title: String, val options: List<Pair<String, String>>, val selected: List<String>, val onChange: (List<String>) -> Unit) : Question
    }

    val stack = mutableStateListOf<Page>()
    var question by mutableStateOf<Question?>(null)

    fun open(page: Page) { stack += page }
    fun back() { stack.removeLastOrNull() }
    fun close() { stack.clear() }

    /** Done: back to the layout editor from the pages it opened, else out of all of them. */
    fun done() {
        val editor = stack.indexOfLast { it is Page.Editor }
        if (editor in 0 until stack.size - 1) stack.removeRange(editor + 1, stack.size) else close()
    }
}

/** The screen without its cutout and whatever bars show. */
@Composable
fun Modifier.safeArea() = windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars))

@Composable
fun PagesView(model: AppModel, pages: Pages) {
    val saved = rememberSaveableStateHolder()
    val page = pages.stack.lastOrNull()
    if (page != null) {
        BackHandler { pages.back() }
        val depth = pages.stack.size
        // Nothing below takes the touches
        Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
            saved.SaveableStateProvider("$depth $page") {
                when (page) {
                    is Page.Editor -> LayoutEditor(model, pages, page.scope, page.mode)
                    is Page.Menu -> PageFrame(pages, "") { MenuPage(model, pages) }
                    is Page.Settings -> PageFrame(pages, tr("Settings")) { SettingsPage(model, pages) }
                    is Page.Profiles -> PageFrame(pages, tr("Game profiles")) { ProfileListPage(model, pages) }
                    is Page.Profile -> PageFrame(pages, page.scope.title) { GameProfilePage(model, pages, page.scope, page.playing) }
                    is Page.Motion -> PageFrame(pages, tr("Motion and vibration")) { MotionTestPage(model, page.scope) }
                    is Page.Gyro -> PageFrame(pages, "") { GyroStickPage(model, pages, page.scope, page.mode) }
                    is Page.Stick -> PageFrame(pages, "") { StickRulePage(model, pages, page.scope, page.mode, page.side) }
                    is Page.Camera -> PageFrame(pages, "") { CameraAreaPage(model, pages, page.scope, page.mode) }
                    is Page.Lock -> PageFrame(pages, "") { LockPage(model, pages, page.scope, page.mode) }
                    is Page.Keys -> PageFrame(pages, "") { KeyOptionsPage(model, pages, page.scope, page.mode, page.target) }
                }
            }
        }
    }
    pages.question?.let { QuestionView(it) { pages.question = null } }
}

/** A page's bar (back, its title, Done) over the Wii Menu's stripes. */
@Composable
private fun PageFrame(pages: Pages, title: String, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    WiiStripes()
    Column(Modifier.fillMaxSize().safeArea().imePadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val below = pages.stack.getOrNull(pages.stack.size - 2)
            if (below != null && below !is Page.Editor) Box(Modifier.align(Alignment.CenterStart)) { RoundButton(Icon.BACK, tr("Back"), pages::back) }
            if (title.isNotEmpty()) Label(title, 17.sp, Wii.textStrong, Modifier.align(Alignment.Center).padding(horizontal = 90.dp).semantics { heading() }, wii = true, lines = 1)
            WiiButton(tr("Done"), pages::done, Modifier.align(Alignment.CenterEnd))
        }
        content()
    }
}

/** A question over everything; a touch beside it is a no. */
@Composable
private fun QuestionView(q: Pages.Question, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(null, null, onClick = onClose))   // beside the panel, not around it: a screen reader would read all of it as one button
        WiiPanel(Modifier.widthIn(max = 420.dp).padding(16.dp).pointerInput(Unit) { detectTapGestures {} }, radius = 22.dp) {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Label(q.title, 16.sp, Wii.textStrong, wii = true, align = TextAlign.Center)
                when (q) {
                    is Pages.Question.Ask -> {
                        if (q.message != null) Label(q.message, 13.sp, Wii.muted, align = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            WiiButton(tr("Cancel"), onClose)
                            WiiButton(q.button, { onClose(); q.onYes() }, kind = ButtonKind.DANGER)
                        }
                    }
                    is Pages.Question.Either -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WiiButton(q.first, { onClose(); q.onFirst() }, kind = ButtonKind.PRIMARY)
                        WiiButton(q.second, { onClose(); q.onSecond() }, kind = ButtonKind.DANGER)
                    }
                    is Pages.Question.Pick -> Choices(260.dp) {
                        for ((id, name) in q.options) Choice(name, id == q.selected, Modifier.selectable(id == q.selected, role = Role.RadioButton) { onClose(); q.onPick(id) })
                    }
                    is Pages.Question.PickSome -> {
                        var picked by remember(q) { mutableStateOf(q.selected) }
                        Choices(210.dp) {
                            for ((id, name) in q.options) Choice(name, id in picked, Modifier.toggleable(id in picked, role = Role.Checkbox) { add ->
                                picked = q.options.map { it.first }.filter { if (it == id) add else it in picked }
                                q.onChange(picked)
                            })
                        }
                        WiiButton(tr("Done"), onClose, kind = ButtonKind.PRIMARY)
                    }
                }
            }
        }
    }
}

@Composable
private fun Choices(height: Dp, rows: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.heightIn(max = height).clip(RoundedCornerShape(14.dp)).background(Color.White).verticalScroll(rememberScrollState()), content = rows)

@Composable
private fun Choice(name: String, on: Boolean, modifier: Modifier) =
    Row(Modifier.fillMaxWidth().then(modifier).padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(name, 16.sp, Wii.textStrong, weight = FontWeight.Medium)
        if (on) Sign(Icon.CHECK, 20.dp, Wii.blue)
    }

// A form's pieces: groups of white rows on the stripes, each with a title and a word under it

@Composable
fun Form(content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
    Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 24.dp), Arrangement.spacedBy(20.dp), content = content)
}

@Composable
fun Group(title: String? = null, notes: List<String> = emptyList(), rows: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (title != null) Label(title, 13.sp, Wii.blueText, Modifier.padding(start = 16.dp).semantics { heading() }, wii = true)
    // The rows are white; what shows between them is the line
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Wii.lineSoft), Arrangement.spacedBy(1.dp), content = rows)
    for (note in notes) Label(note, 13.sp, Wii.muted, Modifier.padding(horizontal = 16.dp))
}

@Composable
fun FormRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().background(Color.White).then(modifier).heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 9.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content,
)

@Composable
fun RowLabel(text: String, modifier: Modifier = Modifier, color: Color = Wii.textStrong) = Label(text, 16.sp, color, modifier, FontWeight.Medium)

@Composable
fun ValueRow(name: String, value: String, color: Color = Wii.muted, digits: Boolean = false) = FormRow {
    RowLabel(name)
    Label(value, 15.sp, color, Modifier.weight(1f), align = TextAlign.End, digits = digits)
}

/** A row that opens another page ([chevron]) or does something. */
@Composable
fun ActionRow(name: String, chevron: Boolean = false, color: Color = Wii.textStrong, enabled: Boolean = true, onClick: () -> Unit) =
    FormRow(Modifier.clickable(enabled, role = Role.Button, onClick = onClick)) {
        RowLabel(name, Modifier.weight(1f).alpha(if (enabled) 1f else 0.4f), color)
        if (chevron) Sign(Icon.NEXT, 20.dp, Wii.muted)
    }

@Composable
fun ToggleRow(name: String, on: Boolean, onChange: (Boolean) -> Unit) = FormRow(Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange)) {
    RowLabel(name, Modifier.weight(1f))
    Box(Modifier.size(50.dp, 30.dp).background(if (on) Wii.blue else Wii.line, CircleShape), Alignment.CenterStart) {
        Box(Modifier.offset(x = if (on) 22.dp else 2.dp).shade(CircleShape, Wii.shadow.copy(alpha = 0.25f), 2.dp, 1.dp).size(26.dp).background(Color.White, CircleShape))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PercentRow(name: String, value: Double, range: ClosedFloatingPointRange<Double>, step: Double, onChange: (Double) -> Unit) = FormRow {
    Column(Modifier.weight(1f)) {
        Row {
            RowLabel(name, Modifier.weight(1f))
            Label("${(value * 100).roundToInt()}%", 16.sp, Wii.blueText, digits = true)
        }
        // In whole steps, so that a value is what it says
        val low = (range.start / step).roundToInt()
        val high = (range.endInclusive / step).roundToInt()
        Slider(
            (value / step).roundToInt().toFloat(), { v ->
                val new = v.roundToInt() * step
                if ((new / step).roundToInt() != (value / step).roundToInt()) onChange((new * 100).roundToInt() / 100.0)
            },
            Modifier.fillMaxWidth().semantics { contentDescription = name }, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
            thumb = { Box(Modifier.shade(CircleShape, Wii.shadow.copy(alpha = 0.3f), 3.dp, 1.dp).size(26.dp).background(Color.White, CircleShape).border(1.dp, Wii.lineSoft, CircleShape)) },
            track = {
                val share = ((value - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().heightIn(5.dp, 5.dp).background(Wii.line, CircleShape)) { Box(Modifier.fillMaxWidth(share).heightIn(5.dp, 5.dp).background(Wii.blue, CircleShape)) }
            },
        )
    }
}

/** Which Joy-Cons the phone stands for, side by side, and whether one on its own is held upright. */
@Composable
fun ModeRows(selected: PadMode, onPick: (PadMode) -> Unit) {
    ModeRow(selected.held(upright = false)) { onPick(it.held(selected.upright)) }
    if (selected.side != null) ToggleRow(tr("Upright, with the phone standing up"), selected.upright) { onPick(selected.held(it)) }
}

@Composable
private fun ModeRow(selected: PadMode, onPick: (PadMode) -> Unit) = FormRow {
    Row(Modifier.fillMaxWidth().background(Wii.lineSoft, CircleShape).padding(3.dp)) {
        for (mode in PadMode.choices) {
            val on = mode == selected
            Box(
                Modifier.weight(1f).then(if (on) Modifier.shade(CircleShape, Wii.shadow.copy(alpha = 0.18f), 2.dp, 1.dp).background(Color.White, CircleShape) else Modifier)
                    .clip(CircleShape).selectable(on, role = Role.RadioButton) { onPick(mode) }.padding(vertical = 8.dp),
                Alignment.Center,
            ) { Label(mode.title, 14.sp, if (on) Wii.blueText else Wii.text, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, lines = 1) }
        }
    }
}

/** Opens the few choices over the page. */
@Composable
fun PickRow(pages: Pages, name: String, options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) =
    FormRow(Modifier.clickable(role = Role.Button) { pages.question = Pages.Question.Pick(name, options, selected, onPick) }) {
        RowLabel(name, Modifier.weight(1f))
        Label(options.firstOrNull { it.first == selected }?.second.orEmpty(), 15.sp, Wii.blueText)
        Sign(Icon.NEXT, 20.dp, Wii.muted)
    }

/** Opens the choices, any of which may be on; [options] in the order they are told. */
@Composable
fun PickSomeRow(pages: Pages, name: String, options: List<Pair<String, String>>, selected: List<String>, none: String, onChange: (List<String>) -> Unit) =
    FormRow(Modifier.clickable(role = Role.Button) { pages.question = Pages.Question.PickSome(name, options, selected, onChange) }) {
        RowLabel(name)
        Label(options.filter { it.first in selected }.joinToString(", ") { it.second }.ifEmpty { none }, 15.sp, Wii.blueText, Modifier.weight(1f), align = TextAlign.End)
        Sign(Icon.NEXT, 20.dp, Wii.muted)
    }

@Composable
fun FieldRow(name: String, value: String, hint: String, onChange: (String) -> Unit) = FormRow {
    RowLabel(name)
    WiiField(value, onChange, hint, Modifier.weight(1f), align = TextAlign.End)
}
