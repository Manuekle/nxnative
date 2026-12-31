package io.github.nxnative.pad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.nxnative.pad.app.UpdateState
import io.github.nxnative.pad.app.Updates
import io.github.nxnative.pad.model.tr

/** A newer NX Pad: said, downloaded and handed to Android's installer, over whatever shows. */
@Composable
fun UpdateView(updates: Updates) {
    LifecycleStartEffect(updates) {
        updates.onScreen = true
        onStopOrDispose { updates.onScreen = false }
    }
    val state = updates.state
    // A touch beside it does not throw a download away
    OverPanel(updates::close, touchCloses = state !is UpdateState.Loading) {
        @Composable
        fun say(title: String, detail: String?) {
            Label(title, 16.sp, Wii.textStrong, wii = true, align = TextAlign.Center)
            if (detail != null) Label(detail, 13.sp, Wii.muted, align = TextAlign.Center)
        }
        @Composable
        fun buttons(no: String, yes: String? = null, onYes: () -> Unit = {}) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WiiButton(no, updates::close)
            if (yes != null) WiiButton(yes, onYes, kind = ButtonKind.PRIMARY)
        }
        when (state) {
            UpdateState.Idle, UpdateState.Looking -> {
                Busy()
                say(tr("Looking for updates…"), null)
                buttons(tr("Cancel"))
            }
            UpdateState.Current -> {
                say(tr("NX Pad is up to date"), tr("%@ is the latest version.", updates.version))
                buttons(tr("Close"))
            }
            is UpdateState.Found -> {
                say(tr("NX Pad %@ is out", state.release.version), tr("You have %@. The update is %@ MB and keeps your settings and your paired Macs.", updates.version, "%.1f".format(state.release.size / 1e6)))
                buttons(tr("Not now"), tr("Update"), updates::load)
            }
            is UpdateState.Loading -> {
                say(tr("Downloading NX Pad %@…", state.release.version), null)
                val share = updates.share.coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).background(Wii.line, CircleShape).semantics { progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f) }) {
                    Box(Modifier.fillMaxWidth(share).height(6.dp).background(Wii.blue, CircleShape))
                }
                buttons(tr("Cancel"))
            }
            is UpdateState.Ready -> {
                say(tr("NX Pad %@ is ready to install", state.release.version), tr("Android asks you first. If it says NX Pad may not install apps, allow it in the settings it opens and come back."))
                buttons(tr("Not now"), tr("Install"), updates::install)
            }
            is UpdateState.Failed -> {
                say(tr("The update did not work"), state.message)
                buttons(tr("Close"), tr("Try again")) { updates.retry() }
            }
        }
    }
}
