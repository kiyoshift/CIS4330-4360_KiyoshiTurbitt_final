package com.kiyoshift.wanderlog.data

import java.io.File

/** A place you named yourself: a circle on the map. [createdMs] also identifies it. */
data class Place(
    val createdMs: Long,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusM: Double,
)

/**
 * Reads and writes the saved places (places.csv, next to the sessions folder, so it is copied
 * off over USB with them and never leaves the phone otherwise). No Android imports.
 *
 * Layout: `schema_version,created_ms,latitude,longitude,radius_m,name`. The name comes last
 * and the row is split into at most six pieces, so a name may contain commas.
 */
object PlacesFile {
    const val FILE_NAME = "places.csv"
    const val SCHEMA_VERSION = 1
    private const val HEADER = "schema_version,created_ms,latitude,longitude,radius_m,name"

    /** A new place's radius, and the smallest and largest a circle can be dragged to. */
    const val DEFAULT_RADIUS_M = 30.0
    const val MIN_RADIUS_M = 10.0
    const val MAX_RADIUS_M = 300.0

    /** The saved places, oldest first. Unreadable rows are skipped. */
    fun read(file: File): List<Place> {
        if (!file.isFile) return emptyList()
        return file.readLines().drop(1).mapNotNull { line ->
            val parts = line.trimEnd('\r').split(',', limit = 6)
            if (parts.size != 6) return@mapNotNull null
            Place(
                createdMs = parts[1].toLongOrNull() ?: return@mapNotNull null,
                latitude = parts[2].toDoubleOrNull() ?: return@mapNotNull null,
                longitude = parts[3].toDoubleOrNull() ?: return@mapNotNull null,
                radiusM = parts[4].toDoubleOrNull() ?: return@mapNotNull null,
                name = parts[5],
            )
        }
    }

    /** Replaces the file with [places]. Written to a temporary file first, so a crash midway
     * leaves the old list intact. */
    fun write(file: File, places: List<Place>) {
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        temporary.writeText(
            (listOf(HEADER) + places.map { place ->
                listOf(
                    SCHEMA_VERSION, place.createdMs, place.latitude, place.longitude,
                    place.radiusM, cleanName(place.name),
                ).joinToString(",")
            }).joinToString("\n", postfix = "\n"),
        )
        if (!temporary.renameTo(file)) {
            file.delete()
            temporary.renameTo(file)
        }
    }

    /** A name on one line, with surrounding spaces removed. */
    fun cleanName(name: String): String = name.replace(Regex("[\\r\\n]+"), " ").trim()
}
