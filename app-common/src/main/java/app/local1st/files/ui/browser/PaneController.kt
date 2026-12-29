package app.local1st.files.ui.browser

import app.local1st.files.core.fs.AppDataFolder
import app.local1st.files.core.fs.AppDataGrantNeeded
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.XId
import app.local1st.files.core.prefs.SessionDirectory
import app.local1st.files.core.prefs.SessionPane
import app.local1st.files.core.prefs.SessionRenderNode
import app.local1st.files.core.prefs.SessionRenderSnapshot
import app.local1st.files.core.prefs.FolderSort
import app.local1st.files.core.prefs.SortBy
import app.local1st.files.core.prefs.MAX_SESSION_RENDER_NODES
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.R
import app.local1st.files.di.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** A row to bring on screen, and whether a user-requested reveal should show the travel. */
data class ScrollRequest(
    val id: String,
    val animate: Boolean,
    /**
     * The row's [TreeNode.key], when the reveal knows the path. An id alone can name two rows:
     * a removable volume is a pane root and also a child of `/storage` under the root browser.
     */
    val key: String? = null,
    /** Mark the row once it is on screen, so a search hit stands out among its siblings. */
    val highlight: Boolean = false,
)

/** A row of the flattened tree, by entry id and [TreeNode.key]. */
internal data class ShownRow(val id: String, val key: String)

/** [TreeNode.key] of row [id] under the row keyed [parentKey]; a pane root's parent key is "". */
internal fun treeRowKey(parentKey: String, id: String): String = "$parentKey|$id"

/**
 * The deepest row along [path] (a pane root first, then each visual child) that the flattened
 * tree shows. A row shows when its parent row shows and is expanded, the parent's listing holds
 * it, and it is not a hidden name that the tree leaves out. A target that cannot show (a dot-name
 * while hidden files are off, a file gone since the search) falls back to the nearest folder
 * above it.
 */
internal fun shownRowOnPath(
    path: List<String>,
    roots: List<XEntry>,
    expanded: Set<String>,
    children: Map<String, List<XEntry>>,
    showHidden: Boolean,
): ShownRow? {
    val rootId = path.firstOrNull() ?: return null
    if (roots.none { it.id == rootId }) return null
    var shown = ShownRow(rootId, treeRowKey("", rootId))
    for (index in 1..path.lastIndex) {
        val parentId = path[index - 1]
        if (parentId !in expanded) break
        val id = path[index]
        val entry = children[parentId]?.firstOrNull { it.id == id } ?: break
        if (entry.hidden && !showHidden) break
        shown = ShownRow(id, treeRowKey(shown.key, id))
    }
    return shown
}

/** Which rows a folder shows, and in which order. */
internal data class SortSpec(
    val by: SortBy = SortBy.NAME,
    val descending: Boolean = false,
    val dirsFirst: Boolean = true,
    val showHidden: Boolean = false,
    /** The folders with an order of their own, which the folders inside them do not take over. */
    val folders: Map<String, FolderSort> = emptyMap(),
) {
    /** What holds for the rows of the folder [id]. */
    fun of(id: String): SortSpec {
        if (folders.isEmpty()) return this
        val own = folders[id] ?: return copy(folders = emptyMap())
        return copy(by = own.by, descending = own.descending, folders = emptyMap())
    }
}

private data class PaneTree(
    val roots: List<XEntry> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val children: Map<String, List<XEntry>> = emptyMap(),
    val loading: Set<String> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
)

private fun PaneTree.forgetting(forgotten: ForgottenBranches, selected: Set<String>): PaneTree =
    copy(
        expanded = forgotten.expanded(expanded),
        children = forgotten.children(children, selected),
        errors = forgotten.errors(errors),
    )

private class RestoreBuffer {
    val children = LinkedHashMap<String, List<XEntry>>()
    val errors = LinkedHashMap<String, String>()
    val routes = LinkedHashMap<String, String>()

    fun findEntry(roots: List<XEntry>, id: String): XEntry? {
        roots.firstOrNull { it.id == id }?.let { return it }
        children.values.forEach { entries ->
            entries.firstOrNull { it.id == id }?.let { return it }
        }
        return null
    }

    fun retainListings(ids: Set<String>) {
        children.keys.retainAll(ids)
        errors.keys.retainAll(ids)
        routes.keys.retainAll(ids)
    }
}

private data class FlattenedTree(
    val version: Long = 0,
    val nodes: List<TreeNode> = emptyList(),
)

private data class InitialListPosition(val treeVersion: Long, val index: Int)
private data class StartupRenderState(
    val version: Long,
    val nodes: List<TreeNode>,
    val initialIndex: Int,
)

private fun startupRenderStateOf(snapshot: SessionRenderSnapshot?): StartupRenderState? {
    snapshot ?: return null
    val nodes = snapshot.toTreeNodes()
    if (nodes.isEmpty()) return null
    return StartupRenderState(
        version = -1L,
        nodes = nodes,
        initialIndex = snapshot.initialIndex.coerceIn(nodes.indices),
    )
}

private fun StartupRenderState.toPaneUiState(focusedId: String?): PaneUiState = PaneUiState(
    nodes = nodes,
    focusedDirId = focusedId,
    loadingRoots = false,
    initialScrollIndex = initialIndex,
    treeVersion = version,
    startupSettled = false,
    snapshotOnly = true,
)
private data class ExpansionGroup(val paneRoots: Boolean, val parentId: String?)

private const val RESTORE_PARALLELISM = 4

/** How long a folder that is tapped may wait for its names before it opens with the rows it has. */
private const val NAMES_WAIT_MS = 50L

/** When a folder that opens has come to rest, and reading it again does not slow it down. */
private const val OPENING_MS = 1_000L

/**
 * Whether the folder [dir] holds other names now than its [rows], read before. This takes one
 * look at the folder, and none at what is in it. The folder's own time would not do: from Android
 * 11 on, it can stay as it was when another app adds a file through the media store.
 */
private fun hasOtherNames(dir: XEntry, rows: List<XEntry>): Boolean {
    val folder = File(dir.path)
    // What File cannot list, a grant or a privileged helper may have listed.
    val names = folder.list() ?: return !folder.exists()
    val volumes = Graph.mountedVolumePaths()
    return namesDiffer(names, rows) { TrashPaths.isConcealedBinPath(File(folder, it).path, volumes) }
}

/** Whether [names] are others than those of [rows], not counting [concealed] names without a row. */
internal fun namesDiffer(names: Array<String>, rows: List<XEntry>, concealed: (String) -> Boolean): Boolean {
    // A folder that stayed as it was lists its names in the same order.
    var same = 0
    while (same < names.size && same < rows.size && names[same] == rows[same].name) same++
    if (same == names.size && same == rows.size) return false
    val shown = rows.subList(same, rows.size).mapTo(HashSet()) { it.name }
    var found = 0
    for (index in same until names.size) {
        if (names[index] in shown) found++ else if (!concealed(names[index])) return true
    }
    return found != shown.size
}

/** Whether other apps can change the rows of [dir] without XFiles being told. */
internal fun canChangeUnseen(dir: XEntry): Boolean = dir.kind != EntryKind.ARCHIVE && when (dir.scheme) {
    // Inside an archive, apps that a broadcast reports, and the bin that only XFiles fills.
    XId.SCHEME_ZIP, XId.SCHEME_APPS, XId.SCHEME_TRASH -> false
    else -> true
}

/**
 * One cold-start generation's fresh directory reads. Results are shared only between the two
 * panes participating in that restore, then this object becomes unreachable. This coalesces an
 * identical path without turning the controller's UI cache into a persistent filesystem cache.
 */
