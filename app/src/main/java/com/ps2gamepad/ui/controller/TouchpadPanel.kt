package com.ps2gamepad.ui.controller

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ps2gamepad.link.LinkState
import com.ps2gamepad.ui.MainViewModel
import com.ps2gamepad.ui.Palette
import kotlin.math.abs

/** 3.12.0: Windows virtual-key codes ZORIN can press on the PC, with the names shown on the phone. */
object PcKeys {
    const val ESC = 0x1B; const val TAB = 0x09; const val ENTER = 0x0D; const val SPACE = 0x20; const val BACKSPACE = 0x08
    const val SHIFT = 0x10; const val CTRL = 0x11; const val ALT = 0x12
    const val LEFT = 0x25; const val UP = 0x26; const val RIGHT = 0x27; const val DOWN = 0x28

    private val NAMES = linkedMapOf(
        ESC to "Esc", TAB to "Tab", ENTER to "Enter", SPACE to "Space", BACKSPACE to "⌫",
        SHIFT to "Shift", CTRL to "Ctrl", ALT to "Alt",
        UP to "↑", DOWN to "↓", LEFT to "←", RIGHT to "→",
    )

    /** Keys offered for key buttons in the layout editor (games: menus, use, reload, map, items). */
    val FOR_BUTTONS: List<Int> = listOf(ESC, TAB, ENTER, SPACE, SHIFT, CTRL, ALT) +
        "QERFGMI".map { it.code } + "1234".map { it.code } + listOf(0x74 /* F5 */, 0x78 /* F9 */)

    fun nameOf(vk: Int): String = NAMES[vk] ?: when (vk) {
        in 0x30..0x39, in 0x41..0x5A -> vk.toChar().toString()
        in 0x70..0x7B -> "F${vk - 0x6F}"
        else -> "Key $vk"
    }
}

/**
 * 3.12.0 mouse & keyboard for the PC (needs the PC link over Wi-Fi and ZorinBridge). The big area is a touchpad:
 *  - one finger moves the mouse; a quick tap = left click;
 *  - a quick two-finger tap = right click; two fingers up/down = scroll.
 * Below: mouse buttons to hold, common keys, and a box to type text. Everything is released when it closes.
 */
@Composable
internal fun TouchpadPanel(vm: MainViewModel, link: LinkState, onClose: () -> Unit) {
    val density = LocalDensity.current.density
    var speed by remember { mutableStateOf(1.6f) }
    var text by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(Color(0xF20D0F13))
            // the panel takes every touch: nothing behind it is pressed
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(10.dp).testTag("touchpadPanel"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mouse & keyboard", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                if (link.connected) "PC: ${link.pcName ?: link.pcAddress ?: "ZorinBridge"}" + if (link.pingMs >= 0) " · ping ${link.pingMs} ms" else ""
                else "Needs the PC link over Wi-Fi: ☰ → Settings → PC link over Wi-Fi (ZorinBridge open on the PC)",
                color = if (link.connected) Palette.Good else Palette.Warn, fontSize = 11.sp, modifier = Modifier.weight(1f).testTag("touchpadStatus"),
            )
            PadChip("Speed ${"%.1f".format(speed)}×", "touchpad_speed") { speed = if (speed >= 3f) 0.8f else speed + 0.4f }
            PadChip("Close", "touchpad_close") { onClose() }
        }
        // the touchpad
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(Color(0xFF1A1D24), RoundedCornerShape(14.dp))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                .pointerInput(speed) {
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false)
                        val startTime = first.uptimeMillis
                        var maxFingers = 1
                        var travel = 0f
                        var restX = 0f; var restY = 0f; var restWheel = 0f
                        var endTime = startTime
                        while (true) {
                            val ev = awaitPointerEvent()
                            val down = ev.changes.filter { it.pressed }
                            maxFingers = maxOf(maxFingers, down.size)
                            if (down.size == 1) {
                                val c = down[0]
                                val dx = (c.position.x - c.previousPosition.x) / density
                                val dy = (c.position.y - c.previousPosition.y) / density
                                travel += abs(dx) + abs(dy)
                                restX += dx * speed; restY += dy * speed
                                val mx = restX.toInt(); val my = restY.toInt()
                                if (mx != 0 || my != 0) { vm.moveMouse(mx, my); restX -= mx; restY -= my }
                            } else if (down.size >= 2) {
                                val dy = down.map { (it.position.y - it.previousPosition.y) / density }.average().toFloat()
                                travel += abs(dy)
                                restWheel -= dy / SCROLL_DP_PER_STEP // fingers up = scroll up, like a laptop touchpad
                                val steps = restWheel.toInt()
                                if (steps != 0) { vm.moveMouse(0, 0, steps); restWheel -= steps }
                            }
                            ev.changes.forEach { it.consume() }
                            endTime = ev.changes.maxOf { it.uptimeMillis }
                            if (down.isEmpty()) break
                        }
                        if (travel < TAP_SLOP_DP && endTime - startTime < TAP_MS) vm.clickMouse(if (maxFingers >= 2) MOUSE_RIGHT else MOUSE_LEFT)
                    }
                }
                .testTag("touchpad"),
            contentAlignment = Alignment.Center,
        ) {
            Text("Touchpad: 1 finger = move · tap = click · 2-finger tap = right click · 2 fingers up/down = scroll",
                color = Color(0x66FFFFFF), fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            HoldChip("Left", "mouse_left") { vm.setMouseButtons(if (it) MOUSE_LEFT else 0) }
            HoldChip("Right", "mouse_right") { vm.setMouseButtons(if (it) MOUSE_RIGHT else 0) }
            for (vk in listOf(PcKeys.ESC, PcKeys.TAB, PcKeys.ENTER, PcKeys.SPACE, PcKeys.BACKSPACE, PcKeys.UP, PcKeys.DOWN, PcKeys.LEFT, PcKeys.RIGHT)) {
                PadChip(PcKeys.nameOf(vk), "key_$vk") { vm.tapPcKey(vk) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text, onValueChange = { text = it.take(200) }, singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                cursorBrush = SolidColor(Palette.Info),
                modifier = Modifier.weight(1f).height(32.dp).background(Color(0xFF2A2F3A), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 7.dp).testTag("typeField"),
                decorationBox = { inner ->
                    Box { if (text.isEmpty()) Text("Type text for the PC (chat, names, search)…", color = Color(0xFF7D8494), fontSize = 13.sp); inner() }
                },
            )
            PadChip("Send", "typeSend") { vm.sendPcText(text); text = "" }
            PadChip("Send + Enter", "typeSendEnter") { vm.sendPcText(text); text = ""; vm.tapPcKey(PcKeys.ENTER) }
        }
    }
}

private const val MOUSE_LEFT = 1
private const val MOUSE_RIGHT = 2
private const val TAP_SLOP_DP = 12f
private const val TAP_MS = 250L
private const val SCROLL_DP_PER_STEP = 28f

@Composable
private fun PadChip(text: String, tag: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(Color(0xFF2A2F3A), RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp).testTag(tag),
    )
}

/** A chip that is held down (mouse buttons for dragging). */
@Composable
private fun HoldChip(text: String, tag: String, onHold: (Boolean) -> Unit) {
    var held by remember { mutableStateOf(false) }
    Text(
        text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.width(64.dp).background(if (held) Palette.Info else Color(0xFF3A3F4C), RoundedCornerShape(8.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    held = true; onHold(true)
                    while (true) { val ev = awaitPointerEvent(); if (ev.changes.none { it.pressed }) break }
                    held = false; onHold(false)
                }
            }
            .padding(vertical = 6.dp).testTag(tag),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}
