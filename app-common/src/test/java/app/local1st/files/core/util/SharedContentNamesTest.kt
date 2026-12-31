package app.local1st.files.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedContentNamesTest {

    @Test
    fun filesOfOneNameAreNumbered() {
        assertEquals(
            listOf("image.jpg", "image (1).jpg", "IMAGE (2).jpg", "notes"),
            savedNames(listOf("image.jpg", "image.jpg", "IMAGE.jpg", "notes")),
        )
    }

    @Test
    fun aNumberDoesNotTakeTheNameOfAnotherSharedFile() {
        assertEquals(
            listOf("a.txt", "a (2).txt", "a (1).txt"),
            savedNames(listOf("a.txt", "a.txt", "a (1).txt")),
        )
    }

    @Test
    fun aNameCannotLeaveTheFolder() {
        assertEquals(
            listOf(".._.._etc_passwd", "shared-file", "shared-file (1)", "a_b.txt", ".nomedia"),
            savedNames(listOf("../../etc/passwd", "..", "", "a\u0000b.txt", ".nomedia")),
        )
    }

    @Test
    fun aNameWithoutATypeGetsOne() {
        assertEquals("IMG_1.jpg", withExtension("IMG_1", "jpg"))
        assertEquals("IMG_1.heic", withExtension("IMG_1.heic", "jpg"))
        assertEquals("data", withExtension("data", "bin"))
        assertEquals("data", withExtension("data", null))
    }

    @Test
    fun aTextIsNamedAfterItsTitleItsSiteOrItsStart() {
        assertEquals("A page.txt", textFileName("A page", "https://example.com/x"))
        assertEquals("example.com.txt", textFileName(null, " https://example.com/x?y=1 "))
        assertEquals("Shopping list.txt", textFileName(" ", "\n  Shopping list\nmilk"))
        assertEquals("See https://example.com.txt", textFileName(null, "See https://example.com"))
    }

    @Test
    fun aLongTextGivesANameEveryFileSystemTakes() {
        val name = textFileName(null, "😀".repeat(500))

        assertEquals("😀".repeat(60) + ".txt", name)
        assertTrue(name.encodeToByteArray().size <= 255)
    }
}
