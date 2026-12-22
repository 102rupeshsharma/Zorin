package com.ps2gamepad

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.controller.StickMath
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ButtonStyle
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.Hat
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.ui.App
import com.ps2gamepad.ui.AppActions
import com.ps2gamepad.ui.MainViewModel
import com.ps2gamepad.ui.Screen
import com.ps2gamepad.ui.controller.DpadGeometry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * 3.19.0 D-pad: one cross like a real D-pad (arrow in each arm, dimple in the middle), in every button style, with a
 * click effect on each arm. Only the drawing changed; the touch area and the direction logic are the same as before
 * (ControllerUiTest checks taps and slides). Bluetooth is a MOCK.
 */

/** The four arms: unit direction from the middle and the direction they press. */
private val ARMS = listOf(
    Triple(0f, -1f, Hat.UP), Triple(1f, 0f, Hat.RIGHT), Triple(0f, 1f, Hat.DOWN), Triple(-1f, 0f, Hat.LEFT),
)

/** A point at [along] towards the arm's end and [across] to its side, in fractions of the D-pad's size. */
private fun armPoint(dx: Float, dy: Float, along: Float, across: Float) = (dx * along - dy * across) to (dy * along + dx * across)

// ------------------------------------------------------------------ geometry (no Android needed)

class DpadGeometryTest {
    private val g = DpadGeometry

    /** The D-pad's direction for a point given in fractions of its size (the control passes radius = size / 2). */
    private fun pressAt(x: Float, y: Float) = StickMath.dpadFromOffset(x, y, 0.5f)

    @Test fun theCrossFitsItsSquare() {
        assertTrue("arms end inside the square", g.HALF_LENGTH <= 0.48f)
        assertTrue("arms are thick enough for a thumb", g.HALF_ARM in 0.14f..0.2f)
        assertTrue(g.CORNER < g.HALF_ARM && g.INNER_CORNER < g.CORNER)
        assertTrue("arrow inside its arm", g.ARROW_AT + g.ARROW_HALF_WIDTH * 0.8f < g.HALF_LENGTH && g.ARROW_HALF_WIDTH < g.HALF_ARM)
        assertTrue("arrow outside the middle square", g.ARROW_AT - g.ARROW_HALF_WIDTH * 0.6f > g.HALF_ARM)
    }

    @Test fun everyPointOfAnArmPressesItsOwnDirection() {
        for ((dx, dy, hat) in ARMS) {
            var points = 0
            for (i in 0..30) for (j in -15..15) {
                val along = g.HALF_ARM + (g.HALF_LENGTH - g.HALF_ARM) * i / 30f
                val (x, y) = armPoint(dx, dy, along, g.HALF_ARM * j / 15f)
                val d = pressAt(x, y)
                val own = when (hat) { Hat.UP -> d.up; Hat.DOWN -> d.down; Hat.LEFT -> d.left; else -> d.right }
                val opposite = when (hat) { Hat.UP -> d.down; Hat.DOWN -> d.up; Hat.LEFT -> d.right; else -> d.left }
                assertTrue("$hat arm at ($x, $y) pressed ${d.hat}", own)
                assertFalse("$hat arm at ($x, $y) pressed the opposite", opposite)
                points++
            }
            assertEquals(31 * 31, points)
        }
    }

    @Test fun theArrowAndTheEndOfEachArmPressOnlyItsDirection() {
        for ((dx, dy, hat) in ARMS) {
            assertEquals("$hat arrow", hat, pressAt(dx * g.ARROW_AT, dy * g.ARROW_AT).hat)
            assertEquals("$hat end", hat, pressAt(dx * 0.44f, dy * 0.44f).hat)
        }
    }

    @Test fun theDimpleIsTheSpotThatPressesNothing() {
        assertTrue("dimple inside the touch dead zone (0.18 of the radius = 0.09 of the size)", g.DIMPLE < 0.18f * 0.5f)
        assertEquals(Hat.NEUTRAL, pressAt(0f, 0f).hat)
        for ((dx, dy, _) in ARMS) assertEquals(Hat.NEUTRAL, pressAt(dx * g.DIMPLE * 0.99f, dy * g.DIMPLE * 0.99f).hat)
    }
}

