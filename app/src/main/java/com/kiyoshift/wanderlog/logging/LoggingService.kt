package com.kiyoshift.wanderlog.logging

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationServices
import com.kiyoshift.wanderlog.R
import java.io.IOException

/** Foreground service that runs one logging session from start to stop. */
class LoggingService : Service() {

    // Everything one running session needs. All null while not logging.
    private var writer: SessionWriter? = null
    private var recorder: SensorRecorder? = null
    private var gpsRecorder: GpsRecorder? = null
    private var activityRecorder: ActivityRecorder? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // The service, not the screen, holds the active label: Android can close the screen
    // mid-trip, but the service lives for the whole session.
    /** Which ground-truth label is active. Used on the main thread only. */
    private var labels: LabelTracker? = null

    /** Writes buffered rows to storage, then schedules itself again. */
    private val flushTask = object : Runnable {
        override fun run() {
            writer?.flush()
            handler?.postDelayed(this, LoggingConfig.FLUSH_INTERVAL_MS)
        }
    }

    /** Android calls this when the screen turns on or off. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            logScreen(isOn = intent.action == Intent.ACTION_SCREEN_ON)
        }
    }

    // This service is controlled with start and stop requests only, so no binding.
    override fun onBind(intent: Intent?): IBinder? = null

    /** Runs for every request from the screen: start logging, or change what is recorded. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_LABEL -> intent.getStringExtra(EXTRA_LABEL)
                ?.let { switchLabel(Label.valueOf(it)) }
            ACTION_SET_PLACEMENT -> intent.getStringExtra(EXTRA_PHONE_PLACEMENT)
                ?.let { changePlacement(it) }
            else -> {
                // Android requires the notification to appear soon after the start request.
                showForegroundNotification()
                if (!isRunning) {
                    startLogging(
                        phonePlacement = intent?.getStringExtra(EXTRA_PHONE_PLACEMENT)
                            ?: "unknown",
                        startingLabel = intent?.getStringExtra(EXTRA_LABEL)
                            ?.let { Label.valueOf(it) } ?: Label.STILL,
                    )
                }
            }
        }
        // A label request that arrives with no session must not leave the service running.
        if (!isRunning) stopSelf()
        // If Android kills the app, do not restart it behind the user's back.
        return START_NOT_STICKY
    }

    /** Runs when the service is stopped. Not called if the process is killed. */
    override fun onDestroy() {
        stopLogging()
        super.onDestroy()
    }

