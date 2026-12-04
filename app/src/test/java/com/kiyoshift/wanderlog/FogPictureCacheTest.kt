package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.FogGrid
import com.kiyoshift.wanderlog.analysis.FogImage
import com.kiyoshift.wanderlog.data.FogPictureCache
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FogPictureCacheTest {
    private val grids = listOf(FogGrid.fitting(39.98, -75.2, 40.0, -75.18, 64), FogGrid.fitting(39.98, -75.2, 40.0, -75.18, 32))
    private val images = grids.mapIndexed { level, grid ->
        FogImage(grid, IntArray(grid.width * grid.height) { it * 31 + level - 7 }, level)
    }

    @Test
    fun givesBackWhatWasWrittenUnderTheSameKeyOnly() {
        val file = File(Files.createTempDirectory("fog").toFile(), "fog.bin")
        val cache = FogPictureCache(file)
        cache.write("key-1", images)
        val read = cache.read("key-1", grids)!!
        for (i in images.indices) assertArrayEquals(images[i].pixels, read[i].pixels)
        assertNull(cache.read("key-2", grids))
    }

    @Test
    fun aCutOffFileIsNotUsed() {
        val file = File(Files.createTempDirectory("fog").toFile(), "fog.bin")
        FogPictureCache(file).write("key", images)
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() - 10))
        assertNull(FogPictureCache(file).read("key", grids))
        assertNull(FogPictureCache(File(file.parentFile, "missing.bin")).read("key", grids))
    }
}
