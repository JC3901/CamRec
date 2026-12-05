package com.jc.camrec.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import com.jc.camrec.net.Http

object Players {
    @OptIn(UnstableApi::class)
    fun live(context: Context, url: String, headers: Map<String, String>, params: Map<String, String>): ExoPlayer {
        val upstream = OkHttpDataSource.Factory(Http.client)
            .setUserAgent(Http.userAgent)
            .setDefaultRequestProperties(headers)
        val resolving = ResolvingDataSource.Factory(upstream) { spec ->
            if (params.isEmpty()) spec else spec.withUri(android.net.Uri.parse(Http.withParams(spec.uri.toString(), params)))
        }
        val source = HlsMediaSource.Factory(resolving)
            .setAllowChunklessPreparation(true)
            .createMediaSource(MediaItem.fromUri(url))
        return ExoPlayer.Builder(context).build().apply {
            setMediaSource(source)
            playWhenReady = true
            prepare()
        }
    }

    fun file(context: Context, path: String, startMs: Long): ExoPlayer =
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(java.io.File(path))))
            if (startMs > 0) seekTo(startMs)
            playWhenReady = true
            prepare()
        }
}

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/** Landscape + hidden system bars while a video is fullscreen. */
fun setFullscreen(activity: Activity?, on: Boolean) {
    activity ?: return
    val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    if (on) {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    player: ExoPlayer,
    modifier: Modifier,
    /** Hold-for-speed and swipe-to-seek (see [PlaybackGestureLayout]). Off for live streams. */
    gestures: Boolean = false,
    /** Shows the PlayerView's fullscreen button in its "exit fullscreen" state. */
    isFullscreen: Boolean = false,
    onControlsVisible: ((Boolean) -> Unit)? = null,
    onFullscreen: (Boolean) -> Unit,
) {
    fun makePlayerView(ctx: Context) = PlayerView(ctx).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        this.player = player
        keepScreenOn = true
        setShowNextButton(false)
        setShowPreviousButton(false)
        setFullscreenButtonClickListener { full -> onFullscreen(full) }
        keepVideoBright(this)
        if (isFullscreen) setFullscreenButtonState(true)
        if (gestures) enableLiveScrubbing(this)
        if (onControlsVisible != null) {
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> onControlsVisible(v == View.VISIBLE) })
        }
    }

    if (gestures) {
        AndroidView(
            modifier = modifier,
            factory = { ctx -> PlaybackGestureLayout(ctx, makePlayerView(ctx)).also { it.player = player } },
            update = { it.player = player; it.playerView.player = player },
        )
    } else {
        AndroidView(
            modifier = modifier,
            factory = { ctx -> makePlayerView(ctx) },
            update = { it.player = player },
        )
    }
}

/**
 * Makes dragging the progress bar move the video while you drag (PlayerView normally only seeks
 * when you let go). Seeks go to the nearest keyframe while dragging so they keep up, and the
 * PlayerView's own seek on release lands on the exact spot.
 */
@OptIn(UnstableApi::class)
private fun enableLiveScrubbing(view: PlayerView) {
    val timeBar = view.findViewById<View>(androidx.media3.ui.R.id.exo_progress) as? androidx.media3.ui.TimeBar ?: return
    timeBar.addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
        private var wasPlaying = false
        private var lastSeekAt = 0L
        private val exo get() = view.player as? ExoPlayer

        override fun onScrubStart(timeBar: androidx.media3.ui.TimeBar, position: Long) {
            val p = exo ?: return
            wasPlaying = p.playWhenReady
            p.playWhenReady = false
            p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            seek(p, position)
        }

        override fun onScrubMove(timeBar: androidx.media3.ui.TimeBar, position: Long) {
            val p = exo ?: return
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastSeekAt >= 60) seek(p, position)
        }

        override fun onScrubStop(timeBar: androidx.media3.ui.TimeBar, position: Long, canceled: Boolean) {
            val p = exo ?: return
            p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            p.seekTo(position)
            p.playWhenReady = wasPlaying
        }

        private fun seek(p: ExoPlayer, position: Long) {
            lastSeekAt = android.os.SystemClock.uptimeMillis()
            p.seekTo(position)
        }
    })
}

/**
 * PlayerView puts a 60% black layer over the whole video while its controls show, and a solid dark
 * strip behind the progress bar. Remove the full-screen layer and swap the strip for a light fade
 * at the bottom, so tapping or scrubbing doesn't darken the picture.
 */
@OptIn(UnstableApi::class)
private fun keepVideoBright(view: PlayerView) {
    view.findViewById<View>(androidx.media3.ui.R.id.exo_controls_background)
        ?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    view.findViewById<View>(androidx.media3.ui.R.id.exo_bottom_bar)?.background =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0x66000000, 0x00000000),
        )
}
