package com.ps2gamepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ps2gamepad.controller.LayoutEngine
import com.ps2gamepad.model.ControllerBackground
import com.ps2gamepad.model.Stick
import com.ps2gamepad.model.StickSettings
import com.ps2gamepad.model.Appearance
import com.ps2gamepad.model.ControlId
import com.ps2gamepad.ui.controller.ControllerPreview

/**
 * Appearance + analog settings of the active profile. Every change is applied to the profile at
 * once (the preview and the controller use the same state) and saved automatically.
 * Nothing here can change which HID button a control sends.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CustomizeScreen(vm: MainViewModel) {
    val profile by vm.activeProfile.collectAsStateWithLifecycle()
    val a = profile.appearance
    var stickTab by remember { mutableStateOf(Stick.LEFT) }
    var opacityTarget by remember { mutableStateOf(ControlId.CROSS) }

    ScreenFrame("Change how it looks", onBack = { vm.navigate(Screen.HOME) }) {
        TwoPane(Modifier.fillMaxSize(), secondWeight = 1.1f, first = {
                Hint("Layout: ${profile.name}. Changes are saved by themselves.")
                ControllerPreview(
                    vm.input, profile, modifier =
                    Modifier.fillMaxWidth().border(1.dp, Brand.Line, RoundedCornerShape(14.dp)).testTag("preview"),
                )
                PrimaryButton("Move & resize buttons", Modifier.fillMaxWidth(), tag = "customizeEdit") { vm.navigate(Screen.CONTROLLER); vm.setEditMode(true) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Undo all moves", tag = "customizeResetLayout", onClick = vm::resetLayout)
                    SecondaryButton("Undo all looks", tag = "customizeResetLook", onClick = vm::resetAppearance)
                }
            }, second = {
                Card {
                    SectionTitle("Size and visibility")
                    LabeledSlider("Button size", a.buttonScale, 0.6f..1.6f, ::pct, "s_buttonScale") { v -> vm.updateAppearance { it.copy(buttonScale = v) } }
                    LabeledSlider("Joystick size", a.stickScale, 0.6f..1.6f, ::pct, "s_stickScale") { v -> vm.updateAppearance { it.copy(stickScale = v) } }
                    LabeledSlider("Button visibility", a.buttonOpacity, 0.2f..1f, ::pct, "s_buttonOpacity",
                        hint = "Lower = more see-through, so you can see the game behind.") { v -> vm.updateAppearance { it.copy(buttonOpacity = v) } }
                    LabeledSlider("Space between A, B, X, Y", a.buttonSpacing, 0.8f..1.3f, ::pct, "s_spacing") { v -> vm.updateAppearance { it.copy(buttonSpacing = v) } }
                    LabeledSwitch("Show letters on buttons", a.showLabels, "sw_labels") { v -> vm.updateAppearance { it.copy(showLabels = v) } }
                    LabeledSwitch("Vibrate when I press", a.haptics, "sw_haptics") { v -> vm.updateAppearance { it.copy(haptics = v) } }
                }
                Card {
                    SectionTitle("Joysticks")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Stick.entries.forEach { s ->
                            FilterChip(selected = stickTab == s, onClick = { stickTab = s },
                                label = { Text(if (s == Stick.LEFT) "Left joystick" else "Right joystick", fontSize = TextSize.Small, fontWeight = FontWeight.Bold) },
                                modifier = Modifier.testTag("tab_$s"))
                        }
                    }
                    StickSettingsEditor(profile.stick(stickTab)) { f -> vm.updateStick(stickTab, f) }
                }
                AdvancedSection(tag = "customizeAdvanced", warning = "Fine-tuning for experienced players. The normal values work for most games.") {
                    SectionTitle("Joystick fine-tuning (${if (stickTab == Stick.LEFT) "left" else "right"})")
                    StickAdvancedEditor(profile.stick(stickTab)) { f -> vm.updateStick(stickTab, f) }
                    SecondaryButton("Check the joysticks", tag = "customizeCalibrate") { vm.navigate(Screen.CALIBRATION) }
                    SectionTitle("Visibility of single buttons")
                    Hint("On top of \"Button visibility\". Pick a button, then move the slider.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ControlId.editable.forEach { id ->
                            val pctText = (a.opacityOf(id) * 100).toInt()
                            FilterChip(selected = opacityTarget == id, onClick = { opacityTarget = id },
                                label = { Text(if (pctText < 100) "${id.label} $pctText%" else id.label, fontSize = TextSize.Small) },
                                modifier = Modifier.testTag("op_${id.name}"))
                        }
                    }
                    LabeledSlider("${opacityTarget.label} visibility", a.opacityOf(opacityTarget), Appearance.MIN_CONTROL_OPACITY..1f, ::pct, "s_controlOpacity") { v ->
                        vm.setControlOpacity(opacityTarget, v)
                    }
                    SecondaryButton("All buttons fully visible", tag = "customizeAllVisible") { vm.updateAppearance { it.copy(controlOpacity = emptyMap()) } }
                }
            })
    }
}

/** The joystick settings everyone may want: how fast, and how much a small move is ignored. */
@Composable
fun StickSettingsEditor(s: StickSettings, update: ((StickSettings) -> StickSettings) -> Unit) {
    LabeledSlider("Sensitivity", s.sensitivity, 0.5f..2.5f, ::pct, "s_sens",
        hint = "Higher = full speed with a smaller thumb move.") { v -> update { it.copy(sensitivity = v) } }
    LabeledSlider("Ignore small moves", s.deadZone, 0f..0.4f, ::pct, "s_dead",
        hint = "Raise it if the game moves when you do not touch the joystick.") { v -> update { it.copy(deadZone = v) } }
    LabeledSwitch("Joystick follows my thumb", s.floating, "sw_floating",
        hint = "The joystick's centre is wherever your thumb lands.") { v -> update { it.copy(floating = v) } }
}

/** Joystick settings only experienced players change. */
@Composable
fun StickAdvancedEditor(s: StickSettings, update: ((StickSettings) -> StickSettings) -> Unit) {
    LabeledSlider("Full speed at", s.maxRange, 0.5f..1f, ::pct, "s_max",
        hint = "How far you push before the joystick is at full speed.") { v -> update { it.copy(maxRange = v) } }
    LabeledSlider("Response", s.curve, StickSettings.MIN_CURVE..3f,
        { "%.2f".format(it) + if (it > 1.05f) " (fine)" else if (it < 0.95f) " (quick)" else " (even)" }, "s_curve",
        hint = "Fine = slower near the centre for precise aiming. Quick = faster start.") { v -> update { it.copy(curve = v) } }
    LabeledSwitch("Up and down swapped", s.invertY, "sw_invert") { v -> update { it.copy(invertY = v) } }
}
