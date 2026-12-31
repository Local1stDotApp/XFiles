package app.local1st.files.ui.components

/**
 * Set while the text editor in front holds something not saved. [leave] asks what to do with it,
 * as closing the editor does, for whatever else would take its screen away.
 */
object UnsavedEdits {
    var leave: (() -> Unit)? = null
}
