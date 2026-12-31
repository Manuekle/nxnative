package io.github.nxnative.pad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.input.RumblePlayer
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.GameProfile
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.PadSettings
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.ProfileStore
import io.github.nxnative.pad.model.ProfileUse
import io.github.nxnative.pad.model.tr
import java.text.Collator

/** The gear button's page, over the controller. */
@Composable
fun MenuPage(model: AppModel, pages: Pages) = Form {
    (model.scope as? ProfileScope.Game)?.let { game ->
        Group(tr("Controller for this game"), listOfNotNull(model.builtIn?.tip.takeIf { model.profiles.use(game.key) == ProfileUse.GAME })) {
            // The mode stays, even when the game asks for other controllers meanwhile
            ControllerChoiceRows(model, pages, game, model.mode)
        }
    }
    Group(tr("Status")) {
        ValueRow(tr("Status"), model.statusText, Wii.blueText)
        if (model.gameTitle.isNotEmpty()) ValueRow(tr("Game"), model.gameTitle)
        model.playersText?.let { ValueRow(tr("Players"), it, if (model.info?.use == GameInfo.Use.UNUSED) Wii.red else Wii.muted) }
        model.latencyMs?.let { ValueRow(tr("Latency"), "$it ms", digits = true) }
    }
    if (model.sessions.size > 1) Group(tr("Open games"), listOf(tr("⇄ beside the menu button switches too. Each game keeps your player and how you hold the phone."))) {
        for (s in model.sessions) FormRow(Modifier.selectable(s.id == model.activeID, role = Role.RadioButton) {
            model.switchTo(s.id)
            pages.close()
        }) {
            TwoLines(s.title, s.player?.let { tr("%@ · player %lld", s.macName, it + 1) } ?: s.macName, Modifier.weight(1f))
            if (s.id == model.activeID) Sign(Icon.CHECK, 20.dp, Wii.blue)
        }
    }
    Group(tr("How to hold the phone")) {
        ModeRows(model.mode, model::choose)
        (model.scope as? ProfileScope.Game)?.let { ActionRow(tr("More for this game"), chevron = true) { pages.open(Page.Profile(it, playing = true)) } }
        ActionRow(tr("Test motion and vibration"), chevron = true) { pages.open(Page.Motion(model.scope)) }
        ActionRow(tr("Settings"), chevron = true) { pages.open(Page.Settings) }
    }
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        WiiButton(if (model.offline) tr("Leave test") else tr("Back to games"), {
            pages.close()
            model.leave()
        }, icon = Icon.CANCEL, kind = ButtonKind.DANGER)
    }
}

@Composable
fun SettingsPage(model: AppModel, pages: Pages) = Form {
    Group(tr("Paired Macs"), listOf(tr("A paired Mac's games show up and are joined as soon as they open. A Mac pairs once, with the code its game shows: Controllers > Pair Phone…"))) {
        for (mac in model.store.macs) FormRow {
            Sign(Icon.MAC, 24.dp, Wii.blue)
            TwoLines(mac.name, if (mac.games.isEmpty()) tr("No game played yet") else mac.games.take(3).joinToString { it.title }, Modifier.weight(1f))
            Label(tr("Forget"), 14.sp, Wii.red, Modifier.clickable(role = Role.Button) {
                pages.question = Pages.Question.Ask(tr("Forget %@?", mac.name), tr("This phone stops joining its games until it is paired again with a new code."), tr("Forget")) { model.forgetMac(mac.id) }
            })
        }
        if (model.store.macs.isEmpty()) FormRow { Label(tr("No Mac yet."), 16.sp, Wii.muted) }
        ToggleRow(tr("Join open games by themselves"), model.profiles.autoJoin, model.profiles::changeAutoJoin)
    }
    Group(tr("Games"), listOf(tr("Each game has its controller: NX Pad's for it, the default one or your own. What follows is the default one."))) {
        ActionRow(tr("Game profiles"), chevron = true) { pages.open(Page.Profiles) }
    }
    ControllerGroups(model, pages, ProfileScope.General)
    Group(tr("About")) {
        ValueRow(tr("Version"), model.updates.version)
        if (model.updates.published) ActionRow(model.updates.release?.let { tr("Update to NX Pad %@", it.version) } ?: tr("Look for updates"), color = Wii.blueText) { model.updates.look(asks = true) }
        ValueRow(tr("Protocol"), "NXPD ${Wire.VERSION}")
        ValueRow(tr("Port"), "${Wire.DEFAULT_PORT}")
    }
}

