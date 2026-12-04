package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.TextCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TextCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun givesLinesBackOnlyForTheSameKey() {
        val cache = TextCache(folder.root)
        assertNull(cache.read("fog", "a"))
        cache.write("fog", "a", listOf("one", "two"))
        assertEquals(listOf("one", "two"), cache.read("fog", "a"))
        assertNull(cache.read("fog", "b"))
    }

    @Test
    fun ignoresAFileCutOffWhileWriting() {
        File(folder.root, "fog").writeText("a\none\ntw")
        assertNull(TextCache(folder.root).read("fog", "a"))
    }
}
