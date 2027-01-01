package app.local1st.files.ui.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.feedback.FeedbackLink
import app.local1st.files.core.fs.addLocationGuideUrl
import app.local1st.files.core.fs.priv.PrivilegedAccess
import app.local1st.files.core.fs.priv.ShizukuGate
import app.local1st.files.core.fs.priv.ShizukuState
import app.local1st.files.core.fs.priv.TransportId
import app.local1st.files.core.fs.priv.TransportPref
import app.local1st.files.core.prefs.DEFAULT_ROOT_ENABLED
import app.local1st.files.core.prefs.FolderSort
import app.local1st.files.core.prefs.SortBy
import app.local1st.files.core.prefs.ThemeMode
import app.local1st.files.core.util.ExternalOpenKind
import app.local1st.files.core.util.ExternalOpenRegistry
import app.local1st.files.core.util.IntentUtils
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.BlurredTopBar
import app.local1st.files.ui.components.ChoiceSetting
import app.local1st.files.ui.components.LocalBackdrop
import app.local1st.files.ui.components.SettingIconButton
import app.local1st.files.ui.components.SettingRow
import app.local1st.files.ui.components.SettingsGroup
import app.local1st.files.ui.components.SwitchSetting
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.components.backdropSource
import app.local1st.files.ui.components.rememberBackdrop
import app.local1st.files.ui.dialogs.LocationGuideDialog
import app.local1st.files.ui.dialogs.RememberedAppsDialog
import app.local1st.files.ui.dialogs.SortDialog
import app.local1st.files.ui.dialogs.sortText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.ShizukuProvider

