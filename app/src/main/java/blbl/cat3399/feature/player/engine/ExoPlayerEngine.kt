@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player.engine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import blbl.cat3399.core.api.video.VideoMediaRequestProfile
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.feature.player.AudioBalanceLevel
import blbl.cat3399.feature.player.AudioOutputMode
import blbl.cat3399.feature.player.AudioOutputPolicy
import blbl.cat3399.feature.player.CdnFailoverDataSourceFactory
import blbl.cat3399.feature.player.CdnFailoverState
import blbl.cat3399.feature.player.DebugStreamKind
import blbl.cat3399.feature.player.Playable
import blbl.cat3399.feature.player.audioOutputRoute
import blbl.cat3399.feature.player.audioTrackOutput
import blbl.cat3399.feature.player.isPassthroughEncoding
import blbl.cat3399.feature.player.MeterRoute
import blbl.cat3399.feature.player.meterRoute
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToLong

internal data class LiveHlsDebugInfo(
    val mediaSequence: Long?,
    val targetDurationSec: Double?,
    val mapUri: String?,
    val segmentCount: Int,
    val recentSegmentCount: Int,
    val recentBitrateBps: Long?,
    val lastSegmentUri: String?,
    val lastSegmentDurationSec: Double?,
    val lastSegmentBytes: Long?,
    val lastSegmentSequence: Long?,
    val lastAuxRaw: String?,
)

