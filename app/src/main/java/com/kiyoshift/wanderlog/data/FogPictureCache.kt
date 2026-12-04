package com.kiyoshift.wanderlog.data

import com.kiyoshift.wanderlog.analysis.FogGrid
import com.kiyoshift.wanderlog.analysis.FogImage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The finished fog pictures, kept in a file between launches under a key that says what they
 * were made from (the key holds the install time and every session's name and file sizes). Reading them back takes a fraction of a second; drawing
 * them takes about 2 s on the phone. Stored raw (4 bytes per pixel, about 21 MB for all
 * levels), because compressing and decompressing would cost about as long as drawing.
 * No Android imports, so it can be unit tested on the PC.
 */
class FogPictureCache(private val file: File) {

    /** The pictures for [grids], or null if the file is missing, made from another key, or broken. */
    fun read(key: String, grids: List<FogGrid>): List<FogImage>? = try {
        DataInputStream(file.inputStream().buffered(BUFFER_BYTES)).use { input ->
            // The key is stored as length and bytes: writeUTF stops at 64 KB, and the key grows
            // with every session.
            val keyBytes = ByteArray(input.readInt().takeIf { it in 0..MAX_KEY_BYTES } ?: return null)
            input.readFully(keyBytes)
            if (String(keyBytes, Charsets.UTF_8) != key || input.readInt() != grids.size) return null
            grids.mapIndexed { level, grid ->
                if (input.readInt() != grid.width || input.readInt() != grid.height) return null
                val bytes = ByteArray(grid.width * grid.height * 4)
                input.readFully(bytes)
                val pixels = IntArray(grid.width * grid.height)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
                FogImage(grid, pixels, level)
            }.also { if (input.readInt() != END) return null } // a file cut off while written
        }
    } catch (e: IOException) {
        null
    }

    fun write(key: String, images: List<FogImage>) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        DataOutputStream(temp.outputStream().buffered(BUFFER_BYTES)).use { out ->
            val keyBytes = key.toByteArray(Charsets.UTF_8)
            out.writeInt(keyBytes.size)
            out.write(keyBytes)
            out.writeInt(images.size)
            for (image in images) {
                out.writeInt(image.grid.width)
                out.writeInt(image.grid.height)
                val bytes = ByteBuffer.allocate(image.pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asIntBuffer().put(image.pixels)
                out.write(bytes.array())
            }
            out.writeInt(END)
        }
        temp.renameTo(file)
    }

    private companion object {
        const val END = 0x464F4721 // "FOG!"
        const val BUFFER_BYTES = 1 shl 20
        const val MAX_KEY_BYTES = 1 shl 24
    }
}
