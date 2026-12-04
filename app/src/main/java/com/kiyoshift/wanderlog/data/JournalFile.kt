package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.analysis.JournalEntry
import java.io.File

/**
 * Reads and writes the journal (journal.csv, next to places.csv, so it is copied off over USB
 * with the sessions and never leaves the phone otherwise). No Android imports.
 *
 * Layout: `schema_version,created_ms,session,stop_start_ms,stop_end_ms,latitude,longitude,text`.
 * The text comes last and the row is split into at most eight pieces, so it may contain
 * commas; line breaks are written as `\n` and backslashes as `\\`, so each entry is one row.
 */
object JournalFile {
    const val FILE_NAME = "journal.csv"
    const val SCHEMA_VERSION = 1
    private const val HEADER = "schema_version,created_ms,session,stop_start_ms,stop_end_ms,latitude,longitude,text"

    /** The entries, in file order. Unreadable rows are skipped. */
    fun read(file: File): List<JournalEntry> {
        if (!file.isFile) return emptyList()
        return file.readLines().drop(1).mapNotNull { line ->
            val parts = line.trimEnd('\r').split(',', limit = 8)
            if (parts.size != 8) return@mapNotNull null
            JournalEntry(
                createdMs = parts[1].toLongOrNull() ?: return@mapNotNull null,
                session = parts[2],
                stopStartMs = parts[3].toLongOrNull() ?: return@mapNotNull null,
                stopEndMs = parts[4].toLongOrNull() ?: return@mapNotNull null,
                latitude = parts[5].toDoubleOrNull() ?: return@mapNotNull null,
                longitude = parts[6].toDoubleOrNull() ?: return@mapNotNull null,
                text = unescape(parts[7]),
            )
        }
    }

    /** Replaces the file with [entries], through a temporary file like PlacesFile. */
    fun write(file: File, entries: List<JournalEntry>) {
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        temporary.writeText(
            (listOf(HEADER) + entries.map { entry ->
                listOf(
                    SCHEMA_VERSION, entry.createdMs, entry.session, entry.stopStartMs, entry.stopEndMs,
                    entry.latitude, entry.longitude, escape(entry.text.trim()),
                ).joinToString(",")
            }).joinToString("\n", postfix = "\n"),
        )
        if (!temporary.renameTo(file)) {
            file.delete()
            temporary.renameTo(file)
        }
    }

    private fun escape(text: String): String =
        text.replace("\\", "\\\\").replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\\n")

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' &&i + 1 < text.length) {
                out.append(if (text[i + 1] == 'n') '\n' else text[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
