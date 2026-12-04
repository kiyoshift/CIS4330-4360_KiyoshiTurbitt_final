package com.kiyoshift.wanderlog.map

import android.graphics.Bitmap
import com.kiyoshift.wanderlog.analysis.FogGrid
import com.kiyoshift.wanderlog.analysis.FogImage
import com.kiyoshift.wanderlog.analysis.FogRaster
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.ImageSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min

/**
 * The fog of war on the map: the pictures drawn by FogRaster on a background thread, one per
 * level of detail ([grids], sharpest first), laid over the city.
 *
 * The map only stretches the finished pictures while zooming, so the fog cannot flicker. Each
 * level is shown over its own zoom range and fades into the next over half a zoom level.
 *
 * Each picture is cut into tile-sized pieces ([FogRaster.PIECE_PX] pixels): cheap graphics
 * chips address a picture's pixels with 16-bit numbers, and one large picture jittered
 * against the streets while panning.
 *
 * Add it after the style's own layers (so names are fogged too) and before the paths.
 */
class FogLayer(style: Style, private val grids: List<FogGrid>) {

    private class Piece(val source: ImageSource, val layer: RasterLayer, val column: Int, val row: Int)

    /** The pieces of each level, in the same order as [grids]. */
    private val pieces: List<List<Piece>>
    private var visible = true
    /** Pieces that are fully transparent are hidden, so the map does not draw them. */
    private val empty = HashSet<RasterLayer>()

    init {
        // The zoom at which level 0's band is BAND_SIGMA_PX pixels wide; each coarser level
        // takes over one zoom further out, where its band (twice as wide) is that wide.
        val latitude = (grids[0].north + grids[0].south) / 2
        val metersPerPixelAtZoom0 = EARTH_CIRCUMFERENCE_M * cos(latitude * PI / 180) / TILE_PX
        val sharpFrom = ln(metersPerPixelAtZoom0 * BAND_SIGMA_PX / FogRaster.BAND_SIGMA_M) / ln(2.0)
        pieces = grids.mapIndexed { level, grid ->
            val fadeIn = if (level < grids.size - 1) sharpFrom - level else null
            val fadeOut = if (level > 0) sharpFrom - level + 1 else null
            val list = ArrayList<Piece>()
            for (row in 0 until grid.height step PIECE_PX) {
                for (column in 0 until grid.width step PIECE_PX) {
                    val id = "fog-$level-$column-$row"
                    val bottom = min(row + PIECE_PX, grid.height)
                    val right = min(column + PIECE_PX, grid.width)
                    val source = ImageSource(
                        id,
                        LatLngQuad(
                            LatLng(grid.latitudeAt(row.toDouble()), grid.longitudeAt(column.toDouble())),
                            LatLng(grid.latitudeAt(row.toDouble()), grid.longitudeAt(right.toDouble())),
                            LatLng(grid.latitudeAt(bottom.toDouble()), grid.longitudeAt(right.toDouble())),
                            LatLng(grid.latitudeAt(bottom.toDouble()), grid.longitudeAt(column.toDouble())),
                        ),
                        // A source needs a picture from the start: an empty one until the fog is ready.
                        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888),
                    )
                    val layer = RasterLayer(id, id).withProperties(
                        // Smooth between pixels when zoomed in, and no fade-in when replaced.
                        PropertyFactory.rasterResampling(Property.RASTER_RESAMPLING_LINEAR),
                        PropertyFactory.rasterFadeDuration(0f),
                        PropertyFactory.rasterOpacity(opacityByZoom(fadeIn, fadeOut)),
                    )
                    fadeIn?.let { layer.minZoom = (it - FADE_ZOOMS / 2).toFloat() }
                    fadeOut?.let { layer.maxZoom = (it + FADE_ZOOMS / 2).toFloat() }
                    style.addSource(source)
                    style.addLayer(layer)
                    list.add(Piece(source, layer, column, row))
                }
            }
            list
        }
    }

    /** Fully shown between [fadeIn] and [fadeOut], fading over FADE_ZOOMS around each. */
    private fun opacityByZoom(fadeIn: Double?, fadeOut: Double?): Expression {
        val half = FADE_ZOOMS / 2
        val stops = ArrayList<Expression.Stop>()
        if (fadeIn != null) {
            stops += Expression.stop(fadeIn - half, 0f)
            stops += Expression.stop(fadeIn + half, 1f)
        }
        if (fadeOut != null) {
            stops += Expression.stop(fadeOut - half, 1f)
            stops += Expression.stop(fadeOut + half, 0f)
        }
        if (stops.isEmpty()) return Expression.literal(1f)
        return Expression.interpolate(Expression.linear(), Expression.zoom(), *stops.toTypedArray())
    }

    /** Shows the pictures made by [bitmapsOf]. Call on the main thread. */
    fun show(bitmaps: List<List<Bitmap?>>) {
        empty.clear()
        for ((level, levelPieces) in pieces.withIndex()) {
            for ((i, piece) in levelPieces.withIndex()) {
                val bitmap = bitmaps[level][i]
                if (bitmap == null) empty.add(piece.layer) else piece.source.setImage(bitmap)
            }
        }
        applyVisibility()
    }

    fun setVisible(visible: Boolean) {
        this.visible = visible
        applyVisibility()
    }

    private fun applyVisibility() {
        for (piece in pieces.flatten()) {
            val shown = visible && piece.layer !in empty
            piece.layer.setProperties(PropertyFactory.visibility(if (shown) Property.VISIBLE else Property.NONE))
        }
    }

    companion object {
        private const val PIECE_PX = FogRaster.PIECE_PX
        /** How wide one walk's band (its spread) is on screen where a level takes over. */
        private const val BAND_SIGMA_PX = 2.0
        /** How many zoom levels one level of detail takes to fade into the next. */
        private const val FADE_ZOOMS = 0.5
        private const val EARTH_CIRCUMFERENCE_M = 40_075_016.7
        private const val TILE_PX = 512.0

        /**
         * The pictures cut into pieces as Android bitmaps, in the order FogLayer made its
         * pieces; null for a piece with no fog at all. Call on the background thread.
         */
        fun bitmapsOf(images: List<FogImage>): List<List<Bitmap?>> = images.map { image ->
            val grid = image.grid
            val list = ArrayList<Bitmap?>()
            for (row in 0 until grid.height step PIECE_PX) {
                for (column in 0 until grid.width step PIECE_PX) {
                    val width = min(PIECE_PX, grid.width - column)
                    val height = min(PIECE_PX, grid.height - row)
                    val offset = row * grid.width + column
                    val anyFog = (0 until height).any { y ->
                        (0 until width).any { x -> image.pixels[offset + y * grid.width + x] != 0 }
                    }
                    list.add(
                        if (!anyFog) null
                        else Bitmap.createBitmap(image.pixels, offset, grid.width, width, height, Bitmap.Config.ARGB_8888)
                    )
                }
            }
            list
        }
    }
}
