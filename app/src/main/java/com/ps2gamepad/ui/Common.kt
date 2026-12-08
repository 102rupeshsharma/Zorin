package com.ps2gamepad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Screens at least this wide show two panes side by side; narrower (a phone in portrait) stack them. */
val WIDE_LAYOUT = 600.dp

/**
 * 3.4.0: the app is portrait (only the controller is landscape). On a phone the two panes of a
 * screen are stacked in one scrolling column; on a wide screen (tablet) they sit side by side,
 * each scrolling on its own.
 */
@Composable
fun TwoPane(
    modifier: Modifier = Modifier,
    firstWeight: Float = 1f,
    secondWeight: Float = 1f,
    first: @Composable ColumnScope.() -> Unit,
    second: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        if (maxWidth >= WIDE_LAYOUT) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(firstWeight).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), content = first)
                Column(Modifier.weight(secondWeight).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), content = second)
            }
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                first()
                second()
            }
        }
    }
}

/** Common frame for the secondary screens: a big Back button and the screen's title. */
@Composable
fun ScreenFrame(
    title: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BackButton(onBack)
            Text(
                title, color = Brand.Text, fontSize = TextSize.Title, fontWeight = FontWeight.ExtraBold, lineHeight = 30.sp,
                modifier = Modifier.weight(1f).testTag("title"),
            )
            actions()
        }
        content()
    }
}

/** "‹ Back": large, with a word, so it is obvious how to go back. */
@Composable
fun BackButton(onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(Brand.CardHigh).clickable(onClick = onClick)
            .padding(start = 12.dp, end = 18.dp).testTag("back"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Chevron(left = true, color = Brand.Text)
        Text("Back", color = Brand.Text, fontSize = TextSize.Body, fontWeight = FontWeight.Bold)
    }
}

/** A small arrow drawn with lines (no icon font needed). */
@Composable
fun Chevron(left: Boolean = false, down: Boolean = false, up: Boolean = false, color: Color = Brand.TextSoft) {
    Canvas(Modifier.size(16.dp)) {
        val w = size.width; val h = size.height; val s = 2.5.dp.toPx()
        val (a, b, c) = when {
            left -> Triple(Offset(w * 0.65f, h * 0.15f), Offset(w * 0.3f, h * 0.5f), Offset(w * 0.65f, h * 0.85f))
            down -> Triple(Offset(w * 0.15f, h * 0.35f), Offset(w * 0.5f, h * 0.7f), Offset(w * 0.85f, h * 0.35f))
            up -> Triple(Offset(w * 0.15f, h * 0.65f), Offset(w * 0.5f, h * 0.3f), Offset(w * 0.85f, h * 0.65f))
            else -> Triple(Offset(w * 0.35f, h * 0.15f), Offset(w * 0.7f, h * 0.5f), Offset(w * 0.35f, h * 0.85f))
        }
        drawLine(color, a, b, s, StrokeCap.Round); drawLine(color, b, c, s, StrokeCap.Round)
    }
}

/** A section title inside a screen or card. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Brand.Text, fontSize = TextSize.Heading, fontWeight = FontWeight.ExtraBold, modifier = modifier)

/** One short explanation under a setting or a title. */
@Composable
fun Hint(text: String, tag: String = "", color: Color = Brand.TextSoft) = Text(
    text, color = color, fontSize = TextSize.Small, lineHeight = 21.sp,
    modifier = if (tag.isEmpty()) Modifier else Modifier.testTag(tag),
)

/** The main action of a screen: wide, tall, coloured. */
@Composable
fun PrimaryButton(
    text: String, modifier: Modifier = Modifier, brush: Brush = Brand.main, enabled: Boolean = true, tag: String = "", onClick: () -> Unit,
) {
    Box(
        modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(50))
            .background(if (enabled) brush else Brush.linearGradient(listOf(Brand.CardHigh, Brand.CardHigh)))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 22.dp, vertical = 12.dp)
            .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) Color.White else Brand.TextSoft, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold) }
}

/** A second-level action: outlined, still big enough for a thumb. */
@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String = "", onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 50.dp).clip(RoundedCornerShape(50)).border(1.5.dp, Brand.Line, RoundedCornerShape(50))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) Brand.Link else Brand.TextSoft, fontSize = TextSize.Body, fontWeight = FontWeight.Bold) }
}

/**
 * A row that opens another screen: title, one line saying what it is for, and an arrow.
 * Used for menus, so every choice says in plain words what it does.
 */
@Composable
fun MenuRow(title: String, subtitle: String, tag: String, accent: Color = Brand.Blue, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.Card).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(width = 6.dp, height = 36.dp).background(accent, RoundedCornerShape(50)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Brand.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(subtitle, color = Brand.TextSoft, fontSize = TextSize.Small, lineHeight = 20.sp)
        }
        Chevron()
    }
}

/**
 * 3.14.0: settings only experts need are folded away behind one clearly marked switch. Closed by
 * default; a warning says what can go wrong before anything is shown.
 */
@Composable
fun AdvancedSection(
    title: String = "Advanced settings",
    warning: String = "For experienced users. Most people never need these; some of them change how the phone connects.",
    tag: String = "advancedToggle",
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.5.dp, Brand.Line, RoundedCornerShape(18.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Brand.Text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(if (open) "Tap to hide" else "Tap to show", color = Brand.TextSoft, fontSize = TextSize.Small)
            }
            Chevron(down = !open, up = open)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "⚠  $warning", color = Brand.Amber, fontSize = TextSize.Small, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().background(Brand.Amber.copy(alpha = 0.12f), RoundedCornerShape(12.dp)).padding(12.dp),
                )
                content()
            }
        }
    }
}

/** Slider with its name and value on one line above it, and an optional hint below. */
@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    tag: String,
    hint: String? = null,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Brand.Text, fontSize = TextSize.Body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(format(value), color = Brand.Link, fontSize = TextSize.Body, fontWeight = FontWeight.ExtraBold)
        }
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range, modifier = Modifier.fillMaxWidth().testTag(tag))
        hint?.let { Hint(it) }
    }
}

/** On/off setting: name (and an optional hint) on the left, the switch on the right. */
@Composable
fun LabeledSwitch(label: String, checked: Boolean, tag: String, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = Brand.Text, fontSize = TextSize.Body, fontWeight = FontWeight.Bold)
            hint?.let { Hint(it) }
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

fun pct(v: Float) = "${(v * 100).toInt()} %"
fun mult(v: Float) = "x%.2f".format(v)

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
