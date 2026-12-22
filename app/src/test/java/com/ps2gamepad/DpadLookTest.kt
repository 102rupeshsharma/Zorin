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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * 3.18.0 D-pad look: the four buttons only (no round base plate or ring), each as big as its place allows.
 * Only the drawing changed; the touch area and the direction logic are the same as before (ControllerUiTest checks
 * taps and slides). Bluetooth is a MOCK.
 */

/** The four D-pad buttons: unit direction from the middle, and the direction they press. */
private val BUTTONS = listOf(
    Triple(0f, -1f, Hat.UP), Triple(1f, 0f, Hat.RIGHT), Triple(0f, 1f, Hat.DOWN), Triple(-1f, 0f, Hat.LEFT),
)

/** The button radius before 3.18.0 (with the base plate). */
private const val OLD_RADIUS = 0.155f

// ------------------------------------------------------------------ geometry (no Android needed)

class DpadGeometryTest {
    private val o = DpadGeometry.OFFSET
    private val r = DpadGeometry.RADIUS

    /** The D-pad's direction for a point given in fractions of its size (the control passes radius = size / 2). */
    private fun pressAt(x: Float, y: Float) = StickMath.dpadFromOffset(x, y, 0.5f)

    @Test fun theButtonsAreBiggerThanBefore() {
        assertTrue("radius $r, was $OLD_RADIUS", r >= OLD_RADIUS * 1.2f)
        assertEquals("the centres did not move", 0.29f, o, 0f)
    }

    @Test fun theyStayInsideTheirSquareAndDoNotTouchEachOther() {
        assertTrue("no further out than the old base ring", o + r <= 0.48f)
        val gap = o * sqrt(2f) - 2 * r // between two neighbours (up and right)
        assertTrue("gap between neighbours: $gap", gap >= 0.02f)
    }

    @Test fun everyPointOfAButtonPressesItsOwnDirection() {
        for ((dx, dy, hat) in BUTTONS) {
            var points = 0
            for (i in -20..20) for (j in -20..20) {
                val px = i / 20f * r
                val py = j / 20f * r
                if (hypot(px, py) > r) continue
                val d = pressAt(dx * o + px, dy * o + py)
                val own = when (hat) { Hat.UP -> d.up; Hat.DOWN -> d.down; Hat.LEFT -> d.left; else -> d.right }
                val opposite = when (hat) { Hat.UP -> d.down; Hat.DOWN -> d.up; Hat.LEFT -> d.right; else -> d.left }
                assertTrue("$hat button at ($px, $py) pressed ${d.hat}", own)
                assertFalse("$hat button at ($px, $py) pressed the opposite", opposite)
                points++
            }
            assertTrue(points > 1000)
        }
    }

    @Test fun theMiddleAndTheOuterPartOfEachButtonPressOnlyItsDirection() {
        for ((dx, dy, hat) in BUTTONS) {
            assertEquals("$hat centre", hat, pressAt(dx * o, dy * o).hat)
            assertEquals("$hat outer part", hat, pressAt(dx * (o + 0.9f * r), dy * (o + 0.9f * r)).hat)
        }
    }

    @Test fun theMiddleOfTheDpadPressesNothingAndNoButtonReachesIt() {
        assertEquals(Hat.NEUTRAL, pressAt(0f, 0f).hat)
        assertTrue("every button starts outside the touch dead zone (0.18 of the radius)", o - r > 0.18f * 0.5f)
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

    /** True when the pixel at (fx, fy) from the D-pad's middle (fractions of its size) is the black background. */
    private fun Pair<Bitmap, Rect>.black(fx: Float, fy: Float): Boolean {
        val (bmp, b) = this
        val s = min(b.width, b.height)
        return bmp.getPixel((b.center.x + fx * s).roundToInt(), (b.center.y + fy * s).roundToInt()) == android.graphics.Color.BLACK
    }

    @Test fun noCircleIsDrawnBehindTheButtonsInAnyStyle() {
        for (style in ButtonStyle.entries) {
            rule.runOnIdle { vm.updateAppearance { it.copy(buttonStyle = style) } }
            val pic = snapshot()
            assertTrue("$style: the middle is empty", pic.black(0f, 0f))
            for ((sx, sy) in listOf(1f to -1f, 1f to 1f, -1f to 1f, -1f to -1f)) {
                // between two buttons (inside the old base plate) and where the old ring was
                assertTrue("$style: gap between buttons at ($sx, $sy)", pic.black(sx * 0.283f, sy * 0.283f))
                assertTrue("$style: no ring at ($sx, $sy)", pic.black(sx * 0.339f, sy * 0.339f))
            }
        }
    }

    @Test fun eachButtonIsDrawnBiggerInEveryStyle() {
        for (style in ButtonStyle.entries) {
            rule.runOnIdle { vm.updateAppearance { it.copy(buttonStyle = style) } }
            val pic = snapshot()
            for ((dx, dy, hat) in BUTTONS) {
                assertFalse("$style: $hat button drawn at its centre", style != ButtonStyle.OUTLINE && pic.black(dx * 0.29f, dy * 0.29f))
                // past the old edge and its rim (0.29 + 0.155 = 0.445): with no plate any more (checked above), only the
                // bigger button (edge at 0.48) can be there
                val lit = (0..5).any { k -> val d = 0.46f + k * 0.005f; !pic.black(dx * d, dy * d) }
                assertTrue("$style: $hat button reaches past its old edge", lit)
            }
        }
    }
}

// ------------------------------------------------------------------ touch on the drawn buttons (real UI)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class DpadTouchOnTheBiggerButtonsUiTest {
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

    @Test fun eachButtonPressesItsDirectionFromTheMiddleToItsNewOuterPart() {
        val o = DpadGeometry.OFFSET
        val r = DpadGeometry.RADIUS
        for ((dx, dy, hat) in BUTTONS) {
            assertEquals("$hat centre", hat, press(dx * o, dy * o))
            assertEquals("$hat outer part (only covered since the buttons grew)", hat, press(dx * (o + 0.9f * r), dy * (o + 0.9f * r)))
        }
        assertEquals("the gap between up and right is still the diagonal", Hat.UP_RIGHT, press(0.283f, -0.283f))
        assertEquals("the middle presses nothing", Hat.NEUTRAL, press(0f, 0f))
    }
}
