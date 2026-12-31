package app.local1st.files.ui.viewer

import android.util.Size
import androidx.pdf.PdfDocument
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnePageAtATimeTest {
    /** Counts how many calls are inside the renderer at once; each lets others in while it runs. */
    private class Renderer {
        val open = AtomicInteger()
        val most = AtomicInteger()
        val calls = AtomicInteger()

        suspend fun <T> page(result: () -> T): T {
            calls.incrementAndGet()
            most.accumulateAndGet(open.incrementAndGet(), ::maxOf)
            repeat(20) { yield() }
            open.decrementAndGet()
            return result()
        }
    }

    private class Drawn : RuntimeException()

    private fun document(renderer: Renderer): PdfDocument {
        val rest = Proxy.newProxyInstance(
            PdfDocument::class.java.classLoader,
            arrayOf(PdfDocument::class.java),
        ) { _, method, _ -> error("unexpected ${method.name}") } as PdfDocument
        return object : PdfDocument by rest {
            override suspend fun getPageInfo(pageNumber: Int) =
                renderer.page { PdfDocument.PageInfo(pageNumber, 842, 595) }

            override suspend fun getPageInfo(pageNumber: Int, pageInfoFlags: Long) =
                getPageInfo(pageNumber)

            override fun getPageBitmapSource(pageNumber: Int) = object : PdfDocument.BitmapSource {
                override val pageNumber = pageNumber
                // No bitmaps on the JVM; failing also shows that a failed page gives up its turn.
                override suspend fun getBitmap(
                    scaledPageSizePx: Size,
                    tileRegion: android.graphics.Rect?,
                ) = renderer.page<android.graphics.Bitmap> { throw Drawn() }

                override fun close() = Unit
            }
        }
    }

    private suspend fun useAll(document: PdfDocument) = withTimeout(10_000) {
        val start = CompletableDeferred<Unit>()
        (0 until 12).map { page ->
            async(Dispatchers.Default) {
                start.await()
                when (page % 3) {
                    0 -> assertEquals(595, document.getPageInfo(page, 0L).width)
                    1 -> assertEquals(listOf(page, page + 1), document.getPageInfos(page..page + 1, 0L).map { it.pageNum })
                    else -> assertTrue(
                        runCatching { document.getPageBitmapSource(page).getBitmap(Size(1, 1), null) }
                            .exceptionOrNull() is Drawn,
                    )
                }
            }
        }.also { start.complete(Unit) }.awaitAll()
    }

    @Test
    fun measuringAndDrawingNeverOverlap() = runBlocking {
        val renderer = Renderer()
        useAll(OnePageAtATime(document(renderer)))
        assertEquals(16, renderer.calls.get())
        assertEquals(1, renderer.most.get())
    }
}
