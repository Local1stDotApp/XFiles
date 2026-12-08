package app.local1st.files.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.local1st.files.R

/**
 * The one-time ask for feedback, floating over the tree a week into use. Either button ends it;
 * Send feedback stays in Settings › About afterwards.
 */
@Composable
fun FeedbackTipCard(
    onSendFeedback: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .testTag("xfiles_feedback_tip"),
        shape = RoundedCornerShape(28.dp),
        // No shadow: the browser blurs what passes under it, as under the toolbar.
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(start = 24.dp, end = 12.dp, top = 20.dp, bottom = 8.dp)) {
            Text(
                stringResource(R.string.feedback_tip_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 12.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.feedback_tip_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End),
            ) {
                TextButton(onClick = onClose, modifier = Modifier.testTag("xfiles_feedback_tip_close")) {
                    Text(stringResource(R.string.close))
                }
                TextButton(onClick = onSendFeedback, modifier = Modifier.testTag("xfiles_feedback_tip_send")) {
                    Text(stringResource(R.string.send_feedback))
                }
            }
        }
    }
}
