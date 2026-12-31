package app.local1st.files.ui.viewer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Size
import androidx.pdf.PdfDocument
import kotlinx.coroutines.CancellationException

/**
 * Asks again for a picture whose page was closed while it was being drawn.
 *
 * Jetpack PDF 1.0.0-beta01 keeps a page open to draw it, and closes that one too when it is done
 * with something else on the same page, such as looking up its links. PdfView takes the error for
 * a closed document and passes over it, so the page stayed blank until the next scroll.
 */
// Delegation passes on the library's hidden methods too; nothing here calls them.
@SuppressLint("RestrictedApi")
internal class DrawsAgain(private val document: PdfDocument) : PdfDocument by document {
    override fun getPageBitmapSource(pageNumber: Int): PdfDocument.BitmapSource {
        val source = document.getPageBitmapSource(pageNumber)
        return object : PdfDocument.BitmapSource by source {
            override suspend fun getBitmap(scaledPageSizePx: Size, tileRegion: Rect?): Bitmap {
                repeat(ATTEMPTS - 1) {
                    try {
                        return source.getBitmap(scaledPageSizePx, tileRegion)
                    } catch (cancelledOrDocumentClosed: CancellationException) {
                        throw cancelledOrDocumentClosed
                    } catch (_: IllegalStateException) {
                        // Drawing opens the page again.
                    }
                }
                return source.getBitmap(scaledPageSizePx, tileRegion)
            }
        }
    }

    companion object {
        /** The size, the links and the text of a page, and its release, can each close it once. */
        const val ATTEMPTS = 5
    }
}
