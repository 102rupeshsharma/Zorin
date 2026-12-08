package com.ps2gamepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ps2gamepad.model.HostDevice

/**
 * "Choose your PC" (3.5.0, simplified in 3.14.0): every paired PC with its own Connect button, the devices
 * near the phone (search starts by itself) with Pair & connect, and pairing from the PC side. The phone never
 * reconnects to the old PC while you pick or pair another one.
 */
@Composable
fun LaptopsScreen(vm: MainViewModel, actions: AppActions) {
    val hid by vm.hidState.collectAsStateWithLifecycle()
    val bonded by vm.bondedHosts.collectAsStateWithLifecycle()
    val found by vm.searchResults.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val pairing by vm.pairing.collectAsStateWithLifecycle()
    val connecting by vm.connectRequested.collectAsStateWithLifecycle()
    val trying by vm.connectingTo.collectAsStateWithLifecycle()
    val problem by vm.connectProblem.collectAsStateWithLifecycle()
    val forgetInSettings by vm.forgetInSettings.collectAsStateWithLifecycle()
    val laptops = bonded.filter { it.isComputer }
    val pairedAddresses = bonded.map { it.address }.toSet()
    val newOnes = found.filter { it.address !in pairedAddresses }
    val lastUsed = vm.knownPc?.address
    val phoneName = vm.phoneName.value ?: "ZORIN"

    LaunchedEffect(Unit) {
        vm.refreshBondedHosts()
        // 3.13.0: "add a new one" shows the devices nearby straight away (no extra Search tap)
        if (vm.canSearch && !searching && pairing == null) actions.requestScanPermission { vm.startSearch() }
    }
    // A NEW connection made from this screen: back to the start screen ("Connected ✓", Open Controller).
    val connectedAtEntry = remember { hid.connectedHost?.address }
    LaunchedEffect(hid.connectedHost?.address) {
        val now = hid.connectedHost?.address
        if (now != null && now != connectedAtEntry) { vm.stopSearch(); vm.navigate(Screen.HOME) }
    }

    ScreenFrame("Choose your PC", onBack = { vm.stopSearch(); vm.navigate(Screen.HOME) }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                hid.connectedHost?.let { "Connected to ${it.displayName} ✓" }
                    ?: trying?.let { "Connecting to ${it.displayName}…" }
                    ?: if (connecting) "Connecting…" else "Not connected",
                color = if (hid.isConnected) Palette.Good else Brand.TextSoft, fontSize = TextSize.Body, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("laptopsStatus"),
            )

            forgetInSettings?.let { h -> ForgetInSettingsCard(h, actions) }
                ?: problem?.let { h -> NoAnswerCard(h, phoneName, busy = pairing != null, onPairAgain = { vm.pairAgain(h) }, onRetry = { vm.chooseLaptop(h) }) }

            Card {
                SectionTitle("Your PCs")
                if (laptops.isEmpty()) Hint("No PC added yet. Add one below.")
                for (h in laptops) {
                    val isConnected = hid.connectedHost?.address == h.address
                    LaptopRow(
                        h, subtitle = when {
                            isConnected -> "Connected"
                            h.address == lastUsed -> "Used last time"
                            else -> "Added before"
                        },
                        button = if (isConnected) "Connected ✓" else "Connect",
                        enabled = !isConnected,
                        tag = "laptop_${h.address}",
                    ) { vm.chooseLaptop(h) }
                }
            }

            Card {
                SectionTitle("Add a new PC")
                Hint("Keep ZORIN open while you add a PC, so the PC sees a game controller.")
                if (vm.canSearch) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (searching) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Brand.Link)
                            Text("Looking for devices near you…", color = Brand.TextSoft, fontSize = TextSize.Small, modifier = Modifier.weight(1f))
                        } else Box(Modifier.weight(1f))
                        SecondaryButton(if (searching) "Stop searching" else "Search again", tag = "laptopSearch") {
                            if (searching) vm.stopSearch() else actions.requestScanPermission { vm.startSearch() }
                        }
                    }
                    if (!searching && newOnes.isEmpty()) {
                        Hint("Nothing found. Is Bluetooth on on the PC? Then tap Search again.", tag = "laptopNoneFound")
                    }
                    for (h in newOnes) {
                        LaptopRow(
                            h, subtitle = if (h.isComputer) "PC or laptop near you" else "Other device near you",
                            button = if (pairing == h.address) "Adding…" else "Pair & connect",
                            enabled = pairing == null,
                            tag = "found_${h.address}",
                        ) { vm.pairAndConnect(h) }
                    }
                    Hint("Your PC is not in the list? Use the steps below instead.")
                }
            }

            Card {
                SectionTitle("Or add it from the PC")
                NumberedLine(1, "Tap Make this phone visible.")
                NumberedLine(2, "On the PC: Settings → Bluetooth & devices → Add device → Bluetooth.")
                NumberedLine(3, "Choose \"$phoneName\" and confirm the code on both screens.")
                SecondaryButton("Make this phone visible", Modifier.fillMaxWidth(), tag = "laptopVisible") {
                    vm.prepareForNewLaptop(); actions.makeDiscoverable()
                }
            }
        }
    }
}

