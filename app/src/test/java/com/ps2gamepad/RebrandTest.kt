package com.ps2gamepad

import com.ps2gamepad.bluetooth.HidDescriptor
import com.ps2gamepad.bluetooth.PhoneNameControl
import com.ps2gamepad.bluetooth.PlayerSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ZORIN brand (formerly PadLink): new names, and the old ones still recognised after an update. */
class RebrandTest {
    @Test fun newNames() {
        assertEquals("ZORIN", PhoneNameControl.GAMEPAD_NAME)
        assertEquals("ZORIN P2", PlayerSlot.phoneName(2))
        assertEquals("ZORIN Gamepad", HidDescriptor.SDP_NAME)
        assertEquals("ZORIN Gamepad P3", PlayerSlot.controllerName(3))
    }

    @Test fun oldGamepadNamesAreNeverSavedAsThePhonesOwnName() {
        for (n in listOf("ZORIN", "ZORIN P2", "PadLink", "PadLink P2", "PS2 Gamepad")) assertTrue(n, PlayerSlot.isGamepadName(n))
        for (n in listOf("POCO F6", "Zorin's phone", "PadLink fan")) assertFalse(n, PlayerSlot.isGamepadName(n))
    }
}
