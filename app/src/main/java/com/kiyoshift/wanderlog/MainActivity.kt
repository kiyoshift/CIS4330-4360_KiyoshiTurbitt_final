package com.kiyoshift.wanderlog

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.kiyoshift.wanderlog.logging.Label
import com.kiyoshift.wanderlog.logging.LoggingConfig
import com.kiyoshift.wanderlog.logging.LoggingService

class MainActivity : AppCompatActivity() {

    private lateinit var placementSpinner: Spinner
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var statusText: TextView
    private lateinit var labelText: TextView
    private lateinit var activityText: TextView
    /** The button that chooses each label. */
    private lateinit var labelButtons: Map<Label, Button>
    /** The label the next session will start with. */
    private var startingLabel = Label.STILL

    /** Shows Android's permission dialogs, then runs the block with the answer. */
    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasPreciseLocation()) {
                startLogging()
            } else {
                statusText.text = "Precise location permission is needed to start. " +
                    "If no dialog appeared, allow it in the phone's app settings."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always light, so the status and navigation bars get dark icons even when
        // the phone is in dark mode.
        val lightBars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = lightBars, navigationBarStyle = lightBars)
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        placementSpinner = findViewById(R.id.placement_spinner)
        startButton = findViewById(R.id.start_button)
        stopButton = findViewById(R.id.stop_button)
        statusText = findViewById(R.id.status_text)
        labelText = findViewById(R.id.label_text)
        activityText = findViewById(R.id.activity_text)
        savedInstanceState?.getString(STATE_STARTING_LABEL)
            ?.let { startingLabel = Label.valueOf(it) }
        labelButtons = mapOf(
            Label.WALKING to findViewById(R.id.walking_button),
            Label.DRIVING to findViewById(R.id.driving_button),
            Label.STILL to findViewById(R.id.still_button),
        )

        // While logging, a label button switches labels. Before that, it picks the first one.
        for ((label, button) in labelButtons) {
            button.setOnClickListener {
                if (LoggingService.isRunning) {
                    startService(
                        Intent(this, LoggingService::class.java)
                            .setAction(LoggingService.ACTION_SET_LABEL)
                            .putExtra(LoggingService.EXTRA_LABEL, label.name)
                    )
                } else {
                    startingLabel = label
                    showState()
                }
            }
        }

        // A Spinner is Android's drop-down list; the adapter feeds it its entries.
        placementSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            LoggingConfig.PHONE_PLACEMENTS,
        )
        placementSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?, view: View?, position: Int, id: Long,
            ) {
                // Also fires when the app sets the menu itself, so send only real changes.
                val chosen = LoggingConfig.PHONE_PLACEMENTS[position]
                val current = LoggingService.currentPlacement ?: return
                if (chosen != current) {
                    startService(
                        Intent(this@MainActivity, LoggingService::class.java)
                            .setAction(LoggingService.ACTION_SET_PLACEMENT)
                            .putExtra(LoggingService.EXTRA_PHONE_PLACEMENT, chosen)
                    )
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        startButton.setOnClickListener {
            if (hasPreciseLocation() && LoggingService.hasActivityPermission(this)) {
                startLogging()
            } else {
                // Only location is required; logging starts even if the others are refused.
                permissionRequest.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.POST_NOTIFICATIONS,
                        Manifest.permission.ACTIVITY_RECOGNITION,
                    )
                )
            }
        }
        stopButton.setOnClickListener {
            stopService(Intent(this, LoggingService::class.java))
        }
    }

    // onStart and onStop run when the screen becomes visible and when it is hidden.
    override fun onStart() {
        super.onStart()
        LoggingService.onChange = ::showState
        // While logging, the menu shows the placement the service is recording.
        LoggingService.currentPlacement?.let {
            placementSpinner.setSelection(LoggingConfig.PHONE_PLACEMENTS.indexOf(it))
        }
        showState()
    }

    override fun onStop() {
        LoggingService.onChange = null
        super.onStop()
    }

    // Keeps the choice if Android rebuilds the screen, for example after a rotation.
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_STARTING_LABEL, startingLabel.name)
    }

    private fun hasPreciseLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun startLogging() {
        val intent = Intent(this, LoggingService::class.java)
            .putExtra(
                LoggingService.EXTRA_PHONE_PLACEMENT,
                placementSpinner.selectedItem as String,
            )
            .putExtra(LoggingService.EXTRA_LABEL, startingLabel.name)
        ContextCompat.startForegroundService(this, intent)
        startingLabel = Label.STILL // the default again for the session after this one
    }

    private fun showState() {
        val running = LoggingService.isRunning
        startButton.isEnabled = !running
        stopButton.isEnabled = running
        statusText.text = LoggingService.status

        val activeLabel = LoggingService.activeLabel
        val shownLabel = activeLabel ?: startingLabel
        val heading = if (activeLabel == null) "Starting label" else "Current label"
        labelText.text = "$heading: ${shownLabel.csvName}"
        // The chosen label's own button is grayed out.
        for ((label, button) in labelButtons) button.isEnabled = label != shownLabel
        activityText.text = "Google's guess: ${LoggingService.latestActivity ?: "none yet"}"
    }

    private companion object {
        const val STATE_STARTING_LABEL = "starting_label"
    }
}
