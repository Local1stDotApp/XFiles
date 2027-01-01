package app.local1st.files

import android.app.ActivityManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import app.local1st.files.ui.theme.AppTheme
import app.local1st.files.ui.theme.applyEdgeToEdge
import app.local1st.files.ui.window.FileWindowScreen
import app.local1st.files.ui.window.FileWindowTarget

/**
 * One file in one viewer, in a window of its own; the system places it and lists it in Recents.
 * It needs no browser: it finds its file by the id in the intent, also after the app was closed.
 */
class FileWindowActivity : ComponentActivity() {
    /** How often text typed in the browser's window has come along. */
    private var draftsBrought by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        applyEdgeToEdge()
        super.onCreate(savedInstanceState)
        val target = FileWindowTarget.of(intent)
        if (target == null) {
            finish()
            return
        }
        nameTask(target.name)
        if (savedInstanceState == null && target.place.withDraft) draftsBrought++
        setContent {
            AppTheme {
                // Exposes testTags as resource-ids, as MainActivity does.
                Box(Modifier.semantics { testTagsAsResourceId = true }) {
                    FileWindowScreen(target, draftsBrought, onOpenBrowser = ::openBrowser, onClose = ::finish)
                }
            }
        }
    }

    /** Asked for again while it is open: it comes to the front as it is. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (FileWindowTarget.of(intent)?.place?.withDraft == true) draftsBrought++
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyEdgeToEdge()
    }

    /** Keys that no view had a use for. Esc is Back, which closes the window at last. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && event.repeatCount == 0) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun nameTask(name: String) {
        setTaskDescription(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityManager.TaskDescription.Builder().setLabel(name).build()
            } else {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(name)
            },
        )
    }

    private fun openBrowser() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
