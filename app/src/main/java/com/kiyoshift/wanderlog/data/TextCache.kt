package com.kiyoshift.wanderlog.data

import java.io.File

/**
 * Lines of text kept between launches, each file under a key that says what they were made
 * from. Reading gives them back only if the key still matches; anything else (no file, an
 * old key, a broken file) gives null, and the caller makes them again. No Android imports,
 * so it can be unit tested on the PC. Lines must not contain line breaks.
 */
class TextCache(private val dir: File) {

    fun read(name: String, key: String): List<String>? {
        val lines = try {
            File(dir, name).readLines()
        } catch (e: java.io.IOException) {
            return null
        }
        if (lines.firstOrNull() != key || lines.size < 2) return null
        // The last line is an end mark, so a file cut off while being written is not used.
        if (lines.last() != END) return null
        return lines.subList(1, lines.size - 1)
    }

    fun write(name: String, key: String, lines: List<String>) {
        dir.mkdirs()
        val temp = File(dir, "$name.tmp")
        temp.bufferedWriter().use { out ->
            (listOf(key) + lines + END).forEach { out.write(it); out.write("\n") }
        }
        temp.renameTo(File(dir, name))
    }

    private companion object {
        const val END = "end"
    }
}
