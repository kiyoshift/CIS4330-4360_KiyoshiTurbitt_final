package com.kiyoshift.wanderlog.analysis

/**
 * One diary note about a stop: where you went and what you did. [createdMs] also identifies
 * it. The stop is kept as its session's folder name, its start and end time and its center,
 * as it was when the note was written. No Android imports.
 */
data class JournalEntry(
    val createdMs: Long,
    val session: String,
    val stopStartMs: Long,
    val stopEndMs: Long,
    val latitude: Double,
    val longitude: Double,
    val text: String,
)

/** Which stop each journal entry belongs to. No Android imports, so it can be unit tested. */
object JournalStops {

    // Stops are recomputed on every load and shift a little with the Predicted switch, so an
    // entry is matched by time within its session: to the stop that overlaps its span the most.

    /** The stop an entry belongs to, or null if no stop of its session overlaps its time. */
    fun stopOf(entry: JournalEntry, stops: List<DatedStay>): DatedStay? =
        stops.filter { it.session == entry.session }
            .map { it to overlapMs(it, entry) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first

    /** The entries of each stop that has any, oldest written first. */
    fun byStop(entries: List<JournalEntry>, stops: List<DatedStay>): Map<DatedStay, List<JournalEntry>> {
        val bySession = stops.groupBy { it.session }
        return entries.sortedBy { it.createdMs }
            .mapNotNull { entry -> stopOf(entry, bySession[entry.session].orEmpty())?.let { it to entry } }
            .groupBy({ it.first }, { it.second })
    }

    private fun overlapMs(stop: DatedStay, entry: JournalEntry): Long =
        minOf(stop.endMs, entry.stopEndMs) - maxOf(stop.startMs, entry.stopStartMs)
}
