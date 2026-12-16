package app.local1st.files.ui.viewer

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView

/**
 * The picture of a film, as large as it fits, with its subtitles in the user's caption style; the
 * cover of a file that has no pictures. This is what Media3's PlayerView does without its
 * controls, which it would build and carry along even when they are never shown.
 */
@OptIn(UnstableApi::class)
internal class VideoView(context: Context) : FrameLayout(context) {
    private val surface = SurfaceView(context).apply {
        // The surface outlives a moment out of sight, so the picture is there again at once.
        if (Build.VERSION.SDK_INT >= 34) setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT)
    }

    /** Over the surface until it has a picture, which else would show the last one of another file. */
    private val shutter = View(context).apply { setBackgroundColor(Color.BLACK) }
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        isInvisible = true
    }
    private val subtitles = SubtitleView(context).apply {
        setUserDefaultStyle()
        setUserDefaultTextSize()
    }
    private val frame = AspectRatioFrameLayout(context).apply {
        for (child in listOf(surface, shutter, cover, subtitles)) {
            addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    init {
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }

    var player: Player? = null
        set(value) {
            if (field === value) return
            field?.run {
                removeListener(listener)
                clearVideoSurfaceHolder(surface.holder)
            }
            field = value
            showTracks(newPlayer = true)
            subtitles.setCues(value?.currentCues?.cues)
            value?.run {
                // Not the view itself: that way also leads to Media3's view for 360° films.
                setVideoSurfaceHolder(surface.holder)
                // A player that has shown pictures before does not tell their size again.
                if (currentTracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) fit(videoSize)
                addListener(listener)
            }
        }

    private val listener = object : Player.Listener {
        private val period = Timeline.Period()
        private var lastWithTracks: Any? = null

        override fun onCues(cueGroup: CueGroup) = subtitles.setCues(cueGroup.cues)

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize != VideoSize.UNKNOWN && player?.playbackState != Player.STATE_IDLE) fit(videoSize)
        }

        override fun onRenderedFirstFrame() {
            shutter.isInvisible = true
        }

        override fun onTracksChanged(tracks: Tracks) {
            val player = player ?: return
            val timeline = player.currentTimeline
            val last = lastWithTracks
            if (timeline.isEmpty) {
                lastWithTracks = null
            } else if (!tracks.isEmpty) {
                lastWithTracks = timeline.getPeriod(player.currentPeriodIndex, period, true).uid
            } else if (last != null) {
                // The same file being prepared again: its picture stays.
                val index = timeline.getIndexOfPeriod(last)
                if (index != C.INDEX_UNSET &&
                    timeline.getPeriod(index, period).windowIndex == player.currentMediaItemIndex
                ) {
                    return
                }
                lastWithTracks = null
            }
            showTracks(newPlayer = false)
        }
    }

    private fun fit(size: VideoSize) = frame.setAspectRatio(
        if (size.width == 0 || size.height == 0) 0f else size.width * size.pixelWidthHeightRatio / size.height,
    )

    private fun showTracks(newPlayer: Boolean) {
        val tracks = player?.currentTracks ?: Tracks.EMPTY
        val pictures = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
        // Between two films the last picture stays until the first one of the next.
        if (newPlayer || !pictures) shutter.isVisible = true
        if (!tracks.isEmpty && !pictures && showCover()) return
        cover.setImageDrawable(null)
        cover.isInvisible = true
    }

    private fun showCover(): Boolean {
        val data = player?.mediaMetadata?.artworkData ?: return false
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return false
        frame.setAspectRatio(bitmap.width.toFloat() / bitmap.height)
        cover.setImageDrawable(BitmapDrawable(resources, bitmap))
        cover.isVisible = true
        return true
    }
}
