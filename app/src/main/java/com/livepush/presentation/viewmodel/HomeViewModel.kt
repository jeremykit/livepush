package com.livepush.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.livepush.R
import com.livepush.domain.model.StreamHistory
import com.livepush.domain.model.StreamProtocol
import com.livepush.domain.repository.SettingsRepository
import com.livepush.domain.repository.StreamHistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val streamUrl: String = "",
    val selectedProtocol: StreamProtocol = StreamProtocol.RTMP,
    val isUrlValid: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val mHistoryRepository: StreamHistoryRepository,
    private val mSettingsRepository: SettingsRepository,
    @ApplicationContext private val mContext: Context
) : ViewModel() {

    private val mUiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = mUiState.asStateFlow()

    val recentHistory: StateFlow<List<StreamHistory>> = mHistoryRepository
        .getRecentHistory(10)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    init {
        loadLastUrl()
    }

    private fun loadLastUrl() {
        viewModelScope.launch {
            val lastUrl = mSettingsRepository.getLastStreamUrl()
            if (!lastUrl.isNullOrBlank()) {
                updateStreamUrl(lastUrl)
            }
        }
    }

    fun updateStreamUrl(url: String) {
        mUiState.update { state ->
            state.copy(
                streamUrl = url,
                isUrlValid = validateUrl(url),
                errorMessage = null
            )
        }
    }

    fun updateProtocol(protocol: StreamProtocol) {
        if (protocol != StreamProtocol.RTMP) return
        mUiState.update { state ->
            state.copy(
                selectedProtocol = protocol,
                isUrlValid = validateUrl(state.streamUrl)
            )
        }
    }

    fun onHistorySelected(history: StreamHistory) {
        mUiState.update { state ->
            state.copy(
                streamUrl = history.url,
                selectedProtocol = history.protocol,
                isUrlValid = true,
                errorMessage = null
            )
        }
    }

    fun onScanResult(result: String) {
        val isValid = validateUrl(result)
        val error = if (!isValid && isUnsupportedUrl(result)) {
            mContext.getString(R.string.unsupported_protocol_url)
        } else {
            null
        }
        mUiState.update {
            it.copy(
                streamUrl = result,
                isUrlValid = isValid,
                errorMessage = error
            )
        }
    }

    fun deleteHistory(id: Long) {
        viewModelScope.launch {
            mHistoryRepository.deleteHistory(id)
        }
    }

    fun submitStream(onSuccess: (String) -> Unit) {
        viewModelScope.launch {
            if (saveAndNavigate()) {
                onSuccess(mUiState.value.streamUrl)
            }
        }
    }

    private suspend fun saveAndNavigate(): Boolean {
        val state = mUiState.value
        if (!state.isUrlValid) {
            mUiState.update {
                it.copy(errorMessage = mContext.getString(R.string.invalid_stream_url_input))
            }
            return false
        }

        mSettingsRepository.setLastStreamUrl(state.streamUrl)
        mHistoryRepository.addOrUpdateHistory(state.streamUrl, state.selectedProtocol)
        return true
    }

    private fun validateUrl(url: String): Boolean {
        return url.startsWith("rtmp://") || url.startsWith("rtmps://")
    }

    private fun isUnsupportedUrl(url: String): Boolean {
        return url.startsWith("ws://") ||
                url.startsWith("wss://") ||
                url.startsWith("http://") ||
                url.startsWith("https://")
    }
}
