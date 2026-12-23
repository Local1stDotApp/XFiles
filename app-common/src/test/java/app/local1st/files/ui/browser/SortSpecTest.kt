package app.local1st.files.ui.browser

import app.local1st.files.core.prefs.FolderSort
import app.local1st.files.core.prefs.SortBy
import org.junit.Assert.assertEquals
import org.junit.Test

class SortSpecTest {

    private val spec = SortSpec(
        by = SortBy.NAME,
        dirsFirst = false,
        showHidden = true,
        folders = mapOf("file:///a/b" to FolderSort(SortBy.DATE, descending = true)),
    )

    @Test
    fun aFolderWithItsOwnOrderKeepsTheOtherSettings() {
        assertEquals(
            SortSpec(SortBy.DATE, descending = true, dirsFirst = false, showHidden = true),
            spec.of("file:///a/b"),
        )
    }

    @Test
    fun theFoldersAroundAndInsideItFollowTheSettings() {
        val settings = SortSpec(SortBy.NAME, dirsFirst = false, showHidden = true)
        assertEquals(settings, spec.of("file:///a"))
        assertEquals(settings, spec.of("file:///a/c"))
        assertEquals(settings, spec.of("file:///a/b/inside"))
    }

    @Test
    fun anotherFoldersOrderDoesNotMakeAListingLookChanged() {
        assertEquals(spec.of("file:///a"), spec.copy(folders = emptyMap()).of("file:///a"))
    }
}
