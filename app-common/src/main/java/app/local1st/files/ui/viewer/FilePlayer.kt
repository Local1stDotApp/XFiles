package app.local1st.files.ui.viewer

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.DefaultAnalyticsCollector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.extractor.DefaultExtractorsFactory

/**
 * A player of single files. It knows every container and codec that Media3's default player does,
 * but is put together by hand, since the default one brings along what streaming takes: HTTP,
 * playlists, advertisements, and a watch on the network to guess its speed.
 */
@OptIn(UnstableApi::class)
internal fun filePlayer(context: Context): ExoPlayer.Builder = ExoPlayer.Builder(
    context,
    FileRenderersFactory(context),
    ProgressiveMediaSource.Factory(SchemeRoutingDataSourceFactory(context), DefaultExtractorsFactory()),
    DefaultTrackSelector(context),
    DefaultLoadControl(),
    NoBandwidthMeter,
    DefaultAnalyticsCollector(Clock.DEFAULT),
)

/** Video, audio, subtitles and timed tags, without the renderers for still images and for 360° films. */
@OptIn(UnstableApi::class)
private class FileRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildImageRenderers(context: Context, out: ArrayList<Renderer>) = Unit

    override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit
}

/** The speed of the network only matters where the same film comes in several sizes. */
@OptIn(UnstableApi::class)
private object NoBandwidthMeter : BandwidthMeter {
    override fun getBitrateEstimate() = 1_000_000L
    override fun getTransferListener(): TransferListener? = null
    override fun addEventListener(eventHandler: Handler, eventListener: BandwidthMeter.EventListener) = Unit
    override fun removeEventListener(eventListener: BandwidthMeter.EventListener) = Unit
}