internal class ExoPlayerEngine(
    context: Context,
    private val okHttpClient: OkHttpClient = BiliClient.cdnOkHttp,
    private val onTransferHost: ((kind: DebugStreamKind, host: String) -> Unit)? = null,
    private val onBytesTransferred: ((kind: DebugStreamKind, bytesTransferred: Long) -> Unit)? = null,
    private val onLiveHlsDebugInfo: ((LiveHlsDebugInfo) -> Unit)? = null,
    audioBalanceLevel: AudioBalanceLevel = AudioBalanceLevel.Off,
    audioOutputMode: AudioOutputMode,
    private val onAudioOutput: (String) -> Unit,
) : BlblPlayerEngine {
    private val appContext: Context = context.applicationContext
    private val seamlessManifestFile: File = File(appContext.cacheDir, "blbl_seamless_dash_${System.identityHashCode(this)}.mpd")

    private val volumeBalanceProcessor = VolumeBalanceAudioProcessor(level = audioBalanceLevel)
    internal val audioPolicy = AudioOutputPolicy(audioOutputMode, audioBalanceLevel != AudioBalanceLevel.Off)
    internal fun pollPcmPeak(): Float? = volumeBalanceProcessor.pollPeak()
    internal fun stopPcmPeak() = volumeBalanceProcessor.stopPeak()
    private val loadControl: DefaultLoadControl =
        DefaultLoadControl.Builder()
            // Keep roughly one forward buffer window behind the playhead so in-buffer seek
            // does not immediately discard media that was already fetched.
            .setBackBuffer(DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, true)
            .build()
    private val liveHlsPlaylistParserFactory: HlsPlaylistParserFactory =
        ExtXStartStrippingHlsPlaylistParserFactory(onPlaylistParsed = onLiveHlsDebugInfo)
    private val seamlessQualityController = SeamlessQualitySelectionController()
    private val trackSelector = DefaultTrackSelector(context, SeamlessQualityTrackSelectionFactory(seamlessQualityController))

    val exoPlayer: ExoPlayer =
        ExoPlayer.Builder(context, BlblRenderersFactory(context.applicationContext, volumeBalanceProcessor, audioPolicy))
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build()

    private val listeners: MutableSet<BlblPlayerEngine.Listener> = CopyOnWriteArraySet()
    private var seamlessQualitySource: Boolean = false
    private var seamlessAvailableQns: Set<Int> = emptySet()
    private var pendingSeamlessQn: Int? = null
    private var currentSeamlessCodecid: Int? = null
    private data class Candidate(val group: Tracks.Group, val index: Int, val option: VideoOption) {
        fun overrideTrack() = TrackSelectionOverride(group.mediaTrackGroup, listOf(index))
    }
    private data class ManualTrial(val target: TrialTarget, val previous: Candidate)
    private val applicationHandler = Handler(exoPlayer.applicationLooper)
    private var trialFrames: VideoFrameMetadataListener? = null
    private val trialTimeout: Runnable = Runnable {
        val trial = manualTrial ?: return@Runnable
        if (exoPlayer.isPlaying) restoreTrial(trial, "未收到目标画面", retry = false)
    }
    private var manualTrial: ManualTrial? = null
        set(value) {
            applicationHandler.removeCallbacks(trialTimeout)
            trialFrames?.let { exoPlayer.clearVideoFrameMetadataListener(it) }
            field = value
            // Decoder reuse may not produce another first-frame callback. Observe only the
            // trial and post the actual output format back from Media3's playback thread.
            trialFrames = value?.let { trial ->
                VideoFrameMetadataListener { _, _, format, _ ->
                    val track = DashMpdGenerator.parseVideoRepresentationId(format.id)
                    if (trial.target.matches(track)) applicationHandler.post {
                        if (manualTrial === trial) confirmRenderedTrial()
                    }
                }
            }
            trialFrames?.let { exoPlayer.setVideoFrameMetadataListener(it) }
            if (value != null && exoPlayer.isPlaying) applicationHandler.postDelayed(trialTimeout, 15_000L)
        }
    internal var lastVideoSelection: String? = null
        private set
    private var qualitySwitchTargetQn: Int? = null
    private var qualitySwitchStartedAtMs: Long = 0L
    private var qualitySwitchStartedPositionMs: Long = 0L
    private var qualitySwitchFormatChangedAtMs: Long = 0L

    internal var audioDecoderName: String? = null
        private set
    private var encodedTrack = false
    internal var audioMeterRoute = MeterRoute.UNKNOWN
        private set
    private var lastAudioNotice: String? = null
    internal var lastAudioOutput: String? = null
        private set
    internal var lastAudioError: String? = null
        private set

    override val kind: PlayerEngineKind = PlayerEngineKind.ExoPlayer
    override val capabilities: EngineCapabilities = EngineCapabilities(subtitlesSupported = true)

    override val playbackState: Int
        get() = exoPlayer.playbackState

    override val isPlaying: Boolean
        get() = exoPlayer.isPlaying

    override var playWhenReady: Boolean
        get() = exoPlayer.playWhenReady
        set(value) {
            exoPlayer.playWhenReady = value
        }

    override val duration: Long
        get() = exoPlayer.duration

    override val currentPosition: Long
        get() = exoPlayer.currentPosition

    override val bufferedPosition: Long
        get() = exoPlayer.bufferedPosition

    override fun setVideoSurface(surface: Surface?) {
        // No-op: ExoPlayer renders through PlayerView.
    }

    override fun seekTo(positionMs: Long) {
        exoPlayer.seekTo(positionMs)
    }

    override val playbackSpeed: Float
        get() = exoPlayer.playbackParameters.speed

    override fun setPlaybackSpeed(speed: Float) {
        audioPolicy.normalSpeed = speed == 1f
        reopenIfPcmRequired()
        exoPlayer.setPlaybackSpeed(speed)
    }

    override val isSeamlessQualitySource: Boolean
        get() = seamlessQualitySource

    override fun selectVideoQuality(qn: Int): Boolean {
        if (!seamlessQualitySource) {
            AppLog.w("QualitySwitch", "engine reject qn=$qn reason=not_seamless_source available=$seamlessAvailableQns")
            return false
        }
        if (qn !in seamlessAvailableQns) {
            AppLog.w("QualitySwitch", "engine reject qn=$qn reason=qn_not_available available=$seamlessAvailableQns")
            return false
        }
        if (!applyVideoSelection(exoPlayer.currentTracks, qn, manual = true)) return false
        qualitySwitchTargetQn = qn
        qualitySwitchStartedAtMs = SystemClock.elapsedRealtime()
        qualitySwitchStartedPositionMs = exoPlayer.currentPosition
        qualitySwitchFormatChangedAtMs = 0L
        return true
    }

    private fun confirmRenderedTrial() {
        val trial = manualTrial ?: return
        val track = DashMpdGenerator.parseVideoRepresentationId(exoPlayer.videoFormat?.id)
        if (!trial.target.confirms(track)) return
        manualTrial = null
        lastVideoSelection = lastVideoSelection?.replace("手动试播", "目标帧已送显")
        listeners.forEach { it.onVideoTrackChanged(trial.target.qn, trial.target.codec) }
    }

    private fun restoreAfterVideoError(error: PlaybackException): Boolean {
        val trial = manualTrial ?: return false
        val renderer = error as? androidx.media3.exoplayer.ExoPlaybackException ?: return false
        val failed = renderer.rendererFormat ?: return false
        if (renderer.type != androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER ||
            failed.sampleMimeType?.startsWith("video/") != true) return false
        val failedTrack = DashMpdGenerator.parseVideoRepresentationId(failed.id)
        if (failedTrack != null && !trial.target.matches(failedTrack)) return false
        restoreTrial(trial, error.errorCodeName, retry = true)
        return true
    }

    private fun restoreTrial(trial: ManualTrial, reason: String, retry: Boolean) {
        manualTrial = null
        qualitySwitchTargetQn = null
        val previous = trial.previous
        lastVideoSelection = "手动试播失败 · $reason · 恢复原轨道"
        seamlessQualityController.setTarget(previous.option.qn, previous.option.codec)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setOverrideForType(previous.overrideTrack()).build()
        listeners.forEach { it.onVideoQualityRestoring(trial.target.qn, previous.option.qn) }
        if (retry) exoPlayer.prepare()
    }

    override var repeatMode: Int
        get() = exoPlayer.repeatMode
        set(value) {
            exoPlayer.repeatMode = value
        }

    init {
        exoPlayer.addListener(
            object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (restoreAfterVideoError(error)) return
                    val failedFormat = when (val cause = error.cause) {
                        is AudioSink.InitializationException -> cause.format
                        is AudioSink.WriteException -> cause.format
                        is AudioSink.ConfigurationException -> cause.format
                        else -> null
                    }
                    if (audioPolicy.retryAsPcm(failedFormat?.sampleMimeType)) {
                        AppLog.w("Player", "Encoded audio output failed; retrying with PCM once")
                        exoPlayer.prepare()
                        return
                    }
                    listeners.forEach { it.onPlayerError(error) }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    // Pausing, buffering and waiting for focus are not failed decoder trials.
                    applicationHandler.removeCallbacks(trialTimeout)
                    if (manualTrial != null && isPlaying) applicationHandler.postDelayed(trialTimeout, 15_000L)
                    listeners.forEach { it.onIsPlayingChanged(isPlaying) }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    listeners.forEach { it.onPlaybackStateChanged(playbackState) }
                }

                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    AppLog.i(
                        "QualitySwitch",
                        "position discontinuity reason=$reason old=${oldPosition.positionMs} new=${newPosition.positionMs} " +
                            "delta=${newPosition.positionMs - oldPosition.positionMs} targetQn=${qualitySwitchTargetQn ?: -1}",
                    )
                    listeners.forEach { it.onPositionDiscontinuity(newPosition.positionMs) }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    listeners.forEach { it.onVideoSizeChanged(videoSize.width, videoSize.height) }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    if (tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                        val reason = audioPolicy.pcmReason
                        notifyAudioOutput(if (reason == null) "当前音轨无法直通或解码" else "$reason：当前音轨无法以 PCM 输出")
                    }
                    if (qualitySwitchTargetQn != null) {
                        AppLog.i("QualitySwitch", "tracks changed targetQn=$qualitySwitchTargetQn ${describeVideoTracks(tracks)}")
                    }
                    pendingSeamlessQn?.let { applyVideoSelection(tracks, it, manual = false) }
                }
            },
        )
        exoPlayer.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                    confirmRenderedTrial()
                    qualitySwitchTargetQn?.let { targetQn ->
                        AppLog.i(
                            "QualitySwitch",
                            "first frame after request targetQn=$targetQn elapsedMs=${SystemClock.elapsedRealtime() - qualitySwitchStartedAtMs} " +
                                "formatToFrameMs=${qualitySwitchFormatChangedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it } ?: -1L} " +
                                "requestPos=$qualitySwitchStartedPositionMs currentPos=${exoPlayer.currentPosition}",
                        )
                        qualitySwitchTargetQn = null
                    }
                    listeners.forEach { it.onRenderedFirstFrame() }
                }

                override fun onVideoInputFormatChanged(
                    eventTime: AnalyticsListener.EventTime,
                    format: Format,
                    decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
                ) {
                    val input = DashMpdGenerator.parseVideoRepresentationId(format.id)
                    manualTrial?.target?.onInput(input)
                    val (qn, codecid) = input ?: return
                    val targetQn = qualitySwitchTargetQn
                    AppLog.i(
                        "QualitySwitch",
                        "video format changed qn=$qn codecid=$codecid targetQn=${targetQn ?: -1} id=${format.id} " +
                            "size=${format.width}x${format.height} bitrate=${format.bitrate} " +
                            "reuseResult=${decoderReuseEvaluation?.result ?: -1} discardReasons=${decoderReuseEvaluation?.discardReasons ?: -1} " +
                            "elapsedMs=${if (qualitySwitchStartedAtMs > 0L) SystemClock.elapsedRealtime() - qualitySwitchStartedAtMs else -1L} " +
                            "requestPos=$qualitySwitchStartedPositionMs currentPos=${exoPlayer.currentPosition}",
                    )
                    if (targetQn == qn) qualitySwitchFormatChangedAtMs = SystemClock.elapsedRealtime()
                    currentSeamlessCodecid = codecid
                    if (manualTrial != null) return
                    listeners.forEach { it.onVideoTrackChanged(qn = qn, codecid = codecid) }
                }

                override fun onAudioDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    audioDecoderName = decoderName
                }

                override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
                    if (audioDecoderName == decoderName) audioDecoderName = null
                }

                override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                    val config = audioTrackConfig
                    audioMeterRoute = meterRoute(config.encoding, config.offload)
                    stopPcmPeak()
                    encodedTrack = config.offload || isPassthroughEncoding(config.encoding)
                    if (reopenIfPcmRequired()) return
                    val route = audioOutputRoute(config.encoding, config.offload, audioPolicy.pcmReason)
                    val output = audioTrackOutput(config.encoding, config.channelConfig, config.sampleRate)
                    lastAudioOutput = "${audioPolicy.mode.label} · $route · $output"
                    if (audioPolicy.mode == AudioOutputMode.Passthrough) notifyAudioOutput("$route · $output")
                }

                override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
                    // Track release callbacks can arrive after a replacement has already initialized.
                    encodedTrack = false
                    audioMeterRoute = MeterRoute.UNKNOWN
                    stopPcmPeak()
                    lastAudioOutput = null
                }

                override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                    lastAudioError =
                        when (audioSinkError) {
                            is AudioSink.InitializationException -> "输出初始化(${audioSinkError.audioTrackState})"
                            is AudioSink.WriteException -> "输出写入(${audioSinkError.errorCode})"
                            else -> "音频输出"
                        }
                }

                override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
                    lastAudioError = "音频解码"
                }

                override fun onAudioInputFormatChanged(
                    eventTime: AnalyticsListener.EventTime,
                    format: Format,
                    decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
                ) {
                    AppLog.i(
                        "QualitySwitch",
                        "audio format changed id=${format.id} mime=${format.sampleMimeType} codecs=${format.codecs} " +
                            "bitrate=${format.bitrate} channels=${format.channelCount} sampleRate=${format.sampleRate}",
                    )
                }
            },
        )
    }

    override fun setSource(source: PlaybackSource) {
        audioPolicy.resetForSource()
        encodedTrack = false
        audioMeterRoute = MeterRoute.UNKNOWN
        stopPcmPeak()
        audioDecoderName = null
        lastAudioOutput = null
        lastAudioError = null
        AppLog.i(
            "QualitySwitch",
            "setSource type=${source.javaClass.simpleName} seamlessRequested=${(source as? PlaybackSource.Vod)?.seamlessQualitySwitchEnabled == true} " +
                "playable=${(source as? PlaybackSource.Vod)?.playable?.javaClass?.simpleName ?: "-"}",
        )
        seamlessQualitySource = false
        seamlessAvailableQns = emptySet()
        manualTrial = null
        lastVideoSelection = null
        seamlessQualityController.setTarget(0, 0)
        pendingSeamlessQn = null
        currentSeamlessCodecid = null
        qualitySwitchTargetQn = null
        qualitySwitchStartedAtMs = 0L
        qualitySwitchStartedPositionMs = 0L
        qualitySwitchFormatChangedAtMs = 0L
        when (source) {
            is PlaybackSource.Vod -> {
                val dash = source.playable as? Playable.Dash
                AppLog.i(
                    "QualitySwitch",
                    "source eligibility enabled=${source.seamlessQualitySwitchEnabled} dash=${dash != null} " +
                        "representations=${dash?.videoRepresentations?.size ?: 0} " +
                        "segmentRepresentations=${dash?.videoRepresentations?.count { it.videoTrackInfo.segmentBase != null } ?: 0} " +
                        "qns=${dash?.videoRepresentations?.map { it.qn }?.distinct().orEmpty()} " +
                        "audioSegmentBase=${dash?.audioTrackInfo?.segmentBase != null}",
                )
                val seamlessApplied =
                    if (source.seamlessQualitySwitchEnabled && dash != null) {
                        runCatching {
                            setSeamlessVodDash(
                                dash = dash,
                                subtitle = source.subtitle,
                                durationMs = source.durationMs,
                                initialPositionMs = source.initialPositionMs,
                            )
                        }.onFailure { throwable ->
                            AppLog.w("QualitySwitch", "build seamless DASH source failed; fallback to legacy source", throwable)
                        }.isSuccess
                    } else {
                        false
                    }
                if (!seamlessApplied) {
                    AppLog.w("QualitySwitch", "using legacy source seamlessRequested=${source.seamlessQualitySwitchEnabled} dash=${dash != null}")
                    setVodPlayable(
                        playable = source.playable,
                        subtitle = source.subtitle,
                        initialPositionMs = source.initialPositionMs,
                    )
                }
            }

            is PlaybackSource.Live -> {
                val url = source.url.trim()
                val uri = Uri.parse(url)
                val factory = createCdnFactory(DebugStreamKind.MAIN)

                val isM3u8 = url.substringBefore('?').trim().lowercase(Locale.US).endsWith(".m3u8")
                if (isM3u8) {
                    val hlsSource =
                        HlsMediaSource.Factory(factory)
                            .setPlaylistParserFactory(liveHlsPlaylistParserFactory)
                            .createMediaSource(MediaItem.fromUri(uri))
                    exoPlayer.setMediaSource(hlsSource)
                } else {
                    val mediaSourceFactory = DefaultMediaSourceFactory(factory)
                    val mediaSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(uri))
                    exoPlayer.setMediaSource(mediaSource)
                }
            }
        }
    }

    override fun prepare() {
        exoPlayer.prepare()
    }

    override fun play() {
        exoPlayer.play()
    }

    override fun pause() {
        exoPlayer.pause()
    }

    override fun stop() {
        exoPlayer.stop()
    }

    override fun release() {
        manualTrial = null
        applicationHandler.removeCallbacksAndMessages(null)
        exoPlayer.release()
    }

    override fun addListener(listener: BlblPlayerEngine.Listener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: BlblPlayerEngine.Listener) {
        listeners.remove(listener)
    }

    fun setAudioBalanceLevel(level: AudioBalanceLevel) {
        volumeBalanceProcessor.setLevel(level)
        audioPolicy.balanceEnabled = level != AudioBalanceLevel.Off
        reopenIfPcmRequired()
    }

    private fun notifyAudioOutput(message: String) {
        if (message == lastAudioNotice) return
        lastAudioNotice = message
        onAudioOutput(message)
    }

    // An active bypass renderer will not renegotiate just because a sink capability changed.
    private fun reopenIfPcmRequired(): Boolean {
        if (!encodedTrack || audioPolicy.pcmReason == null) return false
        if (playbackState != Player.STATE_READY && playbackState != Player.STATE_BUFFERING) return false
        encodedTrack = false
        audioMeterRoute = MeterRoute.UNKNOWN
        stopPcmPeak()
        lastAudioOutput = null
        exoPlayer.stop()
        exoPlayer.prepare()
        return true
    }

    private fun createCdnFactory(
        kind: DebugStreamKind,
        urlCandidates: List<String>? = null,
        mediaRequestProfile: VideoMediaRequestProfile = VideoMediaRequestProfile.WEB,
    ): DataSource.Factory {
        val listener =
            object : TransferListener {
                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}

                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    val host = dataSpec.uri.host?.trim().orEmpty()
                    if (host.isBlank()) return
                    onTransferHost?.invoke(kind, host.lowercase(Locale.US))
                }

                override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    if (!isNetwork || bytesTransferred <= 0) return
                    onBytesTransferred?.invoke(kind, bytesTransferred.toLong())
                }

                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
            }

        val client =
            when (mediaRequestProfile) {
                VideoMediaRequestProfile.WEB -> okHttpClient
                VideoMediaRequestProfile.APP -> BiliClient.appCdnOkHttp
            }
        val upstream = OkHttpDataSource.Factory(client).setTransferListener(listener)
        val uris =
            urlCandidates
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .map { Uri.parse(it) }
        if (uris.isEmpty()) return upstream
        return CdnFailoverDataSourceFactory(upstreamFactory = upstream, state = CdnFailoverState(kind = kind, candidates = uris))
    }

    private fun buildMerged(
        videoFactory: DataSource.Factory,
        audioFactory: DataSource.Factory,
        videoUrl: String,
        audioUrl: String,
        subtitle: MediaItem.SubtitleConfiguration?,
    ): MediaSource {
        val subs = listOfNotNull(subtitle)
        val videoSource =
            DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, videoFactory))
                .createMediaSource(
                    MediaItem.Builder().setUri(Uri.parse(videoUrl)).setSubtitleConfigurations(subs).build(),
                )
        val audioSource =
            DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, audioFactory))
                .createMediaSource(
                    MediaItem.Builder().setUri(Uri.parse(audioUrl)).build(),
                )
        return MergingMediaSource(true, true, videoSource, audioSource)
    }

    private fun buildProgressive(factory: DataSource.Factory, url: String, subtitle: MediaItem.SubtitleConfiguration?): MediaSource {
        val subs = listOfNotNull(subtitle)
        val item =
            MediaItem.Builder()
                .setUri(Uri.parse(url))
                .setSubtitleConfigurations(subs)
                .build()
        return DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, factory)).createMediaSource(item)
    }

    private fun setSeamlessVodDash(
        dash: Playable.Dash,
        subtitle: MediaItem.SubtitleConfiguration?,
        durationMs: Long?,
        initialPositionMs: Long?,
    ) {
        val videos = dash.videoRepresentations.filter { it.videoTrackInfo.segmentBase != null }
        require(videos.size > 1) { "Seamless DASH needs at least two video representations" }
        require(videos.any { it.qn == dash.qn && it.codecid == dash.codecid }) { "Selected DASH video representation is missing" }
        require(dash.audioTrackInfo.segmentBase != null) { "Selected DASH audio representation is missing SegmentBase" }

        val routeFactories = LinkedHashMap<String, DataSource.Factory>()
        videos.forEach { video ->
            routeFactories[video.videoUrl] =
                createCdnFactory(
                    kind = DebugStreamKind.VIDEO,
                    urlCandidates = video.videoUrlCandidates,
                    mediaRequestProfile = video.videoMediaRequestProfile,
                )
        }
        routeFactories[dash.audioUrl] =
            createCdnFactory(
                kind = DebugStreamKind.AUDIO,
                urlCandidates = dash.audioUrlCandidates,
                mediaRequestProfile = dash.audioMediaRequestProfile,
            )

        val routedHttpFactory =
            RoutedHttpDataSourceFactory(
                routeFactories = routeFactories,
                fallbackFactory = createCdnFactory(DebugStreamKind.MAIN),
            )
        val dataSourceFactory = DefaultDataSource.Factory(appContext, routedHttpFactory)
        val mpd = DashMpdGenerator.buildAdaptiveOnDemandMpd(dash = dash, durationMs = durationMs)
        seamlessManifestFile.writeText(mpd, Charsets.UTF_8)
        val item =
            MediaItem.Builder()
                .setUri(Uri.fromFile(seamlessManifestFile))
                .setMimeType(MimeTypes.APPLICATION_MPD)
                .setSubtitleConfigurations(listOfNotNull(subtitle))
                .build()

        exoPlayer.trackSelectionParameters =
            exoPlayer.trackSelectionParameters
                .buildUpon()
                // A TV may expose only a 1080p UI viewport. Do not prune 4K DASH tracks
                // by UI size. Renderer support is still checked for every representation.
                .clearViewportSizeConstraints()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .build()
        setMediaSource(
            mediaSource = DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(item),
            initialPositionMs = initialPositionMs,
        )
        seamlessQualitySource = true
        seamlessAvailableQns = videos.mapTo(LinkedHashSet()) { it.qn }
        pendingSeamlessQn = dash.qn
        currentSeamlessCodecid = dash.codecid
        seamlessQualityController.setTarget(dash.qn, dash.codecid)
        AppLog.i(
            "QualitySwitch",
            "seamless DASH source ready qns=${seamlessAvailableQns.toList()} representations=${videos.size} " +
                "allRepresentations=${dash.videoRepresentations.size} initialQn=${dash.qn} codecid=${dash.codecid} " +
                "audioSegmentBase=true",
        )
    }

    private fun applyVideoSelection(tracks: Tracks, targetQn: Int, manual: Boolean): Boolean {
        if (!seamlessQualitySource) return false
        val candidates = ArrayList<Candidate>()
        tracks.groups.forEach { group ->
            if (group.type != C.TRACK_TYPE_VIDEO) return@forEach
            for (trackIndex in 0 until group.length) {
                val (qn, codecid) = DashMpdGenerator.parseVideoRepresentationId(group.getTrackFormat(trackIndex).id) ?: continue
                val option = VideoOption(qn, codecid, group.isTrackSelected(trackIndex), group.isTrackSupported(trackIndex),
                    group.getTrackSupport(trackIndex) == C.FORMAT_EXCEEDS_CAPABILITIES)
                candidates += Candidate(group, trackIndex, option)
            }
        }
        if (candidates.isEmpty()) return false
        pendingSeamlessQn = null
        val from = if (manual) DashMpdGenerator.parseVideoRepresentationId(exoPlayer.videoFormat?.id) else null
        val plan = planVideoSelection(candidates.map { it.option }, targetQn, currentSeamlessCodecid, from)
        val support = candidates.map { it.option }.filter { it.qn == targetQn }.map {
            val codec = when (it.codec) { 7 -> "AVC"; 12 -> "HEVC"; 13 -> "AV1"; else -> "编码 ${it.codec}" }
            val state = when { it.supported -> "支持"; it.exceeds -> "超出上报能力"; else -> "不支持" }
            "$codec $state"
        }.distinct().joinToString(" / ").ifEmpty { "无匹配轨道" }
        val params = exoPlayer.trackSelectionParameters
        val needsOverride = plan != null && (!candidates[plan.index].option.selected ||
            params.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO })
        val route = when {
            plan == null -> "不可切换"
            plan.rollbackIndex != null -> "手动试播"
            needsOverride -> "指定轨道"
            else -> "自适应组内切换"
        }
        lastVideoSelection = "${blbl.cat3399.feature.player.qnLabel(targetQn)} · $route · $support"
        if (plan == null) {
            AppLog.w("QualitySwitch", "no viable track qn=$targetQn manual=$manual ${describeVideoTracks(tracks)}")
            return false
        }
        val candidate = candidates[plan.index]
        manualTrial = plan.rollbackIndex?.let { ManualTrial(TrialTarget(targetQn, candidate.option.codec), candidates[it]) }
        seamlessQualityController.setTarget(targetQn, candidate.option.codec)
        // A request can only ride the current adaptive stream if it really contains the track.
        // A rapid second request must also replace any not-yet-applied fixed override.
        if (needsOverride) {
            exoPlayer.trackSelectionParameters = params.buildUpon().setOverrideForType(candidate.overrideTrack()).build()
        }
        AppLog.i("QualitySwitch", "target=$targetQn codec=${candidate.option.codec} selected=${candidate.option.selected} trial=${manualTrial != null}")
        return true
    }

    private fun describeVideoTracks(tracks: Tracks): String {
        val groups =
            tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.mapIndexed { groupIndex, group ->
                val formats =
                    (0 until group.length).joinToString(prefix = "[", postfix = "]") { trackIndex ->
                        val format = group.getTrackFormat(trackIndex)
                        val parsed = DashMpdGenerator.parseVideoRepresentationId(format.id)
                        "id=${format.id}:${parsed?.first ?: -1}/${parsed?.second ?: -1}:supported=${group.isTrackSupported(trackIndex)}:" +
                            "selected=${group.isTrackSelected(trackIndex)}"
                    }
                "g$groupIndex$formats"
            }
        return "videoGroups=${groups.joinToString()}"
    }

    private fun setVodPlayable(
        playable: Playable,
        subtitle: MediaItem.SubtitleConfiguration?,
        initialPositionMs: Long?,
    ) {
        when (playable) {
            is Playable.Dash -> {
                val videoFactory =
                    createCdnFactory(
                        DebugStreamKind.VIDEO,
                        urlCandidates = playable.videoUrlCandidates,
                        mediaRequestProfile = playable.videoMediaRequestProfile,
                    )
                val audioFactory =
                    createCdnFactory(
                        DebugStreamKind.AUDIO,
                        urlCandidates = playable.audioUrlCandidates,
                        mediaRequestProfile = playable.audioMediaRequestProfile,
                    )
                setMediaSource(
                    mediaSource = buildMerged(videoFactory, audioFactory, playable.videoUrl, playable.audioUrl, subtitle),
                    initialPositionMs = initialPositionMs,
                )
            }

            is Playable.VideoOnly -> {
                val mainFactory =
                    createCdnFactory(
                        DebugStreamKind.MAIN,
                        urlCandidates = playable.videoUrlCandidates,
                        mediaRequestProfile = playable.videoMediaRequestProfile,
                    )
                setMediaSource(
                    mediaSource = buildProgressive(mainFactory, playable.videoUrl, subtitle),
                    initialPositionMs = initialPositionMs,
                )
            }

            is Playable.Progressive -> {
                val mainFactory =
                    createCdnFactory(
                        DebugStreamKind.MAIN,
                        urlCandidates = playable.urlCandidates,
                        mediaRequestProfile = playable.mediaRequestProfile,
                    )
                setMediaSource(
                    mediaSource = buildProgressive(mainFactory, playable.url, subtitle),
                    initialPositionMs = initialPositionMs,
                )
            }
        }
    }

    private fun setMediaSource(mediaSource: MediaSource, initialPositionMs: Long?) {
        val initialPosition = initialPositionMs?.takeIf { it > 0L }
        if (initialPosition != null) {
            exoPlayer.setMediaSource(mediaSource, initialPosition)
        } else {
            exoPlayer.setMediaSource(mediaSource)
        }
    }
}