/** Full-screen settings destination. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val close = onBack

    val settings = Graph.settings
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val themeMode = settings.themeMode.collectSetting(ThemeMode.SYSTEM)
    val dynamicColor = settings.dynamicColor.collectSetting(true)
    val showHidden = settings.showHidden.collectSetting(false)
    val dirsFirst = settings.dirsFirst.collectSetting(true)
    val collapseSiblingFolders = settings.collapseSiblingFolders.collectSetting(true)
    val confirmRecycleBin = settings.confirmRecycleBin.collectSetting(false)
    val sort = FolderSort(
        settings.sortBy.collectSetting(SortBy.NAME),
        settings.sortDescending.collectSetting(false),
    )
    var showSort by rememberSaveable { mutableStateOf(false) }
    val openWith by Graph.openWith.collectAsState()
    var showRememberedApps by rememberSaveable { mutableStateOf(false) }
    val rootEnabled = settings.rootEnabled.collectSetting(DEFAULT_ROOT_ENABLED)
    val rootReadOnly = settings.rootReadOnly.collectSetting(true)
    val transportPref by settings.privilegedTransport.collectAsState(initial = null)
    val shizukuState by ShizukuGate.state.collectAsState()
    val permissionPermanentlyDenied by
        ShizukuGate.permissionPermanentlyDeniedState.collectAsState()
    var showShizukuHelp by rememberSaveable { mutableStateOf(false) }
    val locationGuideSeen = settings.locationGuideSeen.collectSetting(false)
    var showLocationGuide by rememberSaveable { mutableStateOf(false) }

    val activeTransport by produceState<TransportId?>(
        null,
        rootEnabled,
        transportPref,
        shizukuState,
    ) {
        value = withContext(Dispatchers.IO) {
            // Do not probe the AUTO default while a saved forced choice is still loading: on a
            // rooted device that could briefly exercise su despite an explicit Shizuku choice.
            // The passive caption must never launch `su` either — with root on by default,
            // merely opening Settings would otherwise pop the superuser prompt. Forcing SU is
            // the user explicitly asking for su, where probing (and its grant prompt) is the point.
            transportPref?.takeIf { rootEnabled }?.let {
                PrivilegedAccess.activeFor(it, probeSu = it == TransportPref.SU)?.id
            }
        }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // The bar has no block of colour: the page passes under it, blurred (see BlurredTopBar).
    val backdrop = rememberBackdrop()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
      CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            topBar = {
                BlurredTopBar {
                    LargeFlexibleTopAppBar(
                        title = { Text(stringResource(R.string.settings)) },
                        navigationIcon = {
                            TooltipIconButton(stringResource(R.string.back), Icons.AutoMirrored.Outlined.ArrowBack, onClick = close)
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent,
                        ),
                        scrollBehavior = scrollBehavior,
                    )
                }
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .backdropSource(backdrop)
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(horizontal = 16.dp)
                    .wrapContentWidth()
                    .widthIn(max = 640.dp),
            ) {
                SettingsGroup(stringResource(R.string.appearance)) {
                    ChoiceSetting(
                        title = stringResource(R.string.theme),
                        options = listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                            ThemeMode.LIGHT to stringResource(R.string.theme_light),
                            ThemeMode.DARK to stringResource(R.string.theme_dark),
                        ),
                        selected = themeMode,
                        onSelect = { scope.launch { settings.setThemeMode(it) } },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SwitchSetting(
                            title = stringResource(R.string.dynamic_color),
                            note = stringResource(R.string.dynamic_color_summary),
                            checked = dynamicColor,
                            onCheckedChange = { scope.launch { settings.setDynamicColor(it) } },
                        )
                    }
                }

                SettingsGroup(stringResource(R.string.browsing), footer = stringResource(R.string.sort_by_summary)) {
                    SwitchSetting(
                        title = stringResource(R.string.show_hidden),
                        checked = showHidden,
                        onCheckedChange = { scope.launch { settings.setShowHidden(it) } },
                    )
                    SwitchSetting(
                        title = stringResource(R.string.folders_first),
                        checked = dirsFirst,
                        onCheckedChange = { scope.launch { settings.setDirsFirst(it) } },
                    )
                    SwitchSetting(
                        title = stringResource(R.string.collapse_sibling_folders),
                        checked = collapseSiblingFolders,
                        onCheckedChange = { scope.launch { settings.setCollapseSiblingFolders(it) } },
                    )
                    SettingRow(
                        stringResource(R.string.sort_by),
                        Modifier.clickable(role = Role.Button) { showSort = true },
                        note = sortText(sort),
                    )
                    if (openWith.isNotEmpty()) {
                        SettingRow(
                            stringResource(R.string.remembered_apps),
                            Modifier.clickable(role = Role.Button) { showRememberedApps = true },
                            note = openWith.keys.sorted().joinToString { ".$it" },
                        )
                    }
                }

                SettingsGroup(
                    stringResource(R.string.recycle_bin),
                    footer = stringResource(R.string.confirm_recycle_bin_summary),
                ) {
                    SwitchSetting(
                        title = stringResource(R.string.confirm_recycle_bin),
                        checked = confirmRecycleBin,
                        onCheckedChange = { scope.launch { settings.setConfirmRecycleBin(it) } },
                    )
                }

                val locations by Graph.safLocations.collectAsState()
                SettingsGroup(stringResource(R.string.locations), footer = stringResource(R.string.locations_summary)) {
                    locations.orEmpty().forEach { location ->
                        SettingRow(location.displayName, icon = Icons.Outlined.Cloud) {
                            SettingIconButton(stringResource(R.string.remove_location), Icons.Outlined.LinkOff) {
                                scope.launch { Graph.locationActions.remove(location.id) }
                            }
                        }
                    }
                    SettingRow(
                        stringResource(R.string.add_location),
                        Modifier
                            .clickable(role = Role.Button) {
                                if (locationGuideSeen) Graph.locationActions.requestPicker()
                                else showLocationGuide = true
                            }
                            .testTag("xfiles_add_location"),
                        titleColor = MaterialTheme.colorScheme.primary,
                        icon = Icons.Outlined.Add,
                        iconTint = MaterialTheme.colorScheme.primary,
                    )
                    LinkRow(stringResource(R.string.location_guide_open)) {
                        IntentUtils.openUrl(context, addLocationGuideUrl(context))
                    }
                }

                SettingsGroup(
                    stringResource(R.string.open_from_other_apps),
                    footer = stringResource(R.string.open_from_other_apps_summary),
                ) {
                    listOf(
                        ExternalOpenKind.ARCHIVE to R.string.kind_archives,
                        ExternalOpenKind.IMAGE to R.string.kind_images,
                        ExternalOpenKind.PDF to R.string.kind_pdfs,
                        ExternalOpenKind.TEXT to R.string.kind_text_files,
                        ExternalOpenKind.VIDEO to R.string.kind_videos,
                    ).forEach { (kind, title) ->
                        var registered by remember {
                            mutableStateOf(ExternalOpenRegistry.isEnabled(context, kind))
                        }
                        SwitchSetting(stringResource(title), registered) {
                            ExternalOpenRegistry.setEnabled(context, kind, it)
                            registered = it
                        }
                    }
                }

                SettingsGroup(
                    stringResource(R.string.root),
                    footer = if (!rootEnabled) null else stringResource(
                        R.string.transport_status,
                        stringResource(activeTransportLabelRes(activeTransport)),
                        stringResource(shizukuStateLabelRes(shizukuState)),
                    ),
                ) {
                    SwitchSetting(
                        title = stringResource(R.string.root_access),
                        note = stringResource(R.string.root_access_summary),
                        checked = rootEnabled,
                        onCheckedChange = { scope.launch { settings.setRootEnabled(it) } },
                    )
                    // None of these does anything while root access is off.
                    if (rootEnabled) {
                        SwitchSetting(
                            title = stringResource(R.string.read_only),
                            note = stringResource(R.string.read_only_summary),
                            checked = rootReadOnly,
                            onCheckedChange = { scope.launch { settings.setRootReadOnly(it) } },
                        )
                        ChoiceSetting(
                            title = stringResource(R.string.transport),
                            options = listOf(
                                TransportPref.AUTO to stringResource(R.string.transport_auto),
                                TransportPref.SU to stringResource(R.string.transport_su),
                                TransportPref.SHIZUKU to stringResource(R.string.shizuku),
                                TransportPref.OFF to stringResource(R.string.transport_off),
                            ),
                            selected = transportPref ?: TransportPref.AUTO,
                            onSelect = { scope.launch { settings.setPrivilegedTransport(it) } },
                        )
                        if (shizukuState == ShizukuState.PermissionRequired) {
                            // Refused for good: only the Shizuku app can still grant it.
                            SettingRow(
                                stringResource(
                                    if (permissionPermanentlyDenied) R.string.open_shizuku
                                    else R.string.shizuku_grant_permission,
                                ),
                                Modifier.clickable(role = Role.Button) {
                                    if (permissionPermanentlyDenied) openShizuku(context)
                                    else ShizukuGate.requestPermission()
                                },
                                note = if (permissionPermanentlyDenied) stringResource(R.string.shizuku_grant_in_app) else null,
                                titleColor = MaterialTheme.colorScheme.primary,
                            )
                        }
                        SettingRow(
                            stringResource(R.string.shizuku_help_show),
                            Modifier.clickable(role = Role.Button) { showShizukuHelp = true },
                        )
                    }
                }

                SettingsGroup(stringResource(R.string.about), footer = stringResource(R.string.feedback_footer)) {
                    val version = remember(context) { versionLabel(context) }
                    SettingRow("XFiles", note = version)
                    LinkRow(
                        stringResource(R.string.send_feedback),
                        Modifier.testTag("xfiles_send_feedback"),
                        FeedbackLink.DISPLAY,
                    ) { FeedbackLink.open(context) }
                    SupportEmailRow(version)
                    LinkRow(stringResource(R.string.source_code), address = SOURCE_CODE) {
                        if (!IntentUtils.openUrl(context, "https://$SOURCE_CODE")) {
                            Toast.makeText(context, SOURCE_CODE, Toast.LENGTH_LONG).show()
                        }
                    }
                }

                MoreAppsGroup()
                Spacer(Modifier.height(24.dp))
            }
        }
      }
    }
    if (showSort) {
        SortDialog(
            chosen = sort,
            onChange = { scope.launch { settings.setSort(it) } },
            onDismiss = { showSort = false },
        )
    }
    if (showRememberedApps) {
        RememberedAppsDialog(
            openWith,
            onForget = { scope.launch { settings.setOpenWith(it, null) } },
            onDismiss = { showRememberedApps = false },
        )
    }
    if (showShizukuHelp) {
        ShizukuHelpDialog(onOpenShizuku = { openShizuku(context) }, onDismiss = { showShizukuHelp = false })
    }
    if (showLocationGuide) {
        LocationGuideDialog(
            onContinue = { dontRemind ->
                showLocationGuide = false
                scope.launch {
                    if (dontRemind) settings.setLocationGuideSeen(true)
                    Graph.locationActions.requestPicker()
                }
            },
            onDismiss = { dontRemind ->
                showLocationGuide = false
                scope.launch { if (dontRemind) settings.setLocationGuideSeen(true) }
            },
        )
    }
}

@StringRes
private fun activeTransportLabelRes(transport: TransportId?): Int = when (transport) {
    TransportId.SU -> R.string.transport_su
    TransportId.SHIZUKU -> R.string.shizuku
    null -> R.string.transport_none
}

@StringRes
private fun shizukuStateLabelRes(state: ShizukuState): Int = when (state) {
    ShizukuState.NotInstalled -> R.string.shizuku_not_installed
    ShizukuState.NotRunning -> R.string.shizuku_not_running
    ShizukuState.PermissionRequired -> R.string.shizuku_permission_required
    ShizukuState.Ready -> R.string.shizuku_ready
}

@Composable
private fun ShizukuHelpDialog(onOpenShizuku: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shizuku_help_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.shizuku_help_start))
                Text(stringResource(R.string.shizuku_help_restart))
                Text(stringResource(R.string.shizuku_help_oem))
                Text(stringResource(R.string.shizuku_help_scope))
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenShizuku) { Text(stringResource(R.string.open_shizuku)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

private fun openShizuku(context: Context) {
    val launched = runCatching {
        // Resolving the owner of Shizuku's global permission supports forks and avoids a
        // package-visibility query for a hardcoded package name.
        val packageName = context.packageManager
            .getPermissionInfo(ShizukuProvider.PERMISSION, 0)
            .packageName
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return@runCatching false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
    if (!launched) {
        Toast.makeText(context, R.string.shizuku_app_not_available, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Last emitted value survives configuration changes. [collectAsState] would otherwise start
 * from [initial] again, and a Switch whose saved value is not that default would animate.
 */
