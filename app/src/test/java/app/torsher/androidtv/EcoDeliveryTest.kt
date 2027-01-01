package app.torsher.androidtv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class EcoDeliveryTest {
    @Test fun missingFilmEventsStillAllowAProgressCheckAndReturnToFrameMatching() = runBlocking {
        val events = MutableStateFlow<NativeFrame?>(null)
        val seen = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        val job = launch {
            streamLatestFrames(interval = { 5L }, sequential = true, frameEvents = events, capture = {
                if (events.value == null) seen.complete(Unit) else resumed.complete(Unit)
                null
            }) { error("No image sampled") }
        }
        try {
            withTimeout(5_000) {
                seen.await()
                events.value = NativeFrame(20L, null)
                resumed.await()
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun filmModeWaitsForNewFramesAndSkipsBackloggedSamples() = runBlocking {
        val events = MutableStateFlow<NativeFrame?>(null)
        val seen = mutableListOf<Long>()
        val first = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val job = launch {
            streamLatestFrames(interval = { 1L }, sequential = true, frameEvents = events, capture = {
                seen += requireNotNull(events.value).positionMs
                HyperHdrFrame(ByteArray(3), 0)
            }) {
                first.complete(Unit)
                resume.await()
                if (seen.size == 2) done.complete(Unit)
            }
        }
        try {
            withTimeout(5000) {
                events.value = NativeFrame(1L, null)
                first.await()
                events.value = NativeFrame(2L, null)
                events.value = NativeFrame(3L, null)
                resume.complete(Unit)
                done.await()
                delay(30)
                assertEquals(listOf(1L, 3L), seen)
            }
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun waitingForReceiverDoesNotTriggerMoreCopiesOrOverwritePixelBuffer() = runBlocking {
        var captures = 0
        val rgb = ByteArray(3)
        val waiting = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val job = launch {
            streamLatestFrames(interval = { 5L }, sequential = true, capture = {
                rgb[0] = (++captures).toByte()
                HyperHdrFrame(rgb, 0)
            }) { frame ->
                if (captures == 1) {
                    waiting.complete(Unit)
                    resume.await()
                    assertEquals(1, frame.rgb[0].toInt())
                } else {
                    done.complete(Unit)
                }
            }
        }
        try {
            withTimeout(5000) {
                waiting.await()
                delay(60)
                assertEquals(1, captures)
                resume.complete(Unit)
                done.await()
            }
        } finally {
            job.cancelAndJoin()
        }
    }
}