private class RoutedHttpDataSourceFactory(
    private val routeFactories: Map<String, DataSource.Factory>,
    private val fallbackFactory: DataSource.Factory,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = RoutedHttpDataSource(routeFactories, fallbackFactory)
}

private class RoutedHttpDataSource(
    private val routeFactories: Map<String, DataSource.Factory>,
    private val fallbackFactory: DataSource.Factory,
) : DataSource {
    private val transferListeners = ArrayList<TransferListener>(2)
    private var upstream: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        upstream?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        val factory = routeFactories[dataSpec.uri.toString()] ?: fallbackFactory
        val dataSource = factory.createDataSource().also { dataSource ->
            transferListeners.forEach(dataSource::addTransferListener)
            upstream = dataSource
        }
        return try {
            dataSource.open(dataSpec)
        } catch (throwable: Throwable) {
            close()
            throw throwable
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return checkNotNull(upstream) { "read() before open()" }.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = upstream?.uri

    override fun close() {
        runCatching { upstream?.close() }
        upstream = null
    }
}

private class ExtXStartStrippingHlsPlaylistParserFactory(
    private val delegate: HlsPlaylistParserFactory = DefaultHlsPlaylistParserFactory(),
    private val onPlaylistParsed: ((LiveHlsDebugInfo) -> Unit)? = null,
) : HlsPlaylistParserFactory {
    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
        return ExtXStartStrippingParser(delegate.createPlaylistParser(), onPlaylistParsed = onPlaylistParsed)
    }

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?,
    ): ParsingLoadable.Parser<HlsPlaylist> {
        return ExtXStartStrippingParser(
            delegate.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist),
            onPlaylistParsed = onPlaylistParsed,
        )
    }
}

