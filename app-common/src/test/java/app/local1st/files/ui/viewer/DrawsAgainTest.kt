package app.local1st.files.ui.viewer

import android.util.Size
import androidx.pdf.PdfDocument
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DrawsAgainTest {
    /** There are no bitmaps on the JVM: this stands for a picture that was drawn. */
    private class Drawn : RuntimeException()

    /** Asks for one picture; the renderer answers with [errors] in turn. The end, and the calls. */
    private fun draw(errors: List<Exception>): Pair<Throwable?, Int> = runBlocking {
        var calls = 0
        val rest = Proxy.newProxyInstance(
            PdfDocument::class.java.classLoader,
            arrayOf(PdfDocument::class.java),
        ) { _, method, _ -> error("unexpected ${method.name}") } as PdfDocument
        val document = object : PdfDocument by rest {
            override fun getPageBitmapSource(pageNumber: Int) = object : PdfDocument.BitmapSource {
                override val pageNumber = pageNumber
                override suspend fun getBitmap(
                    scaledPageSizePx: Size,
                    tileRegion: android.graphics.Rect?,
                ) = throw errors[calls++]

                override fun close() = Unit
            }
        }
        val end = runCatching {
            DrawsAgain(document).getPageBitmapSource(0).getBitmap(Size(1, 1), null)
        }.exceptionOrNull()
        end to calls
    }

    @Test
    fun aPageClosedMeanwhileIsDrawnAgain() {
        val drawn = Drawn()
        val closed = IllegalStateException("Page is closed")
        assertEquals(drawn to 3, draw(listOf(closed, closed, drawn)))
    }

    @Test
    fun aPageThatNeverDrawsEndsWithItsError() {
        val errors = List(DrawsAgain.ATTEMPTS) { IllegalStateException("$it") }
        val (end, calls) = draw(errors)
        assertSame(errors.last(), end)
        assertEquals(DrawsAgain.ATTEMPTS, calls)
    }

    @Test
    fun aCancelledRequestIsNotRepeated() {
        val cancelled = CancellationException("closed")
        assertEquals(cancelled to 1, draw(listOf(cancelled)))
    }
}
