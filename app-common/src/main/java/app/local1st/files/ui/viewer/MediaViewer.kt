package app.local1st.files.ui.viewer

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Forward5
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOn
import androidx.compose.material.icons.outlined.RepeatOneOn
import androidx.compose.material.icons.outlined.Replay5
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.local1st.files.R
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.priv.PrivilegedAccess
import app.local1st.files.core.media.hasId3
import app.local1st.files.core.media.latin1Mended
import app.local1st.files.di.Graph
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.ui.components.FloatingTopAppBar
import app.local1st.files.ui.components.TooltipIconButton
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * media3 playback: [VideoView] for video, an Expressive card UI for audio.
 *
 * - Local `file://` / `content://` → Media3's own sources
 * - `root://` → [PrivilegedDataSource] (seekable fd)
 * - Documents in picked folders, files inside archives → [EntryStreamDataSource]
 *   via [Graph.fsRegistry] `openIn`
 *
 * What is deleted meanwhile ([ViewerActions.deleted]) leaves the queue, and playback goes on with
 * what comes next. The viewer closes when nothing is left.
 *
 * It starts at [start]. Put up anew by the system, it goes back to where it was, and waits there:
 * nobody has pressed play.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MediaViewer(
    entry: XEntry,
    playlist: List<XEntry>,
    actions: ViewerActions,
    onClose: () -> Unit,
    start: ViewerPlace = ViewerPlace(),
) {
    val privilegedFdAvailable = PrivilegedAccess.canOpenFd()
    var prepared by remember(entry.id, playlist) { mutableStateOf<List<Pair<XEntry, MediaItem>>?>(null) }
    LaunchedEffect(entry.id, playlist, privilegedFdAvailable) {
        val rows = playlist.ifEmpty { listOf(entry) }
        // Grant lookups can block, so the queue is built off the main thread.
        prepared = withContext(Dispatchers.IO) {
            rows.filter { isPlayableMedia(it, privilegedFdAvailable) }.map { it to mediaItemFor(it) }
        }
    }
    val playable = prepared
    if (playable == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val startIndex = mediaStartIndex(entry.id, playable.map { it.first.id })
    if (playable.isEmpty() || startIndex == null) {
        Column(
            Modifier.fillMaxSize().padding(24.dp).testTag("xfiles_media_viewer"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(R.string.cannot_play, entry.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("xfiles_media_error"),
            )
            Text(
                stringResource(R.string.only_local_files_playable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = onClose, modifier = Modifier.padding(top = 16.dp)) {
                Text(stringResource(R.string.close))
            }
        }
        return
    }

    val context = LocalContext.current
    val spot = rememberSaveable(entry.id, playlist, saver = PlaybackSpot.Saver) {
        PlaybackSpot(entry.id, start.positionMs, play = !start.paused)
    }
    // What the player holds, item for item.
    var queue by remember(playable) { mutableStateOf(playable) }
    // Recreate when the queue changes. Shizuku/root arriving later adds rows the
    // first player never received, and next/previous would disagree with the UI.
    val player = remember(playable) {
        val from = spot.now()
        val at = mediaStartIndex(from.id, playable.map { it.first.id })
        filePlayer(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            // Headphones unplugged mid-track: pause rather than carry on out loud.
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItems(
                    playable.map { (_, item) -> item },
                    at ?: startIndex,
                    if (at == null || from.positionMs <= 0L) C.TIME_UNSET else from.positionMs,
                )
                prepare()
                playWhenReady = from.play
            }
            .also { spot.player = it }
    }

    var currentIndex by remember(playable) { mutableIntStateOf(player.currentMediaItemIndex) }
    var playing by remember { mutableStateOf(false) }
    var metadata by remember { mutableStateOf(MediaMetadata.EMPTY) }
    var hasPrevious by remember { mutableStateOf(false) }
    var hasNext by remember { mutableStateOf(false) }
    var playError by remember { mutableStateOf<String?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                currentIndex = p.currentMediaItemIndex
                // isPlaying drops to false for the whole exact-seek decode, which made
                // the pause control flip to play and looked like scrubbing paused the video.
                playing = playbackIntended(p)
                metadata = p.mediaMetadata
                hasPrevious = p.hasPreviousMediaItem()
                hasNext = p.hasNextMediaItem()
                speed = p.playbackParameters.speed
                repeatMode = p.repeatMode
            }

            override fun onPlayerError(error: PlaybackException) {
                playError = error.errorCodeName
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    val latestDeleted by rememberUpdatedState(actions.deleted)
    val latestOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(player) {
        snapshotFlow { latestDeleted }.collect { gone ->
            val rest = playable.filter { (item, _) -> item.id !in gone }
            if (rest.isEmpty()) {
                player.stop()
                latestOnClose()
                return@collect
            }
            val before = queue.map { it.first.id }
            if (rest.map { it.first.id } == before) return@collect
            // On to the next one before this one goes, as with pictures. Left to itself the
            // player would stop where the last one was, or stay at the end of one played out.
            pageBesideDeleted(before, player.currentMediaItemIndex, gone)?.let(player::seekToDefaultPosition)
            for (i in before.indices.reversed()) if (before[i] in gone) player.removeMediaItem(i)
            val known = before.toHashSet()
            rest.forEachIndexed { i, (item, media) ->
                if (item.id in known) return@forEachIndexed
                // Undo brought it back, which the user wants to see.
                player.addMediaItem(i, media)
                player.seekToDefaultPosition(i)
            }
            // A file that went while it was being read is an error, and not one of the next file.
            playError = null
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            queue = rest
            currentIndex = player.currentMediaItemIndex
        }
    }

    val currentEntry = queue[currentIndex.coerceIn(0, queue.lastIndex)].first
    val isVideo = FileTypes.categoryOf(currentEntry.name, currentEntry.mime) == FileCategory.VIDEO
    // Paused first: the other app is about to play it too.
    val playerActions = actions.copy(
        openWith = {
            player.pause()
            actions.openWith(it)
        },
        newWindow = actions.newWindow?.let { open ->
            { file, _ ->
                val at = ViewerPlace(positionMs = player.currentPosition, paused = !playbackIntended(player))
                player.pause()
                open(file, at)
            }
        },
    )

    if (isVideo) {
        VideoPlayerScreen(
            player = player,
            entry = currentEntry,
            playing = playing,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            playError = playError,
            speed = speed,
            repeatMode = repeatMode,
            actions = playerActions,
            onClose = onClose,
        )
    } else {
        AudioPlayerScreen(
            player = player,
            entry = currentEntry,
            metadata = metadata,
            playing = playing,
            trackNumber = currentIndex + 1,
            trackCount = queue.size,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            playError = playError,
            speed = speed,
            repeatMode = repeatMode,
            actions = playerActions,
            onClose = onClose,
        )
    }
}

/** The item [player] is at and how far, for the player that takes over from it. */
private class PlaybackSpot(val id: String, val positionMs: Long, val play: Boolean) {
    var player: Player? = null

    fun now(): PlaybackSpot {
        val player = player ?: return this
        val id = player.currentMediaItem?.mediaId ?: return this
        return PlaybackSpot(id, player.currentPosition, playbackIntended(player))
    }

    companion object {
        val Saver = listSaver<PlaybackSpot, Any>(
            save = { spot -> spot.now().let { listOf(it.id, it.positionMs) } },
            restore = { PlaybackSpot(it[0] as String, it[1] as Long, play = false) },
        )
    }
}

private fun mediaUri(entry: XEntry): Uri? = when {
    entry.localPath != null -> File(entry.localPath).toUri()
    entry.scheme == "content" -> entry.id.toUri()
    entry.scheme == XId.SCHEME_FILE -> grantMediaUri(entry)
    else -> null
}

/** Content URI for a file the grant can open and [File] cannot. A bin symlink stays unplayable. */
private fun grantMediaUri(entry: XEntry): Uri? {
    val path = entry.path
    if (path.isEmpty()) return null
    val file = File(path)
    if (java.nio.file.Files.isSymbolicLink(file.toPath())) return null
    return runCatching { app.local1st.files.di.Graph.legacySaf?.persistedDocument(file)?.uri }.getOrNull()
}

/** Null when the tapped item is not playable. Do not start a different sibling. */
internal fun mediaStartIndex(tappedId: String, playableIds: List<String>): Int? {
    val index = playableIds.indexOf(tappedId)
    return if (index < 0) null else index
}

/** Local URI, privileged root fd, or a stream through the entry's filesystem (picked folders, archives). */
private fun isPlayableMedia(entry: XEntry, privilegedFdAvailable: Boolean): Boolean {
    if (entry.isDir) return false
    val category = FileTypes.categoryOf(entry.name, entry.mime)
    if (category != FileCategory.VIDEO && category != FileCategory.AUDIO) return false
    if (mediaUri(entry) != null) return true
    if (entry.scheme == XId.SCHEME_ROOT) return privilegedFdAvailable
    // A file:// row plays only through its path or a grant (see [grantMediaUri]).
    if (entry.scheme == XId.SCHEME_FILE) return false
    // apps:// has no media payload; everything else registered in FsRegistry can openIn.
    if (entry.scheme == XId.SCHEME_APPS) return false
    return entry.scheme.isNotBlank() && "://" in entry.id
}

private fun mediaItemFor(entry: XEntry): MediaItem {
    val uri = mediaUri(entry)
        ?: if (entry.scheme == XId.SCHEME_ROOT) Uri.Builder().scheme(XId.SCHEME_ROOT).path(entry.path).build()
        else entry.id.toUri()
    return MediaItem.Builder()
        .setUri(uri)
        .setMediaId(entry.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(entry.name.substringBeforeLast('.').ifBlank { entry.name })
                .setDisplayTitle(entry.name)
                .build(),
        )
        .build()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioPlayerScreen(
    player: Player,
    entry: XEntry,
    metadata: MediaMetadata,
    playing: Boolean,
    trackNumber: Int,
    trackCount: Int,
    hasPrevious: Boolean,
    hasNext: Boolean,
    playError: String?,
    speed: Float,
    repeatMode: Int,
    actions: ViewerActions,
    onClose: () -> Unit,
) {
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    // Where the thumb is while a finger holds it; the poll below must not drag it back.
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (isActive) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            delay(200L)
        }
    }
    fun seekTo(ms: Long) {
        val target = if (durationMs > 0) ms.coerceIn(0L, durationMs) else ms.coerceAtLeast(0L)
        player.seekTo(target)
        // Shown now rather than at the next poll, so the thumb does not hop back first.
        positionMs = target
    }

    // Nothing scrolls here, so the bar stays put; only the background reaches into the system bars.
    ViewerChrome(
        modifier = Modifier.testTag("xfiles_media_viewer"),
        collapsible = false,
        topBar = { scrollBehavior ->
            FloatingTopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(stringResource(R.string.music)) },
                navigationIcon = {
                    TooltipIconButton(stringResource(R.string.close), Icons.Outlined.Close, onClick = onClose)
                },
                // No window of its own: out of sight it would play on.
                actions = { ViewerMenu(entry, actions.copy(newWindow = null)) },
            )
        },
    ) { chrome ->
        Box(Modifier.fillMaxSize().padding(chrome), contentAlignment = Alignment.Center) {
            ElevatedCard(Modifier.padding(16.dp).widthIn(max = 440.dp).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Outlined.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(72.dp),
                    )
                    Text(
                        metadata.title?.toString()?.takeIf { it.isNotBlank() }
                            ?: entry.name.substringBeforeLast('.'),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 16.dp).testTag("xfiles_media_title"),
                    )
                    val artist = remember(metadata) {
                        val tracks = player.currentTracks.groups.flatMap { group -> List(group.length, group::getTrackFormat) }
                        metadata.artist?.toString()?.let { if (hasId3(tracks)) latin1Mended(listOf(it)).single() else it }
                    }
                    Text(
                        artist?.takeIf { it.isNotBlank() } ?: stringResource(R.string.unknown_artist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        "${entry.name}  ·  $trackNumber/$trackCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Slider(
                        value = dragFraction
                            ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { if (durationMs > 0) dragFraction = it },
                        onValueChangeFinished = {
                            dragFraction?.let { seekTo((it * durationMs).toLong()) }
                            dragFraction = null
                        },
                        enabled = durationMs > 0,
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val shownMs = dragFraction?.let { (it * durationMs).toLong() } ?: positionMs
                        Text(formatPlayTime(shownMs), style = MaterialTheme.typography.labelMedium)
                        Text(formatPlayTime(durationMs), style = MaterialTheme.typography.labelMedium)
                    }
                    if (!playError.isNullOrBlank()) {
                        Text(
                            playError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    MediaSmokeProbe(playing, positionMs, durationMs, playError)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        if (trackCount > 1) {
                            TooltipIconButton(
                                stringResource(R.string.previous),
                                Icons.Outlined.SkipPrevious,
                                enabled = hasPrevious,
                                onClick = { player.seekToPreviousMediaItem() },
                            )
                        }
                        TooltipIconButton(stringResource(R.string.back_5_seconds), Icons.Outlined.Replay5) {
                            seekTo(player.currentPosition - SEEK_STEP_MS)
                        }
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                            tooltip = { PlainTooltip { Text(stringResource(if (playing) R.string.pause else R.string.play)) } },
                            state = rememberTooltipState(),
                        ) {
                            FilledIconButton(
                                onClick = { togglePlayback(player, playing) },
                                modifier = Modifier.size(56.dp).testTag("xfiles_media_play_pause"),
                            ) {
                                Icon(
                                    if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    contentDescription = stringResource(if (playing) R.string.pause else R.string.play),
                                )
                            }
                        }
                        TooltipIconButton(stringResource(R.string.forward_5_seconds), Icons.Outlined.Forward5) {
                            seekTo(player.currentPosition + SEEK_STEP_MS)
                        }
                        if (trackCount > 1) {
                            TooltipIconButton(
                                stringResource(R.string.next),
                                Icons.Outlined.SkipNext,
                                enabled = hasNext,
                                onClick = { player.seekToNextMediaItem() },
                            )
                        }
                    }
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlaybackSpeedButton(speed = speed, onSpeed = { player.setPlaybackSpeed(it) })
                        RepeatButton(repeatMode) { player.repeatMode = nextRepeatMode(repeatMode, trackCount) }
                    }
                }
            }
        }
    }
}

