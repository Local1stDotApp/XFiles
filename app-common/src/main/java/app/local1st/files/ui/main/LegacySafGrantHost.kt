package app.local1st.files.ui.main

import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withStarted
import app.local1st.files.di.Graph
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Completes one pending API 26-29 secondary-volume write, then lets it retry in place. In every
 * window that can write; the first of them to see the request asks, and when that one is closed
 * without an answer, the next.
 */
@Composable
internal fun LegacySafGrantHost(tell: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
    val saf = Graph.legacySaf ?: return
    val request by saf.pendingGrant.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The same after a rotation, say: the answer still comes to this window then.
    val window = rememberSaveable { UUID.randomUUID().toString() }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val uri = if (result.resultCode == Activity.RESULT_OK) data?.data else null
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                saf.completePendingGrant(uri, data?.flags ?: 0)
            }
            if (error != null) tell(error)
        }
    }

    LaunchedEffect(request?.requestId) {
        val pending = request ?: return@LaunchedEffect
        while (!lifecycle.withStarted { pending.picker.take(window) }) pending.picker.window.first { it == null }
        tell("Grant access to ${pending.volume.label} to finish the write")
        runCatching { launcher.launch(saf.pickerIntent(pending)) }
            .onFailure { error ->
                val message = withContext(Dispatchers.IO) {
                    saf.completePendingGrant(null, 0)
                }
                tell(message ?: error.message ?: "Cannot open storage picker")
            }
    }

    DisposableEffect(Unit) {
        onDispose { if (activity?.isFinishing == true) saf.pendingGrant.value?.picker?.giveBack(window) }
    }
}