/**
 * The PC the user picked did not answer. Almost always the pairing is broken on one side: the PC
 * removed ZORIN (or was reset) but the phone still has the old pairing, or the other way round.
 */
@Composable
private fun NoAnswerCard(h: HostDevice, phoneName: String, busy: Boolean, onPairAgain: () -> Unit, onRetry: () -> Unit) {
    WarningCard("noAnswerCard") {
        Text("${h.displayName} did not answer", color = Color.White, fontSize = TextSize.Heading, fontWeight = FontWeight.ExtraBold)
        NumberedLine(1, "On ${h.displayName}: turn on Bluetooth. If \"$phoneName\" is in the Bluetooth list, click it → Remove device.")
        NumberedLine(2, "Still on ${h.displayName}: open Add device → Bluetooth and leave it open.")
        NumberedLine(3, "Tap Pair again below and confirm the code on both screens.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(if (busy) "Pairing…" else "Pair again", Modifier.weight(1f), tag = "pairAgain") { if (!busy) onPairAgain() }
            SecondaryButton("Try again", Modifier.weight(1f), tag = "retryLaptop") { if (!busy) onRetry() }
        }
    }
}

/** This phone did not let the app remove the old pairing: do it in Android's Bluetooth settings. */
@Composable
private fun ForgetInSettingsCard(h: HostDevice, actions: AppActions) {
    WarningCard("forgetCard") {
        Text("Remove the old pairing with ${h.displayName}", color = Color.White, fontSize = TextSize.Heading, fontWeight = FontWeight.ExtraBold)
        Hint("This phone does not let apps do it, so please do it once yourself:", color = Brand.Text)
        NumberedLine(1, "Tap Open Bluetooth settings.")
        NumberedLine(2, "Tap ⚙ (or ⓘ) next to ${h.displayName} → Unpair or Forget.")
        NumberedLine(3, "Come back to ZORIN. It adds ${h.displayName} again and connects by itself.")
        Hint("Do not add the PC in the Bluetooth settings: add it here, so the PC sees a game controller. " +
            "Already added again on the PC? This message goes away once it connects.")
        PrimaryButton("Open Bluetooth settings", Modifier.fillMaxWidth(), tag = "openBtSettings") { actions.openBluetoothSettings() }
    }
}

@Composable
private fun WarningCard(tag: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Brand.Amber.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
            .border(1.5.dp, Brand.Amber.copy(alpha = 0.7f), RoundedCornerShape(20.dp)).padding(16.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/** "1  text": numbered steps read more easily than one long sentence. */
@Composable
fun NumberedLine(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(26.dp).background(Brand.main, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black)
        }
        Text(text, color = Brand.Text, fontSize = TextSize.Body, lineHeight = 23.sp, modifier = Modifier.weight(1f))
    }
}

/** One PC: its name on top, a full-width button below (easy to hit, long names fit). */
@Composable
private fun LaptopRow(h: HostDevice, subtitle: String, button: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Brand.CardHigh).padding(14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(12.dp).background(if (subtitle == "Connected") Palette.Good else Brand.Link, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(h.displayName, color = Brand.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
                Text(subtitle, color = Brand.TextSoft, fontSize = TextSize.Small)
            }
        }
        PrimaryButton(button, Modifier.fillMaxWidth(), enabled = enabled, tag = "${tag}_btn", onClick = onClick)
    }
}
