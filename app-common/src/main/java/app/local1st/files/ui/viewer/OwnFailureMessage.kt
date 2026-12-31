package app.local1st.files.ui.viewer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.RemoteException
import android.util.Size
import androidx.pdf.PdfDocument
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException

/**
 * Calls [onFailure] when a page can't be read, and ends that request as a cancelled one ends, which
 * PdfView passes over.
 *
 * Left to itself, Jetpack PDF 1.0.0-beta01 shows a Snackbar, for which the app would carry most of
 * the old Material and AppCompat views; proguard-rules.pro takes it out of the release builds. It
 * doesn't catch a renderer that keeps timing out at all, and the app would close.
 */
// Delegation passes on the library's hidden methods too; nothing here calls them.
@SuppressLint("RestrictedApi")
internal class OwnFailureMessage(
    private val document: PdfDocument,
    private val onFailure: () -> Unit,
) : PdfDocument by document {

    // What PdfView asks for by itself. A failed selection says nothing there either.
    override suspend fun getPageInfo(pageNumber: Int): PdfDocument.PageInfo =
        reporting { document.getPageInfo(pageNumber) }

    override suspend fun getPageInfo(pageNumber: Int, pageInfoFlags: Long): PdfDocument.PageInfo =
        reporting { document.getPageInfo(pageNumber, pageInfoFlags) }

    override suspend fun getPageContent(pageNumber: Int): PdfDocument.PdfPageContent? =
        reporting { document.getPageContent(pageNumber) }

    override suspend fun getPageLinks(pageNumber: Int): PdfDocument.PdfPageLinks =
        reporting { document.getPageLinks(pageNumber) }

    override fun getPageBitmapSource(pageNumber: Int): PdfDocument.BitmapSource {
        val source = document.getPageBitmapSource(pageNumber)
        return object : PdfDocument.BitmapSource by source {
            override suspend fun getBitmap(scaledPageSizePx: Size, tileRegion: Rect?): Bitmap =
                reporting { source.getBitmap(scaledPageSizePx, tileRegion) }
        }
    }

    private inline fun <T> reporting(request: () -> T): T = try {
        request()
    } catch (error: RemoteException) {
        failed(error)
    } catch (error: TimeoutException) {
        failed(error)
    }

    private fun failed(error: Exception): Nothing {
        onFailure()
        throw CancellationException("The PDF can't be read", error)
    }
}
