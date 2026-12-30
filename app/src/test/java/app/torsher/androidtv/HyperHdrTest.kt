package app.torsher.androidtv

import android.util.Base64
import android.view.PixelCopy
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HyperHdrTest {
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun directSurfaceProtectsLargeVideoHdrAndDolbyVision() {
        val hd = Format.Builder().setWidth(1920).setHeight(1080).build()
        assertFalse(preferDirectVideo(hd))
        assertFalse(preferDirectVideo(hd.buildUpon().setWidth(1080).setHeight(1920).build()))
        assertTrue(preferDirectVideo(hd.buildUpon().setWidth(3840).setHeight(1600).build()))
        assertTrue(preferDirectVideo(hd.buildUpon().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build()))
        for (transfer in listOf(C.COLOR_TRANSFER_HLG, C.COLOR_TRANSFER_ST2084)) {
            val color = ColorInfo.Builder().setColorTransfer(transfer).build()
            assertTrue(preferDirectVideo(hd.buildUpon().setColorInfo(color).build()))
        }
    }

    @Test fun aSingleSmallHiccupDoesNotDisableFastCapture() {
        val budget = TextureCaptureBudget()
        assertFalse(budget.overloaded(24_000_000))
        assertFalse(budget.overloaded(5_000_000))
        assertFalse(budget.overloaded(24_000_000))
        assertTrue(budget.overloaded(24_000_000))
        assertTrue(TextureCaptureBudget().overloaded(100_000_000))
    }

    @Test fun timingWindowSeparatesCaptureAndSendFromFrameRate() {
        val stats = HyperHdrStats(true)
        for (i in 0..20) {
            val sent = i * 100_000_000L
            val capture = when {
                i == 0 -> 300_000_000L
                i % 2 == 0 -> 40_000_000L
                else -> 120_000_000L
            }
            stats.acknowledged(capture, sent, sent + 4_000_000L)
        }
        assertEquals(HyperHdrStats.Sample(true, 80, 4, 100), HyperHdrStats.last)
    }

    @Test fun stalledSenderKeepsNewestSuccessfulFrameAndStopsOnCancellation() = runBlocking {
        val sent = mutableListOf<Pair<Int, Long>>()
        val captured = CompletableDeferred<Unit>()
        val received = CompletableDeferred<Unit>()
        var index = 0
        val job = launch {
            streamLatestFrames(capture = {
                when (++index) {
                    4 -> null
                    5 -> {
                        captured.complete(Unit)
                        awaitCancellation()
                    }
                    else -> HyperHdrFrame(byteArrayOf(index.toByte()), index * 1000L)
                }
            }) { frame ->
                sent.add(frame.rgb.single().toInt() to frame.captureNs)
                if (sent.size == 1) captured.await() else received.complete(Unit)
            }
        }
        withTimeout(5000) { received.await() }
        job.cancelAndJoin()
        assertEquals(listOf(1 to 1000L, 3 to 3000L), sent)
    }

    @Test fun onlyTransientPixelCopyErrorsKeepTheNormalPollingRate() {
        assertTrue(isTransientVideoSampleError(PixelCopy.ERROR_SOURCE_NO_DATA))
        assertTrue(isTransientVideoSampleError(PixelCopy.ERROR_TIMEOUT))
        assertFalse(isTransientVideoSampleError(PixelCopy.ERROR_SOURCE_INVALID))
        assertFalse(isTransientVideoSampleError(PixelCopy.ERROR_DESTINATION_INVALID))
        assertFalse(isTransientVideoSampleError(PixelCopy.ERROR_UNKNOWN))
    }

    @Test fun onlyAcceptsPrivateIpv4Literals() {
        for (ip in listOf("10.0.0.1", "172.16.0.1", "172.31.0.1", "192.168.1.30"))
            assertTrue(ip, isHyperHdrHost(ip))
        for (ip in listOf("172.15.0.1", "172.32.0.1", "127.0.0.1", "8.8.8.8", "169.254.0.2",
            "host.local", "10.1", "10.0.0.300", "10.01.0.1", "10.0.0.1:19444", "10.0.0.-1", "10.1.2.3\n"))
            assertFalse(ip, isHyperHdrHost(ip))
    }

    private val sys = """{"success":true,"command":"sysinfo","tan":1,"info":{"hyperhdr":{"version":"22.0.0"}}}"""
    private val server = """{"success":true,"command":"serverinfo","tan":2,"info":{"priorities":[]}}"""
    private fun imageReply(transaction: Int) = """{"success":true,"command":"image","tan":$transaction}"""

    private class Peer(vararg replies: String) : Socket() {
        private val responses = (replies.joinToString("\n") + "\n").byteInputStream()
        private val sent = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                if (this@Peer.isClosed) throw IOException("Socket closed")
                super.write(bytes, offset, length)
            }
        }
        override fun getInputStream() = responses
        override fun getOutputStream() = sent
        fun lines() = sent.toString("UTF-8").lineSequence().filter { it.isNotBlank() }.toList()
        fun messages() = lines().map { JSONObject(it) }
    }

    @Test fun videoClockSkipsDuplicatesAndAllowsRetryAfterFailedCopy() {
        val gate = VideoSampleGate()
        val frame = NativeFrame(14, null, 12_500_001L)
        assertNull(gate.next(null, 0L))
        assertEquals(13L, gate.next(frame, 0L))
        assertNull(gate.next(frame, 20_000_000L))
        gate.retry()
        assertEquals(0L, gate.next(frame, 20_000_000L))
        assertEquals(0L, gate.next(frame.copy(), 20_000_000L))
        assertEquals(0L, gate.next(frame.copy(releaseNs = Long.MAX_VALUE), 0L))
    }

    @Test fun oldFastPreferenceDoesNotForceTextureBeforeHdrTracksAreKnown() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("hyperhdr", 0)
        prefs.edit().putString("host", "192.168.1.1").putBoolean("enabled", true)
            .putBoolean("fastCapture", true).apply()
        val migrated = HyperHdrSettings.load(context)
        assertEquals(HyperHdrSettings(true, "192.168.1.1", false, true), migrated)
        val manual = migrated.copy(fastCapture = true, preferFlat = false)
        manual.save(context)
        assertEquals(manual, HyperHdrSettings.load(context))
    }

    @Test fun flatConnectionFailureFallsBackOnceAndKeepsJsonCleanup() = runBlocking {
        var attempts = 0
        val transport = LightingTransport("192.168.1.1", true) { attempts++; throw IOException("offline") }
        repeat(2) {
            val peer = Peer(sys, server, imageReply(3), """{"success":true,"command":"clear","tan":4}""")
            val json = HyperHdrConnection(peer)
            json.handshake()
            transport.stream(json) { flat, send ->
                assertFalse(flat)
                send(HyperHdrFrame(ByteArray(HDR_WIDTH * HDR_HEIGHT * 3), 0))
            }
            json.clear()
            assertEquals(listOf("sysinfo", "serverinfo", "image", "clear"),
                peer.messages().map { it.getString("command") })
        }
        assertEquals(1, attempts)
    }

    @Test fun flatSessionUsesOnlyBinaryFramesAndClosesItsOwnSocket() = runBlocking {
        // Reply { registered: 150 } twice, then the empty Clear acknowledgement.
        val ok = byteArrayOf(0,0,0,24, 16,0,0,0, 0,0,10,0,8,0,0,0,0,0,4,0, 10,0,0,0, -106,0,0,0)
        val clear = byteArrayOf(0,0,0,12, 8,0,0,0,4,0,4,0,4,0,0,0)
        val binary = object : Socket() {
            val sent = ByteArrayOutputStream()
            override fun connect(endpoint: java.net.SocketAddress, timeout: Int) {
                assertEquals(19400, (endpoint as java.net.InetSocketAddress).port)
            }
            override fun setSoTimeout(timeout: Int) = Unit
            override fun setTcpNoDelay(on: Boolean) = Unit
            override fun getInputStream() = (ok + ok + clear).inputStream()
            override fun getOutputStream() = sent
        }
        val peer = Peer(sys, server)
        val json = HyperHdrConnection(peer)
        json.handshake()
        LightingTransport("192.168.1.1", true) { binary }.stream(json) { flat, send ->
            assertTrue(flat)
            send(HyperHdrFrame(ByteArray(HDR_WIDTH * HDR_HEIGHT * 3), 0))
        }
        json.clear()
        assertTrue(binary.isClosed)
        assertTrue(binary.sent.size() in 3889..4200)
        assertEquals(listOf("sysinfo", "serverinfo"), peer.messages().map { it.getString("command") })
    }

    @Test fun jsonOnlySkipsTheSecondPort() = runBlocking {
        val transport = LightingTransport("192.168.1.1", false) { error("Unexpected connection") }
        transport.stream(HyperHdrConnection(Peer())) { flat, _ -> assertFalse(flat) }
    }

    @Test fun readOnlyCheckDoesNotTouchTheLedStrip() {
        val peer = Peer(sys, server)
        HyperHdrConnection(peer).apply { handshake(); clear() }
        assertEquals(listOf("sysinfo", "serverinfo"), peer.messages().map { it.getString("command") })
    }

    @Test fun refusesUnrelatedServiceWrongTransactionAndUnauthorizedClient() {
        for (peer in listOf(Peer(sys.replace("hyperhdr", "other")),
            Peer(sys, server.replace(":2,", ":9,")), Peer("""{"success":false,"error":"No Authorization"}"""))) {
            assertThrows(IOException::class.java) { HyperHdrConnection(peer).handshake() }
            assertTrue(peer.messages().none { it.has("imagedata") })
        }
    }

    @Test fun leavesAnOccupiedPriorityAlone() {
        val occupied = server.replace("[]", """[{"priority":150,"active":true}]""")
        val peer = Peer(sys, occupied)
        val client = HyperHdrConnection(peer)
        assertThrows(IOException::class.java) { client.handshake() }
        client.clear()
        assertEquals(listOf("sysinfo", "serverinfo"), peer.messages().map { it.getString("command") })
    }

    @Test fun sendsPackedRgbWithABoundedPayload() {
        val peer = Peer(sys, server, imageReply(3))
        val client = HyperHdrConnection(peer)
        val pixels = IntArray(HDR_WIDTH * HDR_HEIGHT) { 0xff01a2fe.toInt() }
        val rgb = ByteArray(pixels.size * 3)
        packRgb(pixels, rgb)
        client.handshake()
        client.image(rgb)

        val image = peer.messages().last()
        assertEquals("image", image.getString("command"))
        assertEquals(150, image.getInt("priority"))
        assertEquals(60_000, image.getInt("duration"))
        assertEquals("rgb", image.getString("format"))
        assertEquals(48, image.getInt("imagewidth"))
        assertEquals(27, image.getInt("imageheight"))
        val payload = Base64.decode(image.getString("imagedata"), Base64.NO_WRAP)
        assertEquals(3888, payload.size)
        val pixel = byteArrayOf(1, 0xa2.toByte(), 0xfe.toByte())
        assertArrayEquals(ByteArray(3888) { pixel[it % pixel.size] }, payload)
        val wireBytes = peer.lines().last().toByteArray(Charsets.UTF_8).size + 1
        assertTrue("Image request exceeded 5400 bytes: $wireBytes", wireBytes <= 5400)
    }

    @Test fun renewsPriorityAcrossMeasuredFrameGapsAndLetsItExpireAfterDisconnect() {
        val peer = Peer(sys, server, imageReply(3), imageReply(4), imageReply(5), imageReply(6))
        val client = HyperHdrConnection(peer)
        val rgb = ByteArray(HDR_WIDTH * HDR_HEIGHT * 3)
        client.handshake()

        var sentAt = 0
        var expiresAt = 0
        for ((index, gap) in listOf(0, 3820, 5250, 59_999).withIndex()) {
            sentAt += gap
            if (index > 0) {
                assertTrue("Priority 150 expired during a ${gap} ms frame gap", sentAt < expiresAt)
            }
            client.image(rgb)
            val image = peer.messages().last()
            assertEquals("image", image.getString("command"))
            assertEquals(150, image.getInt("priority"))
            expiresAt = sentAt + image.getInt("duration")
        }

        peer.close()
        assertThrows(IOException::class.java) { client.clear() }
        assertEquals(
            listOf("sysinfo", "serverinfo", "image", "image", "image", "image"),
            peer.messages().map { it.getString("command") },
        )
        assertEquals(60_000, expiresAt - sentAt)
    }

    @Test fun bufferingIsDifferentFromPauseExitAndFocusLoss() {
        val none = Player.PLAYBACK_SUPPRESSION_REASON_NONE
        assertTrue(isTemporaryBuffering(Player.STATE_BUFFERING, true, none))
        assertFalse(isTemporaryBuffering(Player.STATE_BUFFERING, false, none))
        assertFalse(isTemporaryBuffering(Player.STATE_BUFFERING, true,
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS))
        assertFalse(isTemporaryBuffering(Player.STATE_ENDED, true, none))
        assertFalse(isTemporaryBuffering(Player.STATE_IDLE, true, none))
    }

    @Test fun interruptedDeliveryKeepsLeaseAndOnlyTheSameSourceCanResumeIt() = runBlocking {
        val lease = LightingLease()
        val frame = ByteArray(HDR_WIDTH * HDR_HEIGHT * 3)
        val first = Peer(sys, server, imageReply(3))
        val client = HyperHdrConnection(first, lease)
        client.handshake()
        try {
            whileStreaming(client::clear) {
                client.image(frame)
                throw IOException("lost connection")
            }
        } catch (_: IOException) {
            // The Pi can still have an active source even after the socket has gone.
        }
        assertEquals(listOf("sysinfo", "serverinfo", "image"), first.messages().map { it.getString("command") })
        val label = first.messages().last().getString("origin")
        val occupied = server.replace("[]",
            """[{"priority":150,"active":true,"origin":"$label@::ffff:192.168.1.25"}]""")
        val other = Peer(sys, occupied)
        assertThrows(IOException::class.java) { HyperHdrConnection(other, LightingLease()).handshake() }
        val foreign = Peer(sys, occupied.replace(label, "$label-other"))
        assertThrows(IOException::class.java) { HyperHdrConnection(foreign, lease).handshake() }
        val second = Peer(sys, occupied, imageReply(3), """{"success":true,"command":"clear","tan":4}""")
        val resumed = HyperHdrConnection(second, lease)
        resumed.handshake()
        whileStreaming(resumed::clear) { resumed.image(frame) }
        assertEquals(listOf("sysinfo", "serverinfo", "image", "clear"), second.messages().map { it.getString("command") })
        assertFalse(lease.pending)
    }

    @Test fun longStallChecksPriorityAgainBeforeSendingOrClearing() {
        val occupied = server.replace("[]", """[{"priority":150,"active":true,"origin":"Other TV"}]""")
        for (resume in listOf(true, false)) {
            var now = 100L
            val lease = LightingLease { now }
            val peer = Peer(sys, server, imageReply(3), sys.replace(":1,", ":4,"), occupied.replace(":2,", ":5,"))
            val client = HyperHdrConnection(peer, lease)
            val frame = ByteArray(HDR_WIDTH * HDR_HEIGHT * 3)
            client.handshake()
            client.image(frame)
            now += 59_999
            assertFalse(lease.expired())
            now++
            assertTrue(lease.expired())
            assertThrows(IOException::class.java) { if (resume) client.image(frame) else client.clear() }
            assertEquals(listOf("sysinfo", "serverinfo", "image", "sysinfo", "serverinfo"),
                peer.messages().map { it.getString("command") })
        }
    }

    @Test fun readSlicesKeepTheSocketAliveUnlessPlaybackWasCancelled() {
        val active = kotlinx.coroutines.Job()
        val socket = object : Socket() {
            override fun getSoTimeout() = 250
            override fun getInputStream() = object : java.io.ByteArrayInputStream(byteArrayOf(42)) {
                var calls = 0
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (calls++ != 1) throw java.net.SocketTimeoutException()
                    return super.read(buffer, offset, length)
                }
            }
        }
        val stream = socket.lightingInput(active, FRAME_REPLY_MS)
        val data = ByteArray(1)
        assertEquals(1, stream.read(data, 0, 1))
        assertEquals(42, data[0].toInt())
        active.cancel()
        assertThrows(java.net.SocketTimeoutException::class.java) { stream.read(data, 0, 1) }
    }

    @Test fun cancellationReleasesSourceEvenWhenNoNewFramesArrive() = runBlocking {
        val lease = LightingLease()
        val peer = Peer(sys, server, imageReply(3), """{"success":true,"command":"clear","tan":4}""")
        val client = HyperHdrConnection(peer, lease)
        client.handshake()
        val ready = CompletableDeferred<Unit>()
        val stream = launch {
            whileStreaming(client::clear) {
                client.image(ByteArray(HDR_WIDTH * HDR_HEIGHT * 3))
                ready.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(3000) { ready.await() }
        stream.cancelAndJoin()
        assertFalse(lease.pending)
        assertEquals("clear", peer.messages().last().getString("command"))
    }

    @Test fun sendsOneClearForItsPriorityOnPause() {
        val peer = Peer(sys, server, imageReply(3), """{"success":true,"command":"clear","tan":4}""")
        val client = HyperHdrConnection(peer)
        client.handshake()
        client.image(ByteArray(HDR_WIDTH * HDR_HEIGHT * 3))

        client.clear()
        val clear = peer.messages().last()
        assertEquals("clear", clear.getString("command"))
        assertEquals(150, clear.getInt("priority"))
        client.clear()
        assertEquals(
            listOf("sysinfo", "serverinfo", "image", "clear"),
            peer.messages().map { it.getString("command") },
        )
    }
}
