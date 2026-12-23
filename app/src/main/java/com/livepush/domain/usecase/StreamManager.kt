package com.livepush.domain.usecase

import android.view.SurfaceView
import com.livepush.domain.model.StreamConfig
import com.livepush.domain.model.StreamState
import com.livepush.domain.model.StreamStats
import kotlinx.coroutines.flow.StateFlow

interface StreamManager {
    val streamState: StateFlow<StreamState>
    val streamStats: StateFlow<StreamStats>

    val isFrontCamera: Boolean
    val isTorchEnabled: Boolean

    fun startPreview(surfaceView: SurfaceView, config: StreamConfig)
    fun stopPreview()
    fun startStream(url: String)
    fun stopStream()
    fun cancelReconnection()
    fun switchCamera()
    fun enableTorch(enabled: Boolean)
    fun setMuted(muted: Boolean)
    fun updateNetworkSettings(autoReconnect: Boolean, maxRetries: Int, connectionTimeoutSeconds: Int)
    fun release()
}
