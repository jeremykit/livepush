package com.livepush.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext private val mContext: Context
) {
    private val mConnectivityManager =
        mContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mIsConnected = MutableStateFlow(isCurrentlyConnected())
    val isConnected: StateFlow<Boolean> = mIsConnected.asStateFlow()
    private val mNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Timber.d("Network available: $network")
            mIsConnected.value = true
        }

        override fun onLost(network: Network) {
            Timber.d("Network lost: $network")
            mIsConnected.value = false
        }
    }

    init {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        mConnectivityManager.registerNetworkCallback(request, mNetworkCallback)
        Timber.d("NetworkMonitor initialized, connected: ${mIsConnected.value}")
    }

    private fun isCurrentlyConnected(): Boolean {
        val activeNetwork = mConnectivityManager.activeNetwork ?: return false
        val capabilities = mConnectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun unregister() {
        try {
            mConnectivityManager.unregisterNetworkCallback(mNetworkCallback)
            Timber.d("NetworkMonitor unregistered")
        } catch (e: IllegalArgumentException) {
            Timber.e(e, "Failed to unregister NetworkMonitor")
        } catch (e: SecurityException) {
            Timber.e(e, "Network state permission denied")
        }
    }
}
