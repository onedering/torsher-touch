package app.torsher.androidtv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Media3 ExoPlayer под прозрачной витриной. Витрина управляет им, как своим
 * `<video>`, и получает обратно снимки состояния с событиями HTML-видео:
 * OSD, дорожки, субтитры и прогресс остаются в вебе.
 */
@OptIn(UnstableApi::class)
internal class NativePlayer(
    private val context: Context,
    /** Локальная поверхность под WebView */
    val surface: VideoSurface,
    private val send: (String) -> Unit,
    private val onActiveChanged: (Boolean) -> Unit,
    private val onPlaybackChanged: (Boolean) -> Unit = {},
    private val textureProvider: () -> TextureView? = { null },
    private val holdForRebuffer: Boolean = false,
    private val onVideoAspectChanged: (Float?) -> Unit = {},
    private val onVideoFormat: ((Int, Int, Int, ByteArray?) -> Unit)? = null,
    private val onImmersiveVideoVisible: (Boolean) -> Unit = {},
) {
    private var texture: TextureView? = null
    private var immersiveSurface: Surface? = null
    private var immersiveVideoVisible = false
    private var videoAspect: Float? = null
    private var player: ExoPlayer? = null
    private var metrics: PlaybackMetrics? = null
    internal val firstFrameMs: Long? get() = metrics?.firstFrameMs

    // A snapshot of this load's atomic clock. Reading it never calls the player from an IO thread.
    internal fun frameClock(): () -> NativeFrame? = media.frame::get

    // A latest-only signal is allocated only for TVs that enable frame matching.
    internal fun frameEvents(): StateFlow<NativeFrame?> {
        val current = media
        return current.events ?: MutableStateFlow(current.frame.get()).also { current.events = it }
    }

    // Sample on demand on Media3's application thread, never once per frame.
    internal fun videoProgress(): VideoProgress? {
        val exo = player ?: return null
        val counters = exo.videoDecoderCounters ?: return null
        counters.ensureUpdated()
        return VideoProgress(exo.currentPosition, counters.renderedOutputBufferCount, counters.droppedBufferCount)
    }

    internal fun playbackStats(): PlaybackStats? {
        val exo = player ?: return null
        val size = exo.videoSize
        return metrics?.snapshot(size.width, size.height, exo.totalBufferedDuration, videoProgress())
    }

    private val listener = Listener()
    private val state = PlayerState()
    private val ticker = Handler(Looper.getMainLooper())

    // Метаданные отдаются один раз на поток, как loadedmetadata у <video>
    private var metadataSent = false
    private var pendingSeek: PendingSeek? = null
    private var queuedSeek: PlayerCommand.Seek? = null
    private var media = MediaLoad(null)
    private var sourceId: String? = null
    private var foreground = true
    internal var scale = VideoScale.Fit
        private set
    private var inPip = false

    internal fun changeScale(value: VideoScale) {
        scale = value
        surface.resize(if (inPip) VideoScale.Fit else scale)
    }

    internal fun pictureInPicture(small: Boolean) {
        inPip = small
        surface.resize(if (inPip) VideoScale.Fit else scale)
    }

    internal fun sourceAspectRatio(): Float? = player?.videoSize?.displayAspectRatio()

    /** Called on the application thread. Restore local output before destroying the borrowed surface. */
    internal fun setImmersiveVideoSurface(output: Surface?) {
        if (immersiveSurface === output) return
        immersiveSurface = output
        setImmersiveVideoVisible(false)
        val exo = player ?: return
        if (output == null) attachLocalVideo(exo) else attachImmersiveVideo(exo, output)
    }

    private fun attachLocalVideo(exo: ExoPlayer) {
        val output = texture
        surface.visibility = if (output == null) View.VISIBLE else View.INVISIBLE
        if (output == null) {
            exo.setVideoSurfaceView(surface)
        } else {
            output.visibility = View.VISIBLE
            exo.setVideoTextureView(output)
        }
        (output ?: surface).keepScreenOn = exo.isPlaying
    }

    private fun attachImmersiveVideo(exo: ExoPlayer, output: Surface) {
        exo.setVideoSurface(output)
        surface.keepScreenOn = false
        surface.visibility = View.GONE
        texture?.let {
            it.keepScreenOn = false
            it.visibility = View.GONE
        }
    }

    private fun setImmersiveVideoVisible(visible: Boolean) {
        if (immersiveVideoVisible == visible) return
        immersiveVideoVisible = visible
        onImmersiveVideoVisible(visible)
    }

    private fun setVideoAspect(aspect: Float?) {
        if (videoAspect == aspect) return
        videoAspect = aspect
        onVideoAspectChanged(aspect)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (player?.isPlaying == true) state.events += "timeupdate"
            publish()
            ticker.postDelayed(this, TICK_MS)
        }
    }

    fun handle(command: PlayerCommand) {
        when (command) {
            is PlayerCommand.Load -> load(command)
            PlayerCommand.Play -> play()
            PlayerCommand.Pause -> pause()
            is PlayerCommand.Seek -> seek(command)
            is PlayerCommand.Rate -> rate(command.rate)
            is PlayerCommand.Audio -> selectAudio(command.index)
            PlayerCommand.Stop -> release()
        }
    }

    private fun load(command: PlayerCommand.Load) {
        val wasActive = player != null
        disposePlayer()
        metrics = PlaybackMetrics(command.hls)
        metadataSent = false
        pendingSeek = null
        queuedSeek = null
        state.reset()
        sourceId = command.sourceId
        val clock = if (command.hls) NativeHlsClock() else null
        val current = MediaLoad(clock)
        media = current
        val dataSources = DefaultDataSource.Factory(context)
        val sources = if (clock == null) {
            DefaultMediaSourceFactory(dataSources)
        } else {
            HlsMediaSource.Factory(dataSources).setExtractorFactory(clock)
        }
        sources.setLoadErrorHandlingPolicy(PlaybackLoadPolicy)
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        val builder = ExoPlayer.Builder(context, renderers).setMediaSourceFactory(sources)
        if (command.url.startsWith("http:", true) || command.url.startsWith("https:", true)) {
            playbackBufferTarget(Runtime.getRuntime().maxMemory())?.let { target ->
                builder.setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(target).build())
            }
        }
        val exo = builder.build()
        // The showcase owns explicit subtitles, including text from HLS sidecars.
        // Don't let a forced/default MKV track start a second renderer in Media3.
        exo.trackSelectionParameters = playbackTracks(exo.trackSelectionParameters)
        player = exo
        texture = textureProvider()
        val output = immersiveSurface
        if (output == null) attachLocalVideo(exo) else attachImmersiveVideo(exo, output)
        exo.setVideoFrameMetadataListener { timestampUs, releaseNs, _, _ ->
            val frame = NativeFrame(timestampUs / 1000, clock?.offsetSeconds(), releaseNs)
            current.frame.set(frame)
            current.events?.value = frame
        }
        metrics?.let(exo::addListener)
        exo.addListener(listener)
        exo.addAnalyticsListener(listener)
        if (!wasActive) onActiveChanged(true)
        ticker.post(tick)
        state.events += "emptied"
        exo.setMediaItem(MediaItem.fromUri(command.url))
        exo.prepare()
        publish()
    }

    /** Return once per source to a direct video surface. Keep decoder, position and audio. */
    internal fun useDirectSurface() {
        val output = texture ?: return
        val exo = player ?: return
        texture = null
        if (immersiveSurface != null) return
        onPlaybackChanged(false)
        output.keepScreenOn = false
        attachLocalVideo(exo)
        output.visibility = View.GONE
        if (exo.isPlaying) onPlaybackChanged(true)
    }

    private fun play() {
        val exo = player ?: return
        if (!foreground) {
            state.events += "pause"
            publish()
            return
        }
        if (exo.playbackState == Player.STATE_ENDED) {
            metrics?.seek()
            exo.seekTo(0)
        }
        if (!exo.playWhenReady) {
            exo.playWhenReady = true
            state.paused = false
            state.events += "play"
            publish()
        }
    }

    private fun pause() {
        val exo = player ?: return
        if (exo.playWhenReady) {
            exo.playWhenReady = false
            state.paused = true
            state.events += "pause"
            publish()
        }
    }

    private fun seek(command: PlayerCommand.Seek) {
        val exo = player ?: return
        if (pendingSeek != null) {
            // Сначала получить кадр текущей перемотки, затем применить последнюю запрошенную цель.
            queuedSeek = command
            return
        }
        val request = PendingSeek(
            id = command.seekId,
            requestedMs = (command.time * 1000).toLong(),
            previousPositionMs = exo.currentPosition,
            previousFrame = media.frame.get(),
            startedAtMs = SystemClock.elapsedRealtime(),
        )
        pendingSeek = request
        metrics?.seek()
        state.seeking = true
        state.seekId = request.id
        state.ended = false
        state.events += "seeking"
        publish()
        exo.seekTo(request.requestedMs)
        exo.createMessage { _, _ ->
            if (player === exo && pendingSeek === request) {
                request.processed = true
                publish()
            }
        }.setLooper(Looper.getMainLooper()).send()
    }

    private fun rate(rate: Float) {
        val exo = player ?: return
        exo.playbackParameters = PlaybackParameters(rate)
        state.rate = rate
        state.events += "ratechange"
        publish()
    }

    /** Порядок аудиогрупп Media3 совпадает с порядком аудиодорожек файла */
    private fun selectAudio(index: Int) {
        val exo = player ?: return
        val group = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(index) ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
    }

    /** Освободить декодер: витрина ушла с плеера или его закрыли */
    fun release() {
        if (player == null) return
        disposePlayer()
        pendingSeek = null
        queuedSeek = null
        media = MediaLoad(null)
        state.reset()
        sourceId = null
        scale = VideoScale.Fit
        surface.resize(VideoScale.Fit, VideoSize.UNKNOWN)
        surface.visibility = View.GONE
        onActiveChanged(false)
    }

    private fun disposePlayer() {
        val exo = player ?: return
        // release() can still notify listeners, including a decoder release timeout.
        // After stop or source replacement no such event belongs to the active stream.
        exo.removeListener(listener)
        exo.removeAnalyticsListener(listener)
        metrics?.let {
            exo.removeListener(it)
            it.finish(video = videoProgress())
        }
        metrics = null
        player = null
        ticker.removeCallbacks(tick)
        (texture ?: surface).keepScreenOn = false
        texture = null
        setImmersiveVideoVisible(false)
        setVideoAspect(null)
        onPlaybackChanged(false)
        val started = SystemClock.elapsedRealtime()
        exo.release()
        val elapsed = SystemClock.elapsedRealtime() - started
        if (elapsed >= 500) Log.w(PlaybackMetrics.TAG, "Slow decoder release: $elapsed ms")
    }

    /** Свернули приложение: видео встаёт на паузу, витрина узнаёт об этом событием */
    fun pauseForBackground() {
        foreground = false
        pause()
        if (player != null) publish()
    }

    fun resumeToForeground() {
        foreground = true
        if (player != null) publish()
    }

    private fun publish() {
        val exo = player
        if (exo != null) {
            refreshReadiness(exo)
            if (!state.seeking) state.time = exo.currentPosition / 1000.0
            state.frameTime = media.frame.get()?.positionMs?.div(1000.0)
            state.duration = exo.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0)
            state.buffered = exo.bufferedPosition / 1000.0
        }
        val next = queuedSeek
        val now = SystemClock.elapsedRealtime()
        if (next != null && pendingSeek?.mayYieldToNewTarget(now) != false) {
            pendingSeek = null
            queuedSeek = null
            state.events.remove("seeked")
            state.events.remove("canplay")
            seek(next)
            return
        }
        send(state.snapshot(sourceId, exo?.isPlaying == true && !state.seeking, foreground))
        state.events.clear()
    }

    private fun refreshReadiness(exo: ExoPlayer) {
        val frame = media.frame.get()
        val clock = media.clock
        val hasVideo = exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
        val hasBuffer = state.error == null && exo.playbackState == Player.STATE_READY && (
            exo.isPlaying
                || exo.bufferedPosition - exo.currentPosition >= 500L
                || (exo.duration != C.TIME_UNSET && exo.bufferedPosition >= exo.duration - 250L &&
                    exo.bufferedPosition > exo.currentPosition)
            )
        val request = pendingSeek
        if (request != null && request.processed) {
            if (exo.playbackState == Player.STATE_ENDED ||
                (hasBuffer && (!hasVideo || request.confirmedBy(frame, exo.currentPosition, exo.duration)) &&
                    (clock == null || !hasVideo || frame?.tsOffset != null))
            ) {
                pendingSeek = null
                state.seeking = false
                state.events += "seeked"
                if (queuedSeek == null && state.error == null && exo.playbackState == Player.STATE_READY) {
                    metrics?.seekReady(request.startedAtMs)
                }
                if (clock != null) state.tsOffset = if (hasVideo) frame?.tsOffset else clock.offsetSeconds()
            }
        } else if (request == null && clock != null) {
            state.tsOffset = frame?.tsOffset ?: clock.offsetSeconds()
        }

        val lastReady = state.readyState
        state.readyState = when {
            !metadataSent -> HAVE_NOTHING
            !state.seeking && hasBuffer && (!hasVideo || frame != null) -> HAVE_ENOUGH_DATA
            else -> HAVE_CURRENT_DATA
        }
        if (lastReady < HAVE_ENOUGH_DATA && state.readyState == HAVE_ENOUGH_DATA) state.events += "canplay"
    }

    private inner class Listener : Player.Listener, AnalyticsListener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val exo = player ?: return
            when (playbackState) {
                Player.STATE_READY -> {
                    if (exo.currentTracks.containsType(C.TRACK_TYPE_VIDEO) &&
                        !exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && state.error == null
                    ) {
                        val code = PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                        metrics?.finish(error = true)
                        state.error = PlayerErrorState(mediaErrorCode(code), PlaybackException.getErrorCodeName(code))
                        state.events += "error"
                        exo.playWhenReady = false
                    }
                    if (!metadataSent) {
                        metadataSent = true
                        state.duration = exo.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0)
                        state.events += listOf("durationchange", "loadedmetadata", "loadeddata")
                    }
                }
                Player.STATE_BUFFERING -> {
                    if (exo.playWhenReady) state.events += "waiting"
                }
                Player.STATE_ENDED -> {
                    // <video> в конце сначала встаёт на паузу, потом шлёт ended
                    exo.playWhenReady = false
                    state.paused = true
                    state.ended = true
                    state.events += listOf("pause", "ended")
                }
                Player.STATE_IDLE -> Unit
            }
            publish()
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!holdForRebuffer || player !== this@NativePlayer.player) return
            // A manual pause while already buffering does not fire onIsPlayingChanged.
            if (!events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) return
            if (!isTemporaryBuffering(player.playbackState, player.playWhenReady, player.playbackSuppressionReason)) {
                onPlaybackChanged(player.isPlaying)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Экран держим, пока кадры идут: пауза на час отдаёт его системе
            if (immersiveSurface == null) (texture ?: surface).keepScreenOn = isPlaying
            if (!holdForRebuffer) onPlaybackChanged(isPlaying)
            if (isPlaying) {
                state.ended = false
                state.events += "playing"
                publish()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (texture != null && tracks.groups.any { group ->
                    group.type == C.TRACK_TYPE_VIDEO && (0 until group.length).any { index ->
                        group.isTrackSelected(index) && preferDirectVideo(group.getTrackFormat(index))
                    }
                }) useDirectSurface()
            if (!tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) setImmersiveVideoVisible(false)
            state.audio = tracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .map { group ->
                    val format = group.getTrackFormat(0)
                    AudioTrackState(format.language, format.label, group.isSelected)
                }
            publish()
        }

        private fun reportVideoFormat(size: VideoSize) {
            val report = onVideoFormat ?: return
            val format = player?.videoFormat
            if (size.width > 0 && size.height > 0) {
                report(size.width, size.height, format?.stereoMode ?: Format.NO_VALUE, format?.projectionData)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            reportVideoFormat(videoSize)
            if (texture != null && (aboveFullHd(videoSize.width, videoSize.height) ||
                    player?.videoFormat?.let(::preferDirectVideo) == true)) useDirectSurface()
            surface.resize(if (inPip) VideoScale.Fit else scale, videoSize)
            setVideoAspect(videoSize.displayAspectRatio())
        }

        override fun onRenderedFirstFrame() {
            if (onVideoFormat != null) player?.videoSize?.let(::reportVideoFormat)
            publish()
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (output === immersiveSurface && state.error == null) setImmersiveVideoVisible(true)
        }

        override fun onPlayerError(error: PlaybackException) {
            queuedSeek = null
            pendingSeek = null
            state.seeking = false
            state.error = PlayerErrorState(mediaErrorCode(error.errorCode), error.errorCodeName)
            state.events += "error"
            setImmersiveVideoVisible(false)
            publish()
        }
    }

    private companion object {
        const val TICK_MS = 250L
    }
}

