package com.ps2gamepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ps2gamepad.model.RegistrationState
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * "Settings & help" (was "More"). 3.14.0: a plain status, one row per place to go with a line saying what it
 * is for, and the expert screens folded away under Advanced. Everything shown is real state.
 */
@Composable
fun DashboardScreen(vm: MainViewModel, @Suppress("UNUSED_PARAMETER") actions: AppActions) {
    val hid by vm.hidState.collectAsStateWithLifecycle()
    val profile by vm.activeProfile.collectAsStateWithLifecycle()
    val store by vm.profiles.collectAsStateWithLifecycle()
    val since by vm.connectedSince.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()

    // Ticks once per second only for the connection timer and battery; nothing else recomposes.
    var now by remember { mutableLongStateOf(vm.uptimeNow()) }
    var battery by remember { mutableStateOf(vm.batteryPercent()) }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            now = vm.uptimeNow()
            if (n++ % 30 == 0) battery = vm.batteryPercent()
            delay(1000)
        }
    }

    ScreenFrame("Settings & help", onBack = { vm.navigate(Screen.HOME) }) {
        // phone: one column; wide screen (tablet, landscape): status on the left, the menu on the right
        TwoPane(Modifier.fillMaxSize().testTag("dashboard"), first = {
            Card {
                InfoLine("Status", hid.connectedHost?.let { "Connected to ${it.displayName}" } ?: "Not connected", hid.isConnected)
                if (since != null) InfoLine("Connected for", formatDuration(now - (since ?: now)))
                InfoLine("Last connected", store.lastConnection?.let {
                    "${it.hostName}, " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.epochMillis))
                } ?: "never")
                InfoLine("Layout in use", profile.name)
                InfoLine("Phone battery", battery?.let { "$it %" } ?: "unknown")
            }
            (hid.registration as? RegistrationState.Failed)?.let {
                Hint("This phone could not start the controller: ${it.reason}.", tag = "dashRegFailed", color = Palette.Bad)
            }
            (hid.connection as? com.ps2gamepad.model.ConnectionState.Error)?.let {
                Hint("Connection problem: ${it.reason}", color = Palette.Bad)
            }
        }, second = {
            MenuRow("Open the controller", "Start playing", "dash_controller", Brand.Green) { vm.openController() }
            MenuRow("Change how it looks", "Button size, colours, joystick sensitivity", "dash_customize", Brand.Blue) { vm.navigate(Screen.CUSTOMIZE) }
            MenuRow("My layouts", "Keep a different button layout for each game", "dash_profiles", Brand.Purple) { vm.navigate(Screen.PROFILES) }
            MenuRow("Test my buttons", "See exactly what the PC receives when you press", "dash_diagnostics", Brand.Amber) { vm.navigate(Screen.DIAGNOSTICS) }

            AdvancedSection(warning = "For experienced users. Changing the player renames this phone, so the PC must add it again.") {
                SectionTitle("Two phones on one PC")
                PlayerPicker(player, enabled = !hid.isConnected) { vm.setPlayer(it) }
                SectionTitle("More tools")
                MenuRow("Joystick calibration", "Check the joysticks and set their centre", "dash_calibration", Brand.Blue) { vm.navigate(Screen.CALIBRATION) }
                MenuRow("Connection details", "Every Bluetooth detail and the log, for fixing problems", "dash_connection", Brand.Blue) { vm.navigate(Screen.CONNECTION) }
                MenuRow("Give my phone its own name back", "ZORIN renames the phone for the PC; this undoes it", "dash_restoreName", Brand.Blue) { vm.restorePhoneName() }
            }
        })
    }
}

/** "Name: value", easy to scan. A green dot when [good]. */
@Composable
private fun InfoLine(name: String, value: String, good: Boolean? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (good != null) Box(Modifier.size(10.dp).background(if (good) Palette.Good else Palette.Warn, CircleShape))
        Text("$name:", color = Brand.TextSoft, fontSize = TextSize.Body)
        Text(value, color = Brand.Text, fontSize = TextSize.Body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
    }
}

/** Two (up to four) phones on one PC: each phone picks its player (P1 keeps the normal names, P2 is "ZORIN P2"). */
@Composable
fun PlayerPicker(player: Int, enabled: Boolean, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("playerPicker")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..com.ps2gamepad.bluetooth.PlayerSlot.MAX) {
                val on = n == player
                Text(
                    "P$n", color = if (on) Color.White else Brand.TextSoft.copy(alpha = if (enabled) 1f else 0.5f),
                    fontSize = TextSize.Body, fontWeight = if (on) FontWeight.Black else FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(if (on) Brand.Blue else Brand.CardHigh)
                        .clickable(enabled = enabled) { onPick(n) }
                        .padding(horizontal = 18.dp, vertical = 10.dp).testTag("player_$n"),
                )
            }
        }
        Hint(
            if (enabled) "Only for a second phone on the same PC: make it P2. One phone? Keep P1." else "Disconnect to change the player.",
            tag = "playerHint",
        )
    }
}