@Composable
private fun <T> Flow<T>.collectSetting(initial: T): T {
    var saved by rememberSaveable { mutableStateOf(initial) }
    val current by collectAsState(initial = saved)
    SideEffect { saved = current }
    return current
}

private fun versionLabel(context: Context): String {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode
    } else {
        @Suppress("DEPRECATION")
        info.versionCode.toLong()
    }
    return "v${info.versionName ?: "?"} ($code)"
}

/** A row that opens a page in the browser. */
@Composable
private fun LinkRow(title: String, modifier: Modifier = Modifier, address: String? = null, onClick: () -> Unit) {
    SettingRow(title, modifier.clickable(role = Role.Button, onClick = onClick), note = address) { LeavesApp() }
}

/** The mark of a row that goes on in another app. */
@Composable
internal fun LeavesApp() {
    Icon(
        Icons.AutoMirrored.Outlined.OpenInNew,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
    )
}

private const val SOURCE_CODE = "github.com/Local1stDotApp/XFiles"

/** The support address. */
private const val SUPPORT_EMAIL = "nearby@local1st.app"

/**
 * Tap writes to [SUPPORT_EMAIL] with the app and Android versions in the subject; long press
 * copies the address, and so does a tap when there is no email app.
 */
@Composable
private fun SupportEmailRow(versionLabel: String) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copied = stringResource(R.string.copied)
    val copy = {
        clipboard.setText(AnnotatedString(SUPPORT_EMAIL))
        // Android 13+ shows its own clipboard preview; a toast would sit on top of it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
        }
    }
    SettingRow(
        stringResource(R.string.contact_support),
        Modifier
            .combinedClickable(
                role = Role.Button,
                onLongClick = copy,
                onClick = {
                    val subject = "XFiles $versionLabel · Android ${Build.VERSION.RELEASE}"
                    if (!IntentUtils.email(context, SUPPORT_EMAIL, subject)) copy()
                },
            )
            .testTag("xfiles_contact_support"),
        note = SUPPORT_EMAIL,
    ) { LeavesApp() }
}
