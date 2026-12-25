package app.local1st.files.core.fs

import app.local1st.files.core.fs.priv.PrivilegedAccess
import app.local1st.files.core.fs.priv.PrivilegedTransport
import app.local1st.files.core.fs.priv.ShizukuTransport
import app.local1st.files.core.fs.priv.SuTransport
import app.local1st.files.core.fs.priv.TransportPref
import app.local1st.files.core.fs.priv.shQuote
import app.local1st.files.core.util.FileTypes
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException

/**
 * Privileged filesystem for `root://` ids, backed by the active privileged transport:
 * `su` shell commands when superuser is granted (X-plore's "Root" access), else Shizuku's
 * adb shell for the paths it can reach. Reads/writes files the app otherwise cannot
 * touch (/data, /system, ...).
 *
 * All methods are blocking and must run on Dispatchers.IO. Entries never carry a
 * `localPath` (the paths are unreadable without root), so thumbnails/open-with are skipped
 * and the app's own viewers stream content back through [openIn].
 */
class RootFileSystem(
    /** Volume roots whose `.xfiles-trash` directory is the bin, not a user folder. */
    private val volumeRoots: () -> List<String> = { emptyList() },
    /** For Android/data and Android/obb, which the adb shell cannot read on every Android 11. */
    private val appData: AppDataFallback? = null,
) : XFileSystem {

    override val scheme: String = XId.SCHEME_ROOT

    override fun list(dir: XEntry): List<XEntry> {
        requireEnabled()
        return try {
            listThroughTransport(dir)
        } catch (e: IOException) {
            (appData ?: throw e).list(dir, e)
        }
    }

    private fun listThroughTransport(dir: XEntry): List<XEntry> {
        val path = dir.path
        // stat -L would walk a symlink into the bin and hand back paths that delete follows.
        if (crossesResolvedVolumeBin(path)) return emptyList()
        // Glob absolute paths instead of `cd`-ing in: on some devices (Magisk su + SELinux)
        // the shell can read an app's private data dir but cannot chdir into it — `cd` then
        // fails *silently* (rc=0, cwd stays `/`), which would list `/` under every folder.
        // `${d%/}` drops a trailing slash so the root `/` globs as `/*`, not `//*`.
        // Batched `stat` instead of the old per-file loop that forked a root `stat`
        // process per entry (~30ms each — seconds for /data). The glob is fed through
        // builtin printf + xargs -0 so huge directories never exceed the exec argv
        // limit (a direct `stat "$b"/*` dies with E2BIG around ~20k entries — and
        // silently, since stderr is suppressed). -L follows symlinks so a link to a
        // dir stays browsable; dangling links error out of stat, so a builtin-only
        // loop (zero extra forks) re-emits those, and `:` keeps exit 0.
        val script = buildString {
            append("d=").append(shQuote(path)).append('\n')
            append("[ -d \"\$d\" ] || { echo __XF_ERR__; exit 0; }\n")
            // A directory can pass -d yet not be readable (/data as the Shizuku shell
            // uid): the globs below then match nothing and the listing would come back
            // empty instead of denied. access(2) always passes for root, so su is
            // unaffected; for the shell uid it honors DAC and SELinux alike.
            append("[ -r \"\$d\" ] || { echo __XF_ERR__; exit 0; }\n")
            append("b=\${d%/}\n")
            append("printf '%s\\0' \"\$b\"/* \"\$b\"/.* | xargs -0 stat -L -c '%F|%s|%Y|%n' 2>/dev/null\n")
            append("for p in \"\$b\"/* \"\$b\"/.*; do\n")
            append("  [ -L \"\$p\" ] && [ ! -e \"\$p\" ] && printf 'broken link|0|0|%s\\n' \"\$p\"\n")
            append("done\n")
            append(":\n")
        }
        val output = transportFor(path).exec(script)
        // Exact-first-line match only: data lines carry full paths (stat %n), so a
        // substring check would false-positive on any path containing the marker.
        if (output.lineSequence().firstOrNull() == "__XF_ERR__") {
            throw IOException("Cannot read ${dir.name}")
        }

        val entries = ArrayList<XEntry>()
        val roots = volumeRoots()
        val insideBin = roots.isNotEmpty() && TrashPaths.isInsideVolumeBin(path, roots)
        output.lineSequence().forEach { line ->
            if (line.isEmpty()) return@forEach
            val parts = line.split("|", limit = 4)
            if (parts.size < 4) return@forEach
            val name = parts[3].substringAfterLast('/')
            if (name.isEmpty() || name == "." || name == "..") return@forEach
            val childPath = if (path == "/" || path.isEmpty()) "/$name" else "${path.trimEnd('/')}/$name"
            if (!insideBin && roots.isNotEmpty() &&
                TrashPaths.isConcealedBinPath(childPath, roots)
            ) {
                return@forEach
            }
            val isDir = parts[0] == "directory"
            val size = parts[1].toLongOrNull() ?: 0L
            val mtimeSec = parts[2].toLongOrNull() ?: 0L
            entries += toEntry(path, name, isDir, size, mtimeSec * 1000L)
        }
        return entries
    }

    /**
     * One command for everything below [dir]. Folder by folder, each would start several
     * processes, and /data alone has thousands of folders.
     *
     * The app adds up the lines as they come: the shell's own arithmetic stops at 32 bits, and
     * Android 8 has no awk. `find` does not follow links. What it cannot read it names on stderr,
     * whose line count comes last.
     */
    override fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean) {
        requireEnabled()
        val path = dir.path
        if (crossesResolvedVolumeBin(path)) return
        // /data/user/0 is /data/data mounted a second time.
        val skip = if (path.trimEnd('/') == "/data") "-path /data/user/0 -prune -o " else ""
        val script = buildString {
            append("d=").append(shQuote(path)).append('\n')
            append("[ -d \"\$d\" ] && [ -r \"\$d\" ] || exit 0\n")
            append("exec 4>&1\n")
            append("{ find \"\${d%/}/\" -mindepth 1 ").append(skip).append("-print0 2>&3 |")
            append(" xargs -0 stat -c '%f %s' 2>/dev/null; } 3>&1 >&4 | wc -l\n")
        }
        val unread = transportFor(path).execStream(script).bufferedReader().use { lines ->
            readTally(lines.lineSequence(), into)
        }
        if (unread == null) {
            val refused = IOException("Cannot read ${dir.name}")
            (appData ?: throw refused).tally(dir, into, refused)
            return
        }
        if (unread > 0L) into.unread(unread)
    }

    override fun stat(id: String): XEntry? {
        // Soft-fail when root browsing is off: a pinned/saved root:// id then reads as
        // "gone" (favorites show Not available, session restore falls back) without
        // spawning `su` behind the user's back.
        if (!PrivilegedAccess.enabled) return null
        val path = id.substringAfter("://")
        if (path == "/" || path.isEmpty()) return rootEntry()
        val script = buildString {
            append("p=").append(shQuote(path)).append('\n')
            append("if [ -d \"\$p\" ]; then t=d; ")
            append("elif [ -e \"\$p\" ] || [ -L \"\$p\" ]; then t=f; ")
            append("else echo __XF_NONE__; exit 0; fi\n")
            append("stat -c \"\$t|%s|%Y\" \"\$p\" 2>/dev/null\n")
        }
        val output = runCatching { PrivilegedAccess.active?.exec(script) }.getOrNull() ?: return null
        if (output.contains("__XF_NONE__")) return null
        val line = output.lineSequence().firstOrNull { it.contains('|') } ?: return null
        val parts = line.split("|")
        if (parts.size < 3) return null
        val isDir = parts[0] == "d"
        val size = parts[1].toLongOrNull() ?: 0L
        val mtimeSec = parts[2].toLongOrNull() ?: 0L
        val parentPath = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
        val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        return toEntry(parentPath, name, isDir, size, mtimeSec * 1000L)
    }

    override fun openIn(entry: XEntry): InputStream {
        requireEnabled()
        refuseCrossBin(entry.path, entry.name)
        return transportFor(entry.path).openRead(entry.path)
    }

    override fun openOut(parentDir: XEntry, name: String): OutputStream {
        requireWritable()
        refuseVolumeBinName(parentDir.path, name)
        refuseCrossBin(parentDir.path, name)
        return transportFor(parentDir.path).openWrite(XId.joinPath(parentDir.path, name))
    }

    override fun createFile(parentDir: XEntry, name: String): XEntry {
        requireWritable()
        requireSafeEntryName(name)
        refuseVolumeBinName(parentDir.path, name)
        refuseCrossBin(parentDir.path, name)
        val childPath = XId.joinPath(parentDir.path, name)
        val output = transportFor(parentDir.path).exec(buildString {
            append("p=").append(shQuote(childPath)).append('\n')
            append("if [ -e \"\$p\" ] || [ -L \"\$p\" ]; then echo __XF_EXISTS__; exit 0; fi\n")
            // noclobber makes the create exclusive even if another process wins after the check.
            append("if (set -C; : > \"\$p\") 2>/dev/null; then echo __XF_CREATED__; ")
            append("elif [ -e \"\$p\" ] || [ -L \"\$p\" ]; then echo __XF_EXISTS__; ")
            append("else exit 1; fi\n")
        })
        return when (output.lineSequence().firstOrNull()) {
            "__XF_CREATED__" -> toEntry(
                parentDir.path,
                name,
                isDir = false,
                size = 0L,
                mtime = System.currentTimeMillis(),
            )
            "__XF_EXISTS__" -> throw FileAlreadyExistsException(name)
            else -> throw IOException("Cannot create file $name in ${parentDir.name}")
        }
    }

    override fun mkdir(parentDir: XEntry, name: String): XEntry {
        requireWritable()
        refuseCrossBin(parentDir.path, name)
        refuseVolumeBinName(parentDir.path, name)
        val childPath = XId.joinPath(parentDir.path, name)
        transportFor(parentDir.path).exec("mkdir -p ${shQuote(childPath)}")
        return toEntry(parentDir.path, name, isDir = true, size = -1L, mtime = 0L)
    }

    override fun delete(entry: XEntry) {
        requireWritable()
        refuseFilesystemRoot(entry.path, "Cannot delete ${entry.name}")
        val linkNode = runCatching {
            java.nio.file.Files.isSymbolicLink(java.io.File(entry.path).toPath())
        }.getOrDefault(false)
        if (!linkNode && crossesResolvedVolumeBin(entry.path)) {
            throw IOException("Cannot delete ${entry.name}")
        }
        // Own process: a recursive delete can run for minutes and must not queue
        // every root listing behind it on the persistent shell's lock.
        transportFor(entry.path).execOneShot("rm -rf ${shQuote(entry.path)}")
    }

    override fun rename(entry: XEntry, newName: String): XEntry {
        requireWritable()
        refuseFilesystemRoot(entry.path, "Cannot rename ${entry.name}")
        refuseCrossBin(entry.path, entry.name)
        val parentPath = entry.path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
        refuseVolumeBinName(parentPath, newName)
        val dst = XId.joinPath(parentPath, newName)
        transportFor(entry.path).exec("mv -f ${shQuote(entry.path)} ${shQuote(dst)}")
        return toEntry(parentPath, newName, entry.isDir, entry.size, entry.mtime)
    }

    override fun canWrite(entry: XEntry): Boolean = !PrivilegedAccess.readOnly

    /**
     * The Settings switch must gate every `su` use, not just the Root pane's visibility:
     * pinned root:// favorites and saved sessions keep valid root:// ids around after
     * the user turns the feature off.
     */
    private fun requireEnabled() {
        if (!PrivilegedAccess.enabled) throw IOException("Root browsing is disabled in Settings")
    }

    /** In read-only root mode, any write that would need superuser is refused up front. */
    /** A case variant of `.xfiles-trash` on a volume root is the live bin. `mkdir -p` would reuse it. */
    private fun refuseVolumeBinName(parentPath: String, name: String) {
        if (!name.equals(TrashPaths.DIR_NAME, ignoreCase = true)) return
        if (volumeRoots().any { TrashPaths.samePath(it, parentPath) }) {
            throw IOException("Cannot use $name")
        }
    }

    /** The Root row is writable with su. `rm -rf /` must not follow from its menu. */
    private fun refuseFilesystemRoot(path: String, message: String) {
        if (isFilesystemRoot(path)) throw IOException(message)
    }

    private fun refuseCrossBin(path: String, name: String) {
        if (crossesResolvedVolumeBin(path)) {
            throw IOException("Cannot write $name")
        }
    }

    /**
     * App-UID `realpath` throws `EACCES` on the private directories this transport
     * exists to browse. That failure is not a hop into the bin. When the app cannot
     * resolve the path, ask the same transport that will follow it.
     */
    private fun crossesResolvedVolumeBin(path: String): Boolean {
        val roots = volumeRoots()
        if (TrashPaths.crossesVolumeBin(path, roots)) return true
        if (roots.isEmpty()) return false
        if (runCatching { java.io.File(path).canonicalPath }.isSuccess) return false
        val resolved = privilegedCanonical(path) ?: return false
        val lexicalInside = TrashPaths.isInsideVolumeBin(path, roots)
        val resolvedRoots = roots.flatMap { root ->
            listOfNotNull(
                root,
                runCatching { java.io.File(root).canonicalPath }.getOrNull(),
                privilegedCanonical(root),
            )
        }
        return lexicalInside != TrashPaths.isInsideVolumeBin(resolved, resolvedRoots)
    }

    private fun privilegedCanonical(path: String): String? {
        if (!PrivilegedAccess.enabled) return null
        val transport = runCatching { transportFor(path) }.getOrNull() ?: return null
        val output = runCatching {
            transport.exec("p=${shQuote(path)}\nreadlink -f \"\$p\" 2>/dev/null\n")
        }.getOrNull() ?: return null
        return output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/") }
    }

    private fun requireWritable() {
        requireEnabled()
        if (PrivilegedAccess.readOnly) throw IOException("Read-only root mode — enable writes in Settings")
    }

    /**
     * `/` is not su-only. Shell (Shizuku) can list it and enter `/system`, `/proc`,
     * `/storage`, Android/data — just not `/data` / `/data/data`. Prefer whatever
     * transport is already live; when nothing is live, retry `su` only for a stale
     * miss (see [shouldRetrySuForFilesystemRoot]).
     */
    private fun transportFor(path: String): PrivilegedTransport {
        requireEnabled()
        // Snapshot before reading `active`: on a cold cache that getter itself probes
        // su, and a retry right after that fresh failure would spawn su again — a
        // second Magisk prompt in the same call.
        val suKnownBeforeActive = SuTransport.cachedAvailability()
        PrivilegedAccess.active?.let { return it }
        if (shouldRetrySuForFilesystemRoot(path, PrivilegedAccess.preference, suKnownBeforeActive)) {
            SuTransport.reset()
            if (SuTransport.isAvailable()) return SuTransport
        }
        throw IOException(rootTransportUnavailableMessage(PrivilegedAccess.preference))
    }

    private fun toEntry(
        parentPath: String,
        name: String,
        isDir: Boolean,
        size: Long,
        mtime: Long,
    ): XEntry {
        val childPath = XId.joinPath(parentPath, name)
        return XEntry(
            id = XId.root(childPath),
            name = name,
            isDir = isDir,
            size = if (isDir) -1L else size,
            mtime = mtime,
            mime = if (isDir) null else FileTypes.mimeOf(name),
            hidden = name.startsWith("."),
            canRead = true,
            canWrite = !PrivilegedAccess.readOnly,
            kind = if (isDir) EntryKind.DIR else EntryKind.FILE,
            localPath = null,
        )
    }

    companion object {
        const val ROOT_ID = "${XId.SCHEME_ROOT}://" + "/"

        /**
         * The "Root" pane entry ("/"). Always `root://` — never a hollow `file:///` listing.
         * The badge uses the last `su` probe only, so drawing the home screen does not
         * launch Magisk. Expanding the row is what retries the grant.
         */
        fun rootEntry(): XEntry {
            val suKnown = SuTransport.cachedAvailability()
            val shizukuCoversData = ShizukuTransport.isAvailable() &&
                PrivilegedAccess.preference != TransportPref.SU &&
                PrivilegedAccess.preference != TransportPref.OFF
            return XEntry(
                id = ROOT_ID,
                name = "Root",
                isDir = true,
                kind = EntryKind.ROOT,
                canRead = true,
                canWrite = suKnown != false && !PrivilegedAccess.readOnly,
                badge = rootTreeBadge(suKnown, shizukuCoversData, PrivilegedAccess.readOnly),
                localPath = null,
            )
        }
    }
}

