package com.ps2gamepad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ps2gamepad.bluetooth.PhoneNameControl
import com.ps2gamepad.ui.controller.ControllerPreview

/**
 * Start screen, PORTRAIT. 3.14.0 (beginner design): the status in plain words with ONE big button
 * (Connect, or Open Controller once connected), how it works in three steps while not connected,
 * the controller preview, and two clear menu rows. Expert options (players 2-4 etc.) are in
 * Settings & help → Advanced, not here.
 */
@Composable
fun SimpleHomeScreen(vm: MainViewModel, actions: AppActions) {
    val bt by vm.bluetoothState.collectAsStateWithLifecycle()
    val perm by vm.permission.collectAsStateWithLifecycle()
    val hid by vm.hidState.collectAsStateWithLifecycle()
    val name by vm.phoneName.collectAsStateWithLifecycle()
    val profile by vm.activeProfile.collectAsStateWithLifecycle()
    vm.bondedHosts.collectAsStateWithLifecycle().value // recompose when the paired list changes
    vm.profiles.collectAsStateWithLifecycle().value // ...or the last connection changes

    val connecting by vm.connectRequested.collectAsStateWithLifecycle()
    val phoneName = name ?: PhoneNameControl.GAMEPAD_NAME
    val trying by vm.connectingTo.collectAsStateWithLifecycle()
    val st = simpleStatus(bt, perm, hid, vm.knownPc, phoneName, started = vm.started, connecting = connecting,
        trying = trying, otherLaptops = (vm.connectCandidates().size - 1).coerceAtLeast(0))
    BackHandler { actions.exit() }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("home")) {
        // soft glow in the status colour behind the status card
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width * 0.5f, size.height * 0.25f)
            drawCircle(Brush.radialGradient(listOf(st.severity.color.copy(alpha = 0.20f), Color.Transparent), center = c, radius = size.height * 0.6f),
                radius = size.height * 0.6f, center = c)
        }
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 20.dp, vertical = 18.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // ---- brand
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Brand.main), contentAlignment = Alignment.Center) {
                    Text("Z", color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp)
                }
                Column {
                    Text("ZORIN", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Text("Your phone is a game controller", color = Brand.TextSoft, fontSize = TextSize.Small)
                }
            }

            // ---- status + the one main button
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Brand.Card)
                    .border(1.5.dp, st.severity.color.copy(alpha = 0.6f), RoundedCornerShape(26.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(16.dp).background(st.severity.color, CircleShape).border(3.dp, st.severity.color.copy(alpha = 0.3f), CircleShape))
                    Text(st.title, color = Color.White, fontSize = TextSize.Hero, fontWeight = FontWeight.Black, lineHeight = 34.sp,
                        modifier = Modifier.testTag("homeTitle"))
                }
                Text(st.help, color = Brand.TextSoft, fontSize = TextSize.Body, lineHeight = 24.sp, modifier = Modifier.testTag("homeHelp"))
                if (st.action != SimpleAction.NONE_WAIT) {
                    PrimaryButton(
                        st.actionLabel, Modifier.fillMaxWidth().padding(top = 4.dp),
                        brush = if (st.action == SimpleAction.OPEN_CONTROLLER) Brand.go else Brand.main, tag = "homeAction",
                    ) {
                        when (st.action) {
                            SimpleAction.ALLOW_PERMISSION -> actions.requestPermissions()
                            SimpleAction.TURN_ON_BLUETOOTH -> actions.enableBluetooth()
                            SimpleAction.RETRY_SETUP -> vm.register()
                            SimpleAction.MAKE_VISIBLE -> { vm.applyPhoneName(); actions.makeDiscoverable() }
                            SimpleAction.CONNECT_PC -> vm.connectKnownPc()
                            // no PC known (none yet, or several paired): let the user pick one
                            SimpleAction.CONNECT -> if (vm.knownPc == null) vm.navigate(Screen.LAPTOPS) else vm.connectNow()
                            SimpleAction.OPEN_CONTROLLER -> vm.openController()
                            SimpleAction.NONE_WAIT -> Unit
                        }
                    }
                }
                if (st.action != SimpleAction.ALLOW_PERMISSION && st.action != SimpleAction.TURN_ON_BLUETOOTH && st.action != SimpleAction.NONE_WAIT || hid.isConnected) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { vm.navigate(Screen.LAPTOPS) }
                            .padding(vertical = 10.dp, horizontal = 4.dp).testTag("homePairNew"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(PAIR_NEW_LINK, color = Brand.Link, fontSize = TextSize.Body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Chevron(color = Brand.Link)
                    }
                }
                Hint("On your PC this phone is called \"$phoneName\".", tag = "homeName")
            }

            // ---- how it works, while not connected
            if (!hid.isConnected) HowItWorks()

            // ---- the controller, and the two places to go from here
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.Card)
                    .clickable { vm.navigate(Screen.CUSTOMIZE) }.padding(16.dp).testTag("homePreview"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your controller", color = Brand.Text, fontSize = TextSize.Heading, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                    Text(profile.name, color = Brand.TextSoft, fontSize = TextSize.Small, maxLines = 1)
                }
                ControllerPreview(vm.input, profile, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)))
            }
            MenuRow("Change how it looks", "Button size, colours, joystick sensitivity", "homeCustomize", Brand.Green) { vm.navigate(Screen.CUSTOMIZE) }
            MenuRow("Settings & help", "My layouts, test my buttons, advanced settings", "homeMore", Brand.Amber) { vm.navigate(Screen.DASHBOARD) }
        }
    }
}

/** The link under the main button (also used by tests). */
const val PAIR_NEW_LINK = "Change PC or add a new one"

/** Three numbered steps, so a first-time user knows what to do. */
@Composable
private fun HowItWorks() {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brand.Card).padding(18.dp).testTag("homeSteps"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("How it works", color = Brand.Text, fontSize = TextSize.Heading, fontWeight = FontWeight.ExtraBold)
        Step(1, "Turn on Bluetooth on your PC.")
        Step(2, "Tap Connect and choose your PC. The first time, confirm the code on both screens.")
        Step(3, "Tap Open Controller and play. Keep this app open while you play.")
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).background(Brand.main, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
        }
        Text(text, color = Brand.TextSoft, fontSize = TextSize.Body, lineHeight = 23.sp, modifier = Modifier.weight(1f))
    }
}
