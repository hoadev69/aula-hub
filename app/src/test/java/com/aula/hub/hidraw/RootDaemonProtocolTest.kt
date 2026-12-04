package com.aula.hub.hidraw

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class RootDaemonProtocolTest {

    @Test
    fun `round-trips binary protocol frames`() {
        val baos = ByteArrayOutputStream()
        val payload = RootDaemonProtocol.encodeStringAndBytes("/dev/hidraw7", byteArrayOf(0x00, 0x11, 0x22))
        val outFrame = RootDaemonProtocol.Frame(
            requestId = 42,
            opcode = RootDaemonProtocol.CMD_SEND_OUTPUT,
            payload = payload
        )
        RootDaemonProtocol.writeFrame(baos, outFrame)

        val readBack = RootDaemonProtocol.readFrame(ByteArrayInputStream(baos.toByteArray()))
        assertNotNull(readBack)
        assertEquals(42, readBack!!.requestId)
        assertEquals(RootDaemonProtocol.CMD_SEND_OUTPUT, readBack.opcode)
        val (path, bytes) = RootDaemonProtocol.decodeStringAndBytes(readBack.payload)
        assertEquals("/dev/hidraw7", path)
        assertArrayEquals(byteArrayOf(0x00, 0x11, 0x22), bytes)
    }

    @Test
    fun `round-trips feature report request`() {
        val encoded = RootDaemonProtocol.encodeFeatureRequest("/dev/hidraw2", 0x2A, 64)
        val (path, reportId, len) = RootDaemonProtocol.decodeFeatureRequest(encoded)
        assertEquals("/dev/hidraw2", path)
        assertEquals(0x2A, reportId)
        assertEquals(64, len)
    }
}
