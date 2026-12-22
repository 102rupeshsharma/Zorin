package com.ps2gamepad.ui.controller

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import com.ps2gamepad.controller.ControllerInputManager
import com.ps2gamepad.controller.StickMath
import com.ps2gamepad.controller.StickVector
import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.Dpad
import com.ps2gamepad.model.Hat
import com.ps2gamepad.model.Stick
import com.ps2gamepad.model.StickSettings
import com.ps2gamepad.model.ButtonStyle
import com.ps2gamepad.model.ComboStep
import com.ps2gamepad.model.ExtraButton
import com.ps2gamepad.model.FaceLabels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min

/** Look-and-feel shared by all controls (from the active profile's appearance). */
data class ControlStyle(
    val showLabels: Boolean = true,
    val haptics: Boolean = true,
    val faceSpacing: Float = 1f,
    /** False in the layout editor and in previews: the control draws but never touches HID state. */
    val interactive: Boolean = true,
    val buttonStyle: ButtonStyle = ButtonStyle.REAL,
    val faceLabels: FaceLabels = FaceLabels.XBOX,
    /** 3.12.0: press vibration strength ([HapticLevel.SYSTEM] = the phone's key click, as before). */
    val hapticLevel: com.ps2gamepad.model.HapticLevel = com.ps2gamepad.model.HapticLevel.SYSTEM,
    /** 3.12.0: a click sound on every press. */
    val pressSound: Boolean = false,
    /** 3.12.0: turbo presses per second. */
    val turboHz: Int = com.ps2gamepad.model.PlayExtras.DEFAULT_TURBO_HZ,
)

val LocalControlStyle = compositionLocalOf { ControlStyle() }

/** 3.12.0: stronger vibration and the click sound (null = only the phone's own key click). */
val LocalPressFeedback = compositionLocalOf<com.ps2gamepad.feedback.PressFeedback?> { null }

/** 3.12.0: where PC key buttons send their key (source, Windows virtual-key code, down). Null = nowhere. */
val LocalPcKeys = compositionLocalOf<((String, Int, Boolean) -> Unit)?> { null }

/** Haptic tick on press only (never on release: release must never wait for anything). */
@Composable
private fun rememberHaptic(): () -> Unit {
    val view = LocalView.current
    val style = LocalControlStyle.current
    val fb = LocalPressFeedback.current
    return remember(view, style.haptics, style.hapticLevel, style.pressSound, fb) {
        val vibrate: () -> Unit = when {
            !style.haptics -> { {} }
            style.hapticLevel == com.ps2gamepad.model.HapticLevel.SYSTEM || fb == null ->
                { { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) } }
            else -> { { fb.vibrate(style.hapticLevel) } }
        }
        if (style.pressSound && fb != null) { { vibrate(); fb.click() } } else vibrate
    }
}

/** Pointer tracking only when the control is interactive. */
@Composable
private fun Modifier.inputIfInteractive(resetKey: Int, onChange: (List<TrackedPointer>, Long) -> Unit): Modifier =
    if (LocalControlStyle.current.interactive) this.systemGestureExclusion().trackPointers(resetKey, onChange) else this

/** How a key is outlined inside its box. SQUARE and BAR are the user-chosen shapes (3.11.0). */
enum class KeyShape { ROUNDED, PILL, CIRCLE, SQUARE, BAR }

/** The user's shape choice → how it is drawn; null keeps [default]. */
fun com.ps2gamepad.model.ButtonShape?.keyShapeOr(default: KeyShape): KeyShape = when (this) {
    null -> default
    com.ps2gamepad.model.ButtonShape.CIRCLE -> KeyShape.CIRCLE
    com.ps2gamepad.model.ButtonShape.SQUARE -> KeyShape.SQUARE
    com.ps2gamepad.model.ButtonShape.RECTANGLE -> KeyShape.BAR
}