private class ExtXStartStrippingParser(
    private val delegate: ParsingLoadable.Parser<HlsPlaylist>,
    private val onPlaylistParsed: ((LiveHlsDebugInfo) -> Unit)? = null,
) : ParsingLoadable.Parser<HlsPlaylist> {
    override fun parse(uri: Uri, inputStream: InputStream): HlsPlaylist {
        val bytes = inputStream.readBytes()
        val text = String(bytes, Charsets.UTF_8)
        parseLiveHlsDebugInfo(text = text)?.let { info -> onPlaylistParsed?.invoke(info) }
        if (!text.contains("#EXT-X-START", ignoreCase = true)) {
            return delegate.parse(uri, ByteArrayInputStream(bytes))
        }

        val filtered =
            text
                .lineSequence()
                .filterNot { it.trimStart().startsWith("#EXT-X-START", ignoreCase = true) }
                .joinToString("\n")
        return delegate.parse(uri, ByteArrayInputStream(filtered.toByteArray(Charsets.UTF_8)))
    }
}

private data class ParsedLiveHlsSegment(
    val durationSec: Double,
    val uri: String,
    val bytes: Long?,
    val auxRaw: String?,
)

private fun parseLiveHlsDebugInfo(text: String): LiveHlsDebugInfo? {
    var mediaSequence: Long? = null
    var targetDurationSec: Double? = null
    var mapUri: String? = null
    var pendingDurationSec: Double? = null
    var pendingAuxRaw: String? = null
    val segments = ArrayList<ParsedLiveHlsSegment>()

    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isBlank()) continue
        when {
            line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                mediaSequence = line.substringAfter(':').trim().toLongOrNull()
            }

            line.startsWith("#EXT-X-TARGETDURATION:", ignoreCase = true) -> {
                targetDurationSec = line.substringAfter(':').trim().toDoubleOrNull()
            }

            line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
                mapUri = parseHlsQuotedAttr(line = line, key = "URI")
            }

            line.startsWith("#EXT-BILI-AUX:", ignoreCase = true) -> {
                pendingAuxRaw = line.substringAfter(':').trim().ifBlank { null }
            }

            line.startsWith("#EXTINF:", ignoreCase = true) -> {
                pendingDurationSec = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()
            }

            line.startsWith("#") -> Unit

            else -> {
                val durationSec = pendingDurationSec
                if (durationSec != null && durationSec > 0.0) {
                    segments +=
                        ParsedLiveHlsSegment(
                            durationSec = durationSec,
                            uri = line,
                            bytes = parseLiveHlsAuxBytes(pendingAuxRaw),
                            auxRaw = pendingAuxRaw,
                        )
                }
                pendingDurationSec = null
                pendingAuxRaw = null
            }
        }
    }

    val last = segments.lastOrNull()
    val recentSegments = segments.takeLast(LIVE_HLS_DEBUG_RECENT_SEGMENT_COUNT)
    val recentWithBytes = recentSegments.filter { it.bytes != null && it.durationSec > 0.0 }
    val recentDurationSec = recentWithBytes.sumOf { it.durationSec }
    val recentBytes = recentWithBytes.sumOf { it.bytes ?: 0L }
    val recentBitrateBps =
        if (recentBytes > 0L && recentDurationSec > 0.0) {
            ((recentBytes * 8.0) / recentDurationSec).roundToLong()
        } else {
            null
        }
    val lastSegmentSequence =
        if (mediaSequence != null && last != null) {
            mediaSequence + segments.lastIndex.toLong()
        } else {
            null
        }

    val info =
        LiveHlsDebugInfo(
            mediaSequence = mediaSequence,
            targetDurationSec = targetDurationSec,
            mapUri = mapUri,
            segmentCount = segments.size,
            recentSegmentCount = recentWithBytes.size,
            recentBitrateBps = recentBitrateBps,
            lastSegmentUri = last?.uri,
            lastSegmentDurationSec = last?.durationSec,
            lastSegmentBytes = last?.bytes,
            lastSegmentSequence = lastSegmentSequence,
            lastAuxRaw = last?.auxRaw,
        )
    return if (
        info.mediaSequence != null ||
        info.targetDurationSec != null ||
        !info.mapUri.isNullOrBlank() ||
        !info.lastSegmentUri.isNullOrBlank() ||
        !info.lastAuxRaw.isNullOrBlank()
    ) {
        info
    } else {
        null
    }
}

