package app.local1st.files.core.fs

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileSaveLocksTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun openingAFileThatIsBeingSaved_leavesTheSavesTemporaryFileAlone() {
        val file = temporaryFolder.newFile("note.txt").apply { writeText("AAAABBBB") }
        val trash = TrashStore(volumes = { emptyList() })
        val temporary = File(file.parentFile, ".note.txt.xfiles-tmp.1")
        var opening: Thread? = null
        var keptWhileSaving = false
        val saving = LocalFileSystem(
            inPlaceMinBytes = 1,
            openInPlace = {
                // In the middle of the save: its temporary file is there, and the file is opened.
                temporary.writeText("half")
                opening = thread { trash.recoverTruncatedEdit(file.path) }.also(::awaitWaitingOrOver)
                keptWhileSaving = temporary.exists()
                RandomAccessFile(it, "rw")
            },
        )

        assertTrue(saving.replaceRanges(entry(file), listOf(ByteRangeEdit(0, 4, "xxxx".toByteArray()))))
        opening!!.join(TIMEOUT_MS)

        assertTrue(keptWhileSaving)
        assertEquals("xxxxBBBB", file.readText())
        // What a save leaves behind is still cleared away once it is over.
        assertFalse(temporary.exists())
    }

    @Test
    fun twoSavesOfOneFile_theSecondSeesWhatTheFirstWrote() {
        val file = temporaryFolder.newFile("note.txt").apply { writeText("AAAABBBB") }
        check(file.setLastModified(file.lastModified() - 60_000))
        val stamp = FileStamp.of(file)
        var second: Thread? = null
        var refused = false
        val other = LocalFileSystem()
        val first = LocalFileSystem(
            inPlaceMinBytes = 1,
            openInPlace = {
                second = thread {
                    try {
                        other.replaceRanges(entry(file), listOf(ByteRangeEdit(4, 8, "zz".toByteArray())), stamp)
                    } catch (_: FileChangedException) {
                        refused = true
                    }
                }.also(::awaitWaitingOrOver)
                RandomAccessFile(it, "rw")
            },
        )

        assertTrue(first.replaceRanges(entry(file), listOf(ByteRangeEdit(0, 4, "xxxx".toByteArray())), stamp))
        second!!.join(TIMEOUT_MS)

        assertTrue(refused)
        assertEquals("xxxxBBBB", file.readText())
    }

    @Test
    fun oneFileHasOneLock_byWhicheverNameOfItsFolder_andAnotherFileHasItsOwn() {
        val folder = temporaryFolder.newFolder("real")
        val alias = File(temporaryFolder.root, "alias")
        Files.createSymbolicLink(alias.toPath(), folder.toPath())
        val inside = AtomicInteger()
        val entered = CountDownLatch(1)

        FileSaveLocks.withLock(File(folder, "note.txt")) {
            val same = thread {
                FileSaveLocks.withLock(File(alias, "Note.txt")) { inside.incrementAndGet() }
            }
            awaitWaitingOrOver(same)
            assertEquals(0, inside.get())
            thread { FileSaveLocks.withLock(File(folder, "other.txt")) { entered.countDown() } }
            assertTrue(entered.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun aFailedSaveGivesTheLockBack() {
        val file = temporaryFolder.newFile("note.txt")
        assertThrows(IOException::class.java) {
            FileSaveLocks.withLock(file) { throw IOException("full") }
        }
        val other = thread { FileSaveLocks.withLock(file) { file.writeText("saved") } }
        other.join(TIMEOUT_MS)
        assertEquals("saved", file.readText())
    }

    /** Until [thread] waits for a lock, or is through without one. */
    private fun awaitWaitingOrOver(thread: Thread) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (thread.state != Thread.State.WAITING && thread.state != Thread.State.TERMINATED) {
            check(System.nanoTime() < end) { "still ${thread.state}" }
            Thread.sleep(1)
        }
    }

    private fun entry(file: File) = XEntry(
        id = XId.file(file.absolutePath),
        name = file.name,
        isDir = false,
        localPath = file.absolutePath,
    )

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