@Composable
private fun TwoLines(title: String, detail: String, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(2.dp)) {
    Label(title, 15.sp, Wii.textStrong, wii = true)
    Label(detail, 12.sp, Wii.muted, lines = 1)
}

/** The settings a controller plays with, for every game or for one: colours, size, sticks, vibration, motion. */
@Composable
fun ControllerGroups(model: AppModel, pages: Pages, scope: ProfileScope) {
    val s = model.profiles.settings(scope)
    fun set(general: (PadSettings) -> PadSettings, game: (GameProfile) -> GameProfile) {
        model.profiles.set(scope, general, game)
        model.applySettings()
    }
    Group(tr("Colors")) {
        for (theme in PadTheme.all) FormRow(Modifier.selectable(s.theme == theme.id, role = Role.RadioButton) { set({ it.copy(theme = theme.id) }, { it.copy(theme = theme.id) }) }) {
            ThemeSwatch(theme)
            Label(theme.name, 15.sp, Wii.textStrong, Modifier.weight(1f), wii = true)
            if (s.theme == theme.id) Sign(Icon.CHECK, 20.dp, Wii.blue)
        }
    }
    Group(tr("Controller"), listOf(tr("Smaller if your thumbs do not reach every control, larger for bigger hands. The controls stay at the lower corners, where the thumbs rest."))) {
        PercentRow(tr("Size"), s.scale, 0.8..1.25, 0.05) { v -> set({ it.copy(scale = v) }, { it.copy(scale = v) }) }
    }
    Group(tr("Sticks"), listOf(tr("A floating stick starts where your thumb lands. Tap a stick to click it; tap it, then touch it again and hold to keep it clicked."))) {
        PercentRow(tr("Dead zone"), s.deadzone, 0.0..0.4, 0.01) { v -> set({ it.copy(deadzone = v) }, { it.copy(deadzone = v) }) }
        ToggleRow(tr("Floating sticks"), s.floatingSticks) { on -> set({ it.copy(floatingSticks = on) }, { it.copy(floatingSticks = on) }) }
    }
    Group(tr("Vibration"), listOf(tr("Steady buzz is how much of a long buzz stays, such as an engine's. Hits are taps on sudden bumps and crashes."))) {
        ToggleRow(tr("Vibrate on press"), s.pressHaptics) { on -> set({ it.copy(pressHaptics = on) }, { it.copy(pressHaptics = on) }) }
        ToggleRow(tr("Game rumble"), s.rumble) { on -> set({ it.copy(rumble = on) }, { it.copy(rumble = on) }) }
        if (s.rumble) {
            PercentRow(tr("Rumble strength"), s.rumbleStrength, 0.1..1.0, 0.05) { v -> set({ it.copy(rumbleStrength = v) }, { it.copy(rumbleStrength = v) }) }
            PercentRow(tr("Steady buzz"), s.tuning.steady, 0.0..1.0, 0.05) { v -> set({ it.copy(tuning = it.tuning.copy(steady = v)) }, { it.copy(steady = v) }) }
            PercentRow(tr("Hits"), s.tuning.hits, 0.0..1.0, 0.05) { v -> set({ it.copy(tuning = it.tuning.copy(hits = v)) }, { it.copy(hits = v) }) }
            FormRow { RumbleSamples(model, scope) }
        }
    }
    Group(tr("Motion"), listOf(tr("The game reads the phone's movement as the Joy-Cons' motion sensors: aiming, tilting, shaking.")) + noGyroNote(model)) {
        ToggleRow(tr("Send the phone's gyro"), s.motion) { on -> set({ it.copy(motion = on) }, { it.copy(motion = on) }) }
        ActionRow(tr("Test motion and vibration"), chevron = true) { pages.open(Page.Motion(scope)) }
    }
}

