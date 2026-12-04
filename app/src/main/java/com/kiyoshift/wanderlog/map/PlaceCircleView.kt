package com.kiyoshift.wanderlog.map

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.kiyoshift.wanderlog.analysis.Geo
import com.kiyoshift.wanderlog.data.Place
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The circle of the place being edited, drawn on a see-through view over the map instead of
 * as a map layer. Changing a map layer's shapes makes the map reprocess them on another
 * thread, which on this phone takes longer than a frame, so dragging the edge looked choppy.
 * This view redraws within the frame. It looks like PlaceLayers' circles.
 *
 * It takes no touches: they pass through to the map below.
 */
class PlaceCircleView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var map: MapLibreMap? = null

    /** The place whose circle is drawn, or null for none. */
    var place: Place? = null
        set(value) {
            field = value
            invalidate() // asks Android to call onDraw again before the next frame
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb((0.35 * 255).toInt(), 136, 136, 136) // Color.GRAY at 35%
    }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.rgb(70, 70, 70)
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val path = Path()

    /** Follows [map]: redraws whenever the camera moves. */
    fun attach(map: MapLibreMap) {
        this.map = map
        map.addOnCameraMoveListener { if (place != null) invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val shown = place ?: return
        val projection = map?.projection ?: return
        // Each point of the circle is placed on screen by the map, so it stays right when the
        // map is tilted (3D), where a circle on the ground looks like an oval.
        val north = shown.radiusM / Geo.METERS_PER_DEGREE
        val east = north / cos(shown.latitude * PI / 180)
        path.reset()
        for (i in 0 until SIDES) {
            val angle = 2 * PI * i / SIDES
            val screen = projection.toScreenLocation(
                LatLng(shown.latitude + north * cos(angle), shown.longitude + east * sin(angle))
            )
            if (i == 0) path.moveTo(screen.x, screen.y) else path.lineTo(screen.x, screen.y)
        }
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawPath(path, outline)
    }

    private companion object {
        const val SIDES = 64
    }
}