/**
 * The outline of a key of [shape] inside this canvas (the control's box, minus [inset]). The box and the touch
 * area never change; only the outline does:
 *  - CIRCLE: the largest circle; SQUARE: the largest rounded square, centred;
 *  - BAR (rectangle): the full width; in a squarish box it is a wide bar half as tall, so it reads as a rectangle.
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.keyPath(shape: KeyShape, inset: Float): Path {
    val w = size.width - 2 * inset
    val h = size.height - 2 * inset
    return when (shape) {
        KeyShape.CIRCLE -> circlePath(center, size.minDimension / 2 - inset)
        KeyShape.SQUARE -> {
            val s = minOf(w, h)
            roundRectPath(Offset((size.width - s) / 2, (size.height - s) / 2), Size(s, s), s * 0.18f)
        }
        KeyShape.BAR -> {
            val bh = if (w >= h * 1.3f) h else minOf(h, w * 0.5f)
            roundRectPath(Offset(inset, (size.height - bh) / 2), Size(w, bh), bh * 0.3f)
        }
        KeyShape.PILL, KeyShape.ROUNDED -> roundRectPath(Offset(inset, inset), Size(w, h), if (shape == KeyShape.PILL) h / 2 else h * 0.3f)
    }
}

/** Longer own texts get a smaller font so they fit. */
fun fitText(text: String, base: TextUnit): TextUnit = when {
    text.length >= 5 -> base * 0.62f
    text.length == 4 -> base * 0.72f
    text.length == 3 -> base * 0.85f
    else -> base
}