// ------------------------------------------------------------------ the picture (native graphics, real UI)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class DpadPictureUiTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(FakeHid(), MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L })
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle { vm.navigate(Screen.CONTROLLER) }
    }

    /** The screen as drawn, and the D-pad's square in window pixels. */
    private fun snapshot(): Pair<Bitmap, Rect> {
        rule.waitForIdle()
        val root = rule.activity.window.decorView.rootView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bmp))
        return bmp to rule.onNodeWithTag("dpad").fetchSemanticsNode().boundsInWindow
    }

    /** The colour at (fx, fy) from the D-pad's middle, in fractions of its size. */
    private fun Pair<Bitmap, Rect>.px(fx: Float, fy: Float): Int {
        val (bmp, b) = this
        val s = min(b.width, b.height)
        return bmp.getPixel((b.center.x + fx * s).roundToInt(), (b.center.y + fy * s).roundToInt())
    }

    private fun Pair<Bitmap, Rect>.black(fx: Float, fy: Float) = px(fx, fy) == android.graphics.Color.BLACK

    /** Holds a finger at (fx, fy) from the D-pad's middle while [block] runs. */
    private fun <T> holding(fx: Float, fy: Float, block: () -> T): T {
        val root = rule.onNodeWithTag("controller")
        val r = root.fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag("dpad").fetchSemanticsNode().boundsInRoot
        val s = min(b.width, b.height)
        root.performTouchInput { down(0, Offset(b.center.x + fx * s - r.left, b.center.y + fy * s - r.top)) }
        rule.waitForIdle()
        try { return block() } finally { root.performTouchInput { up(0) }; rule.waitForIdle() }
    }

    private fun style(st: ButtonStyle) = rule.runOnIdle { vm.updateAppearance { it.copy(buttonStyle = st) } }

    @Test fun itIsACrossInEveryStyle() {
        for (st in ButtonStyle.entries) {
            style(st)
            val pic = snapshot()
            for ((dx, dy, hat) in ARMS) {
                // body of the arm, beside its arrow (Outline draws no body, only the edge: look along the arm's side)
                val drawn = if (st == ButtonStyle.OUTLINE) (0..8).any { k -> val (x, y) = armPoint(dx, dy, 0.40f, 0.16f + k * 0.0025f); !pic.black(x, y) }
                    else armPoint(dx, dy, 0.40f, 0.12f).let { (x, y) -> !pic.black(x, y) }
                assertTrue("$st: $hat arm drawn", drawn)
                assertFalse("$st: $hat arrow drawn", pic.black(dx * DpadGeometry.ARROW_AT, dy * DpadGeometry.ARROW_AT))
                assertFalse("$st: middle of the cross drawn", pic.black(dx * 0.13f, dy * 0.13f) && st != ButtonStyle.OUTLINE)
            }
            for ((sx, sy) in listOf(1f to -1f, 1f to 1f, -1f to 1f, -1f to -1f)) {
                // outside the cross: between two arms and in the corners (where the old round buttons and plate were)
                assertTrue("$st: empty between arms at ($sx, $sy)", pic.black(sx * 0.283f, sy * 0.283f))
                assertTrue("$st: empty corner at ($sx, $sy)", pic.black(sx * 0.40f, sy * 0.40f))
            }
        }
    }

    @Test fun pressingAnArmShowsTheClickEffectOnThatArmOnlyInEveryStyle() {
        for (st in ButtonStyle.entries) {
            style(st)
            val idle = snapshot()
            /** A spot in each arm's body, beside the arrow, away from the edges and the middle. */
            fun spot(dx: Float, dy: Float) = armPoint(dx, dy, 0.40f, 0.11f)
            for ((dx, dy, hat) in ARMS) {
                val pressed = holding(dx * 0.42f, dy * 0.42f) {
                    assertEquals("$st: the finger presses $hat", hat, vm.gamepad.value.dpad.hat)
                    snapshot()
                }
                for ((ox, oy, other) in ARMS) {
                    val (x, y) = spot(ox, oy)
                    if (other == hat) assertNotEquals("$st: $hat arm shows the click", idle.px(x, y), pressed.px(x, y))
                    else assertEquals("$st: pressing $hat leaves the $other arm as it was", idle.px(x, y), pressed.px(x, y))
                }
            }
            assertEquals("$st: back to normal after letting go", idle.px(0.11f, -0.40f), snapshot().px(0.11f, -0.40f))
        }
    }

    @Test fun aDiagonalShowsTheClickOnBothArms() {
        style(ButtonStyle.REAL)
        val idle = snapshot()
        val pressed = holding(0.30f, -0.30f) {
            assertEquals(Hat.UP_RIGHT, vm.gamepad.value.dpad.hat)
            snapshot()
        }
        assertNotEquals("up", idle.px(0.11f, -0.40f), pressed.px(0.11f, -0.40f))
        assertNotEquals("right", idle.px(0.40f, 0.11f), pressed.px(0.40f, 0.11f))
        assertEquals("down unchanged", idle.px(-0.11f, 0.40f), pressed.px(-0.11f, 0.40f))
        assertEquals("left unchanged", idle.px(-0.40f, -0.11f), pressed.px(-0.40f, -0.11f))
    }
}

// ------------------------------------------------------------------ touch on the drawn cross (real UI)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class DpadTouchOnTheCrossUiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L })
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle {
            vm.onPermissionsChanged(true); vm.onForeground(); vm.register()
            hid.emit(HidEvent.AppStatusChanged(true)); hid.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
            vm.navigate(Screen.CONTROLLER)
        }
    }

    /** Point (fx, fy) from the D-pad's middle, in fractions of its size, relative to the controller root. */
    private fun at(fx: Float, fy: Float): Offset {
        val root = rule.onNodeWithTag("controller").fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag("dpad").fetchSemanticsNode().boundsInRoot
        val s = min(b.width, b.height)
        return Offset(b.center.x + fx * s - root.left, b.center.y + fy * s - root.top)
    }

    private fun press(fx: Float, fy: Float): Hat {
        val root = rule.onNodeWithTag("controller")
        root.performTouchInput { down(0, at(fx, fy)) }
        rule.waitForIdle()
        val hat = vm.gamepad.value.dpad.hat
        root.performTouchInput { up(0) }
        rule.waitForIdle()
        assertEquals("released", Hat.NEUTRAL, vm.gamepad.value.dpad.hat)
        return hat
    }

    @Test fun eachArmPressesItsDirectionAndTheMiddlePressesNothing() {
        for ((dx, dy, hat) in ARMS) {
            assertEquals("$hat arrow", hat, press(dx * DpadGeometry.ARROW_AT, dy * DpadGeometry.ARROW_AT))
            assertEquals("$hat end of the arm", hat, press(dx * 0.45f, dy * 0.45f))
        }
        assertEquals("between up and right: the diagonal, as before", Hat.UP_RIGHT, press(0.283f, -0.283f))
        assertEquals("the dimple presses nothing", Hat.NEUTRAL, press(0f, 0f))
    }
}
