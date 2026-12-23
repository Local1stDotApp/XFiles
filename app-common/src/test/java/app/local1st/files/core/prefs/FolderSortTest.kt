package app.local1st.files.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSortTest {

    @Test
    fun savedOrdersComeBack() {
        val sorts = mapOf(
            "file:///storage/emulated/0/DCIM" to FolderSort(SortBy.DATE, descending = true),
            "zip:///storage/emulated/0/a:b.zip!/in: ner" to FolderSort(SortBy.TYPE),
            "trash://" to FolderSort(SortBy.SIZE, descending = true),
        )
        assertEquals(sorts, decodeFolderSorts(encodeFolderSorts(sorts)))
    }

    @Test
    fun whatCannotBeReadIsLeftOut() {
        assertEquals(emptyMap<String, FolderSort>(), decodeFolderSorts(null))
        assertEquals(
            mapOf("file:///a" to FolderSort(SortBy.NAME)),
            decodeFolderSorts(setOf("NAME:asc:file:///a", "COLOUR:asc:file:///b", "SIZE", "DATE:desc:", "")),
        )
    }

    @Test
    fun newAndBigComeFirst() {
        assertTrue(FolderSort.startingWith(SortBy.DATE).descending)
        assertTrue(FolderSort.startingWith(SortBy.SIZE).descending)
        assertFalse(FolderSort.startingWith(SortBy.NAME).descending)
        assertFalse(FolderSort.startingWith(SortBy.TYPE).descending)
    }
}
