package app.local1st.files.core.aab

import java.nio.file.FileSystems
import java.nio.file.PathMatcher
import java.nio.file.Paths

/**
 * What a bundle's `BundleConfig.pb` asks for, with bundletool's defaults, which depend on the version
 * that built the bundle.
 */
internal class BundleConfig(message: ProtoMessage) {

    /** The version of bundletool that built the bundle, 1.18.3 as 1_018_003; the newest if it doesn't say. */
    private val version: Int = message.message(1)?.string(2).orEmpty().let { text ->
        if (text.isEmpty()) return@let Int.MAX_VALUE
        val parts = text.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        (0..2).fold(0) { sum, i -> sum * 1000 + (parts.getOrNull(i) ?: 0) }
    }

    /** Whether the bundle makes an app: there are also ones for system modules and for assets alone. */
    val isApp = message.int(8) == 0

    private val optimizations = message.message(2)
    private val nativeLibraries = optimizations?.message(2)
    private val dexFiles = optimizations?.message(3)
    private val compression = message.message(3)

    private val storesNativeLibraries = nativeLibraries?.let { it.int(1) != 0 } ?: (version >= 6_000)

    /** 16 KB at least, so the app's libraries also load on devices with pages of that size. */
    val nativeLibraryAlignment = if (nativeLibraries?.int(2) == ALIGNMENT_64K) 1 shl 16 else 1 shl 14

    private val firstSdkWithStoredDex = when {
        dexFiles != null -> if (dexFiles.int(1) == 0) Int.MAX_VALUE else when (dexFiles.int(2)) {
            1 -> 31
            3 -> 33
            else -> 29
        }
        version >= 1_016_000 -> 29
        version >= 1_011_003 -> 31
        else -> Int.MAX_VALUE
    }

    private val sparseResources = when (optimizations?.message(5)?.int(1) ?: 0) {
        SPARSE_DISABLED -> false
        SPARSE_FROM_SDK_32 -> true
        else -> version >= 1_018_003
    }

    val storesAssetPacks = compression?.int(2) != ASSET_PACKS_COMPRESSED
    val addsLocaleConfig = (message.message(9)?.int(1) ?: 0) != 0

    /** [isInternalOnly] is false for an app that may be moved to an SD card. */
    fun storesNativeLibraries(sdk: Int, isInternalOnly: Boolean) =
        storesNativeLibraries && (sdk >= 28 || isInternalOnly)

    fun storesDex(sdk: Int) = sdk >= firstSdkWithStoredDex

    fun usesSparseResources(sdk: Int) = sparseResources && sdk >= 32

    /** The kinds of targeted asset folders, like `textures#tcf_astc`, of which a device gets one variant. */
    enum class Dimension(val key: String, val number: Int, val since: Int) {
        COUNTRIES("countries", 7, 1_015_007),
        TIER("tier", 6, 1_013_002),
        GROUP("group", 9, 1_018_000),
        TEXTURES("tcf", 4, 10_002),
    }

    /** How a [Dimension] is handled: [stripsSuffix] takes `#tcf_astc` off the folder that is chosen. */
    class Split(val stripsSuffix: Boolean, val defaultValue: String)

    /** The dimensions to choose by. Folders of others are all kept. */
    val splits: Map<Dimension, Split>

    init {
        val splits = LinkedHashMap<Dimension, Split>()
        for (dimension in Dimension.entries) if (version >= dimension.since) splits[dimension] = Split(false, "")
        optimizations?.message(1)?.let { config ->
            config.forEachField {
                if (it != 1) return@forEachField
                val split = config.message
                val number = split.int(1)
                val dimension = Dimension.entries.firstOrNull { known -> known.number == number } ?: return@forEachField
                if (split.int(2) != 0) {
                    splits -= dimension
                } else {
                    val suffix = split.message(3)
                    splits[dimension] = Split((suffix?.int(1) ?: 0) != 0, suffix?.string(2).orEmpty())
                }
            }
        }
        this.splits = splits
    }

    private val storedPaths = HashSet<String>()
    private val storedEndings = ArrayList<Ending>()
    private val storedPatterns = ArrayList<PathMatcher>()

    init {
        compression?.let {
            it.forEachField { field ->
                if (field != 1) return@forEachField
                val glob = it.string
                val ending = Ending.of(glob)
                when {
                    ending != null -> storedEndings += ending
                    glob.none { char -> char in "*?[]{}\\" } -> storedPaths += glob
                    else -> storedPatterns += FileSystems.getDefault().getPathMatcher("glob:$glob")
                }
            }
        }
    }

    /**
     * A glob for all names with an ending like `.[pP][nN][gG]`, optionally only [inFolder]s. Nearly all are
     * of this kind. Build tools list dozens, and this is far quicker than a regular expression on each of
     * thousands of files.
     */
    private class Ending(private val choices: List<String>, private val inFolder: Boolean) {

        fun matches(path: String): Boolean {
            val start = path.length - choices.size
            if (start < 0 || inFolder && '/' !in path) return false
            for (i in choices.indices.reversed()) if (path[start + i] !in choices[i]) return false
            return true
        }

        companion object {
            fun of(glob: String): Ending? {
                val inFolder = glob.startsWith("**/*")
                val rest = glob.removePrefix(if (inFolder) "**/*" else "**")
                if (rest == glob) return null
                val choices = ArrayList<String>()
                var at = 0
                while (at < rest.length) {
                    val char = rest[at++]
                    if (char == '[') {
                        val end = rest.indexOf(']', at)
                        val set = if (end > at) rest.substring(at, end) else return null
                        if (set.any { it in "!^-[\\/" }) return null
                        choices += set
                        at = end + 1
                    } else {
                        if (char in "*?]{}\\" || char == '/' && inFolder) return null
                        choices += char.toString()
                    }
                }
                return Ending(choices, inFolder)
            }
        }
    }

    /** Whether the APK is to have the file at [path] uncompressed because of its name. */
    fun storesPath(path: String): Boolean {
        if (path in storedPaths || storedEndings.any { it.matches(path) }) return true
        val extension = path.substringAfterLast('/').substringAfterLast('.', "")
        if (version < 7_003 && extension in OLD_STORED_EXTENSIONS) return true
        if (storedPatterns.isEmpty()) return false
        val asPath = Paths.get(path)
        return storedPatterns.any { it.matches(asPath) }
    }

    private companion object {
        const val ALIGNMENT_64K = 3
        const val SPARSE_FROM_SDK_32 = 2
        const val SPARSE_DISABLED = 3
        const val ASSET_PACKS_COMPRESSED = 2

        /** What early versions of bundletool never compressed. Later ones leave the list to the build tools. */
        val OLD_STORED_EXTENSIONS = setOf(
            "3g2", "3gp", "3gpp", "3gpp2", "aac", "amr", "awb", "gif", "imy", "jet", "jpeg", "jpg", "m4a", "m4v",
            "mid", "midi", "mkv", "mp2", "mp3", "mp4", "mpeg", "mpg", "ogg", "png", "rtttl", "smf", "wav", "webm",
            "wma", "wmv", "xmf",
        )
    }
}
