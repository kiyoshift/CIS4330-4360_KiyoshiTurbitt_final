package com.kiyoshift.wanderlog.logging

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity

/**
 * Asks Google Play services what the user seems to be doing and writes its answers.
 * [onLatest] receives the most likely activity as text, on the logger thread.
 */
class ActivityRecorder(
    private val context: Context,
    private val writer: SessionWriter,
    private val onLatest: (String) -> Unit,
) {
    private val client = ActivityRecognition.getClient(context)

    // A PendingIntent is a "return address" Play services uses to send results to this app.
    // It must be mutable so the result can be attached, and so it is limited to our package.
    private val resultAddress: PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(ACTION_RESULT).setPackage(context.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
    )

    // The comparison baseline, logged raw: every candidate with its confidence, under Google's
    // names. Grouping into still, walking and driving happens in analysis.
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val result = ActivityRecognitionResult.extractResult(intent) ?: return
            // When the estimate was made, on the same time-since-boot clock as the sensors.
            val timestampNanos = result.elapsedRealtimeMillis * 1_000_000
            for (activity in result.probableActivities) {
                val row = CsvRows.activity(
                    timestampNanos, nameOf(activity.type), activity.confidence
                )
                writer.append(CsvFile.ACTIVITY, row)
            }
            val likely = result.mostProbableActivity
            onLatest("${nameOf(likely.type)} (${likely.confidence}%)")
        }
    }

    /**
     * Results are delivered on the thread that [handler] belongs to. [onFailure] is called
     * on the main thread if Play services refuses the request.
     */
    // The service only starts this after checking the activity permission.
    @SuppressLint("MissingPermission")
    fun start(handler: Handler, onFailure: (Exception) -> Unit) {
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(ACTION_RESULT), null, handler,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        client.requestActivityUpdates(LoggingConfig.ACTIVITY_INTERVAL_MS, resultAddress)
            .addOnFailureListener { onFailure(it) }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        client.removeActivityUpdates(resultAddress)
        context.unregisterReceiver(receiver)
    }

    private fun nameOf(type: Int): String = when (type) {
        DetectedActivity.IN_VEHICLE -> "IN_VEHICLE"
        DetectedActivity.ON_BICYCLE -> "ON_BICYCLE"
        DetectedActivity.ON_FOOT -> "ON_FOOT"
        DetectedActivity.STILL -> "STILL"
        DetectedActivity.UNKNOWN -> "UNKNOWN"
        DetectedActivity.TILTING -> "TILTING"
        DetectedActivity.WALKING -> "WALKING"
        DetectedActivity.RUNNING -> "RUNNING"
        else -> "TYPE_$type"
    }

    private companion object {
        const val ACTION_RESULT = "com.kiyoshift.wanderlog.ACTIVITY_RESULT"
    }
}
