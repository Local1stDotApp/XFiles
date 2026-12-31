package app.local1st.files.ui.viewer

import android.os.DeadObjectException
import android.util.Size
import androidx.pdf.PdfDocument
import java.lang.reflect.Proxy
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnFailureMessageTest {
    private fun document(error: Exception): PdfDocument {
        val rest = Proxy.newProxyInstance(
            PdfDocument::class.java.classLoader,
            arrayOf(PdfDocument::class.java),
        ) { _, method, _ -> error("unexpected ${method.name}") } as PdfDocument
        return object : PdfDocument by rest {
            override suspend fun getPageInfo(pageNumber: Int) = throw error
            override suspend fun getPageInfo(pageNumber: Int, pageInfoFlags: Long) = throw error
            override suspend fun getPageContent(pageNumber: Int) = throw error
            override suspend fun getPageLinks(pageNumber: Int) = throw error

            override fun getPageBitmapSource(pageNumber: Int) = object : PdfDocument.BitmapSource {
                override val pageNumber = pageNumber
                override suspend fun getBitmap(
                    scaledPageSizePx: Size,
                    tileRegion: android.graphics.Rect?,
                ) = throw error

                override fun close() = Unit
            }
        }
    }

    /** What each request PdfView makes by itself ends with, and how often the viewer was told. */
    private fun ends(error: Exception): Pair<List<Throwable?>, Int> = runBlocking {
        var told = 0
        val document = OwnFailureMessage(document(error)) { told++ }
        val requests = listOf<suspend () -> Any?>(
            { document.getPageInfo(0) },
            { document.getPageInfo(0, 0L) },
            { document.getPageContent(0) },
            { document.getPageLinks(0) },
            { document.getPageBitmapSource(0).getBitmap(Size(1, 1), null) },
        )
        requests.map { runCatching { it() }.exceptionOrNull() } to told
    }

    @Test
    fun aRendererThatIsGoneIsReportedAndLooksCancelled() {
        for (error in listOf(DeadObjectException(), TimeoutException())) {
            val (ends, told) = ends(error)
            assertTrue(ends.toString(), ends.all { it is CancellationException })
            assertEquals(5, told)
        }
    }

    @Test
    fun anythingElsePassesThrough() {
        val closed = IllegalStateException("closed")
        val (ends, told) = ends(closed)
        assertTrue(ends.toString(), ends.all { it === closed })
        assertEquals(0, told)
    }
}
