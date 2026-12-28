package io.github.nxnative.pad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.input.RumblePlayer
import io.github.nxnative.pad.link.GameInfo
import io.github.nxnative.pad.link.Wire
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.GameProfile
import io.github.nxnative.pad.model.PadSettings
import io.github.nxnative.pad.model.ProfileScope
import java.text.Collator

/** The gear button's page, over the controller. */
@Composable
fun MenuPage(model: AppModel, pages: Pages) = Form {
    Group("Status") {
        ValueRow("Status", model.statusText, Wii.blueText)
        if (model.gameTitle.isNotEmpty()) ValueRow("Game", model.gameTitle)
        model.playersText?.let { ValueRow("Players", it, if (model.info?.use == GameInfo.Use.UNUSED) Wii.red else Wii.muted) }
        model.latencyMs?.let { ValueRow("Latency", "$it ms", digits = true) }
    }
    if (model.sessions.size > 1) Group("Open games", listOf("⇄ beside the menu button switches too. Each game keeps your player and how you hold the phone.")) {
        for (s in model.sessions) FormRow(Modifier.selectable(s.id == model.activeID, role = Role.RadioButton) {
            model.switchTo(s.id)
            pages.close()
        }) {
            TwoLines(s.title, s.player?.let { "${s.macName} · player ${it + 1}" } ?: s.macName, Modifier.weight(1f))
            if (s.id == model.activeID) Sign(Icon.CHECK, 20.dp, Wii.blue)
        }
    }
    Group("Controller", listOfNotNull(model.builtIn?.tip)) {
        ModeRow(model.mode, model::choose)
        (model.scope as? ProfileScope.Game)?.let { game ->
            // The mode stays, even when the game asks for other controllers meanwhile
            ActionRow("Move, resize and change the keys…") { pages.open(Page.Editor(game, model.mode)) }
            ActionRow("This game's profile", chevron = true) { pages.open(Page.Profile(game, playing = true)) }
        }
        ActionRow("Test motion and vibration", chevron = true) { pages.open(Page.Motion(model.scope)) }
        ActionRow("Settings", chevron = true) { pages.open(Page.Settings) }
    }
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        WiiButton(if (model.offline) "Leave test" else "Back to games", {
            pages.close()
            model.leave()
        }, icon = Icon.CANCEL, kind = ButtonKind.DANGER)
    }
}