private fun parseHlsQuotedAttr(line: String, key: String): String? {
    val pattern = Regex("""(?:^|,)${Regex.escape(key)}=\"([^\"]+)\"""")
    return pattern.find(line)?.groupValues?.getOrNull(1)?.trim()?.ifBlank { null }
}

private fun parseLiveHlsAuxBytes(auxRaw: String?): Long? {
    val parts = auxRaw?.split('|') ?: return null
    val value = parts.getOrNull(2)?.trim().orEmpty()
    if (value.isBlank()) return null
    return value.toLongOrNull()
        ?: value.toLongOrNull(radix = 16)
}

private const val LIVE_HLS_DEBUG_RECENT_SEGMENT_COUNT = 3

private class BlblRenderersFactory(
    context: Context,
    private val volumeBalanceProcessor: VolumeBalanceAudioProcessor,
    private val policy: AudioOutputPolicy,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(volumeBalanceProcessor))
            .build()
        return object : ForwardingAudioSink(sink) {
            override fun supportsFormat(format: Format): Boolean =
                policy.allowsSinkFormat(format.sampleMimeType) && super.supportsFormat(format)

            override fun getFormatSupport(format: Format): Int =
                if (policy.allowsSinkFormat(format.sampleMimeType)) super.getFormatSupport(format) else AudioSink.SINK_FORMAT_UNSUPPORTED

            override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                if (policy.mode == AudioOutputMode.Auto && policy.pcmReason == null) super.getFormatOffloadSupport(format)
                else AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
    }
}
