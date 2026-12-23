package com.livepush.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.livepush.domain.model.AudioConfig
import com.livepush.domain.model.StreamConfig
import com.livepush.domain.model.VideoCodec
import com.livepush.domain.model.VideoConfig
import com.livepush.domain.repository.SettingsRepository
import com.livepush.domain.repository.StreamHistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val autoReconnect: Boolean = true,
    val maxReconnectAttempts: Int = 5,
    val connectionTimeout: Int = 10,
    val hardwareEncoder: Boolean = true,
    val noiseReduction: Boolean = true
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val mSettingsRepository: SettingsRepository,
    private val mHistoryRepository: StreamHistoryRepository
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = combine(
        mSettingsRepository.getAutoReconnect(),
        mSettingsRepository.observeMaxReconnectAttempts(),
        mSettingsRepository.observeConnectionTimeout(),
        mSettingsRepository.getHardwareEncoder(),
        mSettingsRepository.getNoiseReduction()
    ) { autoReconnect, maxAttempts, timeout, hardwareEncoder, noiseReduction ->
        SettingsUiState(
            autoReconnect = autoReconnect,
            maxReconnectAttempts = maxAttempts,
            connectionTimeout = timeout,
            hardwareEncoder = hardwareEncoder,
            noiseReduction = noiseReduction
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState()
    )

    val streamConfig: StateFlow<StreamConfig> = mSettingsRepository
        .getStreamConfig()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = StreamConfig()
        )

    val streamConfirmationEnabled: StateFlow<Boolean> = mSettingsRepository
        .getStreamConfirmationEnabled()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    fun updateVideoConfig(videoConfig: VideoConfig) {
        viewModelScope.launch {
            val currentConfig = streamConfig.value
            mSettingsRepository.updateStreamConfig(
                currentConfig.copy(videoConfig = videoConfig)
            )
        }
    }

    fun updateAudioConfig(audioConfig: AudioConfig) {
        viewModelScope.launch {
            val currentConfig = streamConfig.value
            mSettingsRepository.updateStreamConfig(
                currentConfig.copy(audioConfig = audioConfig)
            )
        }
    }

    fun updateResolution(width: Int, height: Int) {
        val shortSide = minOf(width, height)
        val longSide = maxOf(width, height)
        updateVideoConfig(
            streamConfig.value.videoConfig.copy(width = shortSide, height = longSide)
        )
    }

    fun updateFps(fps: Int) {
        updateVideoConfig(streamConfig.value.videoConfig.copy(fps = fps))
    }

    fun updateBitrate(bitrate: Int) {
        updateVideoConfig(streamConfig.value.videoConfig.copy(bitrate = bitrate))
    }

    fun updateCodec(codec: VideoCodec) {
        updateVideoConfig(streamConfig.value.videoConfig.copy(codec = codec))
    }

    fun updateKeyFrameInterval(interval: Int) {
        updateVideoConfig(streamConfig.value.videoConfig.copy(keyFrameInterval = interval))
    }

    fun updateSampleRate(sampleRate: Int) {
        updateAudioConfig(streamConfig.value.audioConfig.copy(sampleRate = sampleRate))
    }

    fun updateAudioBitrate(bitrate: Int) {
        updateAudioConfig(streamConfig.value.audioConfig.copy(bitrate = bitrate))
    }

    fun updateChannels(channels: Int) {
        updateAudioConfig(streamConfig.value.audioConfig.copy(channelCount = channels))
    }

    fun updateStreamConfirmationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            mSettingsRepository.setStreamConfirmationEnabled(enabled)
        }
    }

    fun updateAutoReconnect(enabled: Boolean) {
        viewModelScope.launch {
            mSettingsRepository.setAutoReconnect(enabled)
        }
    }

    fun updateMaxReconnectAttempts(attempts: Int) {
        viewModelScope.launch {
            mSettingsRepository.setMaxReconnectAttempts(attempts)
        }
    }

    fun updateConnectionTimeout(timeout: Int) {
        viewModelScope.launch {
            mSettingsRepository.setConnectionTimeout(timeout)
        }
    }

    fun updateHardwareEncoder(enabled: Boolean) {
        viewModelScope.launch {
            mSettingsRepository.setHardwareEncoder(enabled)
        }
    }

    fun updateNoiseReduction(enabled: Boolean) {
        viewModelScope.launch {
            mSettingsRepository.setNoiseReduction(enabled)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            mHistoryRepository.deleteAllHistory()
        }
    }
}
