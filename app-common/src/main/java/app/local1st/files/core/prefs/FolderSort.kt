package app.local1st.files.core.prefs

/** How the rows of a folder are ordered. */
data class FolderSort(val by: SortBy, val descending: Boolean = false) {
    companion object {
        /**
         * [by] in the direction people look for first: what is new or big at the top, names and
         * types from A to Z.
         */
        fun startingWith(by: SortBy) = FolderSort(by, descending = by == SortBy.DATE || by == SortBy.SIZE)
    }
}

/** One string per folder. Its id goes last: an id can hold any character. */
internal fun encodeFolderSorts(sorts: Map<String, FolderSort>): Set<String> =
    sorts.mapTo(LinkedHashSet()) { (id, sort) -> "${sort.by.name}:${if (sort.descending) "desc" else "asc"}:$id" }

/** The orders [encodeFolderSorts] wrote. One that this version cannot read is left out. */
internal fun decodeFolderSorts(saved: Set<String>?): Map<String, FolderSort> =
    saved.orEmpty().mapNotNull { line ->
        val parts = line.split(':', limit = 3)
        val by = SortBy.entries.firstOrNull { it.name == parts[0] }
        if (by == null || parts.size < 3 || parts[2].isEmpty()) null
        else parts[2] to FolderSort(by, descending = parts[1] == "desc")
    }.toMap()
