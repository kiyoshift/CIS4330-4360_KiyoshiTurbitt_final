package com.kiyoshift.wanderlog.logging

import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owns the files of one logging session. Creating it makes the session folder, meta.json
 * and the CSV files. [baseDir] is the app's external files dir.
 *
 * Not thread-safe: after construction, call it from one thread only.
 */
class SessionWriter(baseDir: File, private val meta: SessionMeta) {

    val sessionDir: File = createFolder(baseDir, meta.startWallClockMs)

    /** One open writer per CSV file. Rows collect in memory until flushed. */
    private val openFiles = mutableMapOf<CsvFile, BufferedWriter>()

    init {
        writeMeta(end = null)
        for (file in CsvFile.entries) {
            val writer = File(sessionDir, file.fileName).bufferedWriter()
            openFiles[file] = writer
            writer.appendLine(file.header)
        }
        flush()
    }

    // Rows are buffered and flushed every few seconds (labels at once). A killed app can lose
    // the last 5 s; only close() adds clean_stop to meta.json.

    /** Adds one row. Does nothing after [close]. */
    fun append(file: CsvFile, row: String) {
        openFiles[file]?.appendLine(row)
    }

    /** Pushes buffered rows out to storage. */
    fun flush() {
        for (writer in openFiles.values) writer.flush()
    }

    /** Closes the CSV files, then marks meta.json as cleanly stopped. */
    fun close(end: SessionEnd) {
        for (writer in openFiles.values) writer.close()
        openFiles.clear()
        writeMeta(end)
    }

    /** Writes a temporary file and renames it, so meta.json is never left half written. */
    private fun writeMeta(end: SessionEnd?) {
        val temporary = File(sessionDir, "meta.json.tmp")
        temporary.writeText(meta.toJson(end).toString(2))
        if (!temporary.renameTo(File(sessionDir, "meta.json"))) {
            throw IOException("Could not save meta.json in $sessionDir")
        }
    }

    private fun createFolder(baseDir: File, startWallClockMs: Long): File {
        val folderName = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(Date(startWallClockMs))
        val folder = File(File(baseDir, LoggingConfig.SESSIONS_DIR), folderName)
        // mkdirs() is also false if the folder exists, so old data is never overwritten.
        if (!folder.mkdirs()) {
            throw IOException("Could not create new folder $folder")
        }
        return folder
    }
}
