package com.livepush.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.livepush.domain.model.AudioCodec
import com.livepush.domain.model.AudioConfig
import com.livepush.domain.model.ReconnectionConfig
import com.livepush.domain.model.StreamConfig
import com.livepush.domain.model.StreamProtocol
import com.livepush.domain.model.VideoCodec
import com.livepush.domain.model.VideoConfig
import com.livepush.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val mDataStore: DataStore<Preferences>
) : SettingsRepository {

    companion object {
        private const val DEFAULT_VIDEO_WIDTH = 720
        private const val DEFAULT_VIDEO_HEIGHT = 1280

        // Video Settings
        val VIDEO_WIDTH = intPreferencesKey("video_width")
        val VIDEO_HEIGHT = intPreferencesKey("video_height")
        val VIDEO_FPS = intPreferencesKey("video_fps")
        val VIDEO_BITRATE = intPreferencesKey("video_bitrate")
        val VIDEO_CODEC = stringPreferencesKey("video_codec")
        val KEYFRAME_INTERVAL = intPreferencesKey("keyframe_interval")

        // Audio Settings
        val AUDIO_SAMPLE_RATE = intPreferencesKey("audio_sample_rate")
        val AUDIO_CHANNEL_COUNT = intPreferencesKey("audio_channel_count")
        val AUDIO_BITRATE = intPreferencesKey("audio_bitrate")
        val AUDIO_CODEC = stringPreferencesKey("audio_codec")

        // Protocol
        val STREAM_PROTOCOL = stringPreferencesKey("stream_protocol")

        // Reconnection Settings
        val RECONNECTION_MAX_RETRIES = intPreferencesKey("reconnection_max_retries")
        val RECONNECTION_INITIAL_DELAY_MS = intPreferencesKey("reconnection_initial_delay_ms")

        // Network Settings
        val MAX_RECONNECT_ATTEMPTS = intPreferencesKey("max_reconnect_attempts")
        val CONNECTION_TIMEOUT = intPreferencesKey("connection_timeout")

        // Advanced Settings
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val HARDWARE_ENCODER = booleanPreferencesKey("hardware_encoder")
        val NOISE_REDUCTION = booleanPreferencesKey("noise_reduction")

        // Last URL
        val LAST_STREAM_URL = stringPreferencesKey("last_stream_url")

        // Stream Confirmation
        val STREAM_CONFIRMATION_ENABLED = booleanPreferencesKey("stream_confirmation_enabled")
    }

    override fun getStreamConfig(): Flow<StreamConfig> {
        return mDataStore.data.map { prefs ->
            val storedWidth = prefs[VIDEO_WIDTH] ?: DEFAULT_VIDEO_WIDTH
            val storedHeight = prefs[VIDEO_HEIGHT] ?: DEFAULT_VIDEO_HEIGHT
            StreamConfig(
                videoConfig = VideoConfig(
                    width = minOf(storedWidth, storedHeight),
                    height = maxOf(storedWidth, storedHeight),
                    fps = prefs[VIDEO_FPS] ?: 30,
                    bitrate = prefs[VIDEO_BITRATE] ?: 2_000_000,
                    codec = parseEnum(prefs[VIDEO_CODEC], VideoCodec::class.java, VideoCodec.H264),
                    keyFrameInterval = prefs[KEYFRAME_INTERVAL] ?: 2
                ),
                audioConfig = AudioConfig(
                    sampleRate = prefs[AUDIO_SAMPLE_RATE] ?: 44100,
                    channelCount = prefs[AUDIO_CHANNEL_COUNT] ?: 2,
                    bitrate = prefs[AUDIO_BITRATE] ?: 128_000,
                    codec = parseEnum(prefs[AUDIO_CODEC], AudioCodec::class.java, AudioCodec.AAC)
                ),
                protocol = parseEnum(prefs[STREAM_PROTOCOL], StreamProtocol::class.java, StreamProtocol.RTMP),
                reconnectionConfig = ReconnectionConfig(
                    maxRetries = prefs[RECONNECTION_MAX_RETRIES] ?: 5,
                    initialDelayMs = prefs[RECONNECTION_INITIAL_DELAY_MS] ?: 2000
                )
            )
        }
    }

    override suspend fun updateStreamConfig(config: StreamConfig) {
        mDataStore.edit { prefs ->
            prefs[VIDEO_WIDTH] = config.videoConfig.width
            prefs[VIDEO_HEIGHT] = config.videoConfig.height
            prefs[VIDEO_FPS] = config.videoConfig.fps
            prefs[VIDEO_BITRATE] = config.videoConfig.bitrate
            prefs[VIDEO_CODEC] = config.videoConfig.codec.name
            prefs[KEYFRAME_INTERVAL] = config.videoConfig.keyFrameInterval
            prefs[AUDIO_SAMPLE_RATE] = config.audioConfig.sampleRate
            prefs[AUDIO_CHANNEL_COUNT] = config.audioConfig.channelCount
            prefs[AUDIO_BITRATE] = config.audioConfig.bitrate
            prefs[AUDIO_CODEC] = config.audioConfig.codec.name
            prefs[STREAM_PROTOCOL] = config.protocol.name
            prefs[RECONNECTION_MAX_RETRIES] = config.reconnectionConfig.maxRetries
            prefs[RECONNECTION_INITIAL_DELAY_MS] = config.reconnectionConfig.initialDelayMs
        }
    }

    override suspend fun getLastStreamUrl(): String? {
        return mDataStore.data.first()[LAST_STREAM_URL]
    }

    override suspend fun setLastStreamUrl(url: String) {
        mDataStore.edit { prefs ->
            prefs[LAST_STREAM_URL] = url
        }
    }

    override fun getStreamConfirmationEnabled(): Flow<Boolean> {
        return mDataStore.data.map { prefs ->
            prefs[STREAM_CONFIRMATION_ENABLED] ?: true
        }
    }

    override suspend fun setStreamConfirmationEnabled(enabled: Boolean) {
        mDataStore.edit { prefs ->
            prefs[STREAM_CONFIRMATION_ENABLED] = enabled
        }
    }

    override fun getReconnectionConfig(): Flow<ReconnectionConfig> {
        return mDataStore.data.map { prefs ->
            ReconnectionConfig(
                maxRetries = prefs[RECONNECTION_MAX_RETRIES] ?: 5,
                initialDelayMs = prefs[RECONNECTION_INITIAL_DELAY_MS] ?: 2000
            )
        }
    }

    override suspend fun updateReconnectionConfig(config: ReconnectionConfig) {
        mDataStore.edit { prefs ->
            prefs[RECONNECTION_MAX_RETRIES] = config.maxRetries
            prefs[RECONNECTION_INITIAL_DELAY_MS] = config.initialDelayMs
        }
    }

    override suspend fun getMaxReconnectAttempts(): Int {
        return mDataStore.data.first()[MAX_RECONNECT_ATTEMPTS] ?: 5
    }

    override suspend fun setMaxReconnectAttempts(attempts: Int) {
        mDataStore.edit { prefs ->
            prefs[MAX_RECONNECT_ATTEMPTS] = attempts
        }
    }

    override suspend fun getConnectionTimeout(): Int {
        return mDataStore.data.first()[CONNECTION_TIMEOUT] ?: 10
    }

    override suspend fun setConnectionTimeout(timeout: Int) {
        mDataStore.edit { prefs ->
            prefs[CONNECTION_TIMEOUT] = timeout
        }
    }

    override fun observeMaxReconnectAttempts(): Flow<Int> {
        return mDataStore.data.map { prefs -> prefs[MAX_RECONNECT_ATTEMPTS] ?: 5 }
    }

    override fun observeConnectionTimeout(): Flow<Int> {
        return mDataStore.data.map { prefs -> prefs[CONNECTION_TIMEOUT] ?: 10 }
    }

    override fun getAutoReconnect(): Flow<Boolean> {
        return mDataStore.data.map { prefs -> prefs[AUTO_RECONNECT] ?: true }
    }

    override suspend fun setAutoReconnect(enabled: Boolean) {
        mDataStore.edit { prefs ->
            prefs[AUTO_RECONNECT] = enabled
        }
    }

    override fun getHardwareEncoder(): Flow<Boolean> {
        return mDataStore.data.map { prefs -> prefs[HARDWARE_ENCODER] ?: true }
    }

    override suspend fun setHardwareEncoder(enabled: Boolean) {
        mDataStore.edit { prefs ->
            prefs[HARDWARE_ENCODER] = enabled
        }
    }

    override fun getNoiseReduction(): Flow<Boolean> {
        return mDataStore.data.map { prefs -> prefs[NOISE_REDUCTION] ?: true }
    }

    override suspend fun setNoiseReduction(enabled: Boolean) {
        mDataStore.edit { prefs ->
            prefs[NOISE_REDUCTION] = enabled
        }
    }

    private fun <T : Enum<T>> parseEnum(value: String?, clazz: Class<T>, default: T): T {
        if (value.isNullOrBlank()) return default
        return clazz.enumConstants?.firstOrNull { it.name == value } ?: default
    }
}
