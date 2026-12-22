package io.github.al0new0lf.carscanner.trip

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.al0new0lf.carscanner.CarScannerApplication
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.ConnectionState
import io.github.al0new0lf.carscanner.ui.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps the app process alive (and the adapter connected) while a trip is recorded with the screen off
 * or another app in front. The recording itself runs in [io.github.al0new0lf.carscanner.ui.CarScanner];
 * this service only holds the foreground notification, with a live row count and a Stop action.
 */
class TripRecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: Job? = null

    private val scanner get() = (application as CarScannerApplication).scanner

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scanner.stopRecording() // stops this service once the file is closed
            stopSelf()
            return START_NOT_STICKY
        }

        // Started with startForegroundService(): startForeground() must be called, even if we stop right away.
        val recording = scanner.state.value.recording
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(recording),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (_: RuntimeException) {
            // Start not allowed (e.g. from the background) or SecurityException:
            // the trip still records while the app is on screen.
            stopSelf()
            return START_NOT_STICKY
        }
        if (recording == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (updates?.isActive != true) {
            updates = scope.launch {
                while (isActive) {
                    delay(5.seconds)
                    val current = scanner.state.value.recording ?: break
                    notifyIfAllowed(this@TripRecordingService, NOTIFICATION_ID, buildNotification(current))
                }
            }
        }
        // Not sticky: after a process kill there is no adapter session to resume.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun contentText(recording: RecordingState): String {
        // Rows stop while the adapter is away: say why, so the trip doesn't look stuck.
        val reconnecting = scanner.state.value.connection is ConnectionState.Reconnecting
        val id = if (reconnecting) R.plurals.notification_recording_reconnecting else R.plurals.notification_recording_rows
        return resources.getQuantityString(id, recording.rows, recording.rows.toString())
    }

    private fun buildNotification(recording: RecordingState?): Notification {
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TripRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_stat_trip)
            .setContentTitle(getString(R.string.notification_recording_title))
            .setContentText(recording?.let { contentText(it) } ?: getString(R.string.notification_recording_starting))
            .setContentIntent(openAppIntent(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.notification_recording_stop), stop)
        if (recording != null) {
            // Chronometer counting from the start of the recording.
            val startedWallMs = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - recording.startedAtElapsedMs)
            builder.setWhen(startedWallMs).setShowWhen(true).setUsesChronometer(true)
        }
        return builder.build()
    }

    companion object {
        private const val ACTION_STOP = "io.github.al0new0lf.carscanner.action.STOP_RECORDING"
        private const val CHANNEL_RECORDING = "trip_recording"
        private const val CHANNEL_EVENTS = "trip_events"
        private const val NOTIFICATION_ID = 1
        private const val STOPPED_NOTIFICATION_ID = 2

        /** Also renames existing channels, so call it again when the language changes. */
        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannels(
                listOf(
                    NotificationChannel(
                        CHANNEL_RECORDING,
                        context.getString(R.string.notification_channel_recording),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply { description = context.getString(R.string.notification_channel_recording_description) },
                    NotificationChannel(
                        CHANNEL_EVENTS,
                        context.getString(R.string.notification_channel_events),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply { description = context.getString(R.string.notification_channel_events_description) },
                ),
            )
        }

        /** Must be called while the app is in the foreground (Android forbids starting it from the background). */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TripRecordingService::class.java))
            } catch (_: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException: recording continues in the foreground only.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TripRecordingService::class.java))
        }

        /** Tells the driver a recording ended without them pressing Stop (e.g. adapter unplugged). */
        fun notifyStopped(context: Context, text: String) {
            val notification = NotificationCompat.Builder(context, CHANNEL_EVENTS)
                .setSmallIcon(R.drawable.ic_stat_trip)
                .setContentTitle(context.getString(R.string.notification_recording_stopped_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .build()
            notifyIfAllowed(context, STOPPED_NOTIFICATION_ID, notification)
        }

        private fun notifyIfAllowed(context: Context, id: Int, notification: Notification) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return // denied: the foreground service still runs, the notification just isn't shown
            }
            NotificationManagerCompat.from(context).notify(id, notification)
        }

        /** Brings the existing task to the front instead of starting a second activity. */
        private fun openAppIntent(context: Context): PendingIntent {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