/** What a phone without a gyroscope cannot do, said where motion is chosen. */
fun noGyroNote(model: AppModel) = when {
    !model.motion.isAvailable || model.motion.hasGyro -> emptyList()
    model.motion.hasCompass -> listOf(tr("This phone has no gyroscope. Tilting and shaking work, and aiming to the sides goes by the compass: a little late, and not near a magnet or a speaker."))
    else -> listOf(tr("This phone has no gyroscope. Tilting and shaking work, but aiming to the sides does not."))
}

/** Four buzzes to feel the vibration settings with. */
@Composable
fun RumbleSamples(model: AppModel, scope: ProfileScope) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
    for (sample in RumblePlayer.Sample.entries) WiiButton(sample.title, { model.testRumble(sample, scope) }, enabled = model.canRumble)
}

/** The games the phone knows: the ones it has seen, and the ones it comes with a profile for. */
@Composable
fun ProfileListPage(model: AppModel, pages: Pages) = Form {
    val titles = mutableMapOf<String, String>()
    for (g in BuiltInProfile.all) titles[g.id] = g.title
    for ((key, p) in model.profiles.games) titles[key] = p.title ?: titles[key] ?: key
    for (mac in model.store.macs) for (g in mac.games) titles[g.id] = g.title
    Group(notes = listOf(tr("A game that is not here gets its own profile the first time the phone sees it open."))) {
        for ((key, title) in titles.entries.sortedWith(compareBy(Collator.getInstance()) { it.value })) {
            FormRow(Modifier.clickable(role = Role.Button) { pages.open(Page.Profile(ProfileScope.Game(key, title))) }) {
                TwoLines(title, when (model.profiles.use(key)) {
                    ProfileUse.STANDARD -> tr("Default controller")
                    ProfileUse.GAME -> tr("NX Pad's profile")
                    ProfileUse.CUSTOM -> tr("Your own controller")
                }, Modifier.weight(1f))
                Sign(Icon.NEXT, 20.dp, Wii.muted)
            }
        }
    }
}

/** One game's profile. */
@Composable
fun GameProfilePage(model: AppModel, pages: Pages, scope: ProfileScope.Game, playing: Boolean) = Form {
    val s = model.profiles.settings(scope)
    val builtIn = BuiltInProfile.named(scope.key)
    val here = model.scope == scope
    val mode = if (here && playing) model.mode else s.mode
    val use = model.profiles.use(scope.key)
    Group(tr("Controller for this game"), listOf(tr("What you change is kept in your own controller, for this game only. The other two stay as they are."))) {
        ControllerChoiceRows(model, pages, scope, mode)
        if (!playing) ActionRow(tr("Try it without the game")) {
            pages.close()
            model.startOffline(scope)
        }
    }
    Group(tr("How to hold the phone"), listOfNotNull(
        builtIn?.tip.takeIf { use == ProfileUse.GAME },
        builtIn?.players?.let { if (it == 1) tr("One player.") else tr("1 to %lld players on one Mac, each with a phone or another controller.", it) },
    )) {
        ModeRows(mode) { if (here) model.choose(it) else model.profiles.setMode(it, scope) }
        ToggleRow(tr("Change by itself when the game asks"), s.follow) { on -> model.profiles.set(scope, { it.copy(follow = on) }, { it.copy(follow = on) }) }
    }
    if (use == ProfileUse.CUSTOM) {
        ControllerGroups(model, pages, scope)
        Group {
            ActionRow(tr("Delete my controller for this game"), color = Wii.red) {
                pages.question = Pages.Question.Ask(tr("Delete your own controller for this game?"), null, tr("Delete it")) {
                    model.profiles.deleteOwn(scope)
                    model.refreshMode(scope)
                }
            }
        }
    } else Label(tr("Pick Custom to change the colors, the size, the sticks and the vibration for this game too."), 13.sp, Wii.muted, Modifier.padding(horizontal = 16.dp))
}

