package com.kiyoshift.wanderlog.data

import java.io.File

/**
 * A developer switch (long press on the Trips switch): which sessions the map uses.
 * Toy sessions are made on the PC by a script and copied onto the phone for demos; their
 * folders start with [TOY_PREFIX]. No Android imports.
 *
 * The filter applies to the session list itself; places are judged by their visits (see
 * PlaceVisits.shownWith).
 */
enum class SessionFilter(val title: String) {
    ALL("All data"),
    TOY_ONLY("Only toy data"),
    REAL_ONLY("Only real data");

    fun shows(session: File): Boolean {
        val toy = session.name.startsWith(TOY_PREFIX)
        return when (this) {
            ALL -> true
            TOY_ONLY -> toy
            REAL_ONLY -> !toy
        }
    }

    fun apply(sessions: List<File>): List<File> = sessions.filter { shows(it) }

    companion object {
        const val TOY_PREFIX = "toy_"
    }
}
