package app.torsher.androidtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightingCadenceTest {
    private val cadence = LightingCadence().also { it.observe(0L, 0, 0) }
    private var nowMs = 0L
    private var rendered = 0
    private var dropped = 0

    @Test fun healthyPlaybackStartsAtTenHzAndSpeedsUpAfterTwoSeconds() {
        assertEquals(100L, cadence.intervalMs(nowMs))
        repeat(3) { sample(renderedFrames = 12) }
        assertEquals(100L, cadence.intervalMs(nowMs))
        sample(renderedFrames = 12)
        assertEquals(84L, cadence.intervalMs(nowMs))
    }

    @Test fun aDropSlowsLightingAndAStallSlowsItFurther() {
        sample(renderedFrames = 12, droppedFrames = 1)
        assertEquals(200L, cadence.intervalMs(nowMs))
        sample(renderedFrames = 0)
        assertEquals(500L, cadence.intervalMs(nowMs))
        assertFalse(cadence.isSuspended(nowMs))

        repeat(4) { sample(renderedFrames = 12) }
        assertEquals(200L, cadence.intervalMs(nowMs))
        repeat(4) { sample(renderedFrames = 12) }
        assertEquals(100L, cadence.intervalMs(nowMs))
    }

    @Test fun sustainedSignificantDropsSuspendCaptureAndRestartAtTwoHz() {
        sample(renderedFrames = 9, droppedFrames = 3)
        assertEquals(500L, cadence.intervalMs(nowMs))
        assertFalse(cadence.isSuspended(nowMs))
        sample(renderedFrames = 9, droppedFrames = 3)
        assertTrue(cadence.isSuspended(nowMs))
        assertEquals(5_000L, cadence.intervalMs(nowMs))

        repeat(9) { sample(renderedFrames = 12) }
        assertTrue(cadence.isSuspended(nowMs))
        sample(renderedFrames = 12)
        assertFalse(cadence.isSuspended(nowMs))
        assertEquals(500L, cadence.intervalMs(nowMs))
        repeat(3) { sample(renderedFrames = 12) }
        assertEquals(500L, cadence.intervalMs(nowMs))
        sample(renderedFrames = 12)
        assertEquals(200L, cadence.intervalMs(nowMs))
    }

    @Test fun repeatedExpensiveCopiesSlowLightingEvenWhenTheDecoderKeepsUp() {
        cadence.captured(20_000_000L)
        cadence.captured(5_000_000L)
        cadence.captured(20_000_000L)
        assertEquals(100L, cadence.intervalMs(nowMs))
        cadence.captured(20_000_000L)
        assertEquals(200L, cadence.intervalMs(nowMs))
        repeat(2) { cadence.captured(20_000_000L) }
        assertEquals(500L, cadence.intervalMs(nowMs))

        repeat(6) {
            cadence.captured(20_000_000L)
            sample(renderedFrames = 12)
        }
        assertEquals(500L, cadence.intervalMs(nowMs))
        assertFalse(cadence.isSuspended(nowMs))
    }

    @Test fun aVerySlowCopyImmediatelyCapsCaptureAtTwoHz() {
        cadence.captured(100_000_000L)
        assertEquals(500L, cadence.intervalMs(nowMs))
    }

    @Test fun longGapsAndCounterResetsRequireFreshEvidenceBeforeSpeedingUp() {
        repeat(4) { sample(renderedFrames = 12) }
        assertEquals(84L, cadence.intervalMs(nowMs))
        sample(renderedFrames = 0, droppedFrames = 20, elapsedMs = 5_000L)
        assertEquals(100L, cadence.intervalMs(nowMs))

        sample(renderedFrames = 9, droppedFrames = 3)
        rendered = 0
        dropped = 0
        sample(renderedFrames = 0)
        sample(renderedFrames = 9, droppedFrames = 3)
        assertFalse(cadence.isSuspended(nowMs))
        assertEquals(500L, cadence.intervalMs(nowMs))
    }

    @Test fun aShortWindowIsCombinedWithTheNextObservation() {
        sample(renderedFrames = 0, elapsedMs = 100L)
        assertEquals(100L, cadence.intervalMs(nowMs))
        sample(renderedFrames = 12, elapsedMs = 400L)
        assertEquals(100L, cadence.intervalMs(nowMs))
    }

    private fun sample(renderedFrames: Int, droppedFrames: Int = 0, elapsedMs: Long = 500L) {
        nowMs += elapsedMs
        rendered += renderedFrames
        dropped += droppedFrames
        cadence.observe(nowMs, rendered, dropped)
    }
}
