package com.livepush.presentation.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.common.InputImage
import com.livepush.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.ExecutionException
import javax.inject.Inject

data class ScannerUiState(
    val isFlashOn: Boolean = false,
    val isScanning: Boolean = true,
    val scanResult: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class ScannerViewModel @Inject constructor(
    @ApplicationContext private val mContext: Context
) : ViewModel() {

    private val mUiState = MutableStateFlow(ScannerUiState())
    val uiState: StateFlow<ScannerUiState> = mUiState.asStateFlow()

    private val mBarcodeScanner: BarcodeScanner = BarcodeScanning.getClient()

    fun toggleFlash() {
        mUiState.update { it.copy(isFlashOn = !it.isFlashOn) }
    }

    fun onBarcodeDetected(barcode: String) {
        if (mUiState.value.scanResult != null) return

        if (isValidStreamUrl(barcode)) {
            mUiState.update {
                it.copy(
                    isScanning = false,
                    scanResult = barcode,
                    errorMessage = null
                )
            }
        } else {
            val message = if (isUnsupportedProtocol(barcode)) {
                R.string.unsupported_protocol_url
            } else {
                R.string.invalid_stream_url
            }
            showError(mContext.getString(message))
        }
    }

    fun onImageSelected(uri: Uri) {
        if (mUiState.value.scanResult != null) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val image = InputImage.fromFilePath(mContext, uri)
                val barcodes = Tasks.await(mBarcodeScanner.process(image))
                val value = barcodes.firstOrNull()?.rawValue
                if (value.isNullOrBlank()) {
                    showError(mContext.getString(R.string.qr_not_found))
                } else {
                    onBarcodeDetected(value)
                }
            } catch (e: IOException) {
                Timber.e(e, "Failed to read image: $uri")
                showError(mContext.getString(R.string.image_read_failed))
            } catch (e: ExecutionException) {
                Timber.e(e, "Failed to decode barcode: $uri")
                showError(mContext.getString(R.string.qr_decode_failed))
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Timber.e(e, "Barcode decoding interrupted: $uri")
                showError(mContext.getString(R.string.qr_decode_failed))
            }
        }
    }

    fun resetScan() {
        mUiState.update { ScannerUiState() }
    }

    private fun showError(message: String) {
        mUiState.update { it.copy(errorMessage = message) }
    }

    private fun isValidStreamUrl(url: String): Boolean {
        return url.startsWith("rtmp://") || url.startsWith("rtmps://")
    }

    private fun isUnsupportedProtocol(url: String): Boolean {
        return url.startsWith("ws://") ||
                url.startsWith("wss://") ||
                url.startsWith("http://") ||
                url.startsWith("https://")
    }

    override fun onCleared() {
        super.onCleared()
        mBarcodeScanner.close()
    }
}
