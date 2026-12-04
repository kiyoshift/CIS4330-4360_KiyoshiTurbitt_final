package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.SessionFilter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SessionFilterTest {
    private val sessions = listOf(File("20261202_103826"), File("toy_jordan_20261101"), File("20261203_090000"))

    @Test
    fun eachChoiceKeepsItsSessions() {
        assertEquals(sessions, SessionFilter.ALL.apply(sessions))
        assertEquals(listOf("toy_jordan_20261101"), SessionFilter.TOY_ONLY.apply(sessions).map { it.name })
        assertEquals(listOf("20261202_103826", "20261203_090000"), SessionFilter.REAL_ONLY.apply(sessions).map { it.name })
    }
}
