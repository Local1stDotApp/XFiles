package app.local1st.files.ui.viewer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.ext.SdkExtensions
import android.util.Size
import androidx.pdf.PdfDocument
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Asks for one thing at a time from a PDF on the Android versions whose renderer can have only one
 * page open.
 *
 * Jetpack PDF 1.0.0-beta01 measures and draws pages side by side all the same. The loser of two such
 * calls fails quietly: a page that couldn't be measured counts as a 400 x 400 square and shows
 * narrow, with its text squeezed, and one that couldn't be drawn stays blank or blurred.
 */
// Delegation passes on the library's hidden methods too; nothing here calls them.
@SuppressLint("RestrictedApi")
internal class OnePageAtATime(private val document: PdfDocument) : PdfDocument by document {
    private val turn = Mutex()

    override suspend fun getPageInfo(pageNumber: Int): PdfDocument.PageInfo =
        turn.withLock { document.getPageInfo(pageNumber) }

    override suspend fun getPageInfo(pageNumber: Int, pageInfoFlags: Long): PdfDocument.PageInfo =
        turn.withLock { document.getPageInfo(pageNumber, pageInfoFlags) }

    // Page by page, so that a page to draw doesn't wait for the whole range.
    override suspend fun getPageInfos(pageRange: IntRange): List<PdfDocument.PageInfo> =
        pageRange.map { getPageInfo(it) }

    override suspend fun getPageInfos(
        pageRange: IntRange,
        pageInfoFlags: Long,
    ): List<PdfDocument.PageInfo> = pageRange.map { getPageInfo(it, pageInfoFlags) }

    override fun getPageBitmapSource(pageNumber: Int): PdfDocument.BitmapSource {
        val source = document.getPageBitmapSource(pageNumber)
        return object : PdfDocument.BitmapSource by source {
            override suspend fun getBitmap(scaledPageSizePx: Size, tileRegion: Rect?): Bitmap =
                turn.withLock { source.getBitmap(scaledPageSizePx, tileRegion) }
        }
    }

    companion object {
        /** The same check as the library's, for the renderer that keeps several pages open. */
        fun ifNeeded(document: PdfDocument): PdfDocument {
            val opensSeveral = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13
            return if (opensSeveral) document else OnePageAtATime(document)
        }
    }
}
