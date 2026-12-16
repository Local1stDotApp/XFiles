package app.local1st.files.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImagePagesTest {

    private val ids = listOf("a", "b", "c", "d")

    @Test
    fun aDeletedPictureGivesWayToTheNextOne() {
        assertEquals(1, pageBesideDeleted(ids, 0, setOf("a")))
        assertEquals(3, pageBesideDeleted(ids, 1, setOf("b", "c")))
    }

    @Test
    fun theLastPictureGivesWayToTheOneBefore() {
        assertEquals(2, pageBesideDeleted(ids, 3, setOf("d")))
        assertEquals(0, pageBesideDeleted(ids, 2, setOf("b", "c", "d")))
    }

    @Test
    fun thePagerStaysWhenAnotherPictureWasDeletedOrNoneIsLeft() {
        assertNull(pageBesideDeleted(ids, 1, setOf("a", "d")))
        assertNull(pageBesideDeleted(ids, 1, emptySet()))
        assertNull(pageBesideDeleted(listOf("a"), 0, setOf("a")))
        assertNull(pageBesideDeleted(emptyList(), 0, setOf("a")))
    }
}
