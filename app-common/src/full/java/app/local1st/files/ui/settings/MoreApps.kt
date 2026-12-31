package app.local1st.files.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.util.IntentUtils
import app.local1st.files.ui.components.SettingRow
import app.local1st.files.ui.components.SettingsGroup

/** The other apps from Local1st. [links] are tried in order: the store app, then the website. */
private enum class MoreApp(
    val appName: String,
    @param:StringRes val summary: Int,
    @param:DrawableRes val icon: Int,
    private vararg val links: String,
) {
    PRIVLI(
        "Privli",
        R.string.more_apps_privli,
        R.drawable.more_app_privli,
        "market://details?id=app.local1st.nearby",
        "https://nearby.local1st.app",
    ),
    TOOLBOX(
        "ToolBox",
        R.string.more_apps_toolbox,
        R.drawable.more_app_toolbox,
        "https://tools.local1st.app",
    ),
    ;

    fun open(context: Context) {
        if (links.none { IntentUtils.openUrl(context, it) }) {
            Toast.makeText(context, links.last().removePrefix("https://"), Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * Links to the other Local1st apps, the last thing in Settings. The icons are part of XFiles, so
 * showing them needs no network. The fdroid flavor leaves the group out.
 */
@Composable
internal fun MoreAppsGroup() {
    val context = LocalContext.current
    SettingsGroup(stringResource(R.string.more_apps), footer = stringResource(R.string.more_apps_footer)) {
        MoreApp.entries.forEach { app ->
            SettingRow(
                app.appName,
                Modifier.clickable(role = Role.Button) { app.open(context) },
                note = stringResource(app.summary),
                leading = { AppIcon(app.icon) },
            ) { LeavesApp() }
        }
    }
}

@Composable
private fun AppIcon(@DrawableRes icon: Int) {
    val shape = RoundedCornerShape(percent = 22)
    Image(
        painterResource(icon),
        contentDescription = null,
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            // Keeps a white icon off a white card, and a black one off a black card.
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    )
}
