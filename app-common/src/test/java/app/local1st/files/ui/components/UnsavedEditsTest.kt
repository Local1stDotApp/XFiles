package app.local1st.files.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsavedEditsTest {
    private val edits = UnsavedEdits()
    private val done = ArrayList<String>()

    @Test
    fun withNothingTyped_whatComesNextComesAtOnce() {
        edits.leave { done += "open" }

        assertEquals(listOf("open"), done)
    }

    @Test
    fun anEditorIsAskedFirst_andWhatComesNextWaitsForIt() {
        var goOn: (() -> Unit)? = null
        edits.add(UnsavedEdits.Editor("file:///a") { then -> goOn = then })

        edits.leave { done += "open" }
        assertEquals(emptyList<String>(), done)

        goOn!!()
        assertEquals(listOf("open"), done)
    }

    @Test
    fun everyEditorIsAsked_theLatestFirst() {
        val asked = ArrayList<Pair<String, () -> Unit>>()
        edits.add(UnsavedEdits.Editor("file:///a") { then -> asked += "a" to then })
        edits.add(UnsavedEdits.Editor("file:///b") { then -> asked += "b" to then })

        edits.leave { done += "open" }
        assertEquals(listOf("b"), asked.map { it.first })
        asked.last().second()
        assertEquals(listOf("b", "a"), asked.map { it.first })
        assertEquals(emptyList<String>(), done)
        asked.last().second()
        assertEquals(listOf("open"), done)
    }

    @Test
    fun oneEditorGoingAway_leavesTheOtherInPlace() {
        val a = UnsavedEdits.Editor("file:///a") { }
        val b = UnsavedEdits.Editor("file:///b") { }
        edits.add(a)
        edits.add(b)

        edits.remove(b)

        assertTrue(edits.holds("file:///a"))
        assertFalse(edits.holds("file:///b"))
        edits.remove(a)
        assertTrue(edits.isEmpty)
    }

    @Test
    fun twoEditorsOfOneFile_oneGoesAway_theFileIsStillHeld() {
        val first = UnsavedEdits.Editor("file:///a") { }
        val second = UnsavedEdits.Editor("file:///a") { }
        edits.add(first)
        edits.add(second)

        edits.remove(first)

        assertTrue(edits.holds("file:///a"))
    }
}