    // The wake lock deliberately has no time limit: a session lasts until stopped.
    @SuppressLint("WakelockTimeout")
    private fun startLogging(phonePlacement: String, startingLabel: Label) {
        val baseDir = getExternalFilesDir(null)
        if (baseDir == null) {
            fail("External storage is not available")
            return
        }
        val sensorManager = getSystemService(SensorManager::class.java)
        val activityAllowed = hasActivityPermission(this)
        val meta = SessionMeta.capture(sensorManager, phonePlacement, activityAllowed)
        val newWriter = try {
            SessionWriter(baseDir, meta)
        } catch (e: IOException) {
            fail("Could not create session: ${e.message}")
            return
        }

        // Screen-off logging needs both the foreground service (less likely to be killed) and
        // the wake lock below (keeps the processor awake).
        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wanderlog:logging")
            .apply { acquire() }

        // One background thread receives every event, writes every row and closes the files,
        // so rows never collide and storage work never blocks the screen.
        val newThread = HandlerThread("logger").apply { start() }
        val newHandler = Handler(newThread.looper)
        writer = newWriter
        thread = newThread
        handler = newHandler
        recordPlacement(phonePlacement) // first row: the placement at the start
        // Before any sensor starts, so the first label covers all of the session's data.
        val newLabels = LabelTracker(startingLabel)
        labels = newLabels
        recordLabels(listOf(newLabels.begin()))
        recorder = SensorRecorder(sensorManager, newWriter).apply { start(newHandler) }

        // First row: the state right now. Queued first, so it precedes any change.
        newHandler.post { logScreen(isOn = powerManager.isInteractive) }
        val screenChanges = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // "Exported" is what the docs require for broadcasts sent by the system.
        ContextCompat.registerReceiver(
            this, screenReceiver, screenChanges, null, newHandler,
            ContextCompat.RECEIVER_EXPORTED,
        )

        val locationClient = LocationServices.getFusedLocationProviderClient(this)
        gpsRecorder = GpsRecorder(locationClient, newWriter).apply {
            start(newHandler) { error ->
                if (isRunning) report(running = true, "$status\n\nGPS FAILED: ${error.message}")
            }
        }

        latestActivity = null
        if (activityAllowed) {
            val mainThread = Handler(Looper.getMainLooper())
            activityRecorder = ActivityRecorder(this, newWriter) { guess ->
                // The screen's values may only be changed on the main thread.
                mainThread.post {
                    if (isRunning) {
                        latestActivity = guess
                        onChange?.invoke()
                    }
                }
            }.apply {
                start(newHandler) { error ->
                    if (isRunning) {
                        report(true, "$status\n\nACTIVITY RECOGNITION FAILED: ${error.message}")
                    }
                }
            }
        }

        newHandler.postDelayed(flushTask, LoggingConfig.FLUSH_INTERVAL_MS)

        val gyro = if (meta.gyroAvailable) "yes" else "NO GYROSCOPE"
        var message = "Logging to ${newWriter.sessionDir}\n\nGyroscope: $gyro"
        val locationManager = getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(locationManager)) {
            message += "\n\nWARNING: Location is turned off, so no GPS data will be " +
                "recorded. Turn it on in the phone's settings."
        }
        if (!activityAllowed) {
            message += "\n\nWARNING: Physical activity permission is off, so Google's " +
                "activity guesses will not be recorded."
        }
        report(running = true, message)
    }

    /** Runs on the logger thread, like every other write. */
    private fun logScreen(isOn: Boolean) {
        // A broadcast carries no time of its own, so use the time it arrived.
        val row = CsvRows.screen(SystemClock.elapsedRealtimeNanos(), isOn)
        writer?.append(CsvFile.SCREEN, row)
    }

    private fun changePlacement(placement: String) {
        if (!isRunning || placement == currentPlacement) return
        recordPlacement(placement)
        onChange?.invoke()
    }

    // Placement is a timestamped log, since the phone moves during a trip; each row holds until
    // the next.
    private fun recordPlacement(placement: String) {
        val row = CsvRows.placement(SystemClock.elapsedRealtimeNanos(), placement)
        handler?.post {
            writer?.append(CsvFile.PLACEMENT, row)
            writer?.flush()
        }
        currentPlacement = placement
    }

    private fun switchLabel(label: Label) {
        if (!isRunning) return
        val changes = labels?.switchTo(label) ?: return
        if (changes.isNotEmpty()) recordLabels(changes)
    }

    private fun recordLabels(changes: List<LabelChange>) {
        // The time is read once, so one label's END and the next START share it.
        val now = SystemClock.elapsedRealtimeNanos()
        val rows = changes.map { CsvRows.label(now, it) }
        // The time was taken here; the writing happens on the logger thread.
        handler?.post {
            rows.forEach { writer?.append(CsvFile.LABELS, it) }
            writer?.flush() // labels are rare and precious, so save them at once
        }
        activeLabel = labels?.activeLabel
        onChange?.invoke()
    }

    private fun stopLogging() {
        val runningThread = thread ?: return
        // The active label ends with the session. Queued before the files are closed.
        labels?.let { recordLabels(listOf(it.finish())) }
        var message = "Saved ${writer?.sessionDir}"
        // Close on the logger thread, so closing cannot collide with a write.
        handler?.post {
            recorder?.stop()
            gpsRecorder?.stop()
            activityRecorder?.stop()
            unregisterReceiver(screenReceiver)
            handler?.removeCallbacks(flushTask)
            try {
                writer?.close(
                    SessionEnd(System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos())
                )
            } catch (e: IOException) {
                message = "Problem while saving: ${e.message}"
            }
        }
        // Finish the queued work, end the thread, and wait until it is done.
        runningThread.quitSafely()
        runningThread.join()
        wakeLock?.release()

        writer = null
        recorder = null
        gpsRecorder = null
        activityRecorder = null
        latestActivity = null
        currentPlacement = null
        labels = null
        activeLabel = null
        thread = null
        handler = null
        wakeLock = null
        report(running = false, message)
    }

    private fun fail(message: String) {
        report(running = false, message)
        stopSelf()
    }

    /** Shows the ongoing notification that makes this a foreground service. */
    private fun showForegroundNotification() {
        // Android 8+ files every notification under a named "channel".
        val channel = NotificationChannelCompat
            .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName("Logging")
            .build()
        NotificationManagerCompat.from(this).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("WanderLog is logging")
            .setOngoing(true)
            .build()
        // Android 10+ also wants to know what kind of foreground service this is.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        /** Name of the value that carries the phone placement in a request. */
        const val EXTRA_PHONE_PLACEMENT = "phone_placement"
        /** Request to a running service to record a new phone placement. */
        const val ACTION_SET_PLACEMENT = "com.kiyoshift.wanderlog.SET_PLACEMENT"

        /** Request to a running service to switch to another ground-truth label. */
        const val ACTION_SET_LABEL = "com.kiyoshift.wanderlog.SET_LABEL"
        /** Name of the value that carries a label, in a start or a switch request. */
        const val EXTRA_LABEL = "label"

        private const val CHANNEL_ID = "logging"
        private const val NOTIFICATION_ID = 1

        // Shared with the screen. Only read and changed on the app's main thread.
        var isRunning = false
            private set
        var status = "Not logging"
            private set
        /** The ground-truth label being recorded, or null while not logging. */
        var activeLabel: Label? = null
            private set
        /** The phone placement being recorded, or null while not logging. */
        var currentPlacement: String? = null
            private set
        /** Google's most recent activity guess, or null if there is none yet. */
        var latestActivity: String? = null
            private set

        /** Called whenever any of the shared values above changes. */
        var onChange: (() -> Unit)? = null

        /** Android 10+ asks the user before an app may use activity recognition. */
        fun hasActivityPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED

        private fun report(running: Boolean, message: String) {
            isRunning = running
            status = message
            onChange?.invoke()
        }
    }
}