/** The controllers there are for a game: NX Pad's for it, the default one and the player's own. */
class ControllerChoice(val use: ProfileUse, val title: String, val detail: String, val icon: Icon) {
    companion object {
        fun all(scope: ProfileScope.Game, profiles: ProfileStore) = listOfNotNull(
            ControllerChoice(ProfileUse.GAME, scope.title, tr("Made for this game: each button says what it does"), Icon.STAR).takeIf { BuiltInProfile.named(scope.key) != null },
            ControllerChoice(ProfileUse.STANDARD, tr("Default"), tr("The plain controller, as in Settings"), Icon.GAMEPAD),
            ControllerChoice(ProfileUse.CUSTOM, tr("Custom"), if (profiles.hasOwn(scope.key)) tr("Yours for this game") else tr("Make your own: move and change any button"), Icon.SLIDERS),
        )
    }
}

/** The player's own controller, made from the one the game is played with now, and open to change. */
private fun startOwn(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) {
    model.profiles.startOwn(model.profiles.use(scope.key), scope)
    model.refreshMode(scope)
    pages.open(Page.Editor(scope, mode))
}

/**
 * Rows of a form: which controller the game is played with, and a way to change it. What is changed is the player's own controller,
 * started from the one picked. [mode]: how the phone is held now, the side the editor opens on.
 */
@Composable
fun ControllerChoiceRows(model: AppModel, pages: Pages, scope: ProfileScope.Game, mode: PadMode) {
    val use = model.profiles.use(scope.key)
    val mine = model.profiles.hasOwn(scope.key)
    for (choice in ControllerChoice.all(scope, model.profiles)) FormRow(Modifier.selectable(use == choice.use, role = Role.RadioButton) {
        if (choice.use == ProfileUse.CUSTOM && !mine) startOwn(model, pages, scope, mode) else model.pick(choice.use, scope)
    }) {
        Sign(choice.icon, 24.dp, if (use == choice.use) Wii.blue else Wii.muted)
        TwoLines(choice.title, choice.detail, Modifier.weight(1f))
        if (use == choice.use) Sign(Icon.CHECK, 20.dp, Wii.blue)
    }
    ActionRow(tr("Change the buttons…"), color = Wii.blueText) {
        if (use == ProfileUse.CUSTOM) pages.open(Page.Editor(scope, mode))
        else if (!mine) startOwn(model, pages, scope, mode)
        else pages.question = Pages.Question.Either(tr("You already have your own controller for this game."), tr("Change mine"), {
            model.pick(ProfileUse.CUSTOM, scope)
            pages.open(Page.Editor(scope, mode))
        }, tr("Start again from this one"), { startOwn(model, pages, scope, mode) })
    }
}

/** The first time a phone joins a game: which controller to play it with. Closed without a pick, what it plays with stays. */
@Composable
fun ProfileChooser(model: AppModel, pages: Pages, scope: ProfileScope.Game) = Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
    BackHandler { model.pick(null, scope) }
    WiiStripes()
    val now = model.profiles.use(scope.key)
    Column(Modifier.fillMaxSize().safeArea().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Label(scope.title, 13.sp, Wii.blueText, wii = true, lines = 1)
        Heading(tr("Which controller do you want?"), 20.sp)
        val choices = ControllerChoice.all(scope, model.profiles)
        @Composable
        fun Card(choice: ControllerChoice, modifier: Modifier) = Pressable({
            if (choice.use == ProfileUse.CUSTOM) startOwn(model, pages, scope, model.mode) else model.pick(choice.use, scope)
        }, modifier) { pressed ->
            Column(Modifier.wiiChannel(selected = pressed || choice.use == now).padding(14.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Sign(choice.icon, 32.dp, Wii.blue)
                Label(choice.title, 16.sp, Wii.textStrong, wii = true, lines = 2, align = TextAlign.Center)
                Label(choice.detail, 12.sp, Wii.muted, lines = 4, align = TextAlign.Center)
            }
        }
        if (model.upright) for (choice in choices) Card(choice, Modifier.fillMaxWidth())
        else Row(Modifier.weight(1f, fill = false).height(IntrinsicSize.Min), Arrangement.spacedBy(14.dp)) {
            for (choice in choices) Card(choice, Modifier.widthIn(max = 230.dp).weight(1f).fillMaxHeight())
        }
        Label(tr("You can change it whenever you want with the gear on the controller."), 12.sp, Wii.muted, align = TextAlign.Center)
    }
}
