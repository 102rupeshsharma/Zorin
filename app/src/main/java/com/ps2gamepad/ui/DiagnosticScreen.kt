package com.ps2gamepad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ps2gamepad.bluetooth.HidReportManager
import com.ps2gamepad.model.ControllerButton

/** Phase 2 diagnostic screen: full controller state, link status, measured sender stats, stick tuning. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DiagnosticScreen(vm: MainViewModel) {
    val pad by vm.gamepad.collectAsStateWithLifecycle()
    val pointers by vm.input.activePointers.collectAsStateWithLifecycle()
    val last by vm.input.lastReport.collectAsStateWithLifecycle()
    val hid by vm.hidState.collectAsStateWithLifecycle()
    val bt by vm.bluetoothState.collectAsStateWithLifecycle()
    val perm by vm.permission.collectAsStateWithLifecycle()
    val stats by vm.senderStats.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val perf = remember { PerfSampler() }
    var sample by remember { mutableStateOf(perf.sample()) }
    var battery by remember { mutableStateOf(vm.batteryPercent()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            sample = perf.sample()
            battery = vm.batteryPercent()
        }
    }

    // 3.14.0 "Test my buttons": plain words first; the measurements are under "Technical details".
    ScreenFrame("Test my buttons", onBack = { vm.navigate(Screen.HOME) }) {
    TwoPane(
        Modifier.fillMaxSize(),
        firstWeight = 1.2f,
        first = {
            Card {
                val st = overallStatus(bt, perm, hid)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusDot(st.severity)
                    Text(if (hid.isConnected) "Connected: presses reach the PC" else "Not connected: presses do not reach the PC",
                        color = Brand.Text, fontSize = TextSize.Body, fontWeight = FontWeight.ExtraBold)
                }
                Text("Presses sent to the PC: ${stats.reportsSent}", color = Brand.TextSoft, fontSize = TextSize.Body)
                if (stats.sendFailures > 0) Text("Presses that could not be sent: ${stats.sendFailures}", color = Palette.Warn, fontSize = TextSize.Body)
            }
            Hint("See your presses live: open the controller, tap ☰ (the menu at the top), then Show my presses. " +
                "Below, a button turns green while it is held.")
            PrimaryButton("Open the controller", Modifier.fillMaxWidth(), tag = "diagOpenController") { vm.navigate(Screen.CONTROLLER) }
            Card {
                SectionTitle("Buttons")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ControllerButton.entries.forEach { b -> ButtonLamp("${b.label} · ${b.hidButton}", pad.isPressed(b)) }
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ButtonLamp("Up", pad.dpad.up); ButtonLamp("Down", pad.dpad.down)
                    ButtonLamp("Left", pad.dpad.left); ButtonLamp("Right", pad.dpad.right)
                }
                Text("Left joystick: ${pad.leftX} / ${pad.leftY}     Right joystick: ${pad.rightX} / ${pad.rightY}", color = Brand.TextSoft, fontSize = TextSize.Small)
                Hint("The number after a button's name is the button number the PC sees (for example in an emulator's settings).")
            }
            SecondaryButton("Reset All Inputs", Modifier.fillMaxWidth(), tag = "diagReleaseAll", onClick = vm::releaseAllInputs)
        },
        second = {
            AdvancedSection(title = "Technical details", tag = "diagTechnical", warning = "Measurements for finding problems. You do not need them to play.") {
                Card {
                    StatusRow("Fingers on the screen", pointers.toString(), Severity.IDLE)
                    StatusRow("D-pad", pad.dpad.hat.label + " (hat ${pad.dpad.hat.value})", if (pad.dpad.isNeutral) Severity.IDLE else Severity.GOOD)
                    Text("Last report sent", color = Brand.TextSoft, fontSize = TextSize.Small)
                    Text(last?.let { "01 " + HidReportManager.toHex(it) } ?: "none (no PC connected)", color = Brand.Text, fontFamily = FontFamily.Monospace, fontSize = 15.sp)
                    Text(HidReportManager.describe(pad), color = Brand.TextSoft, fontSize = 14.sp)
                }
                Card {
                    Text("Measured on the phone (sendReport calls)", color = Brand.TextSoft, fontSize = TextSize.Small)
                    StatusRow("Reports sent", stats.reportsSent.toString(), Severity.IDLE)
                    StatusRow("Send failures", stats.sendFailures.toString(), if (stats.sendFailures > 0) Severity.WARN else Severity.IDLE)
                    StatusRow("Rate (last second)", "${stats.reportsPerSecond} /s", Severity.IDLE)
                    StatusRow("Touch -> sendReport, last", if (stats.lastLatencyMs >= 0) "${stats.lastLatencyMs} ms" else "-", Severity.IDLE)
                    StatusRow("Touch -> sendReport, avg", if (stats.avgLatencyMs >= 0) "%.1f ms".format(stats.avgLatencyMs) else "-", Severity.IDLE)
                    Hint("Does not include radio time or Windows processing.")
                }
                Card {
                    Text("Measured on the phone (software)", color = Brand.TextSoft, fontSize = TextSize.Small)
                    val t = vm.input.timing
                    StatusRow("Report generation avg / max", "%.1f / %.1f us (%d reports)".format(t.avgMicros, t.maxMicros, t.count), Severity.IDLE)
                    StatusRow("App CPU (last 2 s)", sample.cpuPercent?.let { "%.1f %% of one core".format(it) } ?: "-", Severity.IDLE)
                    StatusRow("Heap used", "%.1f MB".format(sample.heapMb), Severity.IDLE)
                    session?.let { ses ->
                        StatusRow("Controller session", formatDuration(vm.uptimeNow() - ses.startUptimeMs), Severity.IDLE)
                        StatusRow("Battery during session", if (ses.startBattery != null && battery != null) "${ses.startBattery} % -> $battery %" else "unknown", Severity.IDLE)
                    }
                    ActionButton("Reset counters", outlined = true) { vm.input.timing.reset(); vm.resetSession() }
                    Hint("Report generation = encode + queue for sending. Excludes the radio, Windows and the game.")
                }
            }
            Spacer(Modifier.height(4.dp))
        },
    )
    }
}

@Composable
private fun ButtonLamp(label: String, on: Boolean) {
    Box(
        Modifier.background(if (on) Palette.Good else Brand.CardHigh, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(label, color = if (on) Palette.Background else Brand.Text, fontSize = 14.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold)
    }
    Spacer(Modifier.width(0.dp))
}

/** App CPU % (process CPU time / wall time between samples) and Java heap use. Real measurements. */
class PerfSampler {
    data class Sample(val cpuPercent: Double?, val heapMb: Double)
    private var lastCpu = android.os.Process.getElapsedCpuTime()
    private var lastWall = android.os.SystemClock.elapsedRealtime()

    fun sample(): Sample {
        val cpu = android.os.Process.getElapsedCpuTime()
        val wall = android.os.SystemClock.elapsedRealtime()
        val dWall = wall - lastWall
        val pctCpu = if (dWall > 0 && lastWall > 0) (cpu - lastCpu) * 100.0 / dWall else null
        lastCpu = cpu; lastWall = wall
        val rt = Runtime.getRuntime()
        return Sample(pctCpu, (rt.totalMemory() - rt.freeMemory()) / 1_048_576.0)
    }
}
