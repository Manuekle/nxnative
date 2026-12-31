package io.github.nxnative.pad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.link.HostBrowser
import io.github.nxnative.pad.model.BuiltInProfile
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.ProfileScope
import io.github.nxnative.pad.model.tr

/**
 * The first screen, as a Wii Menu page: the games on this network and the ones played before as channels on the left, how the phone is
 * held and its colours on the right. A paired Mac's game that opens is joined by itself (AppModel).
 */
@Composable
fun ConnectScreen(model: AppModel, pages: Pages) = Box(Modifier.fillMaxSize()) {
    WiiStripes()
    Column {
        Box(Modifier.fillMaxWidth().shade(androidx.compose.ui.graphics.RectangleShape, Wii.shadow.copy(alpha = 0.08f), 8.dp, 4.dp).background(vertical(Color.White, hex(0xF2F4F6)))) {
            Row(Modifier.fillMaxWidth().safeArea().padding(horizontal = 22.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Label("NX Pad ${model.updates.version}", 15.sp, Wii.muted, Modifier.weight(1f), wii = true, lines = 1)
                WiiButton(tr("Pair a Mac"), model::openPairing, icon = Icon.LINK)
                WiiButton(tr("Settings"), { pages.open(Page.Settings) }, icon = Icon.GEAR)
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(Wii.line))
        }
        Row(Modifier.weight(1f).safeArea().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp)) {
            WiiPanel(Modifier.weight(1f).fillMaxHeight()) { GamesPanel(model, pages) }
            WiiPanel(Modifier.width(330.dp).fillMaxHeight()) { ControllerPanel(model) }
        }
    }
}

@Composable
fun Busy(size: Dp = 22.dp) = CircularProgressIndicator(Modifier.size(size), Wii.blue, 2.5.dp)

@Composable
private fun GamesPanel(model: AppModel, pages: Pages) = Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
    Heading(tr("Games"))
    model.connectNotice?.let {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Sign(Icon.INFO, 17.dp, Wii.blueText)
            Label(it, 13.sp, Wii.blueText, weight = FontWeight.Medium)
        }
    }
    val open = model.browser.hosts
    val problem = model.browser.problem
    val openKeys = open.mapNotNull { h -> h.macID?.let { it to h.gameKey } }.toSet()
    val closed = model.store.macs.flatMap { mac -> mac.games.filter { mac.id to it.id !in openKeys }.map { mac to it } }
    fun profile(key: String, title: String) = pages.open(Page.Profile(ProfileScope.Game(key, title)))
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(6.dp), Arrangement.spacedBy(10.dp)) {
        if (open.isEmpty() && closed.isEmpty()) EmptyState(model, problem) else {
            for (host in open) HostChannel(host, model.isPaired(host), model.session(host) != null, holdText(model, host.gameKey), { model.open(host) }) { profile(host.gameKey, host.displayTitle) }
            if (open.isEmpty()) Row(Modifier.fillMaxWidth().wiiChannel().padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Busy()
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Label(tr("No game open right now"), 14.sp, Wii.textStrong, wii = true)
                    Label(problem ?: tr("Open one on your Mac: NX Pad joins it by itself."), 12.sp, if (problem == null) Wii.muted else Wii.red, weight = if (problem == null) FontWeight.Normal else FontWeight.Medium)
                }
            }
            for ((mac, game) in closed) ClosedGameChannel(game.title, tr("%@ · open it on %@ to play", holdText(model, game.id), mac.name), { profile(game.id, game.title) }) { model.store.removeGame(game.id, mac.id) }
            if (closed.size > 1) Label(tr("Clear closed games"), 13.sp, Wii.blueText, Modifier.clickable(role = Role.Button) {
                for ((mac, game) in closed) model.store.removeGame(game.id, mac.id)
            }.padding(vertical = 4.dp), FontWeight.Medium)
        }
    }
    AddressEntry(model)
}

/** How the phone is held for a game, and how many play it. */
private fun holdText(model: AppModel, key: String): String {
    val hold = model.profiles.settings(key).mode.title
    val players = BuiltInProfile.named(key)?.players ?: return hold
    return if (players == 1) tr("%@ · 1 player", hold) else tr("%@ · 1 to %lld players", hold, players)
}

/** Nothing open and nothing played yet: how it starts. */
@Composable
private fun EmptyState(model: AppModel, problem: String?) = Column(Modifier.fillMaxWidth().wiiChannel().padding(14.dp), Arrangement.spacedBy(10.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Busy()
        Label(tr("Looking for games on this network…"), 15.sp, Wii.textStrong, wii = true)
    }
    val none = model.store.macs.isEmpty()
    Label(if (none) tr("Open a game on your Mac, choose Controllers > Pair Phone… and pair this phone once. Then its games show here and NX Pad joins them by itself.")
          else tr("Open a game on your Mac, on the same Wi-Fi: NX Pad joins it by itself."), 13.sp, Wii.muted)
    if (problem != null) Label(problem, 13.sp, Wii.red, weight = FontWeight.Medium)
    if (none) WiiButton(tr("Pair a Mac"), model::openPairing, icon = Icon.LINK, kind = ButtonKind.PRIMARY)
}

