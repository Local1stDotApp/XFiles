package app.local1st.files.core.prefs

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.util.OtherApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenWithTest {

    private fun file(name: String, mime: String? = null, kind: EntryKind = EntryKind.FILE) =
        XEntry(id = "file:///a/$name", name = name, isDir = false, mime = mime, kind = kind)

    @Test
    fun savedChoicesComeBack() {
        val apps = mapOf("mkv" to "org.video/.Player", "a:b" to "org.text/org.text.Main\$Inner")
        assertEquals(apps, decodeOpenWith(encodeOpenWith(apps)))
    }

    @Test
    fun whatCannotBeReadIsLeftOut() {
        assertEquals(emptyMap<String, String>(), decodeOpenWith(null))
        assertEquals(
            mapOf("mkv" to "org.video/.Player"),
            decodeOpenWith(setOf("org.video/.Player:mkv", "org.video:mp4", "org.video/.Player:", "mkv", "")),
        )
    }

    @Test
    fun aChoiceIsForTheExtensionInAnyCase() {
        assertEquals("mkv", OtherApps.extensionOf(file("Holiday.2026.MKV", "video/x-matroska")))
        assertEquals("docx", OtherApps.extensionOf(file("letter.docx", "application/msword")))
    }

    @Test
    fun aChoiceNeedsAnExtensionAndAFileThatATapOpens() {
        assertNull(OtherApps.extensionOf(file("README", "text/plain")))
        assertNull(OtherApps.extensionOf(file("trip.zip", "application/zip", EntryKind.ARCHIVE)))
        assertNull(OtherApps.extensionOf(file("app.apk", "application/vnd.android.package-archive")))
    }

    @Test
    fun xfilesIsOfferedForWhatItShows() {
        assertTrue(OtherApps.xfilesShows(file("a.png", "image/png")))
        assertFalse(OtherApps.xfilesShows(file("letter.docx", "application/msword")))
    }
}
