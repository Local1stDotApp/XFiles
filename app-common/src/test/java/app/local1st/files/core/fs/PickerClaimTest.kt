package app.local1st.files.core.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerClaimTest {
    private val picker = PickerClaim()

    @Test
    fun oneWindowAsks_andNotTwice() {
        assertTrue(picker.take("browser"))
        assertFalse(picker.take("file"))
        // Put up anew by a rotation: the picker it opened is still there.
        assertFalse(picker.take("browser"))
        assertEquals("browser", picker.window.value)
    }

    @Test
    fun aWindowClosedWithoutAnAnswer_leavesThePickerToTheNext() {
        picker.take("file")

        picker.giveBack("file")

        assertNull(picker.window.value)
        assertTrue(picker.take("browser"))
    }

    @Test
    fun closingAnotherWindow_changesNothing() {
        picker.take("browser")

        picker.giveBack("file")

        assertEquals("browser", picker.window.value)
    }
}