internal class RestoreListingSession(
    maxParallelism: Int = RESTORE_PARALLELISM,
    private val keyOf: (XEntry) -> String = { it.id },
    private val readFresh: suspend (XEntry) -> Result<List<XEntry>>,
) {
    private sealed interface Lookup {
        data class Ready(val result: Result<List<XEntry>>) : Lookup
        data class Pending(val result: Deferred<Result<List<XEntry>>>) : Lookup
    }

    private val reads = Semaphore(maxParallelism)
    private val lock = Mutex()
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val completed = HashMap<String, Result<List<XEntry>>>()
    private val inFlight = HashMap<String, Deferred<Result<List<XEntry>>>>()

    suspend fun list(entry: XEntry): Result<List<XEntry>> {
        val key = keyOf(entry)
        val lookup = lock.withLock {
            completed[key]?.let { return@withLock Lookup.Ready(it) }
            inFlight[key]?.let { return@withLock Lookup.Pending(it) }
            val pending = workerScope.async {
                reads.withPermit {
                    try {
                        readFresh(entry)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                }
            }
            inFlight[key] = pending
            Lookup.Pending(pending)
        }
        if (lookup is Lookup.Ready) return lookup.result
        lookup as Lookup.Pending
        val result = lookup.result.await()
        lock.withLock {
            completed[key] = result
            if (inFlight[key] === lookup.result) inFlight.remove(key)
        }
        return result
    }

    fun close() = workerScope.cancel()
}

/**
 * Actual row parents from the loaded tree. Most files match [XId.parent], but virtual filesystems
 * can insert visual containers that are not encoded in a child's id. For example, an installed
 * app (`apps://<package>`) is displayed below `apps://@user`, not directly below `apps://`.
 */
internal fun visualParentsOf(children: Map<String, List<XEntry>>): Map<String, String> = buildMap {
    children.forEach { (parentId, entries) ->
        entries.forEach { entry ->
            if (entry.id !in this) put(entry.id, parentId)
        }
    }
}

/** The visual parent of an expansion. Pane roots are siblings even when their URI parents differ. */
private fun expansionParent(
    id: String,
    topLevelIds: Set<String>,
    visualParents: Map<String, String>,
): ExpansionGroup =
    if (id in topLevelIds) ExpansionGroup(paneRoots = true, parentId = null)
    else ExpansionGroup(paneRoots = false, parentId = visualParents[id] ?: XId.parent(id))

/** Expands [openingId] and closes every other expanded directory beside it. */
internal fun expandWithCollapsedSiblings(
    expandedIds: Set<String>,
    openingId: String,
    topLevelIds: Set<String>,
    visualParents: Map<String, String> = emptyMap(),
): Set<String> {
    val parent = expansionParent(openingId, topLevelIds, visualParents)
    return expandedIds.filterTo(LinkedHashSet()) { id ->
        id == openingId || expansionParent(id, topLevelIds, visualParents) != parent
    } + openingId
}

/** Number of parent steps from [id] to [ancestor], or null when it is not an ancestor. */
private fun ancestorDistance(
    ancestor: String,
    id: String,
    visualParents: Map<String, String>,
): Int? {
    var current: String? = id
    var distance = 0
    while (current != null) {
        if (current == ancestor) return distance
        current = visualParents[current] ?: XId.parent(current)
        distance++
    }
    return null
}

/**
 * Reconciles an existing tree when accordion navigation is enabled. The branch nearest the current
 * focus wins in each sibling group; unrelated hidden groups use a stable id order.
 */
internal fun retainOneExpandedSiblingPerGroup(
    expandedIds: Set<String>,
    focusedId: String?,
    topLevelIds: Set<String>,
    visualParents: Map<String, String> = emptyMap(),
): Set<String> = buildSet {
    expandedIds.groupBy { expansionParent(it, topLevelIds, visualParents) }.values.forEach { siblings ->
        val keep = siblings.minWithOrNull(
            compareBy<String> { id ->
                focusedId?.let { ancestorDistance(id, it, visualParents) } ?: Int.MAX_VALUE
            }.thenBy { it },
        )
        if (keep != null) add(keep)
    }
}

/** Restored row, falling back through hidden/missing ancestors and finally to row zero. */
internal fun restoredListIndex(visibleIds: List<String>, targetId: String?): Int {
    var candidate = targetId
    while (candidate != null) {
        val index = visibleIds.indexOf(candidate)
        if (index >= 0) return index
        candidate = XId.parent(candidate)
    }
    return 0
}

/** Keeps only a first-viewport-sized window around the row restored on the next launch. */
internal fun sessionRenderSnapshotFor(
    nodes: List<TreeNode>,
    focusedId: String?,
): SessionRenderSnapshot? {
    if (nodes.isEmpty()) return null
    val targetIndex = restoredListIndex(nodes.map { it.entry.id }, focusedId)
    val maxStart = (nodes.size - MAX_SESSION_RENDER_NODES).coerceAtLeast(0)
    val start = (targetIndex - 4).coerceIn(0, maxStart)
    val window = nodes.subList(start, minOf(nodes.size, start + MAX_SESSION_RENDER_NODES))
    return SessionRenderSnapshot(
        nodes = window.map { node ->
            SessionRenderNode(
                entry = node.entry,
                key = node.key,
                depth = node.depth,
                expanded = node.expanded,
                guides = node.guides,
                isLastChild = node.isLastChild,
            )
        },
        initialIndex = targetIndex - start,
    )
}

private fun SessionRenderSnapshot.toTreeNodes(): List<TreeNode> = nodes.mapIndexed { index, node ->
    TreeNode(
        entry = node.entry,
        key = node.key,
        depth = node.depth,
        expanded = node.expanded,
        loading = false,
        guides = node.guides,
        isLastChild = node.isLastChild,
        error = null,
        hasChildRows = nodes.getOrNull(index + 1)?.depth == node.depth + 1,
    )
}

/** Archive roots are routing nodes, not rows: the archive file itself visually owns top entries. */
internal fun isSyntheticArchiveRoot(id: String): Boolean =
    XId.schemeOf(id) == XId.SCHEME_ZIP && XId.zipInnerPath(id).isEmpty()

/**
 * Semantic id path beginning at the closest current pane root. Scheme-only routing nodes are
 * omitted so the result follows the rows the user can actually expand.
 */
internal fun pathInsidePaneRoots(id: String, topLevelIds: Set<String>): List<String>? {
    val reversed = ArrayList<String>()
    var current: String? = id
    while (current != null) {
        if (!isSyntheticArchiveRoot(current)) reversed += current
        if (current in topLevelIds) return reversed.asReversed()
        current = XId.parent(current)
    }
    return null
}

/**
 * Whether an id still sits inside the pane roots. Most rows reach a root through their id
 * parents ([pathInsidePaneRoots]). Some virtual folders list rows whose ids live elsewhere:
 * App manager shows an app's APKs (`file:///data/app/…/base.apk`) under `apps://<package>`, and
 * no id parent of those files is a pane root. Such rows are reached through the listings in
 * [children] instead, so a listing under a vanished volume is still dropped.
 */
internal class PaneReach(
    private val topLevelIds: Set<String>,
    private val children: Map<String, List<XEntry>>,
) {
    // Most checks end on the id chain, so the listing index is only built when one does not.
    private val visualParents by lazy(LazyThreadSafetyMode.NONE) { visualParentsOf(children) }

    operator fun contains(id: String): Boolean {
        if (pathInsidePaneRoots(id, topLevelIds) != null) return true
        if (children.isEmpty()) return false
        val seen = hashSetOf(id)
        var current = visualParents[id] ?: XId.parent(id)
        while (current != null && seen.add(current)) {
            if (pathInsidePaneRoots(current, topLevelIds) != null) return true
            current = visualParents[current] ?: XId.parent(current)
        }
        return false
    }

    /** [expandedIds] minus stale protocol ancestors and ids outside the pane roots. */
    fun expanded(expandedIds: Set<String>): Set<String> =
        expandedIds.filterTo(LinkedHashSet()) { id -> !isSyntheticArchiveRoot(id) && id in this }
}

/**
 * Ancestors to expand for a hit inside a volume bin: the Recycle Bin root, then the
 * trashed folder chain. Hidden `.xfiles-trash` directories are not in the chain.
 * Null when [hitId] is not a file in a mounted volume's bin.
 */
internal fun binRevealAncestors(hitId: String, volumeRoots: List<String>): List<String>? {
    val scheme = XId.schemeOf(hitId)
    val fileHit = when (scheme) {
        XId.SCHEME_FILE -> hitId
        XId.SCHEME_ZIP -> {
            val archive = XId.zipArchivePath(hitId)
            if (!TrashPaths.isInsideVolumeBin(archive, volumeRoots)) return null
            XId.file(archive)
        }
        else -> return null
    }
    val chain = fileBinRevealAncestors(fileHit, volumeRoots) ?: return null
    if (scheme != XId.SCHEME_ZIP) return chain
    if (chain.last() != fileHit) chain += fileHit
    val inner = XId.zipInnerPath(hitId)
    if (inner.isEmpty()) return chain
    val archivePath = XId.zipArchivePath(hitId)
    var built = ""
    for (segment in inner.split('/').dropLast(1)) {
        built = if (built.isEmpty()) segment else "$built/$segment"
        chain += XId.zip(archivePath, built)
    }
    return chain
}

/** File-id ancestors under `trash://`. Null when [hitId] is outside every mounted bin. */
private fun fileBinRevealAncestors(hitId: String, volumeRoots: List<String>): ArrayList<String>? {
    val path = hitId.substringAfter("://").trimEnd('/')
    if (!TrashPaths.isConcealedBinPath(path, volumeRoots)) return null
    val chain = ArrayList<String>()
    chain += XId.TRASH_ROOT
    // topLevel() only matches a single path segment. A file inside a trashed folder
    // is deeper, and that folder is the first visible row under trash://.
    val marker = "/${TrashPaths.DIR_NAME}/files/"
    val idx = path.indexOf(marker)
    if (idx < 0) return chain
    val rest = path.substring(idx + marker.length)
    val slash = rest.indexOf('/')
    if (slash <= 0) return chain
    val id = rest.substring(0, slash)
    if (!TrashPaths.isId(id)) return chain
    val payload = rest.substring(slash + 1)
    val stored = path.substring(0, idx + marker.length) + id + "/" + payload.substringBefore('/')
    if (TrashPaths.samePath(stored, path)) return chain
    if (!path.startsWith("$stored/")) return chain
    chain += XId.file(stored)
    var cursor = stored
    for (segment in path.removePrefix("$stored/").split('/').dropLast(1)) {
        cursor = "$cursor/$segment"
        chain += XId.file(cursor)
    }
    return chain
}

/**
 * Focus id to persist. A `zip://` hit inside the bin must not be saved as itself:
 * its file parent is the hidden `.xfiles-trash` path, so the next launch opens the volume.
 */
internal fun focusForBinPath(id: String, volumeRoots: List<String>): String {
    val path = when (XId.schemeOf(id)) {
        XId.SCHEME_FILE -> id.substringAfter("://")
        XId.SCHEME_ZIP -> XId.zipArchivePath(id)
        else -> return id
    }
    return if (TrashPaths.isConcealedBinPath(path, volumeRoots)) XId.TRASH_ROOT else id
}

/** Visual parent when the row is not stored under [XId.parent], else the id parent. */
internal fun siblingParentId(entryId: String, visualParents: Map<String, String>): String? =
    visualParents[entryId] ?: XId.parent(entryId)

/** Selection ids that are [gone] or stored under one of them. */
internal fun selectionWithoutGone(selected: Set<String>, gone: Set<String>): Set<String> {
    if (selected.isEmpty() || gone.isEmpty()) return selected
    return selected.filterNotTo(LinkedHashSet()) { id ->
        gone.any { root -> id == root || id.startsWith("$root/") } ||
            zipArchiveUnder(id, gone)
    }
}

private fun zipArchiveUnder(id: String, gone: Set<String>): Boolean {
    if (XId.schemeOf(id) != XId.SCHEME_ZIP) return false
    val archive = XId.file(XId.zipArchivePath(id))
    return gone.any { root -> archive == root || archive.startsWith("$root/") }
}

/**
 * A failed refresh of the bin must not replace rows the user already has.
 * Other folders still publish the (possibly empty) result of the failed read.
 */
internal fun rowsAfterFailedListing(
    id: String,
    previous: List<XEntry>?,
    loaded: List<XEntry>,
    error: String?,
): List<XEntry> =
    if (error != null && id == XId.TRASH_ROOT && !previous.isNullOrEmpty()) previous else loaded

/** Bin rows whose bytes still live on a volume that is mounted right now. */
internal fun trashRowsOnMountedVolumes(rows: List<XEntry>, mountedRoots: List<String>): List<XEntry> =
    rows.filter { entry ->
        val path = entry.localPath ?: entry.path
        mountedRoots.any { TrashPaths.isInside(it, path) }
    }

/**
 * Removes stale protocol ancestors and ids from volumes/favorites that are no longer pane roots.
 * Without listings, rows shown under another scheme (see [PaneReach]) are removed too.
 */
internal fun reachableExpandedIds(
    expandedIds: Set<String>,
    topLevelIds: Set<String>,
): Set<String> = PaneReach(topLevelIds, emptyMap()).expanded(expandedIds)

/**
 * What a pane forgets once folders close or rows leave their listing: everything inside a
 * [closed] folder or a [gone] row, and the [gone] rows themselves. A forgotten folder is no longer
 * open and its listing goes, so it opens closed and freshly read next time. A closed folder is
 * not forgotten itself: its row is still on screen, and its listing gives the row's item count.
 *
 * A row is inside a folder when its parent chain reaches that folder before a pane root. A
 * favorite kept as a root of its own is reached first, so the rows below it stay. Parents come
 * from [visualParents] where the listings have them, as for an app under Installed, else from
 * the id.
 */
internal class ForgottenBranches(
    closed: Set<String>,
    private val gone: Set<String>,
    private val topLevelIds: Set<String>,
    private val visualParents: Map<String, String>,
) {
    private val folders = closed + gone

    operator fun contains(id: String): Boolean {
        if (folders.isEmpty() || id in topLevelIds) return false
        if (id in gone) return true
        val seen = hashSetOf(id)
        var current = visualParents[id] ?: XId.parent(id)
        while (current != null && seen.add(current)) {
            if (current in folders) return true
            if (current in topLevelIds) return false
            current = visualParents[current] ?: XId.parent(current)
        }
        return false
    }

    fun expanded(expandedIds: Set<String>): Set<String> =
        expandedIds.filterNotTo(LinkedHashSet()) { it in this }

    /** A listing that holds a [selected] row stays, or Copy and Move would no longer find the row. */
    fun children(
        children: Map<String, List<XEntry>>,
        selected: Set<String>,
    ): Map<String, List<XEntry>> =
        children.filter { (id, kids) -> id !in this || kids.any { it.id in selected } }

    fun errors(errors: Map<String, String>): Map<String, String> = errors.filterKeys { it !in this }
}

/** Folder rows of a folder's [previous] listing that its new listing [shown] no longer holds. */
internal fun goneRows(previous: List<XEntry>?, shown: List<XEntry>): Set<String> {
    if (previous.isNullOrEmpty()) return emptySet()
    val listed = shown.mapTo(HashSet()) { it.id }
    return previous.filter { it.isContainer && it.id !in listed }.mapTo(HashSet()) { it.id }
}

private fun <T> Result<T>.exceptCancellation(): Result<T> {
    exceptionOrNull()?.let { if (it is CancellationException) throw it }
    return this
}

/** Folders among [kids] the tree remembers as open but has not listed or started listing. */
internal fun unloadedExpandedKids(
    kids: List<XEntry>,
    expanded: Set<String>,
    children: Map<String, List<XEntry>>,
    loading: Set<String>,
): List<XEntry> = kids.filter { kid ->
    kid.isContainer && kid.id in expanded && children[kid.id] == null && kid.id !in loading
}

/**
 * Builds the small routing snapshot persisted for the next cold start. Fresh entries already in
 * the tree win over saved hints; focused ancestors are ordered first so the storage size cap always
 * preserves the first-frame path.
 */
internal fun sessionDirectoriesFor(
    expandedIds: Set<String>,
    focusedId: String?,
    paneRoots: List<XEntry>,
    children: Map<String, List<XEntry>>,
    savedHints: Collection<SessionDirectory> = emptyList(),
): List<SessionDirectory> {
    val topLevelIds = paneRoots.mapTo(HashSet()) { it.id }
    val entries = LinkedHashMap<String, XEntry>()
    savedHints.forEach { entries[it.id] = it.toEntry() }
    paneRoots.forEach { entries[it.id] = it }
    children.values.forEach { listing -> listing.forEach { entries[it.id] = it } }

    val wanted = LinkedHashSet<String>()
    focusedId?.let { pathInsidePaneRoots(it, topLevelIds) }?.let(wanted::addAll)
    expandedIds.sorted().forEach { id ->
        pathInsidePaneRoots(id, topLevelIds)?.let(wanted::addAll)
    }
    return wanted.mapNotNull { id ->
        entries[id]?.takeIf(XEntry::isContainer)?.let(SessionDirectory::fromEntry)
    }
}

/** Containers on the focused path that can be listed immediately from persisted descriptors. */
internal fun restorePathHints(
    focusedPath: List<String>?,
    desiredExpanded: Set<String>,
    paneRoots: List<XEntry>,
    savedDirectories: List<SessionDirectory>,
): List<XEntry> {
    if (focusedPath == null) return emptyList()
    val rootsById = paneRoots.associateBy { it.id }
    val savedById = savedDirectories.associateBy { it.id }
    return focusedPath.mapIndexedNotNull { index, id ->
        val needsListing = index < focusedPath.lastIndex || id in desiredExpanded
        if (!needsListing) return@mapIndexedNotNull null
        (rootsById[id] ?: savedById[id]?.toEntry())?.takeIf(XEntry::isContainer)
    }
}

/** A single archive parse is shared by all of its inner directories, so list those serially. */
private fun restoreReadGroup(entry: XEntry): String = when {
    entry.scheme == XId.SCHEME_ZIP -> "archive:${XId.zipArchivePath(entry.id)}"
    entry.scheme == XId.SCHEME_FILE && entry.kind == EntryKind.ARCHIVE ->
        "archive:${entry.localPath ?: entry.path}"
    else -> "entry:${entry.id}"
}

/** Starts independent directory reads together while preventing duplicate parses of one archive. */
internal suspend fun prefetchRestoreListings(
    entries: List<XEntry>,
    listings: RestoreListingSession,
): List<Pair<XEntry, Result<List<XEntry>>>> = coroutineScope {
    entries.distinctBy { it.id to restoreReadGroup(it) }
        .groupBy(::restoreReadGroup)
        .values
        .map { group ->
            async {
                group.map { entry -> entry to listings.list(entry) }
            }
        }
        .awaitAll()
        .flatten()
}

/**
 * State machine of one browser pane: an X-plore style tree where containers
 * expand in place. Not an AAC ViewModel — two of these live inside MainViewModel.
 */
class PaneController(
    val paneId: Int,
    private val scope: CoroutineScope,
    initialRenderSnapshot: SessionRenderSnapshot? = null,
    initialFocusedId: String? = null,
    /** The user opened a folder that only they can open to the app. */
    private val onGrantNeeded: (AppDataFolder) -> Unit = {},
    /** The user opened a folder that could not be read, and why: its row has room for the start of it. */
    private val onOpenFailed: (String) -> Unit = {},
) {
    private val registry get() = Graph.fsRegistry
    private val initialStartupRender = startupRenderStateOf(initialRenderSnapshot)

    private val tree = MutableStateFlow(PaneTree())
    /** Persisted expansion can include branches still being hydrated off the first-frame path. */
    private val sessionExpanded = MutableStateFlow<Set<String>>(emptySet())
    /** Kept until fresh listings replace them, so an early auto-save cannot erase restore hints. */
    private val savedDirectoryHints = MutableStateFlow<Map<String, SessionDirectory>>(emptyMap())
    private val selection = MutableStateFlow<Set<String>>(emptySet())
    private val focusedDirId = MutableStateFlow(initialFocusedId)
    private val loadingRoots = MutableStateFlow(true)
    private val flattenVersion = MutableStateFlow(0L)
    private val initialListPosition = MutableStateFlow<InitialListPosition?>(null)
    private val startupRender = MutableStateFlow(initialStartupRender)
    private val collapseSiblingFolders = MutableStateFlow<Boolean?>(null)
    private val startupSettled = MutableStateFlow(false)
    private var restoreGeneration = 0L
    private var startupRenderGeneration = if (initialStartupRender == null) 0L else 1L
    private var backgroundRestoreJob: Job? = null
    /** Bumped for every pane-roots fetch so a slower older listing cannot overwrite a newer one. */
    private var paneRootsGeneration = 0

    // Declared BEFORE `nodes`: its eager stateIn starts flatten() on another thread
    // during construction, so everything flatten touches must already be initialized.
    private val sortedListings = HashMap<String, SortedListing>()

    private val pendingScroll = MutableStateFlow<ScrollRequest?>(null)

    /**
     * The row the pane list should bring on screen next. It is held until the list reports it
     * handled ([onScrollRequestHandled]): the browser is not composed while the search screen
     * covers it, and an event sent then would be lost.
     */
    val scrollRequest: StateFlow<ScrollRequest?> = pendingScroll

    /** The revealed search hit, marked until the user next touches this pane. */
    private val highlightedId = MutableStateFlow<String?>(null)

    /** Bumped by each [revealPath]; only the latest one may move focus and scroll. */
    private var revealGeneration = 0L

    internal val sortSpec: StateFlow<SortSpec?> = combine(
        Graph.settings.sortBy,
        Graph.settings.sortDescending,
        Graph.settings.dirsFirst,
        Graph.settings.showHidden,
        Graph.settings.folderSorts,
    ) { by, desc, dirsFirst, hidden, folders -> SortSpec(by, desc, dirsFirst, hidden, folders) }
        // Null distinguishes the real persisted defaults from the placeholder before DataStore's
        // first read. Startup does not expose the tree until this becomes non-null.
        .stateIn(scope, SharingStarted.Eagerly, null)

    // Flattening (filter + per-dir sort) depends only on tree state, not on selection/focus,
    // so it lives in its own flow computed off the main thread. Selection toggles then only
    // re-run the cheap outer combine instead of re-sorting the whole visible tree.
    private val flattenedTree: StateFlow<FlattenedTree> = combine(
        tree,
        flattenVersion,
        sortSpec,
    ) { tree, version, sort ->
        FlattenedTree(
            version = version,
            nodes = flatten(
                tree.roots,
                tree.expanded,
                tree.children,
                tree.loading,
                tree.errors,
                sort ?: SortSpec(),
            ),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, FlattenedTree())

    val state: StateFlow<PaneUiState> = combine(
        combine(flattenedTree, selection) { tree, sel -> tree to sel },
        combine(focusedDirId, loadingRoots) { focus, lr -> focus to lr },
        combine(initialListPosition, startupSettled) { initial, settled -> initial to settled },
        startupRender,
        highlightedId,
    ) { (tree, sel), (focus, lr), (initial, settled), startup, highlighted ->
        val freshIndex = initial?.takeIf { it.treeVersion == tree.version }?.index
        val useStartup = freshIndex == null && startup != null
        PaneUiState(
            nodes = if (useStartup) checkNotNull(startup).nodes else tree.nodes,
            selection = sel,
            focusedDirId = focus,
            highlightedId = highlighted,
            loadingRoots = if (useStartup) false else lr,
            initialScrollIndex = if (useStartup) checkNotNull(startup).initialIndex else freshIndex,
            treeVersion = if (useStartup) checkNotNull(startup).version else tree.version,
            startupSettled = !useStartup && settled,
            snapshotOnly = useStartup,
        )
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        initialStartupRender?.toPaneUiState(initialFocusedId) ?: PaneUiState(),
    )

    init {
        scope.launch {
            Graph.settings.collapseSiblingFolders.collect { enabled ->
                val previous = collapseSiblingFolders.value
                collapseSiblingFolders.value = enabled
                if (previous != null && previous != enabled) {
                    finishStartupRestoreForInteraction()
                    sessionExpanded.value = tree.value.expanded
                }
                if (enabled) {
                    val topLevelIds = tree.value.roots.mapTo(HashSet()) { it.id }
                    val visualParents = visualParentsOf(tree.value.children)
                    // The folders this closes forget what was open inside them, as on a tap.
                    fun keepOnePerGroup(expandedIds: Set<String>): Pair<Set<String>, ForgottenBranches> {
                        val kept = retainOneExpandedSiblingPerGroup(
                            expandedIds = expandedIds,
                            focusedId = focusedDirId.value,
                            topLevelIds = topLevelIds,
                            visualParents = visualParents,
                        )
                        return kept to ForgottenBranches(expandedIds - kept, emptySet(), topLevelIds, visualParents)
                    }
                    tree.update { current ->
                        val (kept, forgotten) = keepOnePerGroup(current.expanded)
                        current.copy(expanded = kept).forgetting(forgotten, selection.value)
                    }
                    val (kept, forgotten) = keepOnePerGroup(sessionExpanded.value)
                    sessionExpanded.value = forgotten.expanded(kept)
                }
            }
        }
    }

    /** Browsing position plus the minimal descriptors needed for a parallel cold restore. */
    val sessionState = combine(
        combine(sessionExpanded, focusedDirId) { expanded, focused -> expanded to focused },
        combine(tree, savedDirectoryHints) { currentTree, hints -> currentTree to hints },
        flattenedTree,
    ) { (expanded, focused), (currentTree, hints), flattened ->
        SessionPane(
            expandedIds = expanded,
            focusedId = focused,
            directories = sessionDirectoriesFor(
                expandedIds = expanded,
                focusedId = focused,
                paneRoots = currentTree.roots,
                children = currentTree.children,
                savedHints = hints.values,
            ),
            renderSnapshot = sessionRenderSnapshotFor(flattened.nodes, focused),
        )
    }

    /** Synchronous [sessionState] snapshot, for the final flush when the ViewModel is cleared. */
    fun sessionSnapshot(): SessionPane {
        val currentTree = tree.value
        return SessionPane(
            expandedIds = sessionExpanded.value,
            focusedId = focusedDirId.value,
            directories = sessionDirectoriesFor(
                expandedIds = sessionExpanded.value,
                focusedId = focusedDirId.value,
                paneRoots = currentTree.roots,
                children = currentTree.children,
                savedHints = savedDirectoryHints.value.values,
            ),
            renderSnapshot = sessionRenderSnapshotFor(flattenedTree.value.nodes, focusedDirId.value),
        )
    }

    /** Publishes a visual-only cache immediately; fresh restore replaces it before interaction. */
    internal fun showSessionRenderSnapshot(
        snapshot: SessionRenderSnapshot?,
        savedFocused: String?,
    ): Long? {
        startupRender.value?.let { return it.version }
        snapshot ?: return null
        val nodes = snapshot.toTreeNodes()
        if (nodes.isEmpty()) return null
        val version = -(++startupRenderGeneration)
        focusedDirId.value = savedFocused
        startupRender.value = StartupRenderState(
            version = version,
            nodes = nodes,
            initialIndex = snapshot.initialIndex.coerceIn(nodes.indices),
        )
        return version
    }

    // No initial load here: MainViewModel always drives startup through [restore],
    // which falls back to the plain first-root expansion when nothing was saved.

    // ---- loading ----

    fun reloadRoots(expandFirst: Boolean = false) {
        // A USB event during restoreSession must update roots without cancelling
        // off-path hydration. Overlapping fetches are dropped via paneRootsGeneration.
        val generation = ++paneRootsGeneration
        scope.launch {
            val hadRoots = tree.value.roots.isNotEmpty()
            if (!hadRoots) loadingRoots.value = true
            val list = loadPaneRoots()
            if (generation != paneRootsGeneration) return@launch
            applyPaneRoots(list)
            loadingRoots.value = false
            if (expandFirst) expandFirstRoot()
        }
    }

    private suspend fun loadPaneRoots(fallback: List<XEntry> = emptyList()): List<XEntry> =
        withContext(Dispatchers.IO) {
            try {
                Graph.roots.paneRoots()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                fallback
            }
        }

    /**
     * Replaces the pane-root list and drops expansion, listings, selection and focus that
     * sat on a volume that is no longer mounted (USB unplug, SD eject).
     */
    private fun applyPaneRoots(list: List<XEntry>) {
        val topLevelIds = list.mapTo(HashSet()) { it.id }
        val mountedRoots = list.mapNotNull { entry ->
            if (entry.kind != EntryKind.VOLUME_INTERNAL &&
                entry.kind != EntryKind.VOLUME_SD &&
                entry.kind != EntryKind.VOLUME_USB
            ) {
                null
            } else {
                entry.localPath ?: entry.path
            }
        }
        var reloadTrash = false
        tree.update { current ->
            val listed = current.children.toMutableMap()
            // A cached trash:// listing does not follow plug/unplug on its own.
            // Drop rows whose volume is gone now, then reload so a newly mounted bin shows up.
            // Done first so a folder opened in a gone bin row is not kept through that row.
            if (XId.TRASH_ROOT in listed || XId.TRASH_ROOT in current.expanded) {
                reloadTrash = true
                listed[XId.TRASH_ROOT]?.let { rows ->
                    listed[XId.TRASH_ROOT] = trashRowsOnMountedVolumes(rows, mountedRoots)
                }
            }
            val reach = PaneReach(topLevelIds, listed)
            current.copy(
                roots = list,
                expanded = reach.expanded(current.expanded),
                children = listed.filterKeys { it in reach },
                loading = current.loading.filterTo(LinkedHashSet()) { it in reach },
                errors = current.errors.filterKeys { it in reach },
            )
        }
        val reach = PaneReach(topLevelIds, tree.value.children)
        sessionExpanded.value = reach.expanded(sessionExpanded.value)
        savedDirectoryHints.update { hints ->
            hints.filterKeys { it in reach }
        }
        selection.update { sel ->
            sel.filterTo(LinkedHashSet()) { it in reach }
        }
        val focus = focusedDirId.value
        if (focus != null && focus !in reach) {
            var candidate: String? = XId.parent(focus)
            while (candidate != null && candidate !in reach) {
                candidate = XId.parent(candidate)
            }
            focusedDirId.value = candidate ?: list.firstOrNull()?.id
        }
        if (reloadTrash) {
            list.firstOrNull { it.id == XId.TRASH_ROOT }?.let(::load)
        }
    }

    private fun expandFirstRoot() {
        tree.value.roots.firstOrNull()?.let { first ->
            if (focusedDirId.value == null) {
                focusedDirId.value = first.id
                expand(first)
            }
        }
    }

    // ---- session restore ----

    /**
     * Loads roots and restores the previous session's expansion and focus.
     * Every step degrades gracefully: expanded dirs that vanished are simply not
     * re-expanded, a dead focused dir falls back to its nearest surviving ancestor,
     * and when nothing is restorable the pane starts fresh (first root expanded).
     */
    internal suspend fun restore(
        savedExpanded: Set<String>,
        savedFocused: String?,
        savedDirectories: List<SessionDirectory>,
        paneRoots: List<XEntry>,
        listings: RestoreListingSession,
    ): Job? {
        backgroundRestoreJob?.cancel()
        val generation = ++restoreGeneration
        backgroundRestoreJob = null
        startupSettled.value = false
        initialListPosition.value = null
        loadingRoots.value = true
        // A numeric initial list index is only correct after the persisted sort/filter and the
        // accordion preference have emitted their real values (including real default values).
        sortSpec.first { it != null }
        val collapseSiblings = collapseSiblingFolders.first { it != null } == true
        val topLevelIds = paneRoots.mapTo(HashSet()) { it.id }
        var desiredExpanded = reachableExpandedIds(savedExpanded, topLevelIds)
        val criticalExpanded = LinkedHashSet<String>()
        val buffer = RestoreBuffer()
        savedDirectoryHints.value = savedDirectories
            .filter { it.toEntry().isContainer }
            .associateBy { it.id }

        // Resolve the saved focus by listing its visual parent chain from the nearest pane root.
        // The last entry found is the nearest surviving ancestor, so no separate stat pass is
        // needed. Saved descriptors let all required directories begin fresh IO together; walking
        // the new parent results below still rejects deleted or replaced path components.
        var target: XEntry? = null
        val focusedPath = savedFocused?.let { pathInsidePaneRoots(it, topLevelIds) }
        prefetchRestoreListings(
            entries = restorePathHints(
                focusedPath = focusedPath,
                desiredExpanded = desiredExpanded,
                paneRoots = paneRoots,
                savedDirectories = savedDirectories,
            ),
            listings = listings,
        ).forEach { (entry, result) -> applyRestoreResult(entry, result, buffer) }
        if (focusedPath != null) {
            for ((index, id) in focusedPath.withIndex()) {
                val entry = buffer.findEntry(paneRoots, id) ?: break
                if (!entry.isContainer) break
                target = entry
                val mustReachChild = index < focusedPath.lastIndex
                if (mustReachChild || id in desiredExpanded) {
                    criticalExpanded += id
                    loadForRestore(entry, buffer, listings)
                }
            }
            desiredExpanded = desiredExpanded + criticalExpanded
        }
        if (collapseSiblings) {
            desiredExpanded = retainOneExpandedSiblingPerGroup(
                expandedIds = desiredExpanded,
                focusedId = target?.id,
                topLevelIds = topLevelIds,
                visualParents = visualParentsOf(buffer.children),
            )
            criticalExpanded.retainAll(desiredExpanded)
        }

        // No usable saved focus: restore one saved root first, or start fresh at the first root.
        if (target == null) {
            val first = paneRoots.firstOrNull { it.isContainer && it.id in desiredExpanded }
                ?: paneRoots.firstOrNull { it.isContainer }
            if (first != null) {
                target = first
                desiredExpanded = if (collapseSiblings) {
                    expandWithCollapsedSiblings(
                        expandedIds = desiredExpanded,
                        openingId = first.id,
                        topLevelIds = topLevelIds,
                        visualParents = visualParentsOf(buffer.children),
                    )
                } else {
                    desiredExpanded + first.id
                }
                criticalExpanded += first.id
                loadForRestore(first, buffer, listings)
            }
        }

        // A stale descriptor deeper than the first missing component may have completed in
        // parallel. It is only a hint, so never publish or persist a listing that was not reached
        // through fresh parent results.
        buffer.retainListings(criticalExpanded)

        // Re-read roots immediately before publishing: a USB event during the listings
        // above may already have a reload in flight, and the snapshot passed in may
        // still include a volume that is gone.
        val rootsGeneration = ++paneRootsGeneration
        val latestRoots = loadPaneRoots(fallback = paneRoots)
        val publishRoots = if (rootsGeneration == paneRootsGeneration) {
            latestRoots
        } else {
            tree.value.roots.ifEmpty { latestRoots }
        }
        val topLevelIdsAtPublish = publishRoots.mapTo(HashSet()) { it.id }
        sessionExpanded.value = reachableExpandedIds(desiredExpanded, topLevelIdsAtPublish)
        focusedDirId.value = target?.id
        applyPaneRoots(publishRoots)
        tree.update { current ->
            val reach = PaneReach(topLevelIdsAtPublish, buffer.children)
            current.copy(
                expanded = reach.expanded(criticalExpanded),
                children = buffer.children.filterKeys { it in reach },
                errors = buffer.errors.filterKeys { it in reach },
            )
        }
        settleInitialPosition(focusedDirId.value)

        val remainingExpanded = reachableExpandedIds(desiredExpanded, topLevelIdsAtPublish)
        val remainingCritical = reachableExpandedIds(criticalExpanded, topLevelIdsAtPublish)
        if (remainingExpanded == remainingCritical) {
            startupSettled.value = true
            return null
        }

        // Remaining branches hydrate off the first-frame path. Their listings are applied as one
        // tree mutation, with item placement animation still disabled for that reconciliation.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val hydratedIds = restoreExpandedTree(
                    paneRoots = publishRoots,
                    desiredExpanded = remainingExpanded,
                    savedDirectories = savedDirectories,
                    buffer = buffer,
                    listings = listings,
                )
                if (restoreGeneration != generation) return@launch
                buffer.retainListings(remainingCritical + hydratedIds)
                tree.update { current ->
                    val liveTopLevelIds = current.roots.mapTo(HashSet()) { it.id }
                    val merged = current.children + buffer.children
                    val reach = PaneReach(liveTopLevelIds, merged)
                    val keptChildren = buffer.children.filterKeys { it in reach }
                    val keptErrors = buffer.errors.filterKeys { it in reach }
                    val mergedErrors = current.errors.toMutableMap()
                    keptChildren.keys.forEach(mergedErrors::remove)
                    mergedErrors.putAll(keptErrors)
                    current.copy(
                        expanded = reach.expanded(remainingExpanded),
                        children = merged.filterKeys { it in reach },
                        errors = mergedErrors.filterKeys { it in reach },
                    )
                }
            } finally {
                if (restoreGeneration == generation) {
                    backgroundRestoreJob = null
                    startupSettled.value = true
                }
            }
        }
        backgroundRestoreJob = job
        job.start()
        return job
    }

    private suspend fun loadForRestore(
        entry: XEntry,
        buffer: RestoreBuffer,
        listings: RestoreListingSession,
    ): List<XEntry> {
        if (hasCompatibleRestoreListing(entry, buffer)) return checkNotNull(buffer.children[entry.id])
        discardRestoreListing(entry.id, buffer)
        return applyRestoreResult(entry, listings.list(entry), buffer)
    }

    private fun hasCompatibleRestoreListing(entry: XEntry, buffer: RestoreBuffer): Boolean =
        entry.id in buffer.children && buffer.routes[entry.id] == registry.resolveScheme(entry)

    private fun discardRestoreListing(id: String, buffer: RestoreBuffer) {
        buffer.children.remove(id)
        buffer.errors.remove(id)
        buffer.routes.remove(id)
    }

    private fun applyRestoreResult(
        entry: XEntry,
        result: Result<List<XEntry>>,
        buffer: RestoreBuffer,
    ): List<XEntry> {
        val kids = result.getOrDefault(emptyList())
        buffer.children[entry.id] = kids
        buffer.routes[entry.id] = registry.resolveScheme(entry)
        result.exceptionOrNull()?.let { error ->
            buffer.errors[entry.id] = error.message
                ?: Graph.appContext.getString(R.string.cannot_read, entry.name)
        } ?: buffer.errors.remove(entry.id)
        return kids
    }

    /** Breadth-first restore with bounded per-level concurrency; the shared session caps both panes. */
    private suspend fun restoreExpandedTree(
        paneRoots: List<XEntry>,
        desiredExpanded: Set<String>,
        savedDirectories: List<SessionDirectory>,
        buffer: RestoreBuffer,
        listings: RestoreListingSession,
    ): Set<String> {
        val topLevelIds = paneRoots.mapTo(HashSet()) { it.id }
        val rootsById = paneRoots.associateBy { it.id }
        val savedById = savedDirectories.associateBy { it.id }
        val hintedEntries = desiredExpanded.sorted().mapNotNull { id ->
            val path = pathInsidePaneRoots(id, topLevelIds) ?: return@mapNotNull null
            if (path.dropLast(1).any { it !in desiredExpanded }) return@mapNotNull null
            (rootsById[id] ?: savedById[id]?.toEntry())?.takeIf(XEntry::isContainer)
        }.filterNot { hasCompatibleRestoreListing(it, buffer) }
        prefetchRestoreListings(hintedEntries, listings).forEach { (entry, result) ->
            applyRestoreResult(entry, result, buffer)
        }

        val queue = ArrayDeque(paneRoots.filter { it.isContainer && it.id in desiredExpanded })
        val visited = HashSet<String>()
        while (queue.isNotEmpty()) {
            val batch = ArrayList<XEntry>(RESTORE_PARALLELISM)
            while (queue.isNotEmpty() && batch.size < RESTORE_PARALLELISM) {
                val dir = queue.removeFirst()
                if (visited.add(dir.id)) batch += dir
            }
            if (batch.isEmpty()) continue

            val uncached = batch.filterNot { hasCompatibleRestoreListing(it, buffer) }
            uncached.forEach { discardRestoreListing(it.id, buffer) }
            val results = coroutineScope {
                uncached.map { dir -> async { dir.id to listings.list(dir) } }.awaitAll()
            }.toMap()
            batch.forEach { dir ->
                val kids = buffer.children[dir.id]
                    ?: applyRestoreResult(dir, checkNotNull(results[dir.id]), buffer)
                kids.forEach { kid ->
                    if (kid.isContainer && kid.id in desiredExpanded) queue += kid
                }
            }
        }
        return visited
    }

    /**
     * Publishes the settled flattened tree and its restored row as one versioned snapshot. This is
     * the draw barrier that lets LazyColumn start at the right row instead of drawing row 0 first.
     */
    private suspend fun settleInitialPosition(targetId: String?) {
        val version = flattenVersion.value + 1
        flattenVersion.value = version
        val settled = flattenedTree.first { it.version == version }
        val index = restoredListIndex(settled.nodes.map { it.entry.id }, targetId)
        initialListPosition.value = InitialListPosition(version, index)
        loadingRoots.value = false
        state.first { ui ->
            ui.treeVersion == version && !ui.loadingRoots && ui.initialScrollIndex != null
        }
        startupRender.value = null
    }

    /**
     * Re-runs [restore] from the current in-memory state after storage access was granted
     * mid-session. Pre-grant listings all failed (and were cached as errors), so drop the
     * caches and replay the expansion/focus the user still has — unlike a blind [reset],
     * this keeps the restored session instead of wiping it (and letting the auto-save
     * persist the wipe).
     */
    internal suspend fun restoreAfterGrant(
        paneRoots: List<XEntry>,
        listings: RestoreListingSession,
    ): Job? {
        val session = sessionSnapshot()
        return restore(
            savedExpanded = session.expandedIds,
            savedFocused = session.focusedId,
            savedDirectories = session.directories,
            paneRoots = paneRoots,
            listings = listings,
        )
    }

    /** User input wins over a pending startup merge; never reopen a branch behind their gesture. */
    private fun finishStartupRestoreForInteraction() {
        val pending = backgroundRestoreJob ?: return
        restoreGeneration++
        backgroundRestoreJob = null
        pending.cancel()
        startupSettled.value = true
    }

    /**
     * Drops cached listings/errors for every id under [scheme] and re-lists the dirs still
     * expanded. Call when a filesystem-wide gate flips (root browsing toggled): without this,
     * listings cached while the gate was open stay browsable after it closes, and gate-error
     * rows cached while it was closed outlive re-opening it.
     */
    fun invalidateScheme(scheme: String) {
        finishStartupRestoreForInteraction()
        val prefix = "$scheme://"
        val snapshot = tree.value
        val ids = snapshot.children.keys.filter { it.startsWith(prefix) }.toSet()
        if (ids.isEmpty()) return
        val reload = ids.filter { it in snapshot.expanded }.mapNotNull(::findEntry)
        tree.update { current ->
            current.copy(
                children = current.children - ids,
                errors = current.errors - ids,
            )
        }
        reload.forEach { load(it) }
    }

    /** Reads the open folders that could not be read again: the user has granted one. */
    fun retryFailed() {
        val current = tree.value
        current.errors.keys.filter { it in current.expanded }.mapNotNull(::findEntry).forEach { load(it) }
    }

    /** True when [id] is one of the pane's current top-level roots. */
    fun isTopLevelRoot(id: String): Boolean = tree.value.roots.any { it.id == id }

    /** Ids whose reload was requested while a load was already in flight; re-run on completion. */
    private val reloadRequested = HashSet<String>()

    /** [opened]: the user opened [entry] just now, and can be asked to grant it. */
    private fun load(entry: XEntry, opened: Boolean = false) {
        if (entry.id in tree.value.loading) {
            // Don't drop the request: a refresh during an in-flight load must re-list.
            reloadRequested += entry.id
            return
        }
        tree.update { current ->
            current.copy(
                loading = current.loading + entry.id,
                errors = current.errors - entry.id,
            )
        }
        val generation = paneRootsGeneration
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    runCatching { registry.forEntry(entry).list(entry) }.exceptCancellation()
                }
            } catch (cancelled: CancellationException) {
                tree.update { current -> current.copy(loading = current.loading - entry.id) }
                throw cancelled
            }
            val kids = result.getOrDefault(emptyList())
            val error = result.exceptionOrNull()?.let {
                it.message ?: Graph.appContext.getString(R.string.cannot_read_folder)
            }
            if (!applyListingIfCurrent(entry.id, generation, kids, error)) {
                val current = tree.value
                val topLevelIds = current.roots.mapTo(HashSet()) { it.id }
                if (entry.id in current.expanded &&
                    entry.id in PaneReach(topLevelIds, current.children)
                ) {
                    load(entry)
                } else {
                    reloadRequested.remove(entry.id)
                }
                return@launch
            }

            if (opened) {
                val grant = result.exceptionOrNull() as? AppDataGrantNeeded
                if (grant != null) onGrantNeeded(grant.folder) else error?.let(onOpenFailed)
            }

            // Cascade into remembered-but-unloaded sub-expansions after the parent listing lands.
            loadRememberedExpansions(kids)
            if (reloadRequested.remove(entry.id)) load(entry)
        }
    }

    private fun loadRememberedExpansions(kids: List<XEntry>) {
        val current = tree.value
        unloadedExpandedKids(kids, current.expanded, current.children, current.loading).forEach { load(it) }
    }

    /**
     * Publishes a directory listing only if the pane roots have not changed since the
     * read started and [id] is still inside them (see [PaneReach]). Otherwise an unplug
     * that raced this IO would put the vanished folder back, and a remount would show
     * the pre-unplug cache.
     */
    private fun applyListingIfCurrent(
        id: String,
        startedGeneration: Int,
        kids: List<XEntry>,
        error: String?,
    ): Boolean {
        var applied = false
        var forgotten: ForgottenBranches? = null
        tree.update { current ->
            val topLevelIds = current.roots.mapTo(HashSet()) { it.id }
            if (startedGeneration != paneRootsGeneration ||
                id !in PaneReach(topLevelIds, current.children)
            ) {
                applied = false
                forgotten = null
                current.copy(loading = current.loading - id)
            } else {
                applied = true
                val previous = current.children[id]
                val shown = rowsAfterFailedListing(id, previous, kids, error)
                // A row that left the listing is forgotten, with what was open in it: an app
                // installed again, or a folder made again, comes back closed and read afresh.
                val gone = if (error == null) goneRows(previous, shown) else emptySet()
                forgotten = if (gone.isEmpty()) null else {
                    ForgottenBranches(emptySet(), gone, topLevelIds, visualParentsOf(current.children))
                }
                val listed = current.copy(
                    children = current.children + (id to shown),
                    loading = current.loading - id,
                    errors = if (error == null) current.errors - id
                    else current.errors + (id to error),
                )
                forgotten?.let { listed.forgetting(it, selection.value) } ?: listed
            }
        }
        forgotten?.let { sessionExpanded.update(it::expanded) }
        return applied
    }

    // ---- navigation / expansion ----

    fun toggleExpand(entry: XEntry) {
        if (!entry.isContainer) return
        finishOpening()
        if (entry.id in tree.value.expanded) collapse(entry) else expand(entry)
    }

    /**
     * A directory inside a volume bin is not a copy destination. Focus stays on the
     * Recycle Bin root so the other pane and the breadcrumb do not follow the hidden path.
     */
    private fun paneFocus(id: String?): String? {
        if (id == null) return null
        // Peek only. A fresh StorageManager scan holds the mount lock and stalls expand.
        return focusForBinPath(id, Graph.mountedVolumePaths())
    }

    /**
     * Opens [entry]. One that was open before still has its rows from then, and opens with them
     * at once, unless names were added or removed since: then it is read first, as when it opened
     * for the first time.
     */
    fun expand(entry: XEntry) {
        if (!entry.isContainer) return
        finishStartupRestoreForInteraction()
        finishOpening()
        val current = tree.value
        val rows = current.children[entry.id]
        if (rows == null || entry.id in current.errors || entry.id in current.expanded ||
            entry.scheme != XId.SCHEME_FILE || !canChangeUnseen(entry)
        ) {
            open(entry)
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val check = scope.async(Dispatchers.IO) { hasOtherNames(entry, rows) }
            // A disk that has to wake up takes seconds. The rows are read again later anyway.
            val changed = withTimeoutOrNull(NAMES_WAIT_MS) { check.await() } ?: false
            opening = null
            if (findEntry(entry.id) == null) return@launch
            if (changed) {
                tree.update { it.copy(children = it.children - entry.id) }
                refreshFolderRow(entry)
            }
            open(entry)
        }
        opening = Opening(entry, job)
        job.start()
    }

    private class Opening(val entry: XEntry, val job: Job)

    /** The folder whose names [expand] looks at. */
    private var opening: Opening? = null

    /** Opens the folder that [expand] is about to open, before something else happens in the pane. */
    private fun finishOpening() {
        val pending = opening ?: return
        opening = null
        pending.job.cancel()
        if (findEntry(pending.entry.id) != null) open(pending.entry)
    }

    private fun open(entry: XEntry) {
        val wasOpen = entry.id in tree.value.expanded
        markExpanded(entry.id)
        focusedDirId.value = paneFocus(entry.id)
        // Reload when uncached or when the last attempt failed (e.g. before permission grant).
        val current = tree.value
        if (current.children[entry.id] == null || entry.id in current.errors) load(entry, opened = true)
        else if (!wasOpen && canChangeUnseen(entry)) readAgain(entry, afterMs = OPENING_MS)
    }

    private val readingAgain = HashMap<String, Job>()

    /**
     * Reads the open folder [dir] again and shows what changed in it. The rows stay as they are
     * until then, without the spinner of [load], and also when the folder cannot be read.
     */
    private fun readAgain(dir: XEntry, afterMs: Long = 0) {
        readingAgain.remove(dir.id)?.cancel()
        readingAgain[dir.id] = scope.launch {
            delay(afterMs)
            while (true) {
                val current = tree.value
                val shown = current.children[dir.id]
                if (shown == null || dir.id !in current.expanded || dir.id in current.loading) break
                val generation = paneRootsGeneration
                val rows = withContext(Dispatchers.IO) {
                    runCatching { registry.forEntry(dir).list(dir) }.exceptCancellation()
                }.getOrNull() ?: break
                val same = withContext(Dispatchers.Default) { rows == shown }
                // What a refresh reads now is newer than this.
                if (dir.id in tree.value.loading) break
                // A row was updated in the meantime, maybe after it was read here.
                if (tree.value.children[dir.id] !== shown) continue
                if (!same && applyListingIfCurrent(dir.id, generation, rows, error = null)) {
                    refreshFolderRow(dir)
                }
                break
            }
            readingAgain.remove(dir.id)
        }
    }

    /** Call when the pane comes to the front: other apps may have changed the folders open in it. */
    fun onShown() {
        if (!startupSettled.value) return
        val current = tree.value
        val open = current.children.filterKeys { it in current.expanded && it !in current.loading }
            .mapNotNull { (id, rows) -> findEntry(id)?.let { it to rows } }
            .filter { (dir) -> dir.scheme == XId.SCHEME_FILE && canChangeUnseen(dir) }
        scope.launch {
            withContext(Dispatchers.IO) { open.filter { (dir, rows) -> hasOtherNames(dir, rows) } }
                .forEach { (dir) -> readAgain(dir) }
        }
    }

    /** Applies the optional accordion policy at the one expansion mutation point. */
    private fun markExpanded(id: String) {
        val current = tree.value
        val topLevelIds = current.roots.mapTo(HashSet()) { it.id }
        val visualParents = visualParentsOf(current.children)
        val updated = if (collapseSiblingFolders.value == true) {
            expandWithCollapsedSiblings(
                expandedIds = current.expanded,
                openingId = id,
                topLevelIds = topLevelIds,
                visualParents = visualParents,
            )
        } else {
            current.expanded + id
        }
        // The folders this closes beside it forget what was open inside them. So does the folder
        // itself as it opens: a session saved by an earlier version can hold folders open in it.
        val closed = current.expanded - updated
        val opening = id !in current.expanded
        publishExpanded(updated, if (opening) closed + id else closed, topLevelIds, visualParents)
    }

    fun collapse(entry: XEntry) {
        finishStartupRestoreForInteraction()
        finishOpening()
        val current = tree.value
        publishExpanded(
            expanded = current.expanded - entry.id,
            closed = setOf(entry.id),
            topLevelIds = current.roots.mapTo(HashSet()) { it.id },
            visualParents = visualParentsOf(current.children),
        )
        focusedDirId.update { focus ->
            val next = if (focus != null && (focus == entry.id || focus.startsWith(entry.id + "/") ||
                        isAncestorOf(entry.id, focus))
            ) entry.id else focus
            paneFocus(next)
        }
    }

    /**
     * Publishes [expanded] once [closed] folders closed. What was open inside them is forgotten,
     * see [ForgottenBranches], so each opens again with everything inside closed.
     */
    private fun publishExpanded(
        expanded: Set<String>,
        closed: Set<String>,
        topLevelIds: Set<String>,
        visualParents: Map<String, String>,
    ) {
        val forgotten = ForgottenBranches(closed, emptySet(), topLevelIds, visualParents)
        tree.update { it.copy(expanded = expanded).forgetting(forgotten, selection.value) }
        sessionExpanded.value = tree.value.expanded
    }

    private fun isAncestorOf(ancestorId: String, id: String): Boolean {
        var cur: String? = XId.parent(id)
        while (cur != null) {
            if (cur == ancestorId) return true
            cur = XId.parent(cur)
        }
        return false
    }

    fun focus(entry: XEntry) {
        finishStartupRestoreForInteraction()
        finishOpening()
        focusedDirId.value = paneFocus(if (entry.isContainer) entry.id else XId.parent(entry.id))
    }

    /**
     * Expands the folders above [id], then has the list bring its row on screen. See
     * [ScrollRequest] for [animate] and [highlight].
     */
    fun revealPath(id: String, animate: Boolean = true, highlight: Boolean = false) {
        finishStartupRestoreForInteraction()
        finishOpening()
        if (highlight) highlightedId.value = null
        val reveal = ++revealGeneration
        scope.launch {
            val path = expandPathTo(id) ?: return@launch
            // Reveals overlap when one waits on a slow listing. The last one asked for decides
            // where the pane ends up, whichever finishes first.
            if (reveal != revealGeneration) return@launch
            focusedDirId.value = if (path.first() == XId.TRASH_ROOT) {
                XId.TRASH_ROOT
            } else {
                paneFocus(findEntry(id)?.takeIf { it.isContainer }?.id ?: path.dropLast(1).lastOrNull())
            }
            val current = tree.value
            val row = shownRowOnPath(
                path = path,
                roots = current.roots,
                expanded = current.expanded,
                children = current.children,
                showHidden = (sortSpec.value ?: SortSpec()).showHidden,
            ) ?: return@launch
            pendingScroll.value = ScrollRequest(
                id = row.id,
                animate = animate,
                key = row.key,
                highlight = highlight && row.id == id,
            )
        }
    }

    /**
     * Expands the visual path from a pane root down to [id]. Returns the path, pane root first,
     * or null when no pane root holds [id]. Protocol ancestors stay out of state.
     */
    private suspend fun expandPathTo(id: String): List<String>? {
        // The pane scope is main. A mount scan here stalls the search-hit click.
        val volumeRoots = withContext(Dispatchers.IO) { Graph.freshMountedVolumePaths() }
        // A binned file's stored file:// path sits under a hidden `.xfiles-trash` directory.
        // Expanding that chain collapses the bin and never shows the row, so go through the bin.
        val binAncestors = binRevealAncestors(id, volumeRoots)
        val path = binAncestors?.plus(id)
            ?: pathInsidePaneRoots(id, tree.value.roots.mapTo(HashSet()) { it.id })
            ?: return null
        for (index in 0 until path.lastIndex) {
            val ancestorId = path[index]
            val entry = if (ancestorId == XId.TRASH_ROOT) {
                tree.value.roots.firstOrNull { it.id == XId.TRASH_ROOT }
            } else {
                findEntry(ancestorId) ?: withContext(Dispatchers.IO) {
                    runCatching { registry.forId(ancestorId).stat(ancestorId) }.getOrNull()
                }
            } ?: continue
            if (!entry.isContainer) continue
            markExpanded(entry.id)
            // A listing cached before the search can predate the next row on the path.
            val current = tree.value
            val cached = current.children[entry.id]?.takeIf { entry.id !in current.errors }
            val kids = cached ?: loadNow(entry)
            if (cached != null && kids.none { it.id == path[index + 1] }) {
                loadNow(entry, fresh = true)
            }
        }
        return path
    }

    /**
     * Gives [folder] an order of its own, or with null the one in Settings again. Its row comes on
     * screen: the list would otherwise follow the row that was at the top to its new place.
     */
    fun setFolderSort(folder: XEntry, sort: FolderSort?) {
        scope.launch {
            Graph.settings.setFolderSort(folder.id, sort)
            if (folder.id in tree.value.expanded) pendingScroll.value = ScrollRequest(folder.id, animate = false)
        }
    }

    /** Called by the list once it has acted on [request]; [shown] when the row is on screen. */
    fun onScrollRequestHandled(request: ScrollRequest, shown: Boolean) {
        // A newer reveal replaced it while the list waited: that one wins, mark included.
        if (!pendingScroll.compareAndSet(request, null)) return
        if (shown && request.highlight) highlightedId.value = request.id
    }

    /** Drops the search-hit mark once the user acts in this pane. */
    fun clearHighlight() {
        highlightedId.value = null
    }

    /**
     * Expand [app] and then its base APK child so the APK's zip contents show inline
     * (the explicit "Open as zip" action). No-op if the app exposes no browsable APK.
     */
    fun revealAppApk(app: XEntry) {
        finishStartupRestoreForInteraction()
        finishOpening()
        ++revealGeneration
        scope.launch {
            markExpanded(app.id)
            focusedDirId.value = app.id
            val kids = loadNow(app)
            val apk = kids.firstOrNull {
                it.kind == EntryKind.ARCHIVE && it.name == "base.apk"
            } ?: kids.firstOrNull { it.kind == EntryKind.ARCHIVE }
                ?: return@launch
            markExpanded(apk.id)
            loadNow(apk)
            focusedDirId.value = apk.id
            // A jump, not a glide: rows the expansion is still sliding into place while the
            // list scrolls under them are left drawn at their old place.
            pendingScroll.value = ScrollRequest(apk.id, animate = false)
        }
    }

    /**
     * Lists [entry]'s children synchronously (awaiting IO) and caches them; returns the list.
     * A cached listing is returned as is unless [fresh].
     */
    private suspend fun loadNow(entry: XEntry, fresh: Boolean = false): List<XEntry> {
        if (!fresh) {
            tree.value.children[entry.id]?.let { if (entry.id !in tree.value.errors) return it }
        }
        tree.update { current ->
            current.copy(
                loading = current.loading + entry.id,
                errors = current.errors - entry.id,
            )
        }
        val generation = paneRootsGeneration
        val result = try {
            withContext(Dispatchers.IO) {
                runCatching { registry.forEntry(entry).list(entry) }.exceptCancellation()
            }
        } catch (cancelled: CancellationException) {
            tree.update { current -> current.copy(loading = current.loading - entry.id) }
            throw cancelled
        }
        val kids = result.getOrDefault(emptyList())
        val error = result.exceptionOrNull()?.let {
            it.message ?: Graph.appContext.getString(R.string.cannot_read, entry.name)
        }
        val applied = applyListingIfCurrent(entry.id, generation, kids, error)
        // Like [load]: a refresh asked for while this read was out may be newer than what it read.
        if (reloadRequested.remove(entry.id) && applied) load(entry)
        if (!applied) return emptyList()
        return kids
    }

    // ---- refresh ----

    fun refresh(dirId: String) {
        finishStartupRestoreForInteraction()
        val entry = findEntry(dirId) ?: return
        if (tree.value.children.containsKey(dirId)) load(entry)
        refreshFolderRow(entry)
    }

    /**
     * Reads [entry]'s own row again: its parent's listing took the item count and the time
     * before this change. A pane that has not listed the folder shows that count on the row.
     */
    private fun refreshFolderRow(entry: XEntry) {
        if (!entry.isDir) return
        scope.launch {
            val fresh = withContext(Dispatchers.IO) {
                runCatching { registry.forEntry(entry).statFolderRow(entry.id) }.getOrNull()
            } ?: return@launch
            tree.update { current ->
                val children = current.children.withFolderRow(fresh)
                if (children === current.children) current else current.copy(children = children)
            }
            // As in applyFileMetadata: a read of the parent under way may have counted before.
            XId.parent(entry.id)?.let { dir -> if (dir in tree.value.loading) reloadRequested += dir }
        }
    }

    /**
     * Writes a saved file's size and time over the cached row. Reloading the parent would mark
     * that folder loading and re-read every child. A read of the parent already under way may
     * have seen the old values and would land over these, so the parent is read again after it.
     */
    fun applyFileMetadata(id: String, size: Long, mtime: Long) {
        tree.update { current ->
            val roots = current.roots.withFileMetadata(id, size, mtime)
            val children = current.children.withFileMetadata(id, size, mtime)
            if (roots === current.roots && children === current.children) current
            else current.copy(roots = roots, children = children)
        }
        XId.parent(id)?.let { dir -> if (dir in tree.value.loading) reloadRequested += dir }
    }

    fun refreshDirty(ids: Set<String>) {
        ids.forEach { refresh(it) }
        // A delete/move may have removed the focused dir. Once the triggered reloads settle,
        // if the focused id no longer exists, fall back to the nearest surviving ancestor.
        scope.launch {
            tree.map { it.loading }.first { it.isEmpty() }
            val focus = focusedDirId.value ?: return@launch
            if (findEntry(focus) == null) {
                var candidate: String? = XId.parent(focus)
                while (candidate != null && findEntry(candidate) == null) {
                    candidate = XId.parent(candidate)
                }
                focusedDirId.value = candidate
            }
        }
    }

    fun refreshAllExpanded() {
        finishStartupRestoreForInteraction()
        reloadRoots()
        val current = tree.value
        current.children.keys.filter { it in current.expanded }.forEach { id ->
            findEntry(id)?.let { load(it) }
        }
    }

    // ---- selection ----

    /** Volumes and the apps/root pseudo-nodes are tree scaffolding, not operable entries. */
    private fun selectable(entry: XEntry): Boolean = when (entry.kind) {
        EntryKind.VOLUME_INTERNAL, EntryKind.VOLUME_SD, EntryKind.VOLUME_USB,
        EntryKind.APPS_ROOT, EntryKind.APP_COMPONENT_GROUP, EntryKind.APP_COMPONENT,
        EntryKind.ROOT, EntryKind.LOCATION, EntryKind.RECYCLE_BIN,
        -> false
        else -> true
    }

    /** The rows shown directly under [entry]; empty for files, closed dirs and unlisted ones. */
    private fun openChildren(entry: XEntry): List<XEntry> {
        val current = tree.value
        if (!entry.isContainer || entry.id !in current.expanded) return emptyList()
        val kids = current.children[entry.id] ?: return emptyList()
        val showHidden = (sortSpec.value ?: SortSpec()).showHidden
        return kids.filter { (showHidden || !it.hidden) && selectable(it) }
    }

    /**
     * Files and closed dirs toggle. An OPEN dir cycles three ways —
     * nothing → the dir itself → every entry inside it → nothing — so unticking a
     * ticked folder hands the selection down to its contents, and single items can then
     * be dropped from there (X-plore's inverse select). The last step clears instead of
     * re-ticking the folder on top of its own children.
     *
     * Whichever way it lands, a dir and anything under it are never selected together:
     * the ops would then process the same bytes twice (copy the folder, then copy its
     * files into the copy), so picking one level always drops the other.
     */
    fun toggleSelect(entry: XEntry) {
        if (!selectable(entry)) return
        val kids = openChildren(entry)
        if (kids.isEmpty()) {
            selection.update { sel ->
                if (entry.id in sel) {
                    sel - entry.id
                } else {
                    sel.filterTo(HashSet()) {
                        !isAncestorOf(it, entry.id) && !isAncestorOf(entry.id, it)
                    } + entry.id
                }
            }
            return
        }
        val kidIds = kids.mapTo(HashSet()) { it.id }
        selection.update { sel ->
            val outside = sel.filterTo(HashSet()) {
                it != entry.id &&
                    !isAncestorOf(it, entry.id) &&
                    !isAncestorOf(entry.id, it)
            }
            when {
                entry.id in sel -> outside + kidIds
                sel.containsAll(kidIds) -> outside
                else -> outside + entry.id
            }
        }
    }

    /**
     * The row last picked by itself, by its key: a range goes from it to the row picked next.
     * Main thread only.
     */
    private var pickedRow: String? = null

    /** Changes the selection as a click on [node] asks. */
    fun pick(node: TreeNode, pick: RowPick) {
        if (!selectable(node.entry)) return
        val nodes = state.value.nodes
        val from = if (pick == RowPick.TOGGLE) -1 else nodes.indexOfFirst { it.key == pickedRow }
        val to = nodes.indexOfFirst { it.key == node.key }
        if (from < 0 || to < 0) {
            pickedRow = node.key
            toggleSelect(node.entry)
            return
        }
        val range = rowRange(nodes, from, to, ::selectable)
        selection.update { if (pick == RowPick.RANGE) range else it.withRange(range) }
    }

    /** Selects the whole folder that the last picked row is in, or else the focused one. */
    fun selectAll() {
        val nodes = state.value.nodes
        val rows = rowsToSelectAll(
            nodes,
            picked = nodes.firstOrNull { it.key == pickedRow && it.entry.id in selection.value },
            focused = nodes.firstOrNull { it.entry.id == focusedDirId.value },
        )
        val ids = rows.mapNotNullTo(HashSet()) { node -> node.entry.id.takeIf { selectable(node.entry) } }
        if (ids.isNotEmpty()) selection.value = ids
    }

    /** What dragging [entry] takes along, itself first: the selection, when it is part of that. */
    fun entriesToDrag(entry: XEntry): List<XEntry> = when {
        !selectable(entry) -> emptyList()
        entry.id in selection.value -> selectionEntries().sortedBy { it.id != entry.id }
        else -> listOf(entry)
    }

    fun clearSelection() {
        pickedRow = null
        selection.value = emptySet()
    }

    /** Drops [ids] and anything selected inside them. Other panes can hold the same rows. */
    fun dropSelection(ids: Set<String>) {
        if (ids.isEmpty()) return
        selection.update { selectionWithoutGone(it, ids) }
    }

    fun selectionEntries(): List<XEntry> {
        val sel = selection.value
        if (sel.isEmpty()) return emptyList()
        val found = LinkedHashMap<String, XEntry>()
        val current = tree.value
        current.roots.forEach { if (it.id in sel) found[it.id] = it }
        current.children.values.forEach { list ->
            list.forEach { if (it.id in sel) found[it.id] = it }
        }
        return found.values.toList()
    }

    // ---- lookups ----

    fun findEntry(id: String): XEntry? {
        val current = tree.value
        current.roots.firstOrNull { it.id == id }?.let { return it }
        current.children.values.forEach { list ->
            list.firstOrNull { it.id == id }?.let { return it }
        }
        return null
    }

    /**
     * The directory represented by the pane breadcrumb. A restored focus that has not been
     * hydrated yet deliberately returns null instead of falling back to another root: the other
     * pane is an operation destination, so a transient fallback must never redirect a copy.
     */
    fun focusedDirEntry(): XEntry? {
        val focused = focusedDirId.value
        return if (focused == null) tree.value.roots.firstOrNull() else findEntry(focused)
    }

    /** Cached siblings of [entry] with the given category (for viewer paging/playlists). */
    fun siblings(entry: XEntry, category: FileCategory): List<XEntry> {
        val parentId = siblingParentId(entry.id, visualParentsOf(tree.value.children))
            ?: return listOf(entry)
        val kids = tree.value.children[parentId] ?: return listOf(entry)
        val sorted = sortEntries(kids, (sortSpec.value ?: SortSpec()).of(parentId))
        return sorted.filter { !it.isDir && FileTypes.categoryOf(it.name, it.mime) == category }
            .ifEmpty { listOf(entry) }
    }

    // ---- tree flattening ----

    /** Filtered+sorted children of one dir, valid while its source list and the sort stand. */
    private class SortedListing(
        val source: List<XEntry>,
        val spec: SortSpec,
        val visible: List<XEntry>,
    )

    // sortedListings is only touched from flatten(), which runs serially inside the
    // `nodes` flow. Without the cache every tree state change (a loading flag flip, one
    // dir's listing landing) re-sorted EVERY expanded directory's children — with a few
    // large dirs open, that's most of the post-listing latency between tap and rows.
    private fun sortedVisible(dirId: String, kids: List<XEntry>, sort: SortSpec): List<XEntry> {
        sortedListings[dirId]?.let { cached ->
            if (cached.source === kids && cached.spec == sort) return cached.visible
        }
        val visible = sortEntries(kids.filter { sort.showHidden || !it.hidden }, sort)
        sortedListings[dirId] = SortedListing(kids, sort, visible)
        return visible
    }

    private fun flatten(
        roots: List<XEntry>,
        expanded: Set<String>,
        children: Map<String, List<XEntry>>,
        loading: Set<String>,
        errors: Map<String, String>,
        sort: SortSpec,
    ): List<TreeNode> {
        sortedListings.keys.retainAll(children.keys)
        val out = ArrayList<TreeNode>(256)

        fun visit(entries: List<XEntry>, depth: Int, guides: List<Boolean>, parentKey: String) {
            entries.forEachIndexed { index, e ->
                val isLast = index == entries.lastIndex
                val isExpanded = e.isContainer && e.id in expanded
                val nodeKey = treeRowKey(parentKey, e.id)
                val kids = if (isExpanded) children[e.id]?.let { sortedVisible(e.id, it, sort.of(e.id)) } else null
                out += TreeNode(
                    entry = e.withListedChildCount(children[e.id], sort.showHidden),
                    key = nodeKey,
                    depth = depth,
                    expanded = isExpanded,
                    loading = e.id in loading,
                    guides = guides,
                    isLastChild = isLast,
                    error = errors[e.id],
                    hasChildRows = !kids.isNullOrEmpty(),
                )
                if (kids != null) visit(kids, depth + 1, guides + !isLast, nodeKey)
            }
        }
        visit(roots, 0, emptyList(), "")
        return out
    }

    private fun sortEntries(entries: List<XEntry>, sort: SortSpec): List<XEntry> {
        val byName = compareBy(String.CASE_INSENSITIVE_ORDER) { e: XEntry -> e.name }
        var cmp: Comparator<XEntry> = when (sort.by) {
            SortBy.NAME -> byName
            SortBy.SIZE -> compareBy<XEntry> { it.size }.then(byName)
            SortBy.DATE -> compareBy<XEntry> { it.mtime }.then(byName)
            SortBy.TYPE -> compareBy<XEntry> { it.extension }.then(byName)
        }
        if (sort.descending) cmp = cmp.reversed()
        if (sort.dirsFirst) cmp = compareByDescending<XEntry> { it.isDir }.then(cmp)
        return entries.sortedWith(cmp)
    }
}