@Composable
fun SettingsPage(model: AppModel, pages: Pages) = Form {
    Group("Paired Macs", listOf("A paired Mac's games show up and are joined as soon as they open. A Mac pairs once, with the code its game shows: Controllers > Pair Phone…")) {
        for (mac in model.store.macs) FormRow {
            Sign(Icon.MAC, 24.dp, Wii.blue)
            TwoLines(mac.name, if (mac.games.isEmpty()) "No game played yet" else mac.games.take(3).joinToString { it.title }, Modifier.weight(1f))
            Label("Forget", 14.sp, Wii.red, Modifier.clickable(role = Role.Button) {
                pages.question = Pages.Question.Ask("Forget ${mac.name}?", "This phone stops joining its games until it is paired again with a new code.", "Forget") { model.forgetMac(mac.id) }
            })
        }
        if (model.store.macs.isEmpty()) FormRow { Label("No Mac yet.", 16.sp, Wii.muted) }
        ToggleRow("Join open games by themselves", model.profiles.autoJoin, model.profiles::changeAutoJoin)
    }
    Group("Games", listOf("How to hold the phone, the keys, the colors and the vibration, for each game on its own. What follows is for the games without a choice of their own.")) {
        ActionRow("Game profiles", chevron = true) { pages.open(Page.Profiles) }
    }
    ControllerGroups(model, pages, ProfileScope.General)
    Group("About") {
        ValueRow("Protocol", "NXPD ${Wire.VERSION}")
        ValueRow("Port", "${Wire.DEFAULT_PORT}")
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
    Group("Colors") {
        for (theme in PadTheme.all) FormRow(Modifier.selectable(s.theme == theme.id, role = Role.RadioButton) { set({ it.copy(theme = theme.id) }, { it.copy(theme = theme.id) }) }) {
            ThemeSwatch(theme)
            Label(theme.name, 15.sp, Wii.textStrong, Modifier.weight(1f), wii = true)
            if (s.theme == theme.id) Sign(Icon.CHECK, 20.dp, Wii.blue)
        }
    }
    Group("Controller", listOf("Smaller if your thumbs do not reach every control, larger for bigger hands. The controls stay at the lower corners, where the thumbs rest.")) {
        PercentRow("Size", s.scale, 0.8..1.25, 0.05) { v -> set({ it.copy(scale = v) }, { it.copy(scale = v) }) }
    }
    Group("Sticks", listOf("A floating stick starts where your thumb lands. Tap a stick to click it; tap it, then touch it again and hold to keep it clicked.")) {
        PercentRow("Dead zone", s.deadzone, 0.0..0.4, 0.01) { v -> set({ it.copy(deadzone = v) }, { it.copy(deadzone = v) }) }
        ToggleRow("Floating sticks", s.floatingSticks) { on -> set({ it.copy(floatingSticks = on) }, { it.copy(floatingSticks = on) }) }
    }
    Group("Vibration", listOf("Steady buzz is how much of a long buzz stays, such as an engine's. Hits are taps on sudden bumps and crashes.")) {
        ToggleRow("Vibrate on press", s.pressHaptics) { on -> set({ it.copy(pressHaptics = on) }, { it.copy(pressHaptics = on) }) }
        ToggleRow("Game rumble", s.rumble) { on -> set({ it.copy(rumble = on) }, { it.copy(rumble = on) }) }
        if (s.rumble) {
            PercentRow("Rumble strength", s.rumbleStrength, 0.1..1.0, 0.05) { v -> set({ it.copy(rumbleStrength = v) }, { it.copy(rumbleStrength = v) }) }
            PercentRow("Steady buzz", s.tuning.steady, 0.0..1.0, 0.05) { v -> set({ it.copy(tuning = it.tuning.copy(steady = v)) }, { it.copy(steady = v) }) }
            PercentRow("Hits", s.tuning.hits, 0.0..1.0, 0.05) { v -> set({ it.copy(tuning = it.tuning.copy(hits = v)) }, { it.copy(hits = v) }) }
            FormRow { RumbleSamples(model, scope) }
        }
    }
    Group("Motion", listOf("The game reads the phone's movement as the Joy-Cons' motion sensors: aiming, tilting, shaking.")) {
        ToggleRow("Send the phone's gyro", s.motion) { on -> set({ it.copy(motion = on) }, { it.copy(motion = on) }) }
        ActionRow("Test motion and vibration", chevron = true) { pages.open(Page.Motion(scope)) }
    }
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
    Group(notes = listOf("A game that is not here gets its own profile the first time the phone sees it open.")) {
        for ((key, title) in titles.entries.sortedWith(compareBy(Collator.getInstance()) { it.value })) {
            FormRow(Modifier.clickable(role = Role.Button) { pages.open(Page.Profile(ProfileScope.Game(key, title))) }) {
                TwoLines(title, when {
                    model.profiles.isCustomized(key) -> "Changed by you"
                    BuiltInProfile.named(key) == null -> "As the general settings"
                    else -> "NX Pad's profile"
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
    Group("How to hold the phone", listOfNotNull(
        builtIn?.tip,
        builtIn?.players?.let { if (it == 1) "One player." else "1 to $it players on one Mac, each with a phone or another controller." },
        "When the game asks for a pair or for one Joy-Con, NX Pad changes to it, and back.",
    )) {
        ModeRow(mode) { if (here) model.choose(it) else model.profiles.setMode(it, scope) }
        ToggleRow("Follow what the game asks for", s.follow) { on -> model.profiles.set(scope, { it.copy(follow = on) }, { it.copy(follow = on) }) }
        ActionRow("Move, resize and change the keys…") { pages.open(Page.Editor(scope, mode)) }
        if (!playing) ActionRow("Try it without the game") {
            pages.close()
            model.startOffline(scope)
        }
    }
    ControllerGroups(model, pages, scope)
    Group(notes = listOf("What you change here stays with this game only.")) {
        ActionRow("Back to NX Pad's profile for this game", color = Wii.red, enabled = model.profiles.isCustomized(scope.key)) {
            pages.question = Pages.Question.Ask("Undo every change you made to this game's profile?", null, "Undo my changes") {
                model.profiles.reset(scope.key)
                model.applySettings()
            }
        }
    }
}
