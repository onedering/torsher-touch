package app.torsher.androidtv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HyperHdrFlatTest {
    @Test fun registersSendsRawRgbWithLeaseAndClearsItsPriority() {
        val rgb = ByteArray(HDR_WIDTH * HDR_HEIGHT * 3) { (it * 31).toByte() }
        val nextRgb = ByteArray(rgb.size) { (it * -17).toByte() }
        val bytes = ByteArrayOutputStream()
        val replies = object : ByteArrayInputStream(registered + registered + registered + cleared) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, minOf(length, 2))
        }
        HyperHdrFlat(replies, bytes, 1500).apply {
            register()
            image(HyperHdrFrame(rgb, 1))
            image(HyperHdrFrame(nextRgb, 2))
            clear()
        }

        DataInputStream(bytes.toByteArray().inputStream()).use { requests ->
            val registration = requests.request(4)
            val register = registration.commandTable()
            val origin = registration.relativeTarget(registration.field(register, 0))
            val name = ByteArray(registration.getInt(origin))
            registration.position(origin + 4)
            registration.get(name)
            assertEquals("Torsher Touch TV", name.decodeToString())
            assertEquals(0, registration.get().toInt())
            assertEquals(PRIORITY, registration.getInt(registration.field(register, 1)))

            for (expected in listOf(rgb, nextRgb)) {
                val frame = requests.request(2)
                val image = frame.commandTable()
                assertEquals(1, frame.get(frame.field(image, 0)).toInt())
                assertEquals(60_000, frame.getInt(frame.field(image, 2)))
                val rawImage = frame.relativeTarget(frame.field(image, 1))
                assertEquals(HDR_WIDTH, frame.getInt(frame.field(rawImage, 1)))
                assertEquals(HDR_HEIGHT, frame.getInt(frame.field(rawImage, 2)))
                val vector = frame.relativeTarget(frame.field(rawImage, 0))
                assertEquals(expected.size, frame.getInt(vector))
                frame.position(vector + 4)
                val actual = ByteArray(expected.size)
                frame.get(actual)
                assertArrayEquals(expected, actual)
            }

            val removal = requests.request(3)
            assertEquals(PRIORITY, removal.getInt(removal.field(removal.commandTable(), 0)))
            assertEquals(-1, requests.read())
        }
    }

    @Test fun quickFlatCommandsDoNotShortenTheFrameDeadline() {
        var now = 0L
        val timeouts = LightingReplyTimeouts()
        repeat(2) { timeouts.frame.expired() }
        val commands = registered + cleared + registered
        val response = object : ByteArrayInputStream(commands + registered + cleared) {
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (pos == commands.size) now += 6_500_000_000L
                return super.read(bytes, offset, length)
            }
        }
        val exchange = LightingExchange(response, timeouts, nowNs = { now })
        val flat = HyperHdrFlat(exchange, ByteArrayOutputStream())
        flat.register()
        flat.clear()
        flat.register()

        flat.image(HyperHdrFrame(ByteArray(HDR_WIDTH * HDR_HEIGHT * 3), 0))
        flat.clear()
        assertEquals(6_500_000_000L, now)
        assertEquals(8000, timeouts.frame.millis)
        assertEquals(3500, timeouts.command.millis)
    }

    @Test fun acceptsReplyWithVtableAfterItsObject() {
        val reply = hex("00000018 04000000 f8ffffff 96000000 0a000800 000000000400 0000")
        HyperHdrFlat(reply.inputStream(), ByteArrayOutputStream(), 1500).register()
    }

    @Test fun rejectsWrongMalformedAndTruncatedReplies() {
        val badRoot = registered.copyOf().apply { this[7] = 0xff.toByte() }
        val badField = registered.copyOf().apply { this[18] = 0x7f }
        val error = hex("0000001c 0c000000 0000 060008000400 06000000 04000000 01000000 45000000")
        for (reply in listOf(cleared, badRoot, badField, error, registered.copyOf(registered.size - 1),
                hex("7fffffff"), hex("000000"))) {
            assertThrows(IOException::class.java) {
                HyperHdrFlat(reply.inputStream(), ByteArrayOutputStream(), 1500).register()
            }
        }
    }

    @Test fun reportsSocketReadTimeout() {
        val stalled = object : InputStream() {
            override fun read(): Int = throw SocketTimeoutException()
        }
        assertThrows(SocketTimeoutException::class.java) {
            HyperHdrFlat(stalled, ByteArrayOutputStream(), 1500).register()
        }
    }

    private fun DataInputStream.request(command: Int): ByteBuffer {
        val payload = ByteArray(readInt())
        readFully(payload)
        return ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).also { request ->
            assertEquals(command, request.get(request.field(request.getInt(0), 0)).toInt())
        }
    }

    private fun ByteBuffer.field(table: Int, fieldIndex: Int): Int {
        val vtable = table - getInt(table)
        return table + getShort(vtable + 4 + fieldIndex * 2)
    }

    private fun ByteBuffer.relativeTarget(offset: Int): Int = offset + getInt(offset)

    private fun ByteBuffer.commandTable(): Int = relativeTarget(field(getInt(0), 1))

    private fun hex(bytes: String): ByteArray = bytes.replace(" ", "").chunked(2)
        .map { it.toInt(16).toByte() }.toByteArray()

    // Reply has three vtable slots. Register and RGB image ACKs set the third slot.
    private val registered = hex("00000018 10000000 0000 0a000800 000000000400 0a000000 96000000")
    private val cleared = hex("0000000c 08000000 04000400 04000000")
}
