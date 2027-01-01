package app.local1st.files.ui.viewer

import app.local1st.files.core.fs.XEntry

/** Payload carried by the Navigation 3 viewer destination. */
sealed interface ViewerRequest {
    data class Image(val items: List<XEntry>, val startIndex: Int) : ViewerRequest
    data class Text(val entry: XEntry, val startEditing: Boolean = false) : ViewerRequest
    data class Hex(val entry: XEntry) : ViewerRequest
    /** A PDF rendered inside XFiles without requiring an installed reader app. */
    data class Pdf(val entry: XEntry) : ViewerRequest
    data class Media(val entry: XEntry, val playlist: List<XEntry>) : ViewerRequest

    /** The file of a viewer that stays with one; null where it goes on through a folder. */
    val singleFile: XEntry?
        get() = when (this) {
            is Text -> entry
            is Hex -> entry
            is Pdf -> entry
            is Image, is Media -> null
        }
}

/**
 * Where in a file a viewer is, for another one to go on from. Each kind of viewer has its own
 * measure: the first [row] on screen for text and hex, the [page] of a PDF, counted from 0, and
 * [positionMs] of a video.
 */
data class ViewerPlace(
    val row: Int = 0,
    val page: Int = 0,
    val positionMs: Long = 0L,
    val paused: Boolean = false,
    /** The charset picked by hand for a text; null when it was detected. */
    val charsetName: String? = null,
    /** What is typed into the file and not saved comes along, as its draft. */
    val withDraft: Boolean = false,
)
