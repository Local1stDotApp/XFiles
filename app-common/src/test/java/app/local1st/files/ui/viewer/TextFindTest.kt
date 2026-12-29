package app.local1st.files.ui.viewer

import app.local1st.files.core.text.RowSearch
import app.local1st.files.core.text.TextMatch
import app.local1st.files.core.text.TextMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFindTest {
    private val text = "one\ntwo\none two\nthree\none\n"

    @Test
    fun startsAtThePlaceOnScreen_andGoesRound() {
        val find = TextFind()
        find.open(TextMatch(1, 0))
        find.search("one")
        assertTrue(find.pending)
        find.show(matches("one"))
        assertFalse(find.pending)
        assertEquals(TextMatch(2, 0), find.current)
        find.step(1)
        assertEquals(TextMatch(4, 0), find.current)
        find.step(1)
        assertEquals(TextMatch(0, 0), find.current)
        find.step(-1)
        assertEquals(TextMatch(4, 0), find.current)
        assertEquals(4, find.reveals)
    }

    @Test
    fun withNothingFurtherDown_theFirstMatchIsNext() {
        val find = TextFind()
        find.open(TextMatch(3, 0))
        find.search("two")
        find.show(matches("two", complete = false))
        // More may still turn up below.
        assertTrue(find.pending)
        assertNull(find.current)
        find.show(matches("two"))
        assertEquals(TextMatch(1, 0), find.current)
    }

    @Test
    fun aLongerQueryStaysAtTheSameMatch_andAnswersToAnOlderOneAreDropped() {
        val find = TextFind()
        find.open(TextMatch(0, 0))
        find.search("t")
        find.show(matches("t"))
        find.step(1)
        assertEquals(TextMatch(2, 4), find.current)
        find.search("tw")
        find.show(matches("t"))
        assertTrue(find.pending)
        find.show(matches("tw"))
        assertEquals(TextMatch(2, 4), find.current)
        find.search("twx")
        find.show(matches("twx"))
        assertNull(find.current)
        assertFalse(find.pending)
    }

    @Test
    fun anEditMovesOnToTheNextMatch_withoutScrolling() {
        val find = TextFind()
        find.open(TextMatch(0, 0))
        find.search("one")
        find.show(matches("one"))
        val reveals = find.reveals
        find.show(matches("one", "xxx\ntwo\none\n"))
        assertEquals(TextMatch(2, 0), find.current)
        assertEquals(reveals, find.reveals)
    }

    @Test
    fun closing_keepsTheQueryAndNothingElse() {
        val find = TextFind()
        find.open(TextMatch(0, 0))
        find.search("one")
        find.show(matches("one"))
        find.close()
        assertNull(find.current)
        assertEquals(0, find.matches.size)
        find.show(matches("one"))
        assertNull(find.current)
        find.open(TextMatch(3, 0))
        assertTrue(find.pending)
        find.show(matches("one"))
        assertEquals(TextMatch(4, 0), find.current)
    }

    private fun matches(query: String, text: String = this.text, complete: Boolean = true): TextMatches {
        val search = RowSearch(query)
        text.lines().forEachIndexed { row, line -> search.add(row, line, continues = false) }
        return search.result(complete)
    }
}
