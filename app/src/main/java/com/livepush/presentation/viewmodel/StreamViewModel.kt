package com.livepush.presentation.viewmodel

import android.view.SurfaceView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.livepush.domain.model.StreamConfig
import com.livepush.domain.model.StreamState
import com.livepush.domain.model.StreamStats
import com.livepush.domain.repository.SettingsRepository
import com.livepush.domain.usecase.StreamManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class StreamUiState(
    val isMuted: Boolean = false,
    val isFlashOn: Boolean = false,
    val isFrontCamera: Boolean = false,
    val duration: Long = 0L,
    val formattedDuration: String = "00:00:00",
    val streamUrl: String = "",
    val showNavigationDialog: Boolean = false
)

@HiltViewModel
class StreamViewModel @Inject constructor(
    private val mSettingsRepository: SettingsRepository,
    private val mStreamManager: StreamManager
) : ViewModel() {

    private val mUiState = MutableStateFlow(StreamUiState())
    val uiState: StateFlow<StreamUiState> = mUiState.asStateFlow()

    val streamState: StateFlow<StreamState> = mStreamManager.streamState

    val streamStats: StateFlow<StreamStats> = mStreamManager.streamStats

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

    private var mDurationJob: Job? = null
    private var mStreamStartTime: Long = 0L
    private var mCurrentSurfaceView: SurfaceView? = null
    private var mIsSurfaceReady: Boolean = false
    private var mLastPreviewConfig: StreamConfig? = null

    init {
        observeStreamState()
        observeNetworkSettings()
        observeStreamConfig()
    }

    fun setStreamUrl(url: String) {
        mUiState.update { it.copy(streamUrl = url) }
    }

    fun onSurfaceReady(surfaceView: SurfaceView) {
        mCurrentSurfaceView = surfaceView
        mIsSurfaceReady = true
        startPreview()
    }

    fun onSurfaceDestroyed() {
        mIsSurfaceReady = false
        mCurrentSurfaceView = null
        mLastPreviewConfig = null
        mStreamManager.stopPreview()
    }

    fun startPreview() {
        val surface = mCurrentSurfaceView ?: return
        val config = streamConfig.value
        mLastPreviewConfig = config
        mStreamManager.startPreview(surface, config)
    }

    fun startStream() {
        val url = mUiState.value.streamUrl
        if (url.isNotBlank()) {
            mStreamManager.startStream(url)
        }
    }

    fun stopStream() {
        mDurationJob?.cancel()
        mStreamManager.stopStream()
    }

    fun cancelReconnection() {
        mStreamManager.cancelReconnection()
    }

    fun toggleMute() {
        val newMuted = !mUiState.value.isMuted
        mUiState.update { it.copy(isMuted = newMuted) }
        mStreamManager.setMuted(newMuted)
    }

    fun toggleFlash() {
        val newFlash = !mUiState.value.isFlashOn
        mUiState.update { it.copy(isFlashOn = newFlash) }
        mStreamManager.enableTorch(newFlash)
    }

    fun switchCamera() {
        mStreamManager.switchCamera()
        mUiState.update { it.copy(isFrontCamera = mStreamManager.isFrontCamera) }
    }

    fun onBackPressed() {
        val isStreaming = streamState.value is StreamState.Streaming
        val confirmationEnabled = streamConfirmationEnabled.value
        if (isStreaming && confirmationEnabled) {
            mUiState.update { it.copy(showNavigationDialog = true) }
        }
    }

    fun confirmNavigation() {
        stopStream()
        mUiState.update { it.copy(showNavigationDialog = false) }
    }

    fun dismissNavigationDialog() {
        mUiState.update { it.copy(showNavigationDialog = false) }
    }

    private fun observeStreamState() {
        viewModelScope.launch {
            mStreamManager.streamState.collect { state ->
                when (state) {
                    is StreamState.Streaming -> {
                        mStreamStartTime = state.startTime
                        startDurationTimer()
                    }
                    is StreamState.Previewing, is StreamState.Idle -> {
                        mDurationJob?.cancel()
                        mUiState.update {
                            it.copy(duration = 0L, formattedDuration = "00:00:00", showNavigationDialog = false)
                        }
                    }
                    is StreamState.Error -> {
                        mUiState.update { it.copy(showNavigationDialog = false) }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun observeNetworkSettings() {
        viewModelScope.launch {
            combine(
                mSettingsRepository.getAutoReconnect(),
                mSettingsRepository.observeMaxReconnectAttempts(),
                mSettingsRepository.observeConnectionTimeout()
            ) { autoReconnect, maxRetries, timeout ->
                Triple(autoReconnect, maxRetries, timeout)
            }.collect { (autoReconnect, maxRetries, timeout) ->
                mStreamManager.updateNetworkSettings(autoReconnect, maxRetries, timeout)
            }
        }
    }

    private fun observeStreamConfig() {
        viewModelScope.launch {
            streamConfig.collect { config ->
                val state = mStreamManager.streamState.value
                val isBusy = state is StreamState.Streaming ||
                    state is StreamState.Connecting ||
                    state is StreamState.Reconnecting
                if (mIsSurfaceReady && !isBusy && config != mLastPreviewConfig) {
                    startPreview()
                }
            }
        }
    }

    private fun startDurationTimer() {
        mDurationJob?.cancel()
        mDurationJob = viewModelScope.launch {
            while (isActive) {
                val duration = System.currentTimeMillis() - mStreamStartTime
                mUiState.update {
                    it.copy(
                        duration = duration,
                        formattedDuration = formatDuration(duration)
                    )
                }
                delay(1000)
            }
        }
    }

    private fun formatDuration(millis: Long): String {
        val seconds = (millis / 1000) % 60
        val minutes = (millis / (1000 * 60)) % 60
        val hours = millis / (1000 * 60 * 60)
        return String.format("%02d:%02d:%02d", hours, minutes, seconds)
    }

    override fun onCleared() {
        super.onCleared()
        mDurationJob?.cancel()
        mStreamManager.release()
    }
}
