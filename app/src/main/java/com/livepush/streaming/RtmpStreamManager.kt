package com.livepush.streaming

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.core.content.ContextCompat
import com.livepush.domain.model.StreamConfig
import com.livepush.domain.model.StreamError
import com.livepush.domain.model.StreamState
import com.livepush.domain.model.StreamStats
import com.livepush.domain.usecase.StreamManager
import com.livepush.streaming.encoder.AudioEncoderConfig
import com.livepush.streaming.encoder.BufferReleaseManager
import com.livepush.streaming.monitor.AudioHealthMonitor
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.input.video.CameraOpenException
import com.pedro.library.rtmp.RtmpCamera1
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URISyntaxException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RtmpStreamManager @Inject constructor(
    @ApplicationContext private val mContext: Context,
    private val mAudioHealthMonitor: AudioHealthMonitor,
    private val mBufferReleaseManager: BufferReleaseManager
) : StreamManager, ConnectChecker {

    companion object {
        private const val BASE_RECONNECTION_DELAY = 2
        private const val MAX_RECONNECTION_DELAY = 30
        private const val RECONNECT_PAUSE_MS = 500L
        private const val STATS_INTERVAL_MS = 1000L
        private const val SERVICE_STOP_DELAY_MS = 800L
        private const val RTT_INTERVAL_MS = 5000L
        private const val RTT_TIMEOUT_MS = 1500
        private const val DEFAULT_RTMP_PORT = 1935
        private const val DEFAULT_RTMPS_PORT = 443
        private const val FALLBACK_SAMPLE_RATE = 32000
        private val SAMPLE_RATE_CANDIDATES = listOf(44100, 48000, 32000, 22050, 16000, 8000)
    }

    private var mRtmpCamera: RtmpCamera1? = null
    private var mCurrentConfig: StreamConfig = StreamConfig()
    private val mStreamState = MutableStateFlow<StreamState>(StreamState.Idle)
    override val streamState: StateFlow<StreamState> = mStreamState.asStateFlow()
    private val mStreamStats = MutableStateFlow(StreamStats())
    override val streamStats: StateFlow<StreamStats> = mStreamStats.asStateFlow()
    private val mScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mMainHandler = Handler(Looper.getMainLooper())
    private var mStatsJob: Job? = null
    private var mRttJob: Job? = null
    private var mReconnectionJob: Job? = null
    private var mConnectionTimeoutJob: Job? = null
    private var mServiceGeneration: Int = 0
    private var mStreamStartTime: Long = 0L
    private var mStreamUrl: String? = null
    private var mReconnectionAttempt: Int = 0
    private var mAutoReconnect: Boolean = true
    private var mMaxRetries: Int = 5
    private var mConnectionTimeoutSeconds: Int = 10
    private var mShouldReconnect: Boolean = false
    private var mIsPrepared: Boolean = false

    override val isFrontCamera: Boolean
        get() = mRtmpCamera?.cameraFacing == CameraHelper.Facing.FRONT

    override val isTorchEnabled: Boolean
        get() = mRtmpCamera?.isLanternEnabled == true

    override fun startPreview(surfaceView: SurfaceView, config: StreamConfig) {
        mCurrentConfig = config
        mIsPrepared = false

        try {
            stopCameraPreview()
            val camera = RtmpCamera1(surfaceView, this)
            mRtmpCamera = camera

            val videoConfig = config.videoConfig
            val audioConfig = config.audioConfig
            val audioEncoderConfig = AudioEncoderConfig(
                sampleRate = audioConfig.sampleRate,
                channelCount = audioConfig.channelCount,
                bitrate = audioConfig.bitrate,
                codec = audioConfig.codec
            )
            val isStereo = audioEncoderConfig.channelCount == 2
            val isPortrait = videoConfig.height >= videoConfig.width
            val shortSide = minOf(videoConfig.width, videoConfig.height)
            val longSide = maxOf(videoConfig.width, videoConfig.height)
            val rotation = resolveVideoRotation(isPortrait)
            val videoReady = camera.prepareVideo(
                longSide,
                shortSide,
                videoConfig.fps,
                videoConfig.bitrate,
                videoConfig.keyFrameInterval,
                rotation
            )
            val sampleRate = resolveAudioSampleRate(audioEncoderConfig.sampleRate, isStereo)
            val audioReady = camera.prepareAudio(
                audioEncoderConfig.bitrate,
                sampleRate,
                isStereo
            )
            if (!videoReady || !audioReady) {
                Timber.e("Encoder prepare failed: video=$videoReady, audio=$audioReady, rate=$sampleRate")
                mStreamState.value = StreamState.Error(
                    StreamError.EncoderConfigFailed("video=$videoReady, audio=$audioReady")
                )
                return
            }
            mIsPrepared = true

            camera.startPreview()
            mStreamState.value = StreamState.Previewing
            Timber.d(
                "Preview started: ${videoConfig.width}x${videoConfig.height}@${videoConfig.fps}fps, " +
                    "rotation=$rotation, audio: ${sampleRate}Hz"
            )
        } catch (e: SecurityException) {
            Timber.e(e, "Camera or microphone permission denied")
            mStreamState.value = StreamState.Error(StreamError.CameraNotAvailable)
        } catch (e: RuntimeException) {
            Timber.e(e, "Failed to start preview")
            mStreamState.value = StreamState.Error(StreamError.CameraNotAvailable)
        }
    }

    override fun stopPreview() {
        mIsPrepared = false
        stopCameraPreview()
        if (mStreamState.value !is StreamState.Streaming &&
            mStreamState.value !is StreamState.Reconnecting
        ) {
            mStreamState.value = StreamState.Idle
        }
    }

    override fun startStream(url: String) {
        val camera = mRtmpCamera
        if (camera == null) {
            Timber.e("Camera not initialized")
            return
        }
        if (url.isBlank()) {
            mStreamState.value = StreamState.Error(StreamError.ConnectionFailed("Empty stream URL"))
            return
        }
        if (!mIsPrepared) {
            Timber.e("Encoder not prepared before startStream")
            mStreamState.value = StreamState.Error(
                StreamError.EncoderConfigFailed("Encoder not prepared")
            )
            return
        }

        mStreamUrl = url
        mShouldReconnect = true
        mReconnectionAttempt = 0
        mStreamState.value = StreamState.Connecting
        if (hasStreamingPermissions()) {
            startForegroundService()
        } else {
            Timber.w("Skip foreground service: camera or microphone permission missing")
        }

        try {
            mBufferReleaseManager.reset()
            camera.startStream(url)
            startConnectionTimeout()
            Timber.d("Starting stream to: ${maskUrl(url)}")
        } catch (e: RuntimeException) {
            Timber.e(e, "Failed to start stream to: ${maskUrl(url)}")
            mShouldReconnect = false
            stopForegroundService()
            mStreamState.value = StreamState.Error(
                StreamError.ConnectionFailed(e.message ?: "Unknown error")
            )
        }
    }

    override fun stopStream() {
        mReconnectionJob?.cancel()
        mStatsJob?.cancel()
        mConnectionTimeoutJob?.cancel()
        stopRttMeasurement()
        mShouldReconnect = false
        mAudioHealthMonitor.stopMonitoring()
        stopCameraStream()
        mStreamState.value = StreamState.Previewing
        mStreamStats.value = StreamStats()
        mStreamUrl = null
        mReconnectionAttempt = 0
        stopForegroundService()
    }

    override fun switchCamera() {
        try {
            mRtmpCamera?.switchCamera()
        } catch (e: CameraOpenException) {
            Timber.e(e, "Failed to switch camera")
            mStreamState.value = StreamState.Error(StreamError.CameraNotAvailable)
        } catch (e: RuntimeException) {
            Timber.e(e, "Failed to switch camera")
        }
    }

    override fun enableTorch(enabled: Boolean) {
        try {
            if (enabled) {
                mRtmpCamera?.enableLantern()
            } else {
                mRtmpCamera?.disableLantern()
            }
        } catch (e: RuntimeException) {
            Timber.e(e, "Failed to toggle torch")
        }
    }

    override fun setMuted(muted: Boolean) {
        if (muted) {
            mRtmpCamera?.disableAudio()
        } else {
            mRtmpCamera?.enableAudio()
        }
    }

    override fun updateNetworkSettings(
        autoReconnect: Boolean,
        maxRetries: Int,
        connectionTimeoutSeconds: Int
    ) {
        mAutoReconnect = autoReconnect
        mMaxRetries = maxRetries
        mConnectionTimeoutSeconds = connectionTimeoutSeconds.coerceAtLeast(1)
        if (!autoReconnect && mReconnectionJob?.isActive == true) {
            cancelReconnection()
        }
    }

    override fun cancelReconnection() {
        mReconnectionJob?.cancel()
        mConnectionTimeoutJob?.cancel()
        stopRttMeasurement()
        mShouldReconnect = false
        mReconnectionAttempt = 0
        stopCameraStream()
        mStreamState.value = StreamState.Previewing
        stopForegroundService()
        Timber.d("Reconnection cancelled")
    }

    override fun release() {
        mReconnectionJob?.cancel()
        mStatsJob?.cancel()
        mConnectionTimeoutJob?.cancel()
        stopRttMeasurement()
        mShouldReconnect = false
        mIsPrepared = false

        mBufferReleaseManager.release()
        mAudioHealthMonitor.release()

        stopCameraStream()
        stopCameraPreview()
        mRtmpCamera = null
        mStreamUrl = null
        mReconnectionAttempt = 0
        stopForegroundService()
        mStreamState.value = StreamState.Idle
    }

    override fun onConnectionStarted(url: String) {
        Timber.d("Connection started: ${maskUrl(url)}")
    }

    override fun onConnectionSuccess() {
        Timber.d("Connection success")
        mConnectionTimeoutJob?.cancel()
        mReconnectionJob?.cancel()
        mReconnectionAttempt = 0
        mShouldReconnect = true
        mStreamStartTime = System.currentTimeMillis()
        mStreamState.value = StreamState.Streaming(mStreamStartTime)
        mAudioHealthMonitor.startMonitoring()
        startStatsCollection()
        startRttMeasurement()
    }

    override fun onConnectionFailed(reason: String) {
        Timber.e("Connection failed: $reason")
        mConnectionTimeoutJob?.cancel()
        stopRttMeasurement()
        mStreamState.value = StreamState.Error(StreamError.ConnectionFailed(reason))
        handleDisconnect()
    }

    override fun onNewBitrate(bitrate: Long) {
        mStreamStats.update { it.copy(videoBitrate = bitrate) }
    }

    override fun onDisconnect() {
        Timber.d("Disconnected")
        mStatsJob?.cancel()
        stopRttMeasurement()
        mAudioHealthMonitor.stopMonitoring()
        if (mStreamState.value is StreamState.Streaming) {
            mStreamState.value = StreamState.Error(StreamError.ConnectionLost("Connection lost"))
        }
        handleDisconnect()
    }

    override fun onAuthError() {
        Timber.e("Auth error")
        mShouldReconnect = false
        mReconnectionJob?.cancel()
        mConnectionTimeoutJob?.cancel()
        stopRttMeasurement()
        stopForegroundService()
        mStreamState.value = StreamState.Error(
            StreamError.ConnectionFailed("Authentication failed")
        )
    }

    override fun onAuthSuccess() {
        Timber.d("Auth success")
    }

    private fun handleDisconnect() {
        if (mShouldReconnect && mAutoReconnect && mReconnectionJob?.isActive != true) {
            startReconnection()
        } else if (mReconnectionJob?.isActive != true) {
            mShouldReconnect = false
            stopForegroundService()
        }
    }

    private fun startConnectionTimeout() {
        mConnectionTimeoutJob?.cancel()
        val timeoutSeconds = mConnectionTimeoutSeconds.coerceAtLeast(1)
        mConnectionTimeoutJob = mScope.launch {
            delay(timeoutSeconds * 1000L)
            if (mStreamState.value is StreamState.Connecting) {
                Timber.w("Connection timed out after ${timeoutSeconds}s")
                mShouldReconnect = false
                mReconnectionJob?.cancel()
                stopCameraStream()
                mStreamState.value = StreamState.Error(
                    StreamError.ConnectionTimeout(timeoutSeconds * 1000L)
                )
                stopForegroundService()
            }
        }
    }

    private fun startStatsCollection() {
        mStatsJob?.cancel()
        val targetBitrate = mCurrentConfig.videoConfig.bitrate.toLong()
        val targetFps = mCurrentConfig.videoConfig.fps.toFloat()
        val audioBitrate = mCurrentConfig.audioConfig.bitrate.toLong()
        mStatsJob = mScope.launch {
            while (isActive) {
                val duration = System.currentTimeMillis() - mStreamStartTime
                mStreamStats.update {
                    it.copy(
                        duration = duration,
                        fps = targetFps,
                        videoBitrate = if (it.videoBitrate > 0) it.videoBitrate else targetBitrate,
                        audioBitrate = audioBitrate
                    )
                }
                delay(STATS_INTERVAL_MS)
            }
        }
    }

    private fun startReconnection() {
        val url = mStreamUrl ?: return
        if (mReconnectionJob?.isActive == true) return

        mReconnectionJob = mScope.launch {
            while (isActive && mShouldReconnect && mAutoReconnect) {
                val maxAttempts = mMaxRetries
                if (maxAttempts >= 0 && mReconnectionAttempt >= maxAttempts) {
                    mShouldReconnect = false
                    mStreamState.value = StreamState.Error(
                        StreamError.ConnectionFailed("Max reconnection attempts reached")
                    )
                    stopForegroundService()
                    break
                }
                mReconnectionAttempt++
                val delaySeconds = calculateBackoffDelay(mReconnectionAttempt)
                mStreamState.value = StreamState.Reconnecting(mReconnectionAttempt, maxAttempts)
                Timber.d("Reconnection attempt $mReconnectionAttempt in ${delaySeconds}s")

                delay(delaySeconds * 1000L)
                if (!isActive || !mShouldReconnect) break

                mStreamState.value = StreamState.Connecting
                try {
                    stopCameraStream()
                    delay(RECONNECT_PAUSE_MS)
                    mRtmpCamera?.startStream(url)
                    startConnectionTimeout()
                } catch (e: RuntimeException) {
                    Timber.e(e, "Reconnection attempt failed")
                }
            }
        }
    }

    private fun calculateBackoffDelay(attempt: Int): Int {
        val base = (mCurrentConfig.reconnectionConfig.initialDelayMs / 1000)
            .coerceIn(1, BASE_RECONNECTION_DELAY * 4)
        val shift = (attempt - 1).coerceIn(0, 10)
        return minOf(base * (1 shl shift), MAX_RECONNECTION_DELAY)
    }

    private fun startForegroundService() {
        mMainHandler.post {
            mServiceGeneration++
            val intent = Intent(mContext, StreamingService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mContext.startForegroundService(intent)
                } else {
                    mContext.startService(intent)
                }
            } catch (e: IllegalStateException) {
                Timber.e(e, "Foreground service start not allowed")
            } catch (e: SecurityException) {
                Timber.e(e, "Foreground service start denied")
            }
        }
    }

    private fun stopForegroundService() {
        mMainHandler.post {
            val generation = ++mServiceGeneration
            mMainHandler.postDelayed({
                if (generation != mServiceGeneration) return@postDelayed
                try {
                    mContext.stopService(Intent(mContext, StreamingService::class.java))
                } catch (e: IllegalStateException) {
                    Timber.e(e, "Failed to stop foreground service")
                } catch (e: SecurityException) {
                    Timber.e(e, "Failed to stop foreground service")
                }
            }, SERVICE_STOP_DELAY_MS)
        }
    }

    private fun hasStreamingPermissions(): Boolean {
        val cameraGranted = ContextCompat.checkSelfPermission(
            mContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val audioGranted = ContextCompat.checkSelfPermission(
            mContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return cameraGranted && audioGranted
    }

    private fun resolveVideoRotation(isPortrait: Boolean): Int {
        if (!isPortrait) return 0
        val orientation = CameraHelper.getCameraOrientation(mContext)
        return if (orientation == 90 || orientation == 270) orientation else 90
    }

    private fun startRttMeasurement() {
        mRttJob?.cancel()
        val endpoint = parseHostPort(mStreamUrl ?: return) ?: return
        mRttJob = mScope.launch(Dispatchers.IO) {
            while (isActive) {
                val latency = measureTcpLatency(endpoint.first, endpoint.second)
                mStreamStats.update {
                    it.copy(rtt = if (latency >= 0) latency.coerceAtLeast(1L) else 0L)
                }
                delay(RTT_INTERVAL_MS)
            }
        }
    }

    private fun stopRttMeasurement() {
        mRttJob?.cancel()
        mRttJob = null
        mStreamStats.update { it.copy(rtt = 0L) }
    }

    private fun parseHostPort(url: String): Pair<String, Int>? {
        val defaultPort = if (url.startsWith("rtmps://", ignoreCase = true)) {
            DEFAULT_RTMPS_PORT
        } else {
            DEFAULT_RTMP_PORT
        }
        return try {
            val uri = URI(url)
            val host = uri.host
            if (host.isNullOrBlank()) {
                null
            } else {
                host to if (uri.port > 0) uri.port else defaultPort
            }
        } catch (e: URISyntaxException) {
            Timber.w(e, "Invalid stream url for RTT probe")
            null
        }
    }

    private fun measureTcpLatency(host: String, port: Int): Long {
        val start = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), RTT_TIMEOUT_MS)
            }
            (System.nanoTime() - start) / 1_000_000L
        } catch (e: IOException) {
            -1L
        } catch (e: IllegalArgumentException) {
            -1L
        } catch (e: SecurityException) {
            -1L
        }
    }

    private fun stopCameraPreview() {
        try {
            mRtmpCamera?.stopPreview()
        } catch (e: RuntimeException) {
            Timber.w(e, "Failed to stop camera preview")
        }
    }

    private fun stopCameraStream() {
        try {
            mRtmpCamera?.stopStream()
        } catch (e: RuntimeException) {
            Timber.w(e, "Failed to stop RTMP stream")
        }
    }

    private fun resolveAudioSampleRate(preferred: Int, isStereo: Boolean): Int {
        val channelConfig = if (isStereo) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val candidates = listOf(preferred) + SAMPLE_RATE_CANDIDATES
        return candidates.distinct().firstOrNull { rate ->
            AudioRecord.getMinBufferSize(rate, channelConfig, AudioFormat.ENCODING_PCM_16BIT) > 0
        } ?: FALLBACK_SAMPLE_RATE
    }

    private fun maskUrl(url: String): String {
        val index = url.lastIndexOf('/')
        return if (index > 0) url.substring(0, index + 1) + "***" else "***"
    }
}
