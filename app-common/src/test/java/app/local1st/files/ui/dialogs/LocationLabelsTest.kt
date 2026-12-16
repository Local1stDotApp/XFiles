package app.local1st.files.ui.dialogs

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationLabelsTest {

    private fun binDir(volume: String, id: String, relative: String): XEntry {
        val path = if (relative.isEmpty()) {
            "$volume/.xfiles-trash/files/$id"
        } else {
            "$volume/.xfiles-trash/files/$id/$relative"
        }
        return XEntry(
            id = "file://$path",
            name = relative.substringAfterLast('/').ifEmpty { id },
            isDir = true,
            localPath = path,
        )
    }

    private val internal = XEntry(
        id = "file:///storage/emulated/0",
        name = "Internal storage",
        isDir = true,
        kind = EntryKind.VOLUME_INTERNAL,
    )

    @Test
    fun detailsKeepThePathUnlessTheRowIsInTheBin() {
        val volume = "/storage/emulated/0"
        val roots = listOf(volume)
        val binPath = "$volume/.xfiles-trash/files/abc-00000001/photo.jpg"
        val bin = XEntry(
            id = "file://$binPath",
            name = "photo.jpg",
            isDir = false,
            badge = "Internal · DCIM",
            localPath = binPath,
        )
        assertEquals("Internal · DCIM", detailLocationOf(bin, roots, "Recycle Bin"))

        val volumeRow = internal.copy(badge = "12 GB free")
        assertEquals(volume, detailLocationOf(volumeRow, roots, "Recycle Bin"))

        val unlabeled = bin.copy(badge = null)
        assertEquals("Recycle Bin/photo.jpg", detailLocationOf(unlabeled, roots, "Recycle Bin"))
    }

    @Test
    fun detailsNameTheFoldersOfAGrantedTree() {
        val folder = XId.saf("loc-1", listOf("acct/17"))
        val photo = XEntry(
            id = XId.saf("loc-1", listOf("acct/17", "acct/4711")),
            name = "photo.jpg",
            isDir = false,
        )
        val names = mapOf(XId.saf("loc-1") to "NAS", folder to "Trips")
        assertEquals("NAS/Trips/photo.jpg", detailLocationOf(photo, emptyList(), "Recycle Bin", names::get))
        // Opened from a search, say: the tree has no row for the folder.
        assertEquals("NAS/17/photo.jpg", detailLocationOf(photo, emptyList(), "Recycle Bin", (names - folder)::get))
        val root = XEntry(id = XId.saf("loc-1"), name = "NAS", isDir = true)
        assertEquals("NAS", detailLocationOf(root, emptyList(), "Recycle Bin"))
    }

    @Test
    fun detailsShowAPathNotAnId() {
        val roots = listOf("/storage/emulated/0")
        val photo = "/storage/emulated/0/DCIM/photo.jpg"
        val file = XEntry(id = XId.file(photo), name = "photo.jpg", isDir = false, localPath = photo)
        assertEquals(photo, detailLocationOf(file, roots, "Recycle Bin"))

        val superuser = XEntry(id = XId.root("/data/local/tmp"), name = "tmp", isDir = true, badge = "root")
        assertEquals("/data/local/tmp", detailLocationOf(superuser, roots, "Recycle Bin"))
    }

    @Test
    fun searchHitLocationHidesTheBucketPath() {
        val volume = "/storage/emulated/0"
        val roots = listOf(volume)
        assertEquals(
            "回收站",
            searchHitLocation(XId.TRASH_ROOT, roots, "回收站"),
        )
        assertEquals(
            "回收站",
            searchHitLocation(
                "file://$volume/.xfiles-trash/files/abc-00000001",
                roots,
                "回收站",
            ),
        )
        assertEquals(
            "回收站/photos",
            searchHitLocation(
                "file://$volume/.xfiles-trash/files/abc-00000001/photos",
                roots,
                "回收站",
            ),
        )
        assertEquals(
            "$volume/Download",
            searchHitLocation("file://$volume/Download", roots, "回收站"),
        )
        assertEquals(
            "回收站/photos",
            searchHitLocation(
                "file:///storage/usb/.xfiles-trash/files/abc-00000001/photos",
                roots,
                "回收站",
            ),
        )
        assertEquals(
            "回收站/photos/trip/a.jpg",
            searchHitLocation(
                "file:///storage/usb/.xfiles-trash/files/abc-00000001/photos/trip/a.jpg",
                roots,
                "回收站",
            ),
        )
        assertEquals(
            "回收站",
            searchHitLocation("file:///storage/usb/.xfiles-trash", roots, "回收站"),
        )
        assertEquals(
            "回收站",
            searchHitLocation("file:///storage/usb/.xfiles-trash/files", roots, "回收站"),
        )
        assertEquals(
            "$volume/Download/.xfiles-trash/files/abc-00000001/photos",
            searchHitLocation(
                "file://$volume/Download/.xfiles-trash/files/abc-00000001/photos",
                roots,
                "回收站",
            ),
        )
    }

    @Test
    fun binDirectoryLabelHidesTheBucketPath() {
        val volume = "/storage/emulated/0"
        val roots = listOf(volume)
        assertEquals(
            "回收站/photos/trip",
            visibleBinLabel(binDir(volume, "abc-00000001", "photos/trip").path, roots, "回收站"),
        )
        assertEquals(
            "回收站/photos",
            visibleBinLabel(binDir(volume, "abc-00000001", "photos").path, roots, "回收站"),
        )
        assertNull(visibleBinLabel("/storage/emulated/0/Download", roots, "回收站"))
    }
}