/** Always-on probe for UIAutomator (video chrome auto-hides; keep state in the dump). */
@Composable
internal fun MediaSmokeProbe(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    error: String? = null,
) {
    val state = when {
        !error.isNullOrBlank() -> "error"
        playing -> "playing"
        durationMs > 0L && positionMs >= durationMs -> "ended"
        else -> "paused"
    }
    Column(Modifier.testTag("xfiles_media_probe")) {
        ProbeText(state, "xfiles_media_state")
        ProbeText(formatPlayTime(positionMs), "xfiles_media_position")
        ProbeText(formatPlayTime(durationMs), "xfiles_media_duration")
        if (!error.isNullOrBlank()) ProbeText(error, "xfiles_media_error")
    }
}

/** One probe value. The 1 sp line height keeps the probe from pushing the controls apart. */
@Composable
private fun ProbeText(text: String, tag: String) {
    Text(text, color = Color.Transparent, fontSize = 1.sp, lineHeight = 1.sp, modifier = Modifier.testTag(tag))
}

/**
 * Play or pause. play() alone does nothing once playback has ended or failed: the item has to be
 * rewound or prepared again first, which is what the stock controller does too.
 */
internal fun togglePlayback(player: Player, playing: Boolean) {
    when {
        playing -> player.pause()
        player.playbackState == Player.STATE_ENDED -> {
            player.seekToDefaultPosition()
            player.play()
        }
        else -> {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }
}

/** Speeds offered; beyond 3× speech stops being speech, and a high-resolution video drops frames. */
internal val PLAYBACK_SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f)

