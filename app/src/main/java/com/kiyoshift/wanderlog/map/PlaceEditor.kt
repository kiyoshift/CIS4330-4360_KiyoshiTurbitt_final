package com.kiyoshift.wanderlog.map

import android.app.Activity
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.kiyoshift.wanderlog.data.Place
import com.kiyoshift.wanderlog.data.PlacesFile
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Adding and changing places by touch. Hold a finger on the map: a pin appears under it and
 * follows the finger. Let go: the pin stays and asks for a name. Then a circle shows the
 * radius; drag its edge to change it, drag the pin (or hold it briefly) to move it, Rename
 * to change the name, and press Done to save (or Cancel, or Delete). Holding a saved place's pin opens the same editing for it
 * (a tap shows its info instead; see PlaceInfo).
 *
 * It watches the map's touches before the map does: it lets them through unless it is
 * dragging the pin or the circle's edge, so the map still pans and zooms normally.
 */
class PlaceEditor(
    private val activity: Activity,
    private val mapView: MapView,
    private val map: MapLibreMap,
    private val dragPin: ImageView,
    /** Draws the edited place's circle; redrawing it is fast, unlike [draw]. */
    private val circle: PlaceCircleView,
    private val editBar: View,
    private val editText: TextView,
    /**
     * Redraws the places, with the place being edited if there is one; its pin is left out
     * while it is lifted and follows the finger.
     */
    private val draw: (editing: Place?, pinShown: Boolean) -> Unit,
    /** Saves a new place, or replaces the saved place with the same createdMs. */
    private val save: (Place) -> Unit,
    /** Removes the saved place with this createdMs, if there is one. */
    private val remove: (Place) -> Unit,
    /** The saved place whose pin is at a screen position, if any. */
    private val findPlace: (x: Float, y: Float) -> Place?,
) {
    private enum class State { IDLE, WAITING, DRAGGING_PIN, NAMING, EDITING, RESIZING }

    private var state = State.IDLE
    private var editing: Place? = null
    /** True while a saved or named place's pin is lifted to move it, not dropped for a new one. */
    private var moving = false
    private var downX = 0f
    private var downY = 0f

    private val density = activity.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())
    private val startDrag = Runnable { onLongPress() }
    private val startMove = Runnable { moving = true; beginPinDrag() }

    /** Pass every touch on the map here; true means it was used and the map ignores it. */
    fun onTouch(event: MotionEvent): Boolean = when (state) {
        State.IDLE, State.WAITING -> watchForLongPress(event)
        State.DRAGGING_PIN -> dragPin(event)
        State.EDITING, State.RESIZING -> resize(event)
        State.NAMING -> true
    }

    /** True when nothing is being added or edited. */
    val isIdle: Boolean get() = state == State.IDLE

    /** A long press on a saved place's pin edits that place; anywhere else it adds one. */
    private fun onLongPress() {
        val place = findPlace(downX, downY) ?: return beginPinDrag()
        mapView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        cancelMapTouch()
        startEditing(place)
    }

    /** The map saw the finger go down; tell it the touch is over so it does not pan. */
    private fun cancelMapTouch() {
        val now = android.os.SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0).also {
            mapView.onTouchEvent(it)
            it.recycle()
        }
    }

    fun done() {
        val place = editing ?: return
        save(place)
        finish()
    }

    fun cancel() {
        finish()
        draw(null, true)
    }

    /** Asks for a new name, filled in with the current one; the place stays in editing. */
    fun rename() {
        val place = editing ?: return
        if (state != State.EDITING) return
        state = State.NAMING
        askName(place, title = "Rename this place", button = "OK") { named ->
            state = State.EDITING
            editing = named
            draw(named, true)
            showRadius(named)
        }
    }

    /** Asks first; then removes the place, or just drops it if it was never saved. */
    fun delete() {
        val place = editing ?: return
        AlertDialog.Builder(activity)
            .setMessage("Delete \"${place.name}\"?")
            .setPositiveButton("Delete") { _, _ ->
                finish()
                remove(place)
                draw(null, true)
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun watchForLongPress(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                state = State.WAITING
                handler.postDelayed(startDrag, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(event.x - downX, event.y - downY) > touchSlop) stopWaiting()
            // A second finger (pinch zoom), lifting the finger or a cancel: not a long press.
            else -> stopWaiting()
        }
        return false
    }

    private fun stopWaiting() {
        handler.removeCallbacks(startDrag)
        state = State.IDLE
    }

    private fun beginPinDrag() {
        holdingPin = false
        state = State.DRAGGING_PIN
        // A place being moved hides its pin on the map while the lifted one follows the finger.
        if (moving) draw(editing, false)
        mapView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        cancelMapTouch()
        dragPin.visibility = View.VISIBLE
        // Larger while it floats; it shrinks back when dropped.
        dragPin.scaleX = FLOAT_SCALE
        dragPin.scaleY = FLOAT_SCALE
        movePin(downX, downY)
    }

    private fun dragPin(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                movePin(event.x, event.y)
                // A place being moved keeps its circle, which follows the pin.
                if (moving) circle.place = editing?.let { movedTo(it, event.x, event.y) }
            }
            MotionEvent.ACTION_UP -> if (moving) endMove(event.x, event.y) else dropPin(event.x, event.y)
            MotionEvent.ACTION_CANCEL -> {
                dragPin.visibility = View.INVISIBLE
                if (moving) {
                    moving = false
                    state = State.EDITING
                    circle.place = editing
                    draw(editing, true)
                } else {
                    state = State.IDLE
                }
            }
        }
        return true
    }

    /** [place] with its center where the lifted pin's tip is, for a finger at x, y. */
    private fun movedTo(place: Place, fingerX: Float, fingerY: Float): Place {
        val tip = map.projection.fromScreenLocation(PointF(fingerX, fingerY - LIFT_DP * density))
        return place.copy(latitude = tip.latitude, longitude = tip.longitude)
    }

    private fun endMove(fingerX: Float, fingerY: Float) {
        dragPin.visibility = View.INVISIBLE
        moving = false
        val moved = movedTo(editing ?: return, fingerX, fingerY)
        editing = moved
        state = State.EDITING
        circle.place = moved
        draw(moved, true)
    }

    /** Puts the pin's tip a little above the finger, so the finger does not hide it. */
    private fun movePin(fingerX: Float, fingerY: Float) {
        dragPin.pivotX = dragPin.width / 2f
        dragPin.pivotY = dragPin.height.toFloat()
        dragPin.translationX = fingerX - dragPin.width / 2f
        dragPin.translationY = fingerY - LIFT_DP * density - dragPin.height
    }

    private fun dropPin(fingerX: Float, fingerY: Float) {
        dragPin.visibility = View.INVISIBLE
        val tip = map.projection.fromScreenLocation(PointF(fingerX, fingerY - LIFT_DP * density))
        val place = Place(
            createdMs = System.currentTimeMillis(),
            name = "",
            latitude = tip.latitude,
            longitude = tip.longitude,
            radiusM = PlacesFile.DEFAULT_RADIUS_M,
        )
        editing = place
        draw(place, true)
        circle.place = place
        state = State.NAMING
        askName(place)
    }

    /**
     * Asks for [place]'s name, then passes the named place to [named]. For a new place
     * (no name yet) Cancel drops it; when renaming, Cancel keeps the old name.
     */
    private fun askName(
        place: Place,
        title: String = "Name this place",
        button: String = "Next",
        named: (Place) -> Unit = { startEditing(it) },
    ) {
        val renaming = place.name.isNotEmpty()
        val input = EditText(activity).apply {
            hint = "Name"
            isSingleLine = true
            setText(place.name)
            setSelection(text.length)
        }
        val keep = { if (renaming) state = State.EDITING else cancel() }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(input)
            .setPositiveButton(button) { _, _ ->
                val name = PlacesFile.cleanName(input.text.toString()).ifEmpty { if (renaming) place.name else "Unnamed place" }
                named(place.copy(name = name))
            }
            .setNegativeButton("Cancel") { _, _ -> keep() }
            .setOnCancelListener { keep() }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun startEditing(place: Place) {
        editing = place
        state = State.EDITING
        draw(place, true)
        circle.place = place
        editBar.visibility = View.VISIBLE
        showRadius(place)
    }

    /**
     * While editing, holding the pin lifts it to move the place, and a touch near the
     * circle's edge drags the edge; other touches reach the map.
     */
    private fun resize(event: MotionEvent): Boolean {
        val place = editing ?: return false
        if (state == State.EDITING && watchPinHold(event, place)) return true
        val center = LatLng(place.latitude, place.longitude)
        val finger = map.projection.fromScreenLocation(PointF(event.x, event.y))
        val distance = center.distanceTo(finger)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val tolerance = EDGE_TOUCH_DP * density *
                    map.projection.getMetersPerPixelAtLatitude(place.latitude)
                if (abs(distance - place.radiusM) > tolerance) return false
                state = State.RESIZING
            }
            MotionEvent.ACTION_MOVE -> {
                if (state != State.RESIZING) return false
                val radius = distance.coerceIn(PlacesFile.MIN_RADIUS_M, PlacesFile.MAX_RADIUS_M)
                val resized = place.copy(radiusM = radius)
                editing = resized
                // Only the overlay is redrawn while dragging; the map layers update once at the end.
                circle.place = resized
                showRadius(resized)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (state != State.RESIZING) return false
                state = State.EDITING
            }
            else -> return state == State.RESIZING
        }
        return true
    }

    private var holdingPin = false

    /**
     * True if the touch is on the pin: dragging from there lifts the pin at once, and so does
     * holding it still for a moment ([HOLD_MS], shorter than a long press); lifting the finger
     * first gives up.
     */
    private fun watchPinHold(event: MotionEvent, place: Place): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!onPin(event.x, event.y, place)) return false
                downX = event.x
                downY = event.y
                holdingPin = true
                handler.postDelayed(startMove, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!holdingPin) return false
                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                    stopHolding()
                    startMove.run()
                    dragPin(event)
                }
            }
            else -> {
                if (!holdingPin) return false
                stopHolding()
            }
        }
        return true
    }

    private fun stopHolding() {
        handler.removeCallbacks(startMove)
        holdingPin = false
    }

    /** The pin image stands on the center: PIN_DP tall, with its tip at the bottom middle. */
    private fun onPin(x: Float, y: Float, place: Place): Boolean {
        val tip = map.projection.toScreenLocation(LatLng(place.latitude, place.longitude))
        val halfWidth = PIN_TOUCH_DP / 2 * density
        return abs(x - tip.x) <= halfWidth && y <= tip.y + halfWidth / 2 && y >= tip.y - PIN_TOUCH_DP * density
    }

    private fun showRadius(place: Place) {
        editText.text = "${place.name}: ${place.radiusM.roundToInt()} m. Drag the circle's edge " +
            "to resize; drag the pin to move it."
    }

    private fun finish() {
        stopHolding()
        moving = false
        editing = null
        circle.place = null
        state = State.IDLE
        editBar.visibility = View.GONE
    }

    private companion object {
        /** How far above the finger the pin's tip floats while dragged. */
        const val LIFT_DP = 16f
        const val FLOAT_SCALE = 1.25f
        /** How close to the circle's edge a touch must land to drag it. */
        const val EDGE_TOUCH_DP = 28f
        /** The size of the area on the pin that a hold lifts. */
        const val PIN_TOUCH_DP = 40f
        /** How long a still finger on the pin waits before lifting it. */
        const val HOLD_MS = 150L
    }
}