@Composable
private fun AddressEntry(model: AppModel) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    var shown by rememberSaveable { mutableStateOf(false) }
    var bad by rememberSaveable { mutableStateOf(false) }
    val address = model.profiles.lastAddress
    fun connect() { bad = !model.connect(address) }
    if (shown) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        WiiField(address, model.profiles::changeLastAddress, tr("Address (192.168.1.20 or mac.local:48620)"), Modifier.weight(1f), KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), ::connect)
        WiiButton(tr("Connect"), ::connect, kind = ButtonKind.PRIMARY, enabled = address.isNotBlank())
    } else Label(tr("Connect by address…"), 13.sp, Wii.blueText, Modifier.clickable(role = Role.Button) { shown = true }.padding(vertical = 4.dp), FontWeight.Medium)
    if (bad) Label(tr("That address is not valid."), 12.sp, Wii.red, Modifier.padding(start = 16.dp), FontWeight.Medium)
}

/** A game open on this network, as a Wii channel: its name, its Mac, and whether this phone may play it yet. */
@Composable
private fun HostChannel(host: HostBrowser.Host, paired: Boolean, linked: Boolean, detail: String, onClick: () -> Unit, onProfile: () -> Unit) = Pressable(onClick, Modifier.fillMaxWidth()) { pressed ->
    val mac = host.macName ?: host.name
    Row(Modifier.wiiChannel(selected = pressed).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        WiiIconBadge(Icon.GAMEPAD)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(host.displayTitle, 17.sp, Wii.textStrong, wii = true, lines = 1, shrink = 0.75f)
            Label(when {
                host.macID == null -> tr("%@ · update this game to play with NX Pad", mac)
                !paired -> tr("%@ · pair once to play", mac)
                linked -> tr("%@ · linked", detail)
                else -> "$detail · $mac"
            }, 12.sp, if (paired) Wii.muted else Wii.blueText, weight = FontWeight.Medium, lines = 2)
        }
        RoundButton(Icon.SLIDERS, tr("Game profile"), onProfile, plain = true)
        if (paired) Sign(if (linked) Icon.WAVES else Icon.NEXT, 20.dp, Wii.blue) else {
            Sign(Icon.LINK, 17.dp, Wii.blueText)
            Label(tr("Pair now"), 13.sp, Wii.blueText, wii = true, lines = 1)
        }
    }
}

/** A game played before that is not open now: shown grey, and joined by itself when it opens. Taken off the list, it comes back then too. */
@Composable
private fun ClosedGameChannel(title: String, detail: String, onProfile: () -> Unit, onRemove: () -> Unit) = Row(Modifier.fillMaxWidth().alpha(0.85f).wiiChannel().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Box(Modifier.size(38.dp).background(Wii.panel2, CircleShape).border(1.5.dp, Wii.line, CircleShape), Alignment.Center) { Sign(Icon.GAMEPAD, 22.dp, Wii.muted) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Label(title, 16.sp, Wii.muted, wii = true, lines = 1, shrink = 0.75f)
        Label(detail, 12.sp, Wii.muted, lines = 2)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoundButton(Icon.SLIDERS, tr("Game profile"), onProfile, plain = true)
        Pressable(onRemove) { Box(Modifier.size(34.dp), Alignment.Center) { Sign(Icon.CLOSE, 18.dp, Wii.muted, name = tr("Take %@ off the list", title)) } }
    }
}

@Composable
private fun ControllerPanel(model: AppModel) = Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
    val general = model.profiles.general
    val theme = PadTheme.named(general.theme)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Heading(tr("Controller"))
            Label(tr("For games without a profile of their own"), 11.sp, Wii.muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (mode in PadMode.choices) ModeChannel(mode, theme, mode == general.mode.held(upright = false), Modifier.weight(1f)) { model.profiles.setMode(mode, ProfileScope.General) }
        }
        Heading(tr("Colors"), 15.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in PadTheme.all) Pressable({ model.profiles.set(ProfileScope.General, { it.copy(theme = t.id) }, { it }) }, Modifier.semantics { contentDescription = t.name }) {
                Box(Modifier.wiiChannel(selected = theme.id == t.id, radius = 10.dp).padding(5.dp)) { ThemeSwatch(t) }
            }
        }
        Spacer(Modifier.height(1.dp))
    }
    WiiButton(tr("Try the layout offline"), { model.startOffline() }, Modifier.fillMaxWidth(), Icon.TOUCH)
}

/** How the phone is held, as a small Wii channel with the shape of the controller. */
@Composable
private fun ModeChannel(mode: PadMode, theme: PadTheme, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = Pressable(onClick, modifier) { pressed ->
    Column(Modifier.wiiChannel(selected = selected || pressed).padding(horizontal = 6.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.height(58.dp), Alignment.Center) { MiniPad(mode, theme) }
        Label(mode.title, 12.sp, if (selected) Wii.blueText else Wii.textStrong, wii = true, lines = 1, shrink = 0.7f)
    }
}