/** "1.5×", in the reader's digits. */
internal fun formatSpeed(speed: Float, locale: Locale = Locale.getDefault()): String {
    val number = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 2
    }
    return number.format(speed) + "×"
}

/**
 * The current speed, which opens the list of [PLAYBACK_SPEEDS]. Pitch is left alone: Media3
 * time-stretches, so a voice at 1.5× is still the same voice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackSpeedButton(
    speed: Float,
    onSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    contentColor: Color = Color.Unspecified,
    onExpandedChange: (Boolean) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    fun setOpen(value: Boolean) {
        open = value
        onExpandedChange(value)
    }
    val label = stringResource(R.string.playback_speed)
    Box(modifier) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            TextButton(
                onClick = { setOpen(true) },
                colors = if (contentColor.isSpecified) {
                    ButtonDefaults.textButtonColors(contentColor = contentColor)
                } else {
                    ButtonDefaults.textButtonColors()
                },
                modifier = Modifier.semantics { contentDescription = "$label ${formatSpeed(speed)}" },
            ) {
                Text(formatSpeed(speed), style = MaterialTheme.typography.labelLarge)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { setOpen(false) }) {
            for (choice in PLAYBACK_SPEEDS) {
                DropdownMenuItem(
                    text = { Text(formatSpeed(choice)) },
                    trailingIcon = if (choice == speed) {
                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        setOpen(false)
                        onSpeed(choice)
                    },
                )
            }
        }
    }
}

/** What a tap on [RepeatButton] turns to: this file, then all of a longer [queueSize], then off. */
internal fun nextRepeatMode(mode: Int, queueSize: Int): Int = when (mode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
    Player.REPEAT_MODE_ONE -> if (queueSize > 1) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    else -> Player.REPEAT_MODE_OFF
}

/** Whether playback starts over at the end, which a tap changes. The icon and label say which. */
@Composable
internal fun RepeatButton(mode: Int, onClick: () -> Unit) {
    val (label, icon) = when (mode) {
        Player.REPEAT_MODE_ONE -> R.string.repeat_one to Icons.Outlined.RepeatOneOn
        Player.REPEAT_MODE_ALL -> R.string.repeat_all to Icons.Outlined.RepeatOn
        else -> R.string.repeat_off to Icons.Outlined.Repeat
    }
    TooltipIconButton(stringResource(label), icon, Modifier.testTag("xfiles_media_repeat"), onClick = onClick)
}

private const val SEEK_STEP_MS = 5_000L

/** Play/pause chrome follows the user's intent, not decoder liveness. */
internal fun playbackIntended(player: Player): Boolean =
    player.playWhenReady &&
        player.playbackState != Player.STATE_ENDED &&
        player.playbackState != Player.STATE_IDLE

internal fun formatPlayTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
