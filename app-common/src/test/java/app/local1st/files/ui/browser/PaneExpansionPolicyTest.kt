package app.local1st.files.ui.browser

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import org.junit.Assert.assertTrue
import app.local1st.files.core.prefs.SessionDirectory
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class PaneExpansionPolicyTest {

    @Test
    fun failedBinListingKeepsTheRowsAlreadyShown() {
        val row = XEntry(id = "file://a", name = "a.txt", isDir = false)
        val replacement = XEntry(id = "file://b", name = "b.txt", isDir = false)

        val kept = rowsAfterFailedListing(
            XId.TRASH_ROOT,
            listOf(row),
            emptyList(),
            "Storage is still mounting",
        )
        assertEquals(listOf(row.id), kept.map { it.id })
        assertTrue(
            rowsAfterFailedListing(XId.TRASH_ROOT, null, emptyList(), "Storage is still mounting").isEmpty(),
        )
        assertEquals(
            listOf(replacement.name),
            rowsAfterFailedListing("file://dir", listOf(row), listOf(replacement), "err").map { it.name },
        )
        assertEquals(
            listOf(replacement.name),
            rowsAfterFailedListing(XId.TRASH_ROOT, listOf(row), listOf(replacement), null).map { it.name },
        )
    }

    @Test
    fun trashRowsDropWhenTheirVolumeIsUnmounted() {
        val internal = "/storage/emulated/0"
        val usb = "/storage/usb"
        val kept = XEntry(
            id = XId.file("$internal/.xfiles-trash/files/abc-00000001/a.txt"),
            name = "a.txt",
            isDir = false,
            localPath = "$internal/.xfiles-trash/files/abc-00000001/a.txt",
        )
        val ejected = XEntry(
            id = XId.file("$usb/.xfiles-trash/files/bbb-00000002/b.txt"),
            name = "b.txt",
            isDir = false,
            localPath = "$usb/.xfiles-trash/files/bbb-00000002/b.txt",
        )

        val visible = trashRowsOnMountedVolumes(listOf(kept, ejected), listOf(internal))

        assertEquals(listOf(kept.id), visible.map { it.id })
        assertTrue(trashRowsOnMountedVolumes(listOf(ejected), emptyList()).isEmpty())
    }

    @Test
    fun binSearchHitExpandsTheBinNotTheHiddenTrashDirectory() {
        val root = "/storage/emulated/0"
        val folder = "$root/.xfiles-trash/files/abc-00000001/photos"
        val nested = XId.file("$folder/trip/a.jpg")
        val top = XId.file("$root/.xfiles-trash/files/abc-00000001/a.txt")

        assertEquals(
            listOf(XId.TRASH_ROOT, XId.file(folder), XId.file("$folder/trip")),
            binRevealAncestors(nested, listOf(root)),
        )
        assertEquals(listOf(XId.TRASH_ROOT), binRevealAncestors(top, listOf(root)))
        assertEquals(
            null,
            binRevealAncestors(XId.file("$root/Download/a.txt"), listOf(root)),
        )
        val archive = "$root/.xfiles-trash/files/abc-00000001/photos.zip"
        assertEquals(
            listOf(XId.TRASH_ROOT, XId.file(archive), XId.zip(archive, "trip")),
            binRevealAncestors(XId.zip(archive, "trip/a.jpg"), listOf(root)),
        )
    }

    @Test
    fun binRowsPageFromTheVisualParentAndZipFocusStaysOnTheBin() {
        val root = "/storage/emulated/0"
        val photo = XId.file("$root/.xfiles-trash/files/abc-00000001/a.jpg")
        val parents = mapOf(photo to XId.TRASH_ROOT)
        assertEquals(XId.TRASH_ROOT, siblingParentId(photo, parents))
        assertEquals(
            XId.file("$root/DCIM"),
            siblingParentId(XId.file("$root/DCIM/b.jpg"), emptyMap()),
        )
        val archive = XId.zip("$root/.xfiles-trash/files/abc-00000001/photos.zip", "a.jpg")
        assertEquals(XId.TRASH_ROOT, focusForBinPath(archive, listOf(root)))
        val outside = XId.zip("$root/Download/a.zip", "a.jpg")
        assertEquals(outside, focusForBinPath(outside, listOf(root)))
    }

    @Test
    fun emptyTrashDropsThoseIdsFromEitherPane() {
        val root = "/storage/emulated/0"
        val note = XId.file("$root/.xfiles-trash/files/abc-00000001/note")
        val nested = XId.file("$root/.xfiles-trash/files/abc-00000001/photos/trip")
        val folder = XId.file("$root/.xfiles-trash/files/abc-00000001/photos")
        val keep = XId.file("$root/Download/keep")
        assertEquals(
            setOf(keep),
            selectionWithoutGone(setOf(note, nested, keep), setOf(note, folder)),
        )
        assertEquals(
            setOf(XId.file("$root/.xfiles-trash/files/abc-00000001/note-extra")),
            selectionWithoutGone(
                setOf(XId.file("$root/.xfiles-trash/files/abc-00000001/note-extra")),
                setOf(note),
            ),
        )
        val zipInside = XId.zip("$root/.xfiles-trash/files/abc-00000001/photos/trip.zip", "a.jpg")
        val zipOnNote = XId.zip(note.substringAfter("://"), "page")
        assertEquals(
            setOf(keep),
            selectionWithoutGone(setOf(zipInside, zipOnNote, keep), setOf(note, folder)),
        )
    }

    @Test
    fun openingFolderCollapsesOnlyItsSiblings() {
        val updated = expandWithCollapsedSiblings(
            expandedIds = setOf(
                "file:///root/a",
                "file:///root/b",
                "file:///other/x",
            ),
            openingId = "file:///root/b",
            topLevelIds = emptySet(),
        )

        assertEquals(setOf("file:///root/b", "file:///other/x"), updated)
    }

    // Internal storage, with DCIM/Screenshots/2024 to open.
    private val storage = "file:///storage/emulated/0"
    private val dcim = "$storage/DCIM"
    private val shots = "$dcim/Screenshots"
    private val shots2024 = "$shots/2024"
    private val documents = "$storage/Documents"
    private val shot = "$shots/a.png"
    private val listings = mapOf(
        storage to listOf(folder(dcim), folder(documents)),
        dcim to listOf(folder(shots)),
        shots to listOf(folder(shots2024), XEntry(shot, "a.png", isDir = false)),
        shots2024 to emptyList(),
        documents to emptyList(),
    )

    private fun folder(id: String) = XEntry(id, id.substringAfterLast('/'), isDir = true)

    private fun closing(
        vararg closed: String,
        topLevelIds: Set<String> = setOf(storage),
        children: Map<String, List<XEntry>> = listings,
    ) = ForgottenBranches(closed.toSet(), emptySet(), topLevelIds, visualParentsOf(children))

    @Test
    fun closingAFolderForgetsWhatWasOpenInsideIt() {
        val forgotten = closing(dcim)

        assertEquals(setOf(storage, documents), forgotten.expanded(setOf(storage, documents, shots, shots2024)))
        // DCIM's own listing stays: its row is still on screen with its item count.
        assertEquals(setOf(storage, dcim, documents), forgotten.children(listings, emptySet()).keys)
        assertEquals(mapOf(storage to "e"), forgotten.errors(mapOf(storage to "e", shots2024 to "e")))
    }

    @Test
    fun openingAFolderBesideAnOpenOneClosesWhatWasOpenInThatOne() {
        val expanded = setOf(storage, dcim, shots)

        val opened = expandWithCollapsedSiblings(expanded, documents, setOf(storage))
        // The policy closes DCIM only; Screenshots used to reopen with it.
        assertEquals(setOf(storage, shots, documents), opened)

        assertEquals(setOf(storage, documents), closing(*(expanded - opened).toTypedArray()).expanded(opened))
    }

    @Test
    fun aListingWithASelectedRowStaysWhenItsFolderCloses() {
        val kept = closing(dcim).children(listings, selected = setOf(shot))

        assertEquals(setOf(storage, dcim, shots, documents), kept.keys)
    }

    @Test
    fun aFavoriteRootInsideAClosedFolderKeepsWhatIsOpenInIt() {
        // Screenshots is also a pane root of its own: closing DCIM leaves that root as it is.
        val roots = setOf(storage, shots)
        val forgotten = closing(dcim, topLevelIds = roots)

        assertEquals(setOf(storage, shots, shots2024), forgotten.expanded(setOf(storage, shots, shots2024)))
        assertEquals(listings.keys, forgotten.children(listings, emptySet()).keys)
    }

    @Test
    fun closingInstalledForgetsTheAppOpenInIt() {
        val appsRoot = "apps://"
        val installed = "apps://@user"
        val app = "apps://com.example.first"
        // An app's APK rows have file ids: only the listings say they sit under the app.
        val apk = "file:///data/app/~~x/com.example.first-1/base.apk"
        val apps = mapOf(
            appsRoot to listOf(folder(installed)),
            installed to listOf(XEntry(app, "First", isDir = false, kind = EntryKind.APP)),
            app to listOf(XEntry(apk, "base.apk", isDir = false, kind = EntryKind.ARCHIVE)),
            apk to listOf(folder("zip:///data/app/~~x/com.example.first-1/base.apk!/res")),
        )
        val forgotten = closing(installed, topLevelIds = setOf(appsRoot), children = apps)

        assertEquals(setOf(appsRoot), forgotten.expanded(setOf(appsRoot, app, apk)))
        assertEquals(setOf(appsRoot, installed), forgotten.children(apps, emptySet()).keys)
    }

    @Test
    fun aRowThatLeavesItsListingIsForgottenWithWhatWasOpenInIt() {
        // Screenshots deleted elsewhere while open: made again, it must not show the old rows.
        val gone = goneRows(listings.getValue(dcim), shown = emptyList())
        assertEquals(setOf(shots), gone)

        val forgotten = ForgottenBranches(emptySet(), gone, setOf(storage), visualParentsOf(listings))
        assertEquals(setOf(storage, dcim), forgotten.expanded(setOf(storage, dcim, shots, shots2024)))
        assertEquals(setOf(storage, dcim, documents), forgotten.children(listings, emptySet()).keys)
    }

    @Test
    fun onlyFolderRowsThatLeftCountAsGone() {
        val note = XEntry("$shots/note.txt", "note.txt", isDir = false)

        assertEquals(emptySet<String>(), goneRows(null, emptyList()))
        assertEquals(emptySet<String>(), goneRows(listOf(note, folder(shots2024)), listOf(folder(shots2024))))
        assertEquals(setOf(shots2024), goneRows(listOf(note, folder(shots2024)), listOf(note)))
    }

    @Test
    fun paneRootsAreVisualSiblingsEvenWhenUriParentsDiffer() {
        val volume = "file:///storage/emulated/0"
        val favorite = "file:///storage/emulated/0/DCIM"
        val apps = "apps://"

        val updated = expandWithCollapsedSiblings(
            expandedIds = setOf(volume, favorite),
            openingId = apps,
            topLevelIds = setOf(volume, favorite, apps),
        )

        assertEquals(setOf(apps), updated)
    }

    @Test
    fun openingAppCollapsesOnlyOtherAppsAndKeepsInstalledCategoryOpen() {
        val appsRoot = "apps://"
        val installed = "apps://@user"
        val firstApp = "apps://com.example.first"
        val secondApp = "apps://com.example.second"
        val visualParents = visualParentsOf(
            mapOf(
                appsRoot to listOf(XEntry(installed, "Installed", isDir = true)),
                installed to listOf(
                    XEntry(firstApp, "First", isDir = false, kind = EntryKind.APP),
                    XEntry(secondApp, "Second", isDir = false, kind = EntryKind.APP),
                ),
            ),
        )

        val updated = expandWithCollapsedSiblings(
            expandedIds = setOf(appsRoot, installed, firstApp),
            openingId = secondApp,
            topLevelIds = setOf(appsRoot),
            visualParents = visualParents,
        )

        assertEquals(setOf(appsRoot, installed, secondApp), updated)
    }

    @Test
    fun enablingPolicyKeepsVisualCategoryContainingFocusedApp() {
        val appsRoot = "apps://"
        val installed = "apps://@user"
        val system = "apps://@system"
        val app = "apps://com.example.app"
        val visualParents = visualParentsOf(
            mapOf(
                appsRoot to listOf(
                    XEntry(installed, "Installed", isDir = true),
                    XEntry(system, "System", isDir = true),
                ),
                installed to listOf(
                    XEntry(app, "Example", isDir = false, kind = EntryKind.APP),
                ),
            ),
        )

        val updated = retainOneExpandedSiblingPerGroup(
            expandedIds = setOf(appsRoot, installed, system, app),
            focusedId = app,
            topLevelIds = setOf(appsRoot),
            visualParents = visualParents,
        )

        assertEquals(setOf(appsRoot, installed, app), updated)
    }

    @Test
    fun enablingPolicyKeepsFocusedBranchAtEveryLoadedLevel() {
        val volume = "file:///volume"
        val apps = "apps://"
        val updated = retainOneExpandedSiblingPerGroup(
            expandedIds = setOf(
                volume,
                apps,
                "file:///volume/a",
                "file:///volume/b",
                "file:///volume/a/x",
                "file:///volume/a/y",
                "file:///volume/b/c",
                "file:///volume/b/d",
            ),
            focusedId = "file:///volume/b/d/deep",
            topLevelIds = setOf(volume, apps),
        )

        assertEquals(
            setOf(
                volume,
                "file:///volume/b",
                "file:///volume/a/x",
                "file:///volume/b/d",
            ),
            updated,
        )
    }

    @Test
    fun restoredIndexFallsBackToNearestVisibleAncestor() {
        val visible = listOf(
            "file:///root",
            "file:///root/a",
            "file:///root/a/visible",
        )

        assertEquals(
            1,
            restoredListIndex(visible, "file:///root/a/.hidden/deep"),
        )
        assertEquals(0, restoredListIndex(visible, null))
    }

    @Test
    fun restoreDropsAncestorsAboveCurrentPaneRoot() {
        val volume = "file:///storage/emulated/0"

        assertEquals(
            setOf(volume, "$volume/Ringtones"),
            reachableExpandedIds(
                expandedIds = setOf(
                    "file:///",
                    "file:///storage",
                    "file:///storage/emulated",
                    volume,
                    "$volume/Ringtones",
                ),
                topLevelIds = setOf(volume, "apps://"),
            ),
        )
    }

    @Test
    fun vanishedUsbVolumeDropsListingsUnderIt() {
        val internal = "file:///storage/emulated/0"
        val usb = "file:///storage/ABCD-1234"
        val topLevelIds = setOf(internal, "apps://")
        val listingIds = listOf(internal, "$internal/Download", usb, "$usb/DCIM")

        assertEquals(
            listOf(internal, "$internal/Download"),
            listingIds.filter { pathInsidePaneRoots(it, topLevelIds) != null },
        )
    }

    @Test
    fun vanishedUsbVolumeDropsExpandedIdsUnderIt() {
        val internal = "file:///storage/emulated/0"
        val usb = "file:///storage/ABCD-1234"

        assertEquals(
            setOf(internal, "$internal/Download"),
            reachableExpandedIds(
                expandedIds = setOf(
                    internal,
                    "$internal/Download",
                    usb,
                    "$usb/DCIM",
                    "$usb/DCIM/Camera",
                ),
                topLevelIds = setOf(internal, "apps://"),
            ),
        )
    }

    @Test
    fun appManagerApkRowsStayInsideThePane() {
        val appsRoot = "apps://"
        val installed = "apps://@user"
        val app = "apps://com.example.app"
        val apkPath = "/data/app/~~abc==/com.example.app-xyz==/split_config.en.apk"
        val apk = XId.file(apkPath)
        val manifest = XId.zip(apkPath, "AndroidManifest.xml")
        val res = XId.zip(apkPath, "res")
        val drawable = XId.zip(apkPath, "res/drawable")
        val children = mapOf(
            appsRoot to listOf(XEntry(installed, "Installed", isDir = true)),
            installed to listOf(XEntry(app, "Example", isDir = false, kind = EntryKind.APP)),
            app to listOf(XEntry(apk, "split_config.en.apk", isDir = false, kind = EntryKind.ARCHIVE)),
            apk to listOf(
                XEntry(manifest, "AndroidManifest.xml", isDir = false),
                XEntry(res, "res", isDir = true),
            ),
            res to listOf(XEntry(drawable, "drawable", isDir = true)),
        )
        val topLevelIds = setOf("file:///storage/emulated/0", appsRoot)
        val reach = PaneReach(topLevelIds, children)

        assertTrue(apk in reach)
        assertTrue(res in reach)
        assertTrue(drawable in reach)
        assertEquals(
            setOf(appsRoot, installed, app, apk, res),
            reach.expanded(setOf(appsRoot, installed, app, apk, res)),
        )
        // App manager closed: its listings no longer lead to a root.
        val withoutApps = PaneReach(setOf("file:///storage/emulated/0"), children)
        assertFalse(apk in withoutApps)
        assertFalse(res in withoutApps)
    }

    @Test
    fun listingsUnderVanishedUsbVolumeStayOut() {
        val internal = "file:///storage/emulated/0"
        val usb = "file:///storage/ABCD-1234"
        val children = mapOf(
            internal to listOf(XEntry("$internal/Download", "Download", isDir = true)),
            usb to listOf(XEntry("$usb/DCIM", "DCIM", isDir = true)),
            "$usb/DCIM" to listOf(XEntry("$usb/DCIM/Camera", "Camera", isDir = true)),
        )
        val reach = PaneReach(setOf(internal, "apps://"), children)

        assertEquals(
            listOf(internal, "$internal/Download"),
            listOf(internal, "$internal/Download", usb, "$usb/DCIM", "$usb/DCIM/Camera")
                .filter { it in reach },
        )
    }

    @Test
    fun apkIsKeptWhenItsAppIsAlsoInAStaleListing() {
        val app = "apps://com.example.app"
        val apk = XId.file("/data/app/~~abc==/com.example.app-xyz==/base.apk")
        val children = mapOf(
            // A listing under a gone volume that holds the same app row comes first.
            "file:///storage/ABCD-1234" to listOf(XEntry(app, "Example", isDir = false, kind = EntryKind.APP)),
            app to listOf(XEntry(apk, "base.apk", isDir = false, kind = EntryKind.ARCHIVE)),
        )

        assertTrue(apk in PaneReach(setOf("apps://"), children))
    }

    @Test
    fun visualRestorePathSkipsSyntheticArchiveRoot() {
        val volume = "file:///storage/emulated/0"
        val archive = "$volume/files.zip"
        val folder = XId.zip("/storage/emulated/0/files.zip", "folder")

        assertEquals(
            listOf(volume, archive, folder),
            pathInsidePaneRoots(folder, setOf(volume, "apps://")),
        )
    }

    @Test
    fun focusedRestoreUsesFreshRootAndPersistedDescendants() {
        val volumeId = "file:///storage/emulated/0"
        val archiveId = "$volumeId/files.zip"
        val folderId = XId.zip("/storage/emulated/0/files.zip", "folder")
        val freshRoot = XEntry(volumeId, "Internal storage", isDir = true)
        val staleRoot = SessionDirectory.fromEntry(
            XEntry(volumeId, "Old label", isDir = true),
        )
        val archive = SessionDirectory.fromEntry(
            XEntry(
                id = archiveId,
                name = "files.zip",
                isDir = false,
                kind = EntryKind.ARCHIVE,
                localPath = "/storage/emulated/0/files.zip",
            ),
        )
        val folder = SessionDirectory.fromEntry(
            XEntry(folderId, "folder", isDir = true),
        )

        val hints = restorePathHints(
            focusedPath = listOf(volumeId, archiveId, folderId),
            desiredExpanded = setOf(volumeId, archiveId, folderId),
            paneRoots = listOf(freshRoot),
            savedDirectories = listOf(staleRoot, archive, folder),
        )

        assertSame(freshRoot, hints[0])
        assertEquals(EntryKind.ARCHIVE, hints[1].kind)
        assertEquals(folderId, hints[2].id)
    }

    @Test
    fun persistedDirectorySnapshotPrefersFreshTreeEntries() {
        val root = XEntry("file:///root", "root", isDir = true)
        val current = XEntry("file:///root/current", "Current", isDir = true)
        val deep = XEntry("file:///root/current/deep", "deep", isDir = true)
        val stale = SessionDirectory.fromEntry(current.copy(name = "Stale"))

        val saved = sessionDirectoriesFor(
            expandedIds = setOf(root.id, current.id, deep.id),
            focusedId = deep.id,
            paneRoots = listOf(root),
            children = mapOf(root.id to listOf(current), current.id to listOf(deep)),
            savedHints = listOf(stale),
        )

        assertEquals(listOf(root.id, current.id, deep.id), saved.map { it.id })
        assertEquals("Current", saved[1].name)
    }

    @Test
    fun renderSnapshotKeepsBoundedWindowAroundRestoredRow() {
        val nodes = (0 until 50).map { index ->
            TreeNode(
                entry = XEntry("file:///root/$index", index.toString(), isDir = false),
                key = "file:///root\u0000$index",
                depth = 1,
                expanded = false,
                loading = index == 45,
                guides = listOf(false),
                isLastChild = index == 49,
                error = if (index == 45) "transient" else null,
            )
        }

        val snapshot = checkNotNull(sessionRenderSnapshotFor(nodes, "file:///root/45"))

        assertEquals(32, snapshot.nodes.size)
        assertEquals("file:///root/18", snapshot.nodes.first().entry.id)
        assertEquals(27, snapshot.initialIndex)
        assertEquals("file:///root/45", snapshot.nodes[snapshot.initialIndex].entry.id)
        assertEquals("file:///root\u000045", snapshot.nodes[snapshot.initialIndex].key)
    }

    @Test
    fun restorePrefetchRunsIndependentDirectoriesConcurrently() = runBlocking {
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val started = AtomicInteger()
        val bothStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val session = RestoreListingSession(
            readFresh = {
                val now = active.incrementAndGet()
                maxActive.updateAndGet { previous -> maxOf(previous, now) }
                if (started.incrementAndGet() == 2) bothStarted.complete(Unit)
                try {
                    release.await()
                    Result.success(emptyList())
                } finally {
                    active.decrementAndGet()
                }
            },
        )
        val dirs = listOf(
            XEntry("file:///a", "a", isDir = true),
            XEntry("file:///b", "b", isDir = true),
        )

        val prefetch = async { prefetchRestoreListings(dirs, session) }
        withTimeout(1_000) { bothStarted.await() }
        release.complete(Unit)
        prefetch.await()

        assertEquals(2, maxActive.get())
        session.close()
    }

    @Test
    fun restorePrefetchSerializesDirectoriesInsideOneArchive() = runBlocking {
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val archivePath = "/storage/emulated/0/files.zip"
        val session = RestoreListingSession(
            readFresh = {
                val now = active.incrementAndGet()
                maxActive.updateAndGet { previous -> maxOf(previous, now) }
                try {
                    delay(20)
                    Result.success(emptyList())
                } finally {
                    active.decrementAndGet()
                }
            },
        )
        val archive = XEntry(
            id = XId.file(archivePath),
            name = "files.zip",
            isDir = false,
            kind = EntryKind.ARCHIVE,
            localPath = archivePath,
        )
        val inner = XEntry(
            id = XId.zip(archivePath, "folder"),
            name = "folder",
            isDir = true,
        )

        prefetchRestoreListings(listOf(archive, inner), session)

        assertEquals(1, maxActive.get())
        session.close()
    }

    @Test
    fun oneRestoreGenerationCoalescesConcurrentFreshListings() = runBlocking {
        val calls = AtomicInteger()
        val dir = XEntry(id = "file:///shared", name = "shared", isDir = true)
        val child = XEntry(id = "file:///shared/a", name = "a", isDir = false)
        val session = RestoreListingSession(
            readFresh = {
                calls.incrementAndGet()
                delay(20)
                Result.success(listOf(child))
            },
        )

        val results = listOf(
            async { session.list(dir) },
            async { session.list(dir) },
        ).awaitAll()

        assertEquals(listOf(child), results[0].getOrThrow())
        assertEquals(listOf(child), results[1].getOrThrow())
        assertEquals(listOf(child), session.list(dir).getOrThrow())
        assertEquals(1, calls.get())
        session.close()
    }

    @Test
    fun aFolderHasOtherNamesOnceOneIsAddedRemovedOrRenamed() {
        val rows = listOf("a", ".b", "c").map { XEntry("file:///dir/$it", it, isDir = false) }
        fun differ(vararg names: String) = namesDiffer(arrayOf(*names), rows) { it == ".xfiles-trash" }
        assertFalse(differ("a", ".b", "c"))
        assertFalse(differ("c", "a", ".b"))
        // The bin has no row in its volume, and one there by itself is no change.
        assertFalse(differ("a", ".b", "c", ".xfiles-trash"))
        assertTrue(differ("a", ".b", "c", "d"))
        assertTrue(differ("a", "c"))
        assertTrue(differ("a", ".b", "C"))
        assertTrue(differ())
        assertTrue(namesDiffer(arrayOf("a"), emptyList()) { false })
        assertFalse(namesDiffer(emptyArray(), emptyList()) { false })
    }

    @Test
    fun onlyFoldersThatOthersWriteToAreReadAgain() {
        fun changes(id: String, kind: EntryKind = EntryKind.DIR) =
            canChangeUnseen(XEntry(id, "name", isDir = kind != EntryKind.ARCHIVE, kind = kind))
        assertTrue(changes("file:///a"))
        assertTrue(changes("root:///a"))
        assertTrue(changes("saf://1/a"))
        assertFalse(changes("file:///a.zip", EntryKind.ARCHIVE))
        assertFalse(changes("zip:///a.zip!/b"))
        assertFalse(changes("apps://@user", EntryKind.APPS_ROOT))
        assertFalse(changes(XId.TRASH_ROOT, EntryKind.RECYCLE_BIN))
    }
}
