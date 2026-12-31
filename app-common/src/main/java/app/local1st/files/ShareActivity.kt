package app.local1st.files

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.local1st.files.core.util.SharedContent

/**
 * XFiles in the share sheet of other apps. Shows nothing: it hands what was shared to
 * [MainActivity], where the person picks the folder. The sheet starts it inside the task of the
 * app that shares, and a browser of its own in there would be a second one beside the person's.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val open = SharedContent.handOver(this, intent)
        try {
            startActivity(open)
        } catch (_: SecurityException) {
            // The app that shares forgot to let its files be read, and one can't pass that on.
            // Some can be read all the same; saving says which can't.
            open.flags = open.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION.inv()
            startActivity(open)
        }
        finish()
    }
}