/**
 * Adds up the output of [RootFileSystem.tally]'s command: `<mode in hex> <size>` for everything in
 * the folder, then a line with the number of folders `find` could not read, which is returned.
 * Null without that line: the command did not get to its end.
 */
internal fun readTally(lines: Sequence<String>, into: FolderTally): Long? {
    var unread: Long? = null
    for (line in lines) {
        val mode = line.substringBefore(' ', "")
        if (mode.isEmpty()) {
            unread = line.trim().toLongOrNull()
            continue
        }
        val size = line.substring(mode.length + 1).toLongOrNull() ?: continue
        if (mode.length == 4 && mode[0] == '4') into.folders(1L) else into.file(size)
    }
    return unread
}

internal fun isFilesystemRoot(path: String): Boolean {
    val trimmed = path.trim()
    return trimmed.isEmpty() || trimmed == "/"
}

internal fun rootTreeBadge(
    suKnown: Boolean?,
    shizukuCoversData: Boolean,
    readOnly: Boolean,
): String = when {
    suKnown == true -> if (readOnly) "Superuser · read-only" else "Superuser · /"
    shizukuCoversData -> if (readOnly) "Shizuku · read-only" else "Shizuku · /"
    suKnown == false -> "Not available"
    else -> if (readOnly) "Superuser · read-only" else "Superuser · /"
}

