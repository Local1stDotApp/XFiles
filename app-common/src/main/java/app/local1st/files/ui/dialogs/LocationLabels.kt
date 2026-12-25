package app.local1st.files.ui.dialogs

import app.local1st.files.core.fs.AppDataFolder
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.safLeafLabel

/**
 * Subtitle for a search hit. A bin parent shows the recycle-bin name and the
 * visible folder chain, never `.xfiles-trash/files/<id>`.
 */
internal fun searchHitLocation(parentId: String, volumeRoots: List<String>, binName: String): String {
    if (XId.schemeOf(parentId) == XId.SCHEME_TRASH) return binName
    val path = parentId.substringAfter("://")
    return visibleBinLabel(path, volumeRoots, binName) ?: path
}

/**
 * Details location: the entry's path, without the scheme its id starts with. A bin row's
 * badge is the original folder; every other badge (free space, root mode, "Not available")
 * is not where the entry is.
 *
 * The ids of a granted document tree are the provider's own. Its folders go by the names the
 * tree shows ([nameOf]), or what their ids end with where it has no row for one.
 */
internal fun detailLocationOf(
    entry: XEntry,
    volumeRoots: List<String>,
    binName: String,
    nameOf: (id: String) -> String? = { null },
): String {
    if (entry.scheme == XId.SCHEME_SAF) {
        AppDataFolder.pathOf(entry.id)?.let { return it }
        val parents = generateSequence(XId.parent(entry.id)) { XId.parent(it) }.toList().asReversed()
        return (parents.map { nameOf(it) ?: safLeafLabel(it) } + entry.name).joinToString("/")
    }
    val path = entry.localPath ?: entry.path
    val binLabel = visibleBinLabel(path, volumeRoots, binName) ?: return path
    return entry.badge?.takeIf { it.isNotBlank() } ?: binLabel
}

/**
 * Where a pane is, as a path: the other-pane chip's tooltip and the destination guide name
 * the folder this way. [destination] may still be loading; [focusedDirId] stands in for it.
 */
internal fun paneLocationPath(
    destination: XEntry?,
    focusedDirId: String?,
    volumeRoots: List<String>,
    binName: String,
): String {
    val id = destination?.id ?: focusedDirId ?: return "…"
    if (XId.schemeOf(id) == XId.SCHEME_SAF) return destination?.name ?: "Location"
    if (XId.schemeOf(id) == XId.SCHEME_TRASH) return binName
    val path = id.substringAfter("://")
    visibleBinLabel(path, volumeRoots, binName)?.let { return it }
    return if (id.startsWith("${XId.SCHEME_ROOT}://")) "root:$path" else path.ifBlank { "/" }
}

/** Folder chain under the bin name. Hides `.xfiles-trash/files/<id>`. */
internal fun visibleBinLabel(path: String, volumeRoots: List<String>, binName: String): String? {
    val normalized = if (path.length > 1) path.trimEnd('/') else path
    val inside = TrashPaths.isConcealedBinPath(normalized, volumeRoots)
    if (!inside) return null
    val marker = "/${TrashPaths.DIR_NAME}/files/"
    val idx = normalized.indexOf(marker)
    if (idx < 0) return binName
    val rest = normalized.substring(idx + marker.length)
    val slash = rest.indexOf('/')
    if (slash <= 0 || slash == rest.lastIndex) return binName
    val id = rest.substring(0, slash)
    if (!TrashPaths.isId(id)) return binName
    val relative = rest.substring(slash + 1)
    if (relative.isEmpty()) return binName
    return "$binName/$relative"
}
