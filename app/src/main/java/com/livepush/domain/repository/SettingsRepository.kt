package com.livepush.domain.repository

import com.livepush.domain.model.ReconnectionConfig
import com.livepush.domain.model.StreamConfig
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun getStreamConfig(): Flow<StreamConfig>
    suspend fun updateStreamConfig(config: StreamConfig)
    suspend fun getLastStreamUrl(): String?
    suspend fun setLastStreamUrl(url: String)
    fun getReconnectionConfig(): Flow<ReconnectionConfig>
    suspend fun updateReconnectionConfig(config: ReconnectionConfig)
    fun getStreamConfirmationEnabled(): Flow<Boolean>
    suspend fun setStreamConfirmationEnabled(enabled: Boolean)

    // Network settings
    suspend fun getMaxReconnectAttempts(): Int
    suspend fun setMaxReconnectAttempts(attempts: Int)
    suspend fun getConnectionTimeout(): Int
    suspend fun setConnectionTimeout(timeout: Int)
    fun observeMaxReconnectAttempts(): Flow<Int>
    fun observeConnectionTimeout(): Flow<Int>

    // Advanced settings
    fun getAutoReconnect(): Flow<Boolean>
    suspend fun setAutoReconnect(enabled: Boolean)
    fun getHardwareEncoder(): Flow<Boolean>
    suspend fun setHardwareEncoder(enabled: Boolean)
    fun getNoiseReduction(): Flow<Boolean>
    suspend fun setNoiseReduction(enabled: Boolean)
}
