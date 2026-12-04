package com.kiyoshift.wanderlog.analysis

import com.kiyoshift.wanderlog.data.Place

/**
 * A stay with wall-clock times, ready to be matched to places and journal entries. [session]
 * is the name of its session's folder (empty where it does not matter).
 */
data class DatedStay(
    val latitude: Double,
    val longitude: Double,
    val startMs: Long,
    val endMs: Long,
    val session: String = "",
)

/** One visit to a place: a stay whose center was inside the place's circle. */
data class Visit(val startMs: Long, val endMs: Long)

/** Which stays visited which named place. No Android imports, so it can be unit tested on the PC. */
object PlaceVisits {

    // A stay is a visit to every place whose circle contains the stay's center.

    /** The visits to each place, by the place's createdMs, newest first. */
    fun find(places: List<Place>, stays: List<DatedStay>): Map<Long, List<Visit>> =
        places.associate { place ->
            place.createdMs to stays
                .filter { contains(place, it.latitude, it.longitude) }
                .sortedByDescending { it.startMs }
                .map { Visit(it.startMs, it.endMs) }
        }

    // Places do not record which data they were named for, so a place visited only in the
    // hidden sessions ([otherStays]) is hidden; one visited in shown sessions, or never, shows.
    /** The places to show when only some sessions are shown (the developer data filter). */
    fun shownWith(places: List<Place>, shownStays: List<DatedStay>, otherStays: List<DatedStay>): List<Place> {
        if (otherStays.isEmpty()) return places
        val shown = find(places, shownStays)
        val other = find(places, otherStays)
        return places.filter { other[it.createdMs].isNullOrEmpty() || !shown[it.createdMs].isNullOrEmpty() }
    }

    /** Whether a position lies inside [place]'s circle. */
    fun contains(place: Place, latitude: Double, longitude: Double): Boolean =
        Geo.metersBetween(place.latitude, place.longitude, latitude, longitude) <= place.radiusM

}
