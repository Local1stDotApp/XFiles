package app.local1st.files.core.aab

import app.local1st.files.core.aab.BundleConfig.Dimension

/**
 * Chooses among a module's targeted asset folders, which come in variants for different devices:
 * `textures#tcf_astc`, `textures#tcf_etc2` and perhaps a plain `textures` for all others. A folder can
 * be targeted by two of the [Dimension]s at once. Languages are another suffix, but an APK has them all.
 */
internal class TargetedFolders(
    paths: Collection<String>,
    private val config: BundleConfig,
    private val device: BundleDevice,
) {

    /** A folder's path without the suffixes of its last part, and those by their dimension. */
    private class Folder(val path: String, val suffixes: Map<Dimension, String>)

    private val folders = HashMap<String, Folder>()

    /** The chosen value for each [Folder.path] that has variants, where null is the one without a suffix. */
    private val chosen = HashMap<String, Map<Dimension, String?>>()

    init {
        val variants = HashMap<String, LinkedHashSet<Map<Dimension, String>>>()
        for (path in paths) {
            if (!path.startsWith(ASSETS) || !config.splits.keys.any { "#${it.key}_" in path }) continue
            foldersOf(path) { folder -> folders.getOrPut(folder) { parse(folder) } }
        }
        // Folders without a suffix count where others have the same path with one.
        val targeted = folders.values.filter { it.suffixes.isNotEmpty() }.mapTo(HashSet()) { it.path }
        if (targeted.isNotEmpty()) for (path in paths) {
            if (path.startsWith(ASSETS)) foldersOf(path) { name ->
                val folder = folders[name] ?: if (name in targeted) Folder(name, emptyMap()) else return@foldersOf
                if (folder.path in targeted) variants.getOrPut(folder.path) { LinkedHashSet() } += folder.suffixes
            }
        }
        for ((path, suffixes) in variants) chosen[path] = choose(suffixes)
    }

    /** Where in the APK the asset at [path] goes, or null if a folder it is in is not for this device. */
    fun pathInApk(path: String): String? {
        if (chosen.isEmpty()) return path
        val result = StringBuilder(ASSETS.length + path.length).append(ASSETS)
        foldersOf(path) { name ->
            val folder = folders[name] ?: Folder(name, emptyMap())
            chosen[folder.path]?.let { choice ->
                if (choice.any { (dimension, value) -> folder.suffixes[dimension] != value }) return null
            }
            var part = name.substringAfterLast('/')
            for ((dimension, value) in folder.suffixes) {
                if (config.splits.getValue(dimension).stripsSuffix) part = part.replace("#${dimension.key}_$value", "")
            }
            result.append(part).append('/')
        }
        return result.append(path.substringAfterLast('/')).toString()
    }

    private inline fun foldersOf(path: String, action: (String) -> Unit) {
        var end = path.indexOf('/', ASSETS.length)
        while (end > 0) {
            action(path.substring(0, end))
            end = path.indexOf('/', end + 1)
        }
    }

    private fun parse(folder: String): Folder {
        val suffixes = LinkedHashMap<Dimension, String>()
        var part = folder.substringAfterLast('/')
        for (suffix in part.split('#').drop(1)) {
            val dimension = config.splits.keys.firstOrNull { suffix.startsWith("${it.key}_") } ?: continue
            suffixes[dimension] = suffix.substring(dimension.key.length + 1)
            part = part.replace("#$suffix", "")
        }
        return Folder(folder.substringBeforeLast('/') + "/" + part, suffixes)
    }

    /** Narrows [variants] down by one dimension after the other, so there is always one left. */
    private fun choose(variants: Set<Map<Dimension, String>>): Map<Dimension, String?> {
        val result = HashMap<Dimension, String?>()
        var left: Collection<Map<Dimension, String>> = variants
        for (dimension in config.splits.keys) {
            if (left.all { dimension !in it }) continue
            val values = left.mapNotNullTo(LinkedHashSet()) { it[dimension] }
            val value = choose(dimension, values, hasPlain = left.any { dimension !in it })
            result[dimension] = value
            left = left.filter { it[dimension] == value }
        }
        return result
    }

    private fun choose(dimension: Dimension, values: Set<String>, hasPlain: Boolean): String? {
        if (dimension == Dimension.TEXTURES) device.textureFormats().firstOrNull { it in values }?.let { return it }
        if (hasPlain) return null
        // Which tier, group or country set a device belongs to is up to Google Play. A bundle names the value
        // for all others; by convention it is tier 0 and the group "other".
        val default = config.splits.getValue(dimension).defaultValue
        return listOf(default, "0", "other").firstOrNull { it in values } ?: values.minOrNull()
    }

    private companion object {
        const val ASSETS = "assets/"
    }
}
