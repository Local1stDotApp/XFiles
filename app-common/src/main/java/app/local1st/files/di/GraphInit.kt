package app.local1st.files.di

import android.media.MediaScannerConnection
import android.os.Build
import app.local1st.files.R
import app.local1st.files.core.fs.AppDataAccess
import app.local1st.files.core.fs.AppDataFallback
import app.local1st.files.core.fs.AppsFileSystem
import app.local1st.files.core.fs.ArchiveFileSystem
import app.local1st.files.core.fs.ContentFileSystem
import app.local1st.files.core.fs.DefaultRootsRepository
import app.local1st.files.core.fs.LocalFileSystem
import app.local1st.files.core.fs.MediaIndexSync
import app.local1st.files.core.fs.ResolverDocumentsBackend
import app.local1st.files.core.fs.RootFileSystem
import app.local1st.files.core.fs.SafFileSystem
import app.local1st.files.core.fs.SafLocationActions
import app.local1st.files.core.fs.TrashFileSystem
import app.local1st.files.core.fs.deleteTrashBytes
import app.local1st.files.core.fs.PrefsBinAnswers
import app.local1st.files.core.fs.TrashStore
import app.local1st.files.core.fs.TrashVolume
import app.local1st.files.core.fs.VolumeTrashMover
import app.local1st.files.core.fs.unionFileAndGrantNames
import app.local1st.files.core.fs.writeUtf8Atomically
import java.io.File
import java.nio.file.Files
import app.local1st.files.core.fs.priv.PrivilegedAccess
import app.local1st.files.core.fs.priv.ShizukuGate
import app.local1st.files.core.ops.DefaultOperationEngine
import app.local1st.files.core.search.DefaultSearchEngine
import app.local1st.files.core.search.MediaStoreFileIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Wires concrete implementations into [Graph]. */
fun initGraph(graph: Graph) {
    ShizukuGate.initialize(Graph.appContext)

    // The local fs falls back to the privileged transport for directories File I/O cannot
    // read (Android/data and Android/obb under scoped storage), so share one instance.
    val volumeRoots = {
        runCatching { graph.roots.currentMountedVolumes().map { it.path } }.getOrDefault(emptyList())
    }
    graph.appData = AppDataAccess(Graph.appContext, volumeRoots)
    val safFs = SafFileSystem(
        backend = ResolverDocumentsBackend(Graph.appContext),
        locations = { Graph.safLocations.value.orEmpty() + graph.appData.locations() },
    )
    val appData = AppDataFallback(graph.appData, safFs)
    val rootFs = RootFileSystem(volumeRoots, appData)
    // From Android 11 MediaProvider serves shared storage, and its scanner takes a folder
    // whole and drops the rows of a path that is gone. Before that no file path kept the
    // index in step, and the app does not read it there.
    val mediaIndex = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        MediaIndexSync(
            journal = File(Graph.appContext.noBackupFilesDir, "media-index-journal"),
            scan = { paths, scanned ->
                MediaScannerConnection.scanFile(Graph.appContext, paths.toTypedArray(), null) { path, _ ->
                    scanned(path)
                }
            },
        )
    } else {
        null
    }
    val onChanged: (String) -> Unit = { path -> mediaIndex?.changed(path) }
    val localFs = LocalFileSystem(
        graph.legacySaf,
        privilegedFallback = rootFs,
        volumeRoots = volumeRoots,
        onChanged = onChanged,
        appData = appData,
    )
    val saf = graph.legacySaf
    val trash = TrashStore(
        answers = PrefsBinAnswers(
            Graph.appContext.getSharedPreferences("trash_answers", android.content.Context.MODE_PRIVATE),
        ),
        volumes = {
            graph.roots.currentMountedVolumes().map {
                TrashVolume(
                    rootPath = it.path,
                    label = it.label,
                    writable = it.writable,
                )
            }
        },
        unresolvedVolume = { graph.roots.hasUnresolvedVolume() },
        mover = VolumeTrashMover(saf),
        ensureDirectory = { dir ->
            if (saf != null) saf.ensureDirectory(dir)
            else if (!dir.isDirectory && !dir.mkdirs()) throw java.io.IOException("Cannot create Recycle Bin")
        },
        writeText = { file, text ->
            if (saf != null) saf.writeUtf8(file, text)
            else writeUtf8Atomically(file, text)
        },
        removeTree = { file ->
            if (saf != null) saf.deletePath(file) else deleteTrashBytes(file)
        },
        renameFile = { file, newName ->
            val parent = file.parentFile
            val direct = parent != null && file.renameTo(java.io.File(parent, newName))
            direct || (saf != null && saf.renamePath(file, newName))
        },
        replaceFile = { from, onto ->
            val direct = runCatching {
                from.inputStream().use { input ->
                    onto.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            direct || (saf != null && saf.copyOver(from, onto))
        },
        childNames = { dir ->
            unionFileAndGrantNames(dir.list()?.toList(), saf?.persistedChildNames(dir))
        },
        childIsDirectory = { file -> saf?.persistedIsDirectory(file) },
        grantLength = { file ->
            saf?.persistedDocument(file)?.takeIf { !it.isDirectory }?.size
        },
        readText = { file ->
            if (Files.isSymbolicLink(file.toPath())) {
                null
            } else {
                runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()
                    ?: saf?.readUtf8(file)
            }
        },
        openRead = { file ->
            if (file.isFile) {
                file.inputStream()
            } else {
                val document = saf?.persistedDocument(file)?.takeIf { !it.isDirectory }
                if (document == null) null else saf.openInput(document)
            }
        },
        onChanged = onChanged,
    )
    graph.trash = trash
    graph.fsRegistry.register(localFs)
    graph.fsRegistry.register(
        ArchiveFileSystem(
            volumeRoots = volumeRoots,
            grantStamp = { file ->
                val document = saf?.persistedDocument(file)?.takeIf { !it.isDirectory }
                    ?: return@ArchiveFileSystem null
                document.size to document.lastModified
            },
            openGrant = { file ->
                val document = saf?.persistedDocument(file)?.takeIf { !it.isDirectory }
                    ?: return@ArchiveFileSystem null
                saf.openInput(document)
            },
        ),
    )
    graph.fsRegistry.register(
        AppsFileSystem(Graph.appContext, canBeGranted = { graph.appData.folderOf(it.path) != null }),
    )
    graph.fsRegistry.register(rootFs)
    graph.fsRegistry.register(
        TrashFileSystem(
            trash,
            localFs,
            rootName = Graph.appContext.getString(R.string.recycle_bin),
        ) { volume ->
            Graph.appContext.getString(R.string.recycle_bin_unknown_location, volume)
        },
    )
    graph.fsRegistry.register(safFs)
    graph.fsRegistry.register(ContentFileSystem(Graph.appContext))

    graph.roots = DefaultRootsRepository(
        Graph.appContext,
        favorites = { Graph.favorites.value.orEmpty() },
        safLocations = { Graph.safLocations.value.orEmpty() },
        statById = { id -> Graph.fsRegistry.forId(id).stat(id) },
    )
    graph.locationActions = SafLocationActions(
        Graph.appContext,
        Graph.settings,
        volumes = { graph.roots.volumes() },
        keepGrant = graph.appData::keep,
    )
    graph.opEngine = DefaultOperationEngine(
        Graph.appScope,
        graph.fsRegistry,
        Graph.appContext.cacheDir,
        trash,
        index = mediaIndex,
    )
    // What a process that died had changed and not yet seen scanned.
    if (mediaIndex != null) Graph.appScope.launch(Dispatchers.IO) { mediaIndex.replay() }
    // From Android 11 MediaStore has every shared-storage name, with mediaIndex adding what
    // the app itself changes, so a search of all storage reads it instead of walking each
    // volume. Older releases only rescan it.
    graph.fileNameIndex = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        MediaStoreFileIndex(Graph.appContext)
    } else {
        null
    }
    graph.searchEngine = DefaultSearchEngine(graph.fsRegistry, volumeRoots, index = graph.fileNameIndex)

    Graph.appScope.launch(Dispatchers.IO) { Graph.textDrafts.purge() }

    // Mirror the root-access settings into the process-wide gate consulted by the fs layer.
    // App-lifetime so file operations honor read-only mode even without a UI in the foreground.
    Graph.appScope.launch { Graph.settings.rootEnabled.collect { PrivilegedAccess.enabled = it } }
    Graph.appScope.launch { Graph.settings.rootReadOnly.collect { PrivilegedAccess.readOnly = it } }
    Graph.appScope.launch {
        Graph.settings.privilegedTransport.collect { PrivilegedAccess.preference = it }
    }
}
