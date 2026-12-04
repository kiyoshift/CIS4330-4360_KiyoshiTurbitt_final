package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.analysis.MotionFrames
import com.kiyoshift.wanderlog.data.FramesFile
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Not a test: the way to run the app's frame code on the PC. It writes frames.csv into every
 * session copied off the phone, for the Python training. It is skipped unless a folder is given:
 *
 *   .\gradlew :app:testDebugUnitTest --tests "*ExportFrames*" --rerun "-Psessions=C:/path/to/sessions"
 */
class ExportFrames {
    @Test
    fun exportFrames() {
        val path = System.getProperty("wanderlog.sessions")
        assumeTrue("No sessions folder given; skipped", !path.isNullOrBlank())
        val counts = FramesFile.exportAll(File(path!!), MotionFrames::frames)
        counts.forEach { (session, frames) -> println("$session: $frames frames") }
    }
}
