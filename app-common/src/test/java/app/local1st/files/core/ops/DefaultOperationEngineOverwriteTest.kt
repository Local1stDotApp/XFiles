package app.local1st.files.core.ops

import app.local1st.files.core.fs.FsRegistry
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XFileSystem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DefaultOperationEngineOverwriteTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun failedCopyDeletesTheDest() {
        val srcFs = ExactStatFoldingFs("memsrc")
        val destFs = ExactStatFoldingFs("memdst")
        val registry = FsRegistry()
        registry.register(srcFs)
        registry.register(destFs)
        val engine = DefaultOperationEngine(scope, registry, temporaryFolder.root)

        val dest = XEntry(id = "memdst://box", name = "box", isDir = true)
        val srcDir = XEntry(id = "memsrc://box", name = "box", isDir = true)
        srcFs.addDir(srcDir.id)
        destFs.addDir(dest.id)
        destFs.addFile("memdst://box/payload.bin", "payload.bin", "KEEP\n".toByteArray())
        srcFs.addFile("memsrc://box/payload.bin", "payload.bin", "NEW\n".toByteArray())
        val src = srcFs.stat("memsrc://box/payload.bin")!!
        srcFs.failRead = true

        val running = engine.submit(FileOp.Copy(sources = listOf(src), destDir = dest))
        waitUntil { running.pendingConflict.value != null || running.progress.value.state.isTerminal }
        if (running.pendingConflict.value != null) {
            running.resolveConflict(ConflictResolution(ConflictChoice.OVERWRITE))
        }
        waitUntil { running.progress.value.state.isTerminal }
        assertEquals(OpState.FAILED, running.progress.value.state)
        assertTrue(
            "failed overwrite must not leave truncated dest, got ${destFs.list(dest).map { it.name }}",
            destFs.list(dest).none { it.name.equals("payload.bin", ignoreCase = true) },
        )
    }

    @Test
    fun destCommitFailureDeletesLeftover() {
        val srcFs = ExactStatFoldingFs("memsrc")
        val destFs = ExactStatFoldingFs("memdst")
        destFs.throwOnClose = true
        val registry = FsRegistry()
        registry.register(srcFs)
        registry.register(destFs)
        val engine = DefaultOperationEngine(scope, registry, temporaryFolder.root)

        val dest = XEntry(id = "memdst://box", name = "box", isDir = true)
        val srcDir = XEntry(id = "memsrc://box", name = "box", isDir = true)
        srcFs.addDir(srcDir.id)
        destFs.addDir(dest.id)
        srcFs.addFile("memsrc://box/payload.bin", "payload.bin", "NEW\n".toByteArray())
        val src = srcFs.stat("memsrc://box/payload.bin")!!

        val running = engine.submit(FileOp.Copy(sources = listOf(src), destDir = dest))
        waitUntil { running.progress.value.state.isTerminal }
        assertEquals(OpState.FAILED, running.progress.value.state)
        assertTrue(
            "failed dest commit must not leave leftover, got ${destFs.list(dest).map { it.name }}",
            destFs.list(dest).none { it.name.equals("payload.bin", ignoreCase = true) },
        )
    }

    @Test
    fun failedCopyDeletesDestEvenIfCloseThrows() {
        val srcFs = ExactStatFoldingFs("memsrc")
        val destFs = ExactStatFoldingFs("memdst")
        destFs.throwOnClose = true
        val registry = FsRegistry()
        registry.register(srcFs)
        registry.register(destFs)
        val engine = DefaultOperationEngine(scope, registry, temporaryFolder.root)

        val dest = XEntry(id = "memdst://box", name = "box", isDir = true)
        val srcDir = XEntry(id = "memsrc://box", name = "box", isDir = true)
        srcFs.addDir(srcDir.id)
        destFs.addDir(dest.id)
        srcFs.addFile("memsrc://box/payload.bin", "payload.bin", "NEW\n".toByteArray())
        val src = srcFs.stat("memsrc://box/payload.bin")!!
        srcFs.failRead = true

        val running = engine.submit(FileOp.Copy(sources = listOf(src), destDir = dest))
        waitUntil { running.progress.value.state.isTerminal }
        assertEquals(OpState.FAILED, running.progress.value.state)
        assertTrue(
            "close() throw must not skip leftover delete, got ${destFs.list(dest).map { it.name }}",
            destFs.list(dest).none { it.name.equals("payload.bin", ignoreCase = true) },
        )
    }

    private val OpState.isTerminal: Boolean
        get() = this == OpState.DONE || this == OpState.FAILED || this == OpState.CANCELLED

    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("timed out")
            }
            Thread.sleep(10)
        }
    }
}

