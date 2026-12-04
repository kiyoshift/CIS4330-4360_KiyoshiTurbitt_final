package com.kiyoshift.wanderlog.map

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.kiyoshift.wanderlog.MainActivity
import com.kiyoshift.wanderlog.R
import com.kiyoshift.wanderlog.analysis.DatedStay
import com.kiyoshift.wanderlog.analysis.FogInput
import com.kiyoshift.wanderlog.analysis.Geo
import com.kiyoshift.wanderlog.analysis.JournalEntry
import com.kiyoshift.wanderlog.analysis.JournalStops
import com.kiyoshift.wanderlog.analysis.PlaceVisits
import com.kiyoshift.wanderlog.analysis.FogGrid
import com.kiyoshift.wanderlog.analysis.FogPoint
import com.kiyoshift.wanderlog.analysis.Hotspot
import com.kiyoshift.wanderlog.analysis.FogPoints
import com.kiyoshift.wanderlog.analysis.FogRaster
import com.kiyoshift.wanderlog.analysis.Span
import com.kiyoshift.wanderlog.analysis.StayPointDetector
import com.kiyoshift.wanderlog.analysis.TripTimes
import com.kiyoshift.wanderlog.analysis.TripWindow
import com.kiyoshift.wanderlog.analysis.addEndStops
import com.kiyoshift.wanderlog.analysis.splitIntoTrips
import com.kiyoshift.wanderlog.data.FogPictureCache
import com.kiyoshift.wanderlog.data.JournalFile
import com.kiyoshift.wanderlog.data.LabelSpan
import com.kiyoshift.wanderlog.data.Place
import com.kiyoshift.wanderlog.data.PlacesFile
import com.kiyoshift.wanderlog.data.SessionFilter
import com.kiyoshift.wanderlog.data.SessionReader
import com.kiyoshift.wanderlog.data.SessionClock
import com.kiyoshift.wanderlog.data.StoredTrips
import com.kiyoshift.wanderlog.data.PredictedModes
import com.kiyoshift.wanderlog.data.TextCache
import com.kiyoshift.wanderlog.data.TrackPoint
import com.kiyoshift.wanderlog.logging.LoggingConfig
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.io.File
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.pow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** The home screen: a street map with the current position and recorded paths. */
class MapActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var timeFilter: TimeFilterBar
    private lateinit var statusText: TextView
    // Chips that show or hide the map's layers (a chip is a checkable button, like a switch).
    private lateinit var tripsSwitch: CompoundButton
    private lateinit var fogSwitch: CompoundButton
    private lateinit var placesChip: CompoundButton
    private lateinit var predictedSwitch: MaterialSwitch
    /**
     * Whether stays, trips and the fog use the classifier's modes everywhere (true), or manual
     * labels where a session has them (false). Read on the background threads.
     */
    @Volatile private var usePredicted = false
    /**
     * A setting for experimenting and demos (long-press the Fog switch): the fog shows only the
     * trips and stays the time filter shows, instead of everywhere you have ever been.
     */
    private var fogFollowsFilter: Boolean
        get() = getPreferences(MODE_PRIVATE).getBoolean(PREF_FOG_FOLLOWS_FILTER, false)
        set(value) = getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_FOG_FOLLOWS_FILTER, value).apply()
    private lateinit var viewButton: Button
    private val myLocation = MyLocation(this)
    private var sessions: List<File> = emptyList()
    /** The sessions the data filter leaves out (none for "All data"); only their stays are used. */
    private var hiddenSessions: List<File> = emptyList()
    private var is3d = false

    private val boundary by lazy {
        AreaBoundary.fromGeoJson(assets.open(AREA_FILE).bufferedReader().use { it.readText() })
    }
    private val areaLimit by lazy { AreaLimit(boundary) }

    /** The last chosen time span, remembered between launches (a picked day is not). */
    private var savedSpan: Span
        get() = Span.entries.find { it.name == getPreferences(MODE_PRIVATE).getString(PREF_SPAN, null) }
            ?: Span.TODAY
        set(value) = getPreferences(MODE_PRIVATE).edit().putString(PREF_SPAN, value.name).apply()

    /** Developer choice: all sessions, only toy ones or only real ones; remembered between launches. */
    private var sessionFilter: SessionFilter
        get() = SessionFilter.entries.find { it.name == getPreferences(MODE_PRIVATE).getString(PREF_FILTER, null) }
            ?: SessionFilter.ALL
        set(value) = getPreferences(MODE_PRIVATE).edit().putString(PREF_FILTER, value.name).apply()

    /** True until the map has jumped to the current position once after opening. */
    private var centerOnStart = false

    // These stay null until the map has finished loading.
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var sessionLayers: SessionLayers? = null
    private var fogLayer: FogLayer? = null
    private var hotspotLayer: HotspotLayer? = null
    private var placeLayers: PlaceLayers? = null
    private var placeEditor: PlaceEditor? = null

    /** Your saved places; the file is small, so it is read and written on the main thread. */
    private var places: List<Place> = emptyList()
    /** Every session's stays with calendar times, for finding visits to places. */
    private var datedStays: List<DatedStay> = emptyList()
    /** The stays of [hiddenSessions], to hide the places only they visited. */
    private var hiddenStays: List<DatedStay> = emptyList()
    private val placesFile: File? by lazy {
        getExternalFilesDir(null)?.let { File(it, PlacesFile.FILE_NAME) }
    }
    /** The diary entries, and those of each stop of the shown sessions. */
    private var journal: List<JournalEntry> = emptyList()
    private var notesByStop: Map<DatedStay, List<JournalEntry>> = emptyMap()
    /** Whether the trips were shown before a stop's entries hid all but that stop's trips. */
    private var tripsShownBeforeFocus: Boolean? = null
    private val journalFile: File? by lazy {
        getExternalFilesDir(null)?.let { File(it, JournalFile.FILE_NAME) }
    }

    // One background thread reads and analyzes sessions for the trip lines, another builds the
    // fog, so a fog read from the cache does not wait for the trips; results come back through
    // the main thread's queue (a Handler posts code to run on the thread that draws the screen).
    private val background = Executors.newSingleThreadExecutor()
    private val fogThread = Executors.newSingleThreadExecutor()
    private val mainThread = Handler(Looper.getMainLooper())
    private var pathRequest = 0
    private var fogRequest = 0
    /**
     * Sessions already read and analyzed, by folder, with the sizes of their files when read:
     * changing the time filter redraws without reading everything again. Used by both
     * background threads, so it is a map that is safe to share between threads.
     */
    private val loadedCache = ConcurrentHashMap<Pair<File, Boolean>, Pair<Long, LoadedSession>>()

    /** The pixel grid of each level's fog picture: the city's rectangle and a small margin. */
    private val fogGrids by lazy {
        val margin = FOG_MARGIN_M / Geo.METERS_PER_DEGREE
        (0 until FogRaster.LEVELS).map { level ->
            FogGrid.onTiles(
                boundary.south - margin, boundary.west - margin, boundary.north + margin, boundary.east + margin,
                FogRaster.tileZoom(level),
            )
        }
    }

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (myLocation.hasPermission()) {
                showLocationDot()
                centerOnStartIfReady()
            } else {
                centerOnStart = false // nothing to center on, so a chosen path may move the view
                statusText.text = "Location permission is needed to show where you are"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapTiles.initialize(this) // must happen before the layout creates the map view
        // The app is always light, so the status and navigation bars get dark icons even when
        // the phone is in dark mode.
        val lightBars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = lightBars, navigationBarStyle = lightBars)
        setContentView(R.layout.activity_map)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.map_root)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        mapView = findViewById(R.id.map_view)
        statusText = findViewById(R.id.map_status)
        viewButton = findViewById(R.id.view_button)
        mapView.onCreate(savedInstanceState)
        is3d = savedInstanceState?.getBoolean(STATE_3D) ?: false
        centerOnStart = savedInstanceState == null

        findViewById<Button>(R.id.record_button).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
        findViewById<Button>(R.id.location_button).setOnClickListener { goToMyLocation() }
        viewButton.setOnClickListener {
            is3d = !is3d
            applyViewMode()
        }
        showViewButtonText()
        places = placesFile?.let { PlacesFile.read(it) } ?: emptyList()
        journal = journalFile?.let { JournalFile.read(it) } ?: emptyList()
        findViewById<Button>(R.id.journal_button).setOnClickListener { showJournal() }
        findViewById<Button>(R.id.places_button).setOnClickListener {
            PlacesList.show(this, places) { deleted -> savePlaces(places - deleted) }
        }
        tripsSwitch = findViewById(R.id.trips_switch)
        fogSwitch = findViewById(R.id.fog_switch)
        tripsSwitch.setOnCheckedChangeListener { _, _ -> applyLayerSwitches() }
        tripsSwitch.setOnLongClickListener { showDataMenu(it); true }
        fogSwitch.setOnCheckedChangeListener { _, _ -> applyLayerSwitches() }
        fogSwitch.setOnLongClickListener { showFogMenu(it); true }
        placesChip = findViewById(R.id.places_chip)
        placesChip.setOnCheckedChangeListener { _, _ -> applyLayerSwitches() }
        predictedSwitch = findViewById(R.id.predicted_switch)
        predictedSwitch.setOnCheckedChangeListener { _, checked ->
            usePredicted = checked
            if (style != null) {
                showTrips(fitToPaths = false)
                showFog()
            }
        }
        findViewById<Button>(R.id.place_done_button).setOnClickListener { placeEditor?.done() }
        findViewById<Button>(R.id.place_cancel_button).setOnClickListener { placeEditor?.cancel() }
        findViewById<Button>(R.id.place_delete_button).setOnClickListener { placeEditor?.delete() }
        findViewById<Button>(R.id.place_rename_button).setOnClickListener { placeEditor?.rename() }

        timeFilter = TimeFilterBar(
            activity = this,
            chips = findViewById<ChipGroup>(R.id.time_chips),
            calendarButton = findViewById(R.id.calendar_button),
            calendarPane = findViewById<LinearLayout>(R.id.calendar_pane),
            initial = TripWindow.Recent(savedSpan),
        ) { window ->
            if (window is TripWindow.Recent) savedSpan = window.span
            showTrips(fitToPaths = true)
            if (fogFollowsFilter && style != null) showFog()
        }
        refreshSessions()

        // The map loads in the background; the blocks run when each step is ready.
        mapView.getMapAsync { readyMap ->
            map = readyMap
            readyMap.setStyle(MapTiles.STYLE_URL) { loadedStyle ->
                style = loadedStyle
                areaLimit.addMask(loadedStyle) // first, so that paths are drawn above it
                // After the style's own layers, so names are fogged too.
                fogLayer = FogLayer(loadedStyle, fogGrids)
                // The most visited spots glow on the ground: under the buildings and the trip lines.
                hotspotLayer = HotspotLayer(loadedStyle, belowLayer = ViewMode.RAISED_BUILDINGS)
                // Under the raised buildings (and so under the fog, which is thin where trips
                // went), so in 3D a building in front of a street hides that part of a line.
                sessionLayers = SessionLayers(
                    loadedStyle,
                    belowLayer = ViewMode.RAISED_BUILDINGS,
                )
                // Last, so places sit above the fog and the paths.
                val pinPx = (PIN_DP * resources.displayMetrics.density).toInt()
                val layers = PlaceLayers(loadedStyle, PlaceLayers.pinBitmap(pinPx))
                placeLayers = layers
                sessionLayers?.addNoteLabelsOnTop()
                drawPlaces()
                setUpPlaceEditor(readyMap, pinPx)
                applyViewMode()
                applyAreaLimit()
                applyLayerSwitches()
                showLocationDot()
                // On opening, the view goes to the current position instead of the paths.
                // Trips first: the background thread does one job at a time, and the fog
                // takes longer, so the paths appear without waiting for it.
                showTrips(fitToPaths = false)
                showFog()
                centerOnStartIfReady()
            }
        }

        if (centerOnStart && !myLocation.hasPermission()) {
            permissionRequest.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
        }
    }

    private fun setUpPlaceEditor(readyMap: MapLibreMap, pinPx: Int) {
        val dragPin = findViewById<ImageView>(R.id.drag_pin)
        dragPin.setImageBitmap(PlaceLayers.pinBitmap(pinPx))
        val editor = PlaceEditor(
            activity = this,
            mapView = mapView,
            map = readyMap,
            dragPin = dragPin,
            circle = findViewById<PlaceCircleView>(R.id.place_circle).apply { attach(readyMap) },
            editBar = findViewById(R.id.place_edit_bar),
            editText = findViewById(R.id.place_edit_text),
            draw = { editing, pinShown -> drawPlaces(editing, pinShown) },
            save = { place -> savePlaces(places.filter { it.createdMs != place.createdMs } + place) },
            remove = { place -> savePlaces(places.filter { it.createdMs != place.createdMs }) },
            findPlace = { x, y -> placeAt(readyMap, PointF(x, y)) },
        )
        placeEditor = editor
        // The editor sees each touch first and passes on those it does not use.
        mapView.setOnTouchListener { _, event -> editor.onTouch(event) }
        // Tapping a place's pin shows its info (holding it edits it); tapping a stop's mark
        // opens its journal entries, and tapping a trip line those of the stops at its ends.
        // Other taps are the map's.
        readyMap.addOnMapClickListener { position ->
            if (!editor.isIdle) return@addOnMapClickListener false
            val screen = readyMap.projection.toScreenLocation(position)
            val tolerance = PIN_TAP_DP * resources.displayMetrics.density
            val place = placeAt(readyMap, screen)
            if (place != null) {
                val visits = datedStays.filter { PlaceVisits.contains(place, it.latitude, it.longitude) }
                    .sortedByDescending { it.startMs }
                PlaceInfo.show(this, place, visits, { notesByStop[it]?.size ?: 0 }) { openStop(it) }
                return@addOnMapClickListener true
            }
            val layers = sessionLayers?.takeIf { tripsSwitch.isChecked } ?: return@addOnMapClickListener false
            layers.stopAt(readyMap, screen, tolerance)?.let { openStop(it); return@addOnMapClickListener true }
            // A line opens only entries that exist; with two stops that have entries, ask.
            val withNotes = layers.stopsOfLineAt(readyMap, screen, tolerance / 2).filter { notesByStop.containsKey(it) }
            when (withNotes.size) {
                0 -> return@addOnMapClickListener false
                1 -> openStop(withNotes.single())
                else -> JournalDialogs.choose(this, withNotes.mapIndexed { i, stop ->
                    (if (i == 0) "Before this trip: " else "After this trip: ") + stopTitle(stop).replace("\n", ", ") to { openStop(stop) }
                })
            }
            true
        }
    }

    /** The saved place whose pin is drawn at or near a screen position. */
    private fun placeAt(readyMap: MapLibreMap, screen: PointF): Place? {
        val created = placeLayers?.pinAt(readyMap, screen, PIN_TAP_DP * resources.displayMetrics.density)
        return places.find { it.createdMs == created }
    }

    /** A stop's title for the journal: its place's name, if any, then its day and times. */
    private fun stopTitle(stop: DatedStay): String = JournalDialogs.titleOf(
        stop.startMs, stop.endMs,
        places.firstOrNull { PlaceVisits.contains(it, stop.latitude, stop.longitude) }?.name,
    )

    /**
     * Opens a stop's journal entries, or a box to write its first. While they are open, only
     * the trips to and from that stop are drawn (whatever the time filter says, colored by
     * their day; fog and places stay), so you see where you came from and went next.
     */
    private fun openStop(stop: DatedStay) {
        if (tripsShownBeforeFocus == null) tripsShownBeforeFocus = tripsSwitch.isChecked
        tripsSwitch.isChecked = true
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        sessionLayers?.focus(stop) { TripTimes.style(it, now, TripWindow.Recent(Span.ALL), zone) }
        showStopPanels(stop)
    }

    private fun showStopPanels(stop: DatedStay) {
        JournalDialogs.showStop(
            activity = this,
            title = stopTitle(stop),
            entries = notesByStop[stop].orEmpty(),
            add = { text ->
                saveJournal(journal + JournalEntry(System.currentTimeMillis(), stop.session, stop.startMs, stop.endMs, stop.latitude, stop.longitude, text))
                showStopPanels(stop)
            },
            edit = { entry, text ->
                saveJournal(journal.map { if (it.createdMs == entry.createdMs) it.copy(text = text) else it })
                showStopPanels(stop)
            },
            delete = { entry ->
                saveJournal(journal.filter { it.createdMs != entry.createdMs })
                if (notesByStop.containsKey(stop)) showStopPanels(stop) else endFocus()
            },
            done = { endFocus() },
        )
    }

    /** The stop's entries are closed: all trips again, and the Trips chip as it was. */
    private fun endFocus() {
        sessionLayers?.focus(null)
        tripsShownBeforeFocus?.let { tripsSwitch.isChecked = it }
        tripsShownBeforeFocus = null
    }

    /**
     * The journal screen: the entries of the shown sessions (the data filter applies), by the
     * date of their stop, newest first. Tapping one moves the map to its stop and opens its
     * entries (which show only that stop's trips while open).
     */
    private fun showJournal() {
        val shownSessions = sessions.map { it.name }.toSet()
        val entries = journal.filter { it.session in shownSessions }
        JournalList.show(this, entries, { entry ->
            JournalDialogs.titleOf(entry.stopStartMs, entry.stopEndMs,
                places.firstOrNull { PlaceVisits.contains(it, entry.latitude, entry.longitude) }?.name)
        }) { entry -> focusOn(entry) }
    }

    private fun focusOn(entry: JournalEntry) {
        val stop = JournalStops.stopOf(entry, datedStays)
        // The entries panel covers the lower part of the screen, so the stop goes halfway up
        // the part above it: the map's center is moved that far south of the stop. At zoom z
        // the world is 512 * 2^z dp wide, and Mercator maps keep north and east to one scale.
        val latitude = stop?.latitude ?: entry.latitude
        val heightDp = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        val shiftDp = heightDp * JournalDialogs.PANEL_SHARE / 2
        val metersPerDp = EARTH_CIRCUMFERENCE_M * cos(Math.toRadians(latitude)) / (512 * 2.0.pow(JOURNAL_ZOOM))
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(
            LatLng(latitude - shiftDp * metersPerDp / Geo.METERS_PER_DEGREE, stop?.longitude ?: entry.longitude), JOURNAL_ZOOM))
        if (stop == null) {
            // Its stop is gone (recomputed differently): only the place, and the text.
            JournalDialogs.showStop(this, JournalDialogs.titleOf(entry.stopStartMs, entry.stopEndMs, null),
                listOf(entry), add = {}, edit = { e, text -> saveJournal(journal.map { if (it.createdMs == e.createdMs) it.copy(text = text) else it }) },
                delete = { e -> saveJournal(journal.filter { it.createdMs != e.createdMs }) }, done = {})
            return
        }
        openStop(stop)
    }

    private fun saveJournal(updated: List<JournalEntry>) {
        journal = updated
        journalFile?.let { JournalFile.write(it, updated) }
        matchJournal()
    }

    /** Ties the entries to the shown sessions' stops, for the labels and taps. */
    private fun matchJournal() {
        notesByStop = JournalStops.byStop(journal, datedStays)
        sessionLayers?.setNoteCounts(notesByStop.mapValues { it.value.size })
    }

    /** Draws the places. */
    private fun drawPlaces(editing: Place? = null, pinShown: Boolean = true) {
        // With the data filter on, the places only the left-out sessions visited are hidden.
        val shown = PlaceVisits.shownWith(places, datedStays, hiddenStays)
        placeLayers?.show(shown, editing, pinShown)
        // A stop at a named place gets no bullseye: the pin stands for it.
        sessionLayers?.setPlaces(shown)
        showPlacesIfWanted()
    }

    /** Places show when the Places chip is on, and always while one is added or edited. */
    private fun showPlacesIfWanted() {
        placeLayers?.setVisible(placesChip.isChecked || placeEditor?.isIdle == false)
    }

    private fun savePlaces(updated: List<Place>) {
        places = updated
        placesFile?.let { PlacesFile.write(it, updated) }
        drawPlaces()
    }

    /** Finds the recorded sessions; if the list changed, redraws the trips and the fog. */
    private fun refreshSessions() {
        val every = getExternalFilesDir(null)
            ?.let { SessionReader.listSessions(File(it, LoggingConfig.SESSIONS_DIR)) }
            ?: emptyList()
        val found = sessionFilter.apply(every)
        if (found == sessions) return
        sessions = found
        hiddenSessions = every - found.toSet()
        // Before the map style is ready there is nothing to draw on; it draws them when ready.
        if (style == null) return
        showTrips(fitToPaths = false)
        showFog()
    }

    /** Developer menu (long press on Trips), like the Fog switch's: which sessions the map uses. */
    private fun showDataMenu(anchor: View) {
        val choices = SessionFilter.entries
        val menu = PopupMenu(this, anchor)
        choices.forEachIndexed { i, choice ->
            menu.menu.add(0, i, i, choice.title).apply { isCheckable = true; isChecked = choice == sessionFilter }
        }
        menu.menu.setGroupCheckable(0, true, true)
        menu.setOnMenuItemClickListener { item ->
            val chosen = choices[item.itemId]
            if (chosen != sessionFilter) {
                sessionFilter = chosen
                refreshSessions()
            }
            true
        }
        menu.show()
    }

    /**
     * Draws the trips the time filter shows. Every session is read (from the cache when
     * possible), since a session's folder name says when it started, not which days its
     * trips fall on.
     */
    private fun showTrips(fitToPaths: Boolean) {
        val all = sessions
        val hidden = hiddenSessions
        val window = timeFilter.window
        val predicted = usePredicted
        val request = ++pathRequest
        statusText.text = "Loading…"
        // Reading and analysis run on a background thread; only the result goes back to the
        // main thread. If the filter changed meanwhile, this result is dropped.
        background.execute {
            if (request != pathRequest) return@execute // a newer request is waiting
            val started = SystemClock.elapsedRealtime()
            val loaded = all.map { load(it, predicted) }
            Log.i(TAG, "Sessions read in ${SystemClock.elapsedRealtime() - started} ms")
            val now = System.currentTimeMillis()
            val zone = TimeZone.getDefault()
            val styleOf = { wallMs: Long -> TripTimes.style(wallMs, now, window, zone) }
            val tripDays = loaded.flatMap { session ->
                val clock = session.drawn.clock ?: return@flatMap emptyList()
                session.drawn.trips.map { TripTimes.localDay(clock.wallMs(it.first().timestampNanos), zone) }
            }.toSet()
            fun datedStaysOf(sessions: List<LoadedSession>) = sessions.flatMap { session ->
                val clock = session.drawn.clock ?: return@flatMap emptyList()
                session.drawn.stays.map {
                    DatedStay(it.latitude, it.longitude, clock.wallMs(it.startNanos), clock.wallMs(it.endNanos), session.drawn.name)
                }
            }
            val stays = datedStaysOf(loaded)
            // The left-out sessions are read too (from the cache when possible), only to know
            // which places they alone visited.
            val otherStays = datedStaysOf(hidden.map { load(it, predicted) })
            val shownTrips = loaded.flatMap { session ->
                val clock = session.drawn.clock ?: return@flatMap emptyList()
                session.drawn.trips.filter { styleOf(clock.wallMs(it[it.size / 2].timestampNanos)) != null }
            }
            mainThread.post {
                if (request != pathRequest || isDestroyed) return@post
                timeFilter.setTripDays(tripDays)
                statusText.text = (if (shownTrips.isEmpty()) "No trips in this time" else "Trips: ${shownTrips.size}") +
                    if (fogFollowsFilter) " · fog: these trips only" else ""
                sessionLayers?.show(loaded.map { it.drawn }, styleOf) ?: return@post
                datedStays = stays
                hiddenStays = otherStays
                matchJournal()
                // The shown places follow the data filter; not while a place is being edited.
                if (placeEditor?.isIdle != false) drawPlaces()
                if (fitToPaths) showOnScreen(shownTrips.flatten())
            }
        }
    }

    // The fog shows every session, or only the time filter's (long press on Fog). The finished
    // pictures are cached under a key of this install's time and each session's name and file
    // sizes, so they are only redrawn when something changed.
    private fun showFog() {
        val all = sessions
        val predicted = usePredicted
        val filter = sessionFilter
        // Null: the usual fog of every session. Otherwise only what this time window shows.
        val window = if (fogFollowsFilter) timeFilter.window else null
        val request = ++fogRequest
        fogThread.execute {
            if (request != fogRequest) return@execute // a newer request is waiting
            val started = SystemClock.elapsedRealtime()
            if (window != null) {
                val points = fogPoints(all.map { load(it, predicted) }.map { inWindow(it.drawn, it.labels, window) })
                if (request != fogRequest) return@execute
                val images = fogGrids.mapIndexed { level, grid -> FogRaster.render(grid, points, level) { boundary.insideRanges(it) } }
                val bitmaps = FogLayer.bitmapsOf(images)
                val hotspots = FogPoints.hotspots(points)
                Log.i(TAG, "Fog of the shown trips ready in ${SystemClock.elapsedRealtime() - started} ms")
                mainThread.post { if (request == fogRequest && !isDestroyed) showFogPictures(bitmaps, hotspots) }
                return@execute
            }
            // Each choice of modes and of sessions (toy, real or all) keeps its own saved fog, so
            // flipping a switch back is quick.
            val fogFile = "${filter.name.lowercase()}-" + if (predicted) FOG_PREDICTED_CACHE else FOG_CACHE
            val cache = FogPictureCache(File(cacheDir, fogFile))
            OLD_FOG_CACHES.forEach { File(cacheDir, it).delete() } // from earlier versions
            val key = "$installKey;" + all.joinToString(";") { "${it.name}:${signatureOf(it)}" }
            // The points are worked out only if the pictures or the hotspots are not saved.
            var computed: List<FogPoint>? = null
            val points = {
                computed ?: fogPoints(all.map { load(it, predicted) }.map { FogInput(it.drawn.trips, it.labels, it.drawn.stays) })
                    .also { computed = it }
            }
            val images = cache.read(key, fogGrids) ?: run {
                val allPoints = points()
                if (request != fogRequest) return@execute
                fogGrids.mapIndexed { level, grid -> FogRaster.render(grid, allPoints, level) { boundary.insideRanges(it) } }
                    .also { cache.write(key, it) }
            }
            val hotspotCache = TextCache(cacheDir)
            val hotspotFile = "${filter.name.lowercase()}-" + if (predicted) HOTSPOT_PREDICTED_CACHE else HOTSPOT_CACHE
            val hotspots = hotspotCache.read(hotspotFile, key)?.mapNotNull { line ->
                val (latitude, longitude, strength) = line.split(",").mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 3 } ?: return@mapNotNull null
                Hotspot(latitude, longitude, strength)
            } ?: FogPoints.hotspots(points()).also { found ->
                hotspotCache.write(hotspotFile, key, found.map { "${it.latitude},${it.longitude},${it.strength}" })
            }
            val bitmaps = FogLayer.bitmapsOf(images)
            Log.i(TAG, "Fog ready in ${SystemClock.elapsedRealtime() - started} ms (${hotspots.size} hotspot spots)")
            mainThread.post {
                if (request == fogRequest && !isDestroyed) showFogPictures(bitmaps, hotspots)
            }
        }
    }

    private fun showFogPictures(bitmaps: List<List<android.graphics.Bitmap?>>, hotspots: List<Hotspot>) {
        fogLayer?.show(bitmaps)
        hotspotLayer?.show(hotspots)
    }

    private fun fogPoints(inputs: List<FogInput>): List<FogPoint> {
        val inside = boundary.tester()
        return FogPoints.compute(inputs).filter { inside(it.latitude, it.longitude) } // no fog outside the city to clear
    }

    /** A session's trips and stays that [window] shows, by the same rule as the trip lines. */
    private fun inWindow(drawn: DrawnSession, labels: List<LabelSpan>, window: TripWindow): FogInput {
        val clock = drawn.clock ?: return FogInput(emptyList(), labels)
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        val shown = { nanos: Long -> TripTimes.style(clock.wallMs(nanos), now, window, zone) != null }
        return FogInput(
            drawn.trips.filter { shown(it[it.size / 2].timestampNanos) },
            labels,
            drawn.stays.filter { shown(it.startNanos) },
        )
    }

    /** The developer menu of the Fog switch: all trips (the usual fog) or only those shown. */
    private fun showFogMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "Fog shows all trips").apply { isCheckable = true; isChecked = !fogFollowsFilter }
        menu.menu.add(0, 1, 1, "Fog shows only these trips").apply { isCheckable = true; isChecked = fogFollowsFilter }
        menu.menu.setGroupCheckable(0, true, true)
        menu.setOnMenuItemClickListener { item ->
            val follows = item.itemId == 1
            if (follows != fogFollowsFilter) {
                fogFollowsFilter = follows
                if (style != null) {
                    showTrips(fitToPaths = false) // updates the status
                    showFog()
                }
            }
            true
        }
        menu.show()
    }

    /** Changes with every install, so cached fog made by older code is not used. */
    private val installKey: String by lazy {
        packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
    }

    /** One session read and analyzed, ready to draw. Runs on the background thread. */
    private class LoadedSession(
        val drawn: DrawnSession,
        val labels: List<LabelSpan>,
        val points: List<TrackPoint>,
    )

    private fun load(session: File, predicted: Boolean): LoadedSession {
        val signature = signatureOf(session)
        loadedCache[session to predicted]?.let { (cachedSignature, loaded) ->
            if (cachedSignature == signature) return loaded
        }
        return read(session, predicted).also { loadedCache[session to predicted] = signature to it }
    }

    /** The sizes of the files that matter: a session still being recorded grows. */
    private fun signatureOf(session: File): Long =
        listOf("gps.csv", "labels.csv", StoredTrips.TRIPS_FILE, StoredTrips.STAYS_FILE)
            .sumOf { File(session, it).length() }

    private fun read(session: File, predicted: Boolean): LoadedSession {
        val clock = SessionReader.readClock(session)
        if (StoredTrips.isStored(session)) {
            val stored = StoredTrips.read(session)
            return LoadedSession(DrawnSession(stored.trips, stored.stays, clock, stored.labels, session.name), stored.labels, stored.trips.flatten())
        }
        val points = SessionReader.readTrack(session)
        val manual = SessionReader.readLabels(session)
        // Manual labels are the truth where they exist; the classifier fills in sessions
        // without them, and the Predicted switch uses its modes everywhere.
        val labels = if (predicted || manual.isEmpty()) PredictedModes.read(session, TextCache(cacheDir)) else manual
        return LoadedSession(analyze(points, labels, clock, session.name), labels, points)
    }

    // Each session is analyzed on its own, then all are drawn together; a stay never spans two
    // sessions.
    private fun analyze(points: List<TrackPoint>, labels: List<LabelSpan>, clock: SessionClock?, name: String): DrawnSession {
        val stays = addEndStops(points, StayPointDetector.detect(points, labels), labels)
        return DrawnSession(splitIntoTrips(points, stays), stays, clock, labels, name)
    }

    /** Moves the view so the whole path is visible. */
    private fun showOnScreen(points: List<TrackPoint>) {
        val currentMap = map ?: return
        if (points.isEmpty()) return
        val north = points.maxOf { it.latitude }
        val south = points.minOf { it.latitude }
        val east = points.maxOf { it.longitude }
        val west = points.minOf { it.longitude }
        val update = if (maxOf(north - south, east - west) < SMALL_AREA_DEGREES) {
            // A path this small would zoom in too far, so use a fixed street-level zoom.
            val center = LatLng((north + south) / 2, (east + west) / 2)
            CameraUpdateFactory.newLatLngZoom(center, STREET_ZOOM)
        } else {
            val bounds = LatLngBounds.from(north, east, south, west)
            CameraUpdateFactory.newLatLngBounds(bounds, EDGE_PADDING_PX)
        }
        currentMap.moveCamera(update)
        applyViewMode() // fitting a path can reset the tilt
    }

    private fun applyViewMode() {
        showViewButtonText()
        val currentMap = map ?: return
        val currentStyle = style ?: return
        ViewMode.apply(currentMap, currentStyle, is3d)
    }

    /** Shows or hides the trip lines and the fog, as the switches say. */
    private fun applyLayerSwitches() {
        sessionLayers?.setVisible(tripsSwitch.isChecked)
        fogLayer?.setVisible(fogSwitch.isChecked)
        hotspotLayer?.setVisible(fogSwitch.isChecked)
        showPlacesIfWanted()
    }

    private fun applyAreaLimit() {
        val currentMap = map ?: return
        areaLimit.apply(currentMap)
        applyViewMode() // moving to the whole area can reset the tilt
    }

    /** The button names the view it switches to. */
    private fun showViewButtonText() {
        viewButton.text = if (is3d) "2D" else "3D"
    }

    private fun showLocationDot() {
        val currentMap = map ?: return
        val currentStyle = style ?: return
        myLocation.showDot(currentMap, currentStyle)
    }

    private fun centerOnStartIfReady() {
        if (!centerOnStart || style == null || !myLocation.hasPermission()) return
        centerOnStart = false
        goToMyLocation()
    }

    private fun goToMyLocation() {
        if (!myLocation.hasPermission()) {
            permissionRequest.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                )
            )
            return
        }
        showLocationDot()
        myLocation.find { position ->
            if (isDestroyed) return@find
            when {
                position == null ->
                    statusText.text = "Current location is not available. Is Location turned on?"
                !boundary.contains(position.latitude, position.longitude) ->
                    statusText.text = "You are outside Philadelphia, which is all the map shows."
                else ->
                    map?.animateCamera(CameraUpdateFactory.newLatLngZoom(position, STREET_ZOOM))
            }
        }
    }

    // The map view needs to hear about each stage of the screen's life.
    override fun onStart() {
        super.onStart()
        mapView.onStart()
        refreshSessions() // a session may have been recorded since the screen was last seen
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        showLocationDot() // permission may have been granted on the logging screen
    }

    override fun onPause() {
        mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
        outState.putBoolean(STATE_3D, is3d)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        background.shutdownNow()
        fogThread.shutdownNow()
        mapView.onDestroy()
        super.onDestroy()
    }

    private companion object {
        const val STATE_3D = "is_3d"
        const val AREA_FILE = "areas/philadelphia.geojson"
        const val PREF_SPAN = "time_span"
        const val PREF_FOG_FOLLOWS_FILTER = "fog_follows_filter"
        const val PREF_FILTER = "session_filter"
        const val SMALL_AREA_DEGREES = 0.002 // roughly 200 m
        const val STREET_ZOOM = 16.0
        const val EDGE_PADDING_PX = 80
        const val TAG = "MapActivity"
        const val FOG_CACHE = "fog-pictures.bin"
        const val FOG_PREDICTED_CACHE = "fog-pictures-predicted.bin"
        const val HOTSPOT_CACHE = "hotspots.txt"
        const val HOTSPOT_PREDICTED_CACHE = "hotspots-predicted.txt"
        val OLD_FOG_CACHES = listOf(
            "fog.json", "fog-predicted.json", "fog-texture.json", "fog-points.csv",
            "fog-pictures.bin", "fog-pictures-predicted.bin", // before the session filter
        )
        /** Fog picture beyond the city's rectangle, so its edge is never cut off at a pixel. */
        const val FOG_MARGIN_M = 100.0
        const val PIN_DP = 40
        /** How far from a pin a tap may land and still open it. */
        const val PIN_TAP_DP = 16f
        /** How close the map zooms in on a stop opened from the journal. */
        const val JOURNAL_ZOOM = 16.5
        private const val EARTH_CIRCUMFERENCE_M = 40_075_017.0
    }
}