@OptIn(UnstableApi::class)
private class MediaLoad(val clock: NativeHlsClock?) {
    val frame = AtomicReference<NativeFrame?>()
    @Volatile var events: MutableStateFlow<NativeFrame?>? = null
}

internal data class NativeFrame(val positionMs: Long, val tsOffset: Double?, val releaseNs: Long = 0)

internal class PendingSeek(
    val id: Int?,
    val requestedMs: Long,
    private val previousPositionMs: Long,
    private val previousFrame: NativeFrame?,
    val startedAtMs: Long,
) {
    var processed = false

    // Недоступный первый фрагмент не держит последнюю цель до своего таймаута.
    fun mayYieldToNewTarget(nowMs: Long): Boolean = nowMs - startedAtMs >= 500L

    // Завершение seek подтверждает возможность продолжить; комната отдельно сверяет PTS кадра.
    fun confirmedBy(frame: NativeFrame?, reachedMs: Long, durationMs: Long): Boolean {
        if (frame == null) return false
        if (frame !== previousFrame) return true
        val targetMs = if (durationMs == C.TIME_UNSET) requestedMs else requestedMs.coerceAtMost(durationMs - 1)
        return reachedMs == previousPositionMs && abs(targetMs - reachedMs) <= 1
    }
}

// Default video + audio can take ~138 MiB before a WebView, posters and the decoder.
// The target limits read-ahead, not individual samples or the rest of the process.
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackBufferTarget(heapBytes: Long): Int? {
    val target = (heapBytes / 3).coerceAtLeast(16L * 1024 * 1024)
    return if (target < DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE) target.toInt() else null
}