private class ExactStatFoldingFs(override val scheme: String) : XFileSystem {
    private val dirs = ConcurrentHashMap.newKeySet<String>()
    private val files = ConcurrentHashMap<String, Pair<String, ByteArray>>()
    @Volatile var failRead = false
    @Volatile var throwOnClose = false

    fun addDir(id: String) {
        dirs.add(id)
    }

    fun addFile(id: String, name: String, bytes: ByteArray) {
        files[id] = name to bytes
    }

    fun payload(id: String): String = files[id]?.second?.toString(Charsets.UTF_8).orEmpty()

    override fun list(dir: XEntry): List<XEntry> {
        val prefix = if (dir.id.endsWith("/")) dir.id else "${dir.id}/"
        val out = ArrayList<XEntry>()
        for (id in dirs) {
            if (isDirectChild(prefix, id)) {
                out += XEntry(id = id, name = id.substringAfterLast('/'), isDir = true)
            }
        }
        for ((id, pair) in files) {
            if (isDirectChild(prefix, id)) {
                out += XEntry(id = id, name = pair.first, isDir = false, size = pair.second.size.toLong())
            }
        }
        return out
    }

    override fun stat(id: String): XEntry? {
        if (dirs.contains(id)) {
            return XEntry(id = id, name = id.substringAfterLast('/'), isDir = true)
        }
        val pair = files[id] ?: return null
        if (pair.first != id.substringAfterLast('/')) return null
        return XEntry(id = id, name = pair.first, isDir = false, size = pair.second.size.toLong())
    }

    override fun openIn(entry: XEntry): InputStream {
        if (failRead) {
            return object : InputStream() {
                override fun read(): Int = throw java.io.IOException("forced-read-fail")
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    throw java.io.IOException("forced-read-fail")
            }
        }
        val bytes = files[entry.id]?.second ?: throw java.io.IOException("missing ${entry.id}")
        return ByteArrayInputStream(bytes)
    }

    override fun openOut(parentDir: XEntry, name: String): OutputStream {
        val id = parentDir.id.trimEnd('/') + "/" + name
        return object : ByteArrayOutputStream() {
            override fun close() {
                files[id] = name to toByteArray()
                super.close()
                if (throwOnClose) throw java.io.IOException("close failed")
            }
        }
    }

    override fun createFile(parentDir: XEntry, name: String): XEntry =
        throw java.io.IOException("createFile not implemented")

    override fun mkdir(parentDir: XEntry, name: String): XEntry {
        val id = parentDir.id.trimEnd('/') + "/" + name
        dirs.add(id)
        return XEntry(id = id, name = name, isDir = true)
    }

    override fun delete(entry: XEntry) {
        dirs.remove(entry.id)
        files.remove(entry.id)
    }

    override fun rename(entry: XEntry, newName: String): XEntry =
        throw java.io.IOException("rename not implemented")

    override fun canWrite(entry: XEntry): Boolean = true

    private fun isDirectChild(prefix: String, id: String): Boolean {
        if (!id.startsWith(prefix)) return false
        val rest = id.substring(prefix.length)
        return rest.isNotEmpty() && !rest.contains('/')
    }
}