/** Any single digital button: held while at least one of its own fingers is down. */
@Composable
fun DigitalButton(
    button: ControllerButton,
    input: ControllerInputManager,
    resetKey: Int,
    label: String,
    shape: KeyShape,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    /** Which control is pressing (extra buttons use their own id so they combine with the built-in one). */
    source: String = ControllerInputManager.BASE_SOURCE,
    /** 0..3 = face button position (top, right, bottom, left): coloured Y/B/A/X or PlayStation symbol. */
    faceIndex: Int = -1,
    /** Ring colour override (combo buttons). */
    accent: Color? = null,
    /** 3.11.0: the user's own text; replaces the label (and the PlayStation symbol) when set. */
    customLabel: String? = null,
    /** 3.12.0: Normal, Turbo (repeats while held) or Toggle (tap on, tap off). */
    mode: com.ps2gamepad.model.ButtonMode = com.ps2gamepad.model.ButtonMode.NORMAL,
    /** 3.12.0 (L2 / R2 only): also send an analog trigger depth from the finger's height on the button. */
    analogTrigger: Boolean = false,
) {
    var pressed by remember(resetKey) { mutableStateOf(false) }
    // 3.12.0: Toggle keeps the button down after the finger lifts; Turbo repeats it while held
    var latched by remember(resetKey) { mutableStateOf(false) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var lastDepth by remember(resetKey) { mutableIntStateOf(-1) }
    val turboJob = remember(resetKey) { arrayOfNulls<Job>(1) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val style = LocalControlStyle.current
    val skin = LocalSkin.current
    val neu = LocalNeu.current
    val faceColor = if (faceIndex >= 0) FaceColors.color(style.faceLabels, faceIndex) else null
    // REAL keys stay neutral with a coloured symbol, like a physical pad; GLOSSY uses the colour only as
    // a glow while pressed; the other styles colour the ring
    val ringColor = accent ?: faceColor?.takeIf { style.buttonStyle != ButtonStyle.REAL }
    val turbo = mode == com.ps2gamepad.model.ButtonMode.TURBO
    val toggle = mode == com.ps2gamepad.model.ButtonMode.TOGGLE
    val analog = analogTrigger && mode == com.ps2gamepad.model.ButtonMode.NORMAL &&
        (button == ControllerButton.L2 || button == ControllerButton.R2)
    if (turbo || analog) DisposableEffect(resetKey, mode, analog) {
        onDispose {
            turboJob[0]?.cancel()
            if (style.interactive && analog) input.setTriggerFrom(source, button, null)
        }
    }
    Box(
        (if (analog) modifier.onSizeChanged { area = it } else modifier).inputIfInteractive(resetKey) { pointers, t ->
            val now = pointers.isNotEmpty()
            input.reportPointers(if (source == ControllerInputManager.BASE_SOURCE) button.name else source, pointers.size)
            if (analog) {
                // top of the button = light press, bottom = fully pressed; sliding changes it
                val depth = if (!now || area.height <= 0) -1
                    else analogTriggerDepth(pointers.first().position.y / area.height)
                if (depth != lastDepth) {
                    lastDepth = depth
                    input.setTriggerFrom(source, button, depth.takeIf { it >= 0 }, t)
                }
            }
            if (now != pressed) {
                pressed = now
                when {
                    toggle -> if (now) { latched = !latched; input.setButtonFrom(source, button, latched, t) }
                    turbo -> {
                        turboJob[0]?.cancel()
                        if (now) {
                            val half = (500L / style.turboHz.coerceIn(1, 60)).coerceAtLeast(10L)
                            turboJob[0] = scope.launch {
                                try {
                                    while (true) {
                                        input.setButtonFrom(source, button, true); delay(half)
                                        input.setButtonFrom(source, button, false); delay(half)
                                    }
                                } finally { input.setButtonFrom(source, button, false) }
                            }
                        } else input.setButtonFrom(source, button, false, t)
                    }
                    else -> input.setButtonFrom(source, button, now, t)
                }
                if (now) haptic()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = neuDepth(size)
            val inset = d * 0.8f
            neuPath(keyPath(shape, inset), neu, pressed || latched, d, accent = ringColor, style = style.buttonStyle)
            // 3.12.0: a small mark shows the button's mode (T = turbo, dot = toggle, lit while latched)
            if (turbo || toggle) {
                val r = size.minDimension * 0.07f
                val c = Offset(size.width - inset - r * 2.2f, inset + r * 2.2f)
                drawCircle(if (latched || (turbo && pressed)) MODE_COLOR else MODE_COLOR.copy(alpha = 0.45f), radius = r, center = c)
                if (turbo) drawCircle(Color.Black.copy(alpha = 0.5f), radius = r * 0.45f, center = c)
            }
            if (style.showLabels && customLabel == null && faceIndex >= 0 && style.faceLabels == FaceLabels.PLAYSTATION) {
                drawFaceMark(faceIndex, center, size.minDimension / 2 - inset, faceColor!!)
            }
        }
        if (style.showLabels && (customLabel != null || !(faceIndex >= 0 && style.faceLabels == FaceLabels.PLAYSTATION))) {
            val text = customLabel ?: if (faceIndex >= 0) FaceColors.text(style.faceLabels, faceIndex) else label
            // own texts, and any text in a round or square key (e.g. START as a circle), shrink to fit
            val fit = customLabel != null || shape == KeyShape.CIRCLE || shape == KeyShape.SQUARE
            Text(text, color = faceColor ?: if (pressed || latched) skin.labelPressed else skin.label,
                fontSize = if (fit) fitText(text, fontSize) else fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * D-pad as one control: the direction comes from the finger position relative to the centre,
 * so sliding between arrows and diagonals works. Several fingers are combined.
 * 3.19.0: drawn as one cross like a real D-pad ([DpadGeometry]): an arrow in each arm and a dimple in the middle,
 * in the chosen button style. Each arm has its own click effect: only the pressed arm (two for a diagonal) is drawn
 * in the style's pressed look. The touch area is unchanged: the whole square, as before.
 */
@Composable
fun DpadControl(input: ControllerInputManager, resetKey: Int, modifier: Modifier = Modifier) {
    var dpad by remember(resetKey) { mutableStateOf(Dpad.NEUTRAL) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val haptic = rememberHaptic()
    val labels = LocalControlStyle.current.showLabels
    val buttonStyle = LocalControlStyle.current.buttonStyle
    val skin = LocalSkin.current
    val neu = LocalNeu.current
    Canvas(
        modifier
            .onSizeChanged { area = it }
            .inputIfInteractive(resetKey) { pointers, t ->
                val c = Offset(area.width / 2f, area.height / 2f)
                val r = min(area.width, area.height) / 2f
                val next = StickMath.combine(pointers.map { StickMath.dpadFromOffset(it.position.x - c.x, it.position.y - c.y, r) })
                input.reportPointers("DPAD", pointers.size)
                if (next != dpad) {
                    if (next.hat != Hat.NEUTRAL && next.hat != dpad.hat) haptic()
                    dpad = next
                    input.setDpad(next, t)
                }
            }
    ) {
        val s = size.minDimension
        val c = center
        val depth = (s * 0.03f).coerceIn(2f, 8f)
        val h = dpad.hat
        // the four arms: direction from the middle, and whether that direction is pressed right now
        val arms = listOf(
            Offset(0f, -1f) to (h == Hat.UP || h == Hat.UP_LEFT || h == Hat.UP_RIGHT),
            Offset(1f, 0f) to (h == Hat.RIGHT || h == Hat.UP_RIGHT || h == Hat.DOWN_RIGHT),
            Offset(0f, 1f) to (h == Hat.DOWN || h == Hat.DOWN_LEFT || h == Hat.DOWN_RIGHT),
            Offset(-1f, 0f) to (h == Hat.LEFT || h == Hat.UP_LEFT || h == Hat.DOWN_LEFT),
        )
        // 3.19.0: one cross; the pressed arms (their quarter of the cross, cut along the diagonals) get the click effect
        val cross = DpadGeometry.crossPath(c, s)
        val pressed = Path().apply { for ((dir, on) in arms) if (on) addPath(DpadGeometry.wedgePath(c, s, dir)) }
        if (pressed.isEmpty) {
            neuPath(cross, neu, false, depth, style = buttonStyle)
        } else {
            clipPath(pressed, ClipOp.Difference) { neuPath(cross, neu, false, depth, style = buttonStyle) }
            clipPath(pressed) { neuPath(cross, neu, true, depth, style = buttonStyle) }
        }
        // dimple in the middle: the spot that presses nothing (inside the touch dead zone)
        val dimple = s * DpadGeometry.DIMPLE
        if (buttonStyle != ButtonStyle.OUTLINE) {
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.38f), Color.Black.copy(alpha = 0.14f)), center = c, radius = dimple), radius = dimple, center = c)
        }
        drawCircle(neu.ring.copy(alpha = 0.35f), radius = dimple, center = c, style = Stroke(width = (depth * 0.35f).coerceAtLeast(1f)))
        // arrows (with "Show button labels", like the other buttons' labels)
        if (labels) for ((dir, on) in arms) {
            val arrow = DpadGeometry.arrowPath(c, s, dir)
            val color = if (on) skin.labelPressed else skin.label
            drawPath(arrow, color)
            drawPath(arrow, color, style = Stroke(width = s * 0.014f, join = androidx.compose.ui.graphics.StrokeJoin.Round)) // soft corners
        }
    }
}

/**
 * 3.19.0: the D-pad's cross, as fractions of the D-pad's size (the shortest side). It reaches as far as the 3.18.0
 * buttons did (0.48); the dimple in the middle lies inside the touch dead zone (0.09). Every point of an arm presses
 * that arm's direction (StickMath.dpadFromOffset; near the middle, at an arm's sides, together with the neighbour's
 * direction, as with every earlier D-pad).
 */
internal object DpadGeometry {
    /** From the middle to the end of an arm. */
    const val HALF_LENGTH = 0.48f
    /** Half an arm's width (each arm is 0.34 wide). */
    const val HALF_ARM = 0.17f
    /** Rounding of the arm ends. */
    const val CORNER = 0.06f
    /** Rounding of the corners between two arms. */
    const val INNER_CORNER = 0.025f
    /** Radius of the dimple in the middle. */
    const val DIMPLE = 0.08f
    /** Distance of each arrow's centre from the middle, and half its width. */
    const val ARROW_AT = 0.31f
    const val ARROW_HALF_WIDTH = 0.075f

    /** The cross outline around [c] for a D-pad of size [s]. */
    fun crossPath(c: Offset, s: Float): Path {
        val a = HALF_ARM * s; val l = HALF_LENGTH * s; val r = CORNER * s; val ri = INNER_CORNER * s
        fun p(x: Float, y: Float) = Offset(c.x + x, c.y + y)
        return Path().apply {
            // clockwise from the up arm's left side; outer corners rounded, the four inner corners slightly
            p(-a, -l + r).let { moveTo(it.x, it.y) }
            quad(p(-a, -l), p(-a + r, -l)); line(p(a - r, -l)); quad(p(a, -l), p(a, -l + r))
            line(p(a, -a - ri)); quad(p(a, -a), p(a + ri, -a))
            line(p(l - r, -a)); quad(p(l, -a), p(l, -a + r)); line(p(l, a - r)); quad(p(l, a), p(l - r, a))
            line(p(a + ri, a)); quad(p(a, a), p(a, a + ri))
            line(p(a, l - r)); quad(p(a, l), p(a - r, l)); line(p(-a + r, l)); quad(p(-a, l), p(-a, l - r))
            line(p(-a, a + ri)); quad(p(-a, a), p(-a - ri, a))
            line(p(-l + r, a)); quad(p(-l, a), p(-l, a - r)); line(p(-l, -a + r)); quad(p(-l, -a), p(-l + r, -a))
            line(p(-a - ri, -a)); quad(p(-a, -a), p(-a, -a - ri))
            close()
        }
    }

    /** The quarter of the D-pad that belongs to the arm pointing to [dir]: the wedge between the two diagonals. */
    fun wedgePath(c: Offset, s: Float, dir: Offset): Path {
        val far = 2f * s // well past the D-pad's edge, so strokes there are inside too
        val perp = Offset(-dir.y, dir.x)
        return Path().apply {
            moveTo(c.x, c.y)
            lineTo(c.x + (dir.x + perp.x) * far, c.y + (dir.y + perp.y) * far)
            lineTo(c.x + (dir.x - perp.x) * far, c.y + (dir.y - perp.y) * far)
            close()
        }
    }

    /** The arrow (a triangle pointing outwards) in the arm pointing to [dir]. */
    fun arrowPath(c: Offset, s: Float, dir: Offset): Path {
        val at = ARROW_AT * s; val w = ARROW_HALF_WIDTH * s
        val perp = Offset(-dir.y, dir.x)
        val tip = c + dir * (at + w * 0.8f)
        val base = c + dir * (at - w * 0.6f)
        return Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(base.x + perp.x * w, base.y + perp.y * w)
            lineTo(base.x - perp.x * w, base.y - perp.y * w)
            close()
        }
    }

    private fun Path.line(o: Offset) = lineTo(o.x, o.y)
    private fun Path.quad(control: Offset, to: Offset) = quadraticTo(control.x, control.y, to.x, to.y)
}

/** Geometry of the face-button diamond for a given spacing (fractions of the cluster size). */
data class FaceGeometry(val offset: Float, val buttonRadius: Float, val hitRadius: Float) {
    companion object {
        /**
         * spacing 1.0 = Phase 2 geometry. The button radius shrinks when spacing grows so buttons
         * stay inside the cluster box; the hit radius keeps the same small overlap between
         * neighbours (adjacent centres are offset*sqrt(2) apart; 2*0.735*offset > that).
         */
        fun of(spacing: Float): FaceGeometry {
            val offset = 0.32f * spacing.coerceIn(0.8f, 1.3f)
            val r = min(0.165f, 0.49f - offset)
            return FaceGeometry(offset, r, offset * 0.735f)
        }
    }
}

/** PlayStation face symbol [i] (0 triangle, 1 circle, 2 cross, 3 square) on a button of radius [r]. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFaceMark(i: Int, c: Offset, r: Float, color: Color) {
    val stroke = Stroke(width = r * 0.13f, cap = StrokeCap.Round)
    val g = r * 0.46f
    when (i) {
        0 -> drawPath(Path().apply {
            moveTo(c.x, c.y - g); lineTo(c.x + g * 0.95f, c.y + g * 0.62f); lineTo(c.x - g * 0.95f, c.y + g * 0.62f); close()
        }, color, style = stroke)
        1 -> drawCircle(color, radius = g * 0.9f, center = c, style = stroke)
        2 -> {
            drawLine(color, Offset(c.x - g * 0.8f, c.y - g * 0.8f), Offset(c.x + g * 0.8f, c.y + g * 0.8f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(c.x + g * 0.8f, c.y - g * 0.8f), Offset(c.x - g * 0.8f, c.y + g * 0.8f), stroke.width, StrokeCap.Round)
        }
        3 -> drawRect(color, topLeft = Offset(c.x - g * 0.75f, c.y - g * 0.75f), size = Size(g * 1.5f, g * 1.5f), style = stroke)
    }
}

/**
 * Analog stick. The first finger to land in the area owns it; other fingers in the same area are
 * ignored until the owner lifts. Fixed mode: the centre is the middle of the area plus the
 * calibrated offset. Floating mode: the centre is where the finger landed (kept so the base stays
 * inside the area). Dragging outside the area keeps tracking and saturates at full deflection.
 * Release returns exactly to (0, 0).
 *
 * [onRaw] (calibration screen) gets the finger position relative to the area centre, as a fraction
 * of travel (before dead zone / curve), and the processed output; null when released.
 */
@Composable
fun AnalogStick(
    stick: Stick,
    input: ControllerInputManager,
    resetKey: Int,
    settings: StickSettings,
    modifier: Modifier = Modifier,
    onRaw: ((raw: Offset?, out: StickVector) -> Unit)? = null,
) {
    var area by remember { mutableStateOf(IntSize.Zero) }
    var owner by remember(resetKey) { mutableStateOf<Long?>(null) }
    var origin by remember(resetKey) { mutableStateOf<Offset?>(null) }
    var knob by remember(resetKey) { mutableStateOf(Offset.Zero) } // displacement from origin, px
    var last by remember(resetKey) { mutableStateOf(StickVector.ZERO) }
    val neu = LocalNeu.current
    val buttonStyle = LocalControlStyle.current.buttonStyle

    fun fixedCentre(travel: Float) = Offset(
        area.width / 2f + settings.centerOffsetX * travel,
        area.height / 2f + settings.centerOffsetY * travel,
    )

    Canvas(
        modifier
            .onSizeChanged { area = it }
            .inputIfInteractive(resetKey) { pointers, t ->
                val s = min(area.width, area.height).toFloat()
                val travel = s * STICK_TRAVEL
                input.reportPointers("STICK_$stick", pointers.size)
                var p = pointers.firstOrNull { it.id == owner }
                if (p == null) {
                    p = pointers.firstOrNull()
                    owner = p?.id
                    origin = p?.let {
                        // Current position, not the touch-down point: when a second finger takes
                        // over after the first lifts, the stick must not jump (audit L2).
                        if (settings.floating) Offset(
                            it.position.x.coerceIn(travel, area.width - travel),
                            it.position.y.coerceIn(travel, area.height - travel),
                        ) else fixedCentre(travel)
                    }
                }
                val o = origin
                val v = if (p == null || o == null) {
                    knob = Offset.Zero
                    onRaw?.invoke(null, StickVector.ZERO)
                    StickVector.ZERO
                } else {
                    val dx = p.position.x - o.x
                    val dy = p.position.y - o.y
                    val d = hypot(dx, dy)
                    knob = if (d > travel) Offset(dx / d * travel, dy / d * travel) else Offset(dx, dy)
                    val out = StickMath.process(dx, dy, travel, settings)
                    onRaw?.invoke(Offset((p.position.x - area.width / 2f) / travel, (p.position.y - area.height / 2f) / travel), out)
                    out
                }
                if (p == null) origin = null
                if (v != last) { last = v; input.setStick(stick, v, t) }
            }
    ) {
        val s = size.minDimension
        val travel = s * STICK_TRAVEL
        val c = origin ?: if (settings.floating) center else fixedCentre(travel)
        drawNeuStick(neu, c, travel, s, knob, owner != null, settings.deadZone, buttonStyle)
    }
}

/** Stick: a well and a knob, in the chosen button style. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNeuStick(
    neu: NeuTheme, c: Offset, travel: Float, s: Float, knob: Offset, held: Boolean, deadZone: Float = 0f,
    style: ButtonStyle = ButtonStyle.SIMPLE,
) {
    val depth = (s * 0.03f).coerceIn(2f, 8f)
    val wellR = travel + s * 0.07f
    val kr = s * 0.17f
    val k = c + knob
    when (style) {
        ButtonStyle.REAL -> {
            // recessed well: dark centre, lighter lip
            drawCircle(Brush.radialGradient(listOf(Color(0xFF07080A), Color(0xFF202329)), center = c, radius = wellR), radius = wellR, center = c)
            drawCircle(Color.White.copy(alpha = 0.10f), radius = wellR, center = c, style = Stroke(depth * 0.5f))
            // domed knob lit from the top-left, with grip rings
            drawCircle(Color.Black.copy(alpha = 0.6f), radius = kr * 1.06f, center = k + Offset(0f, depth))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF5A606C), Color(0xFF1C1F25)), center = k - Offset(kr * 0.35f, kr * 0.35f), radius = kr * 1.5f), radius = kr, center = k)
            drawCircle(Color.Black.copy(alpha = 0.45f), radius = kr * 0.72f, center = k, style = Stroke(s * 0.01f))
            drawCircle(Color.White.copy(alpha = 0.10f), radius = kr * 0.5f, center = k, style = Stroke(s * 0.006f))
            if (held) drawCircle(Color.White.copy(alpha = 0.10f), radius = kr, center = k)
        }
        ButtonStyle.SIMPLE -> {
            neuPath(circlePath(c, wellR), neu, pressed = false, depth = depth, fill = neu.key.copy(alpha = 0.6f))
            drawCircle(neu.ring.copy(alpha = 0.25f), radius = travel * 0.62f, center = c, style = Stroke(s * 0.006f))
            neuPath(circlePath(k, kr), neu, pressed = held, depth = depth, fill = Color(0xFF262A32))
            drawCircle(neu.ring.copy(alpha = 0.5f), radius = kr * 0.6f, center = k, style = Stroke(s * 0.008f))
        }
        ButtonStyle.OUTLINE -> {
            drawCircle(neu.ring.copy(alpha = 0.55f), radius = wellR, center = c, style = Stroke(depth * 0.6f))
            neuPath(circlePath(k, kr), neu, pressed = held, depth = depth, style = ButtonStyle.OUTLINE)
        }
        ButtonStyle.GLOSSY -> {
            // dark well with a soft rim, glossy knob
            drawCircle(Brush.radialGradient(listOf(Color(0xFF0A0B0D), Color(0xFF1B1D22)), center = c, radius = wellR), radius = wellR, center = c)
            drawCircle(Color(0xFF6B707B).copy(alpha = 0.55f), radius = wellR, center = c, style = Stroke(depth * 0.45f))
            neuPath(circlePath(k, kr), neu, pressed = held, depth = depth, style = ButtonStyle.GLOSSY)
            drawCircle(Color.Black.copy(alpha = 0.35f), radius = kr * 0.62f, center = k, style = Stroke(s * 0.008f))
        }
    }
    if (deadZone > 0f && style != ButtonStyle.OUTLINE) {
        drawCircle(neu.labelDim.copy(alpha = 0.25f), radius = travel * deadZone, center = c, style = Stroke(s * 0.006f))
    }
}

/**
 * A combo button made in the layout editor ([ExtraButton] with steps).
 *  - One step: all its buttons (and direction) are held together while the finger is down.
 *  - Several steps: each tap plays the steps in order, each held [ExtraButton.stepMs]. A step that
 *    repeats a button of the previous one gets a short release first, so the PC sees a new press.
 * The combo releases everything it holds when the screen changes or inputs are reset.
 */
@Composable
fun ComboButton(
    combo: ExtraButton,
    input: ControllerInputManager,
    resetKey: Int,
    label: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    /** 3.11.0: the user's own shape (default: rounded). */
    shape: KeyShape = KeyShape.ROUNDED,
) {
    var pressed by remember(resetKey) { mutableStateOf(false) }
    var playing by remember(resetKey) { mutableStateOf(false) }
    val haptic = rememberHaptic()
    val style = LocalControlStyle.current
    val neu = LocalNeu.current
    val scope = rememberCoroutineScope()
    val source = "combo_${combo.id}"
    val job = remember(resetKey) { arrayOfNulls<Job>(1) }
    DisposableEffect(resetKey, combo) {
        onDispose {
            job[0]?.cancel()
            if (style.interactive) input.setComboFrom(source, emptySet(), Dpad.NEUTRAL)
        }
    }
    fun hold(step: ComboStep?) = input.setComboFrom(source, step?.buttons ?: emptySet(), step?.let { Dpad.of(it.hat) } ?: Dpad.NEUTRAL)
    Box(
        modifier.inputIfInteractive(resetKey) { pointers, _ ->
            val now = pointers.isNotEmpty()
            input.reportPointers(source, pointers.size)
            if (now == pressed) return@inputIfInteractive
            pressed = now
            if (combo.steps.isEmpty()) return@inputIfInteractive
            if (!combo.isSequence) {
                hold(if (now) combo.steps.first() else null)
                if (now) haptic()
            } else if (now) {
                haptic()
                job[0]?.cancel()
                job[0] = scope.launch {
                    playing = true
                    try {
                        val gap = (combo.stepMs / 3).coerceAtLeast(MIN_COMBO_GAP_MS).toLong()
                        combo.steps.forEachIndexed { i, step ->
                            val prev = combo.steps.getOrNull(i - 1)
                            if (prev != null && (prev.buttons.any { it in step.buttons } || (prev.hat == step.hat && step.hat != Hat.NEUTRAL))) {
                                hold(null); delay(gap) // release so the repeated button counts as a new press
                            }
                            hold(step)
                            delay(combo.stepMs.toLong())
                        }
                    } finally {
                        hold(null)
                        playing = false
                    }
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = neuDepth(size)
            val inset = d * 0.8f
            neuPath(keyPath(shape, inset), neu, pressed || playing, d, accent = COMBO_COLOR, style = style.buttonStyle)
        }
        if (style.showLabels) {
            Text(label, color = if (style.buttonStyle == ButtonStyle.REAL || style.buttonStyle == ButtonStyle.GLOSSY) COMBO_COLOR else neu.label, fontSize = fontSize,
                fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * 3.8.0: pushes a stick fully in one direction while held (e.g. "L↖"). Several fingers / buttons
 * combine in the input manager; releasing returns the stick to the thumb. Released when the screen
 * changes or inputs are reset.
 */
@Composable
fun StickDirectionButton(
    id: String,
    direction: com.ps2gamepad.model.StickDirection,
    input: ControllerInputManager,
    resetKey: Int,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    /** 3.11.0: the user's own text and shape. */
    customLabel: String? = null,
    shape: KeyShape = KeyShape.CIRCLE,
) {
    var pressed by remember(resetKey) { mutableStateOf(false) }
    val haptic = rememberHaptic()
    val style = LocalControlStyle.current
    val neu = LocalNeu.current
    val source = "stickdir_$id"
    DisposableEffect(resetKey, direction) {
        onDispose {
            if (style.interactive) {
                input.setStickPushFrom(source, direction.stick, null)
                direction.diagonalIndex?.let { input.setDiagonalFrom(source, it, false) }
            }
        }
    }
    Box(
        modifier.inputIfInteractive(resetKey) { pointers, t ->
            val now = pointers.isNotEmpty()
            input.reportPointers(source, pointers.size)
            if (now != pressed) {
                pressed = now
                val own = direction.diagonalIndex?.takeIf { direction.ownButton && input.extendedReports }
                if (own != null) input.setDiagonalFrom(source, own, now, t) // its own button (emulator diagonal slots)
                else input.setStickPushFrom(source, direction.stick, if (now) StickVector(direction.x, direction.y) else null, t)
                if (now) haptic()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = neuDepth(size)
            neuPath(keyPath(shape, d * 0.8f), neu, pressed, d, accent = STICK_DIR_COLOR, style = style.buttonStyle)
        }
        if (style.showLabels) {
            val text = customLabel ?: direction.label
            Text(text, color = if (style.buttonStyle == ButtonStyle.REAL || style.buttonStyle == ButtonStyle.GLOSSY) STICK_DIR_COLOR else neu.label,
                fontSize = if (customLabel != null) fitText(text, fontSize) else fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * 3.12.0: a PC keyboard key on the controller (needs the PC link over Wi-Fi). Held while the finger is down;
 * released when the screen changes or inputs are reset.
 */
@Composable
fun PcKeyButton(
    id: String,
    vk: Int,
    resetKey: Int,
    label: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    shape: KeyShape = KeyShape.ROUNDED,
    input: ControllerInputManager? = null,
) {
    var pressed by remember(resetKey) { mutableStateOf(false) }
    val haptic = rememberHaptic()
    val style = LocalControlStyle.current
    val neu = LocalNeu.current
    val keys = LocalPcKeys.current
    val source = "pckey_$id"
    DisposableEffect(resetKey, vk) {
        onDispose { if (style.interactive) keys?.invoke(source, vk, false) }
    }
    Box(
        modifier.inputIfInteractive(resetKey) { pointers, _ ->
            val now = pointers.isNotEmpty()
            input?.reportPointers(source, pointers.size)
            if (now != pressed) {
                pressed = now
                keys?.invoke(source, vk, now)
                if (now) haptic()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = neuDepth(size)
            neuPath(keyPath(shape, d * 0.8f), neu, pressed, d, accent = PC_KEY_COLOR, style = style.buttonStyle)
        }
        if (style.showLabels) {
            Text(label, color = if (style.buttonStyle == ButtonStyle.REAL || style.buttonStyle == ButtonStyle.GLOSSY) PC_KEY_COLOR else neu.label,
                fontSize = fitText(label, fontSize), fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** 3.12.0: analog trigger depth (0..255) for a finger at [fraction] (0 = top edge .. 1 = bottom) of the button. */
fun analogTriggerDepth(fraction: Float): Int {
    val f = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
    // the top edge is a light press, the lower 30 % is fully pressed
    val v = MIN_TRIGGER_DEPTH + (1f - MIN_TRIGGER_DEPTH) * (f / 0.7f).coerceIn(0f, 1f)
    return (v * 255f).toInt().coerceIn(1, 255)
}

private const val MIN_TRIGGER_DEPTH = 0.2f

/** 3.12.0: mark of turbo / toggle buttons, and ring colour of PC key buttons. */
val MODE_COLOR = Color(0xFFFFB020)
val PC_KEY_COLOR = Color(0xFF7CE38B)

/** Ring colour of stick-direction buttons. */
val STICK_DIR_COLOR = Color(0xFF5AC8FA)

/** Ring colour of combo buttons (so they stand out from normal buttons). */
val COMBO_COLOR = Color(0xFFB794F6)
private const val MIN_COMBO_GAP_MS = 20

const val STICK_TRAVEL = 0.27f // knob travel radius, fraction of the stick area