internal fun playbackTracks(current: TrackSelectionParameters): TrackSelectionParameters =
    current.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()

private fun aboveFullHd(width: Int, height: Int) =
    maxOf(width, height) > 1920 || minOf(width, height) > 1080

private fun VideoSize.displayAspectRatio(): Float? =
    if (width > 0 && height > 0) (width * pixelWidthHeightRatio / height).takeIf { it.isFinite() && it > 0f }
    else null

@OptIn(UnstableApi::class)
internal fun preferDirectVideo(format: Format): Boolean {
    val transfer = format.colorInfo?.colorTransfer
    return aboveFullHd(format.width, format.height) || transfer == C.COLOR_TRANSFER_ST2084 ||
        transfer == C.COLOR_TRANSFER_HLG || format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION
}

/** Measure before layout so rotation and PiP don't request a second layout pass. */
internal class VideoSurface(context: Context) : SurfaceView(context) {
    private var video = VideoSize.UNKNOWN
    private var scale = VideoScale.Fit

    init {
        layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
    }

    fun resize(mode: VideoScale, size: VideoSize = video) {
        if (video == size && scale == mode) return
        scale = mode
        video = size
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (w == 0 || h == 0 || video.width == 0 || video.height == 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val (width, height) = videoSurfaceSize(video.width * video.pixelWidthHeightRatio, video.height.toFloat(), w, h, scale)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }
}

internal enum class VideoScale(val label: Int) {
    Fit(R.string.player_fit), Fill(R.string.player_fill), Stretch(R.string.player_stretch),
}

internal fun videoSurfaceSize(
    videoWidth: Float, videoHeight: Float, boxWidth: Int, boxHeight: Int, scale: VideoScale = VideoScale.Fit,
): Pair<Int, Int> {
    if (scale == VideoScale.Stretch) return boxWidth to boxHeight
    val video = videoWidth / videoHeight
    val box = boxWidth.toFloat() / boxHeight
    val matchWidth = if (scale == VideoScale.Fit) video > box else video < box
    return if (matchWidth) boxWidth to (boxWidth / video).roundToInt().coerceAtLeast(1)
    else (boxHeight * video).roundToInt().coerceAtLeast(1) to boxHeight
}

internal fun isTemporaryBuffering(state: Int, playWhenReady: Boolean, suppression: Int): Boolean =
    state == Player.STATE_BUFFERING && playWhenReady && suppression == Player.PLAYBACK_SUPPRESSION_REASON_NONE
