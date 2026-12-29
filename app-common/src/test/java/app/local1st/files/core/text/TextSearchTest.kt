package app.local1st.files.core.text

import java.nio.charset.Charset
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSearchTest {

    @Test
    fun findsEveryMatch_whateverTheCase() {
        assertEquals(
            listOf(TextMatch(0, 0), TextMatch(0, 6), TextMatch(2, 2)),
            find("Alpha ALPHA\nbeta\n--alpha\n", "alpha").all(),
        )
        assertEquals(listOf(TextMatch(0, 1)), find("«ПРИВЕТ»\n", "привет").all())
        assertEquals(listOf(TextMatch(1, 0)), find("世\n你好，世界\n", "你好").all())
    }

    @Test
    fun matchesDoNotOverlap_andNoneRunsOverALineEnd() {
        assertEquals(listOf(TextMatch(0, 0), TextMatch(0, 2)), find("aaaaa\n", "aa").all())
        assertEquals(0, find("ab\ncd\n", "bc").size)
        assertEquals(0, find("", "a").size)
    }

    @Test
    fun readsTheFilesOwnEncoding() {
        val gbk = Charset.forName("GB18030")
        val matches = find("甲\n你好，世界\n", "世界", charset = gbk)
        assertEquals(listOf(TextMatch(1, 3)), matches.all())
    }

    @Test
    fun aMatchOverTheBreakOfALongLine_isFoundOnce() {
        val line = "x".repeat(60) + "needle" + "y".repeat(60) + "needle"
        for (rowBytes in 8..70) {
            val index = index(line + "\nneedle\n", rowBytes)
            val matches = find(index, "NEEDLE")
            assertEquals("rows of $rowBytes", 3, matches.size)
            for (match in matches.all()) {
                val text = index.rows(match.row, 3).joinToString("").substring(match.column)
                assertTrue("rows of $rowBytes: $match", text.startsWith("needle"))
            }
        }
    }

    @Test
    fun aMatchOverTheBreak_isMarkedOnBothRows() {
        val index = index("x".repeat(MAX_ROW_BYTES - 2) + "needle\n", MAX_ROW_BYTES)
        val rows = index.rows(0, 2)
        val matches = find(index, "needle")
        val first = matches.marks(0, rows[0]) { null }.single()
        val second = matches.marks(1, rows[1]) { rows[0] }.single()
        assertEquals("ne", rows[0].substring(first.start, first.end))
        assertEquals("edle", rows[1].substring(second.start, second.end))
        assertEquals(first.match, second.match)
    }

    @Test
    fun marksFollowTheTextThatIsThere() {
        val matches = find("one two one\n", "one")
        assertEquals(listOf(0 to 3, 8 to 11), matches.marks(0, "one two one") { null }.map { it.start to it.end })
        // Edited since the search: only what still reads as the query is marked.
        assertEquals(listOf(8 to 11), matches.marks(0, "xne two one") { null }.map { it.start to it.end })
        assertEquals(0, matches.marks(0, "") { null }.size)
        assertEquals(0, matches.marks(1, "one") { "one two one" }.size)
    }

    @Test
    fun stepsFromAnyPosition() {
        val matches = find("a\nb a\nc\na\n", "a")
        assertEquals(0, matches.firstFrom(0))
        assertEquals(1, matches.firstFrom(0, 1))
        assertEquals(1, matches.firstFrom(1, 2))
        assertEquals(2, matches.firstFrom(1, 3))
        assertEquals(3, matches.firstFrom(4))
        assertEquals(2, matches.indexOf(TextMatch(3, 0)))
        assertEquals(-1, matches.indexOf(TextMatch(2, 0)))
    }

    @Test
    fun stopsAtTheLimit_andSaysSo() = runBlocking {
        val index = index("a\n".repeat(50))
        var last = TextMatches.None
        index.find("a", limit = 10) { last = it }
        assertEquals(10, last.size)
        assertTrue(last.capped)
        index.find("a", limit = 50) { last = it }
        assertEquals(50, last.size)
        assertFalse(last.capped)
    }

    @Test
    fun runsWhileTheRowsAreStillBeingFound() = runBlocking {
        val lines = 300_000
        val bytes = "a line with a needle\n".repeat(lines).toByteArray()
        val index = TextRowIndex(ArrayByteWindow(bytes))
        var last = TextMatches.None
        val search = async(Dispatchers.IO) { index.find("needle", limit = lines) { last = it } }
        async(Dispatchers.IO) { index.scan {} }.await()
        search.await()
        assertTrue(last.complete)
        assertEquals(lines, last.size)
        assertEquals(TextMatch(lines - 1, 14), last[lines - 1])
    }

    @Test
    fun edits_moveAddAndRemoveMatches() {
        val text = (0 until 200).joinToString("") { if (it % 10 == 0) "needle $it\n" else "line $it\n" }
        val index = index(text)
        val doc = EditDocument(ArrayByteWindow(text.toByteArray()), index, chunkBytes = 200)
        val inFile = find(index, "needle")
        assertSame(doc, index, inFile)

        doc.install(doc.prepareLoad(100)!!)!!
        assertSame(doc, index, inFile)

        assertNotNull(doc.replace(100, "gone\n\nneedle needle", 5))
        assertSame(doc, index, inFile)
        assertEquals(21, doc.find(inFile).size)

        // A second stretch, further up, moves the first one.
        val upper = doc.install(doc.prepareLoad(20)!!)!!
        assertNotNull(doc.replace(upper.row, "needle\nneedle\nneedle", 0))
        assertSame(doc, index, inFile)

        doc.undo()
        doc.undo()
        assertSame(doc, index, inFile)
        assertEquals(20, doc.find(inFile).size)
    }

    /** What the document finds is what a search of the rows it shows finds. */
    private fun assertSame(doc: EditDocument, index: TextRowIndex, inFile: TextMatches) {
        val expected = ArrayList<TextMatch>()
        for (i in 0 until doc.size) {
            val row = doc.rowText(i) ?: index.rows(doc.fileRow(i), 1).single()
            Regex("needle").findAll(row).forEach { expected.add(TextMatch(i, it.range.first)) }
        }
        assertEquals(expected, doc.find(inFile).all())
    }

    private fun TextMatches.all() = (0 until size).map { get(it) }

    private fun index(text: String, rowBytes: Int = MAX_ROW_BYTES, charset: Charset = Charsets.UTF_8) =
        TextRowIndex(ArrayByteWindow(text.toByteArray(charset)), rowBytes, charset = charset)
            .also { runBlocking { it.scan {} } }

    private fun find(index: TextRowIndex, query: String): TextMatches {
        var last = TextMatches.None
        runBlocking { index.find(query) { last = it } }
        assertTrue(last.complete)
        return last
    }

    private fun find(text: String, query: String, charset: Charset = Charsets.UTF_8) =
        find(index(text, charset = charset), query)
}
