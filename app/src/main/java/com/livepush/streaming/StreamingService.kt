package com.livepush.streaming

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.livepush.R
import com.livepush.app.MainActivity
import com.livepush.domain.model.StreamState
import com.livepush.domain.usecase.StreamManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class StreamingService : Service() {

    companion object {
        const val CHANNEL_ID = "streaming_channel"
        const val NOTIFICATION_ID = 1
    }

    @Inject
    lateinit var mStreamManager: StreamManager

    private val mServiceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var mNotificationManager: NotificationManager? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        mNotificationManager = getSystemService(NotificationManager::class.java)
        observeStreamState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, createNotification())
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        mServiceScope.cancel()
    }

    private fun observeStreamState() {
        mServiceScope.launch {
            combine(mStreamManager.streamState, mStreamManager.streamStats) { state, stats ->
                state to stats
            }.collectLatest { (state, stats) ->
                when (state) {
                    is StreamState.Idle, is StreamState.Previewing -> {
                        stopSelf()
                    }
                    is StreamState.Reconnecting -> {
                        val attempt = if (state.maxAttempts < 0) {
                            getString(R.string.reconnect_attempt_unlimited, state.attempt)
                        } else {
                            getString(R.string.reconnect_attempt, state.attempt, state.maxAttempts)
                        }
                        mNotificationManager?.notify(
                            NOTIFICATION_ID,
                            createNotification(getString(R.string.reconnecting) + " " + attempt)
                        )
                    }
                    is StreamState.Streaming -> {
                        val text = getString(
                            R.string.notification_streaming_format,
                            formatDuration(stats.duration)
                        )
                        mNotificationManager?.notify(NOTIFICATION_ID, createNotification(text))
                    }
                    else -> {
                        mNotificationManager?.notify(NOTIFICATION_ID, createNotification())
                    }
                }
            }
        }
    }

    private fun formatDuration(millis: Long): String {
        val seconds = (millis / 1000) % 60
        val minutes = (millis / (1000 * 60)) % 60
        val hours = millis / (1000 * 60 * 60)
        return String.format("%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(
        contentText: String = getString(R.string.notification_text)
    ): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_live)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}