/**
 * Whether opening `/` should retry a previously failed `su` probe, so a Magisk grant
 * issued after a denial can land. Only a *stale* miss retries — one recorded before this
 * call. [suKnownBeforeActive] == null means the probe inside [PrivilegedAccess.active]
 * just ran (and failed) for this very call; probing again would only repeat the Magisk
 * prompt that was just denied.
 */
internal fun shouldRetrySuForFilesystemRoot(
    path: String,
    preference: TransportPref,
    suKnownBeforeActive: Boolean?,
): Boolean = isFilesystemRoot(path) &&
    suKnownBeforeActive == false &&
    (preference == TransportPref.SU || preference == TransportPref.AUTO)

internal fun rootTransportUnavailableMessage(preference: TransportPref): String = when (preference) {
    TransportPref.OFF -> FILESYSTEM_ROOT_TRANSPORT_OFF_MESSAGE
    TransportPref.SHIZUKU ->
        "Shizuku is not running. Start it to browse /, or set Access method in Settings to Auto or Root (su)."
    // Forced su never falls back to Shizuku, so starting it would not help here.
    TransportPref.SU ->
        "Root access is unavailable. $SUPERUSER_GRANT_HINT, or set Access method in Settings to Auto or Shizuku."
    TransportPref.AUTO ->
        "Root access is unavailable. $SUPERUSER_GRANT_HINT, or start Shizuku to browse /."
}

/**
 * Where the grant happens. Magisk 31.1 removed the prompt that used to appear when an app ran
 * `su`: an app that is not already allowed in its Superuser tab is refused without any UI, so
 * "grant superuser" alone no longer tells the user what to do.
 */
private const val SUPERUSER_GRANT_HINT =
    "Allow XFiles superuser access in your root manager (Magisk 31.1 and later no longer ask)"

/** The access method is Off: point at that setting, not at a missing su grant. */
internal const val FILESYSTEM_ROOT_TRANSPORT_OFF_MESSAGE =
    "Access method is set to Off in Settings."
