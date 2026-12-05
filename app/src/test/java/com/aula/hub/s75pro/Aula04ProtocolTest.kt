package com.aula.hub.s75pro

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Aula04ProtocolTest {

    @Test
    fun `encodeUsbCommand matches aula04 command layout`() {
        val begin = Aula04Protocol.encodeUsbCommand(Aula04Protocol.UsbOp.BEGIN)
        assertEquals(64, begin.size)
        assertEquals(0x04.toByte(), begin[0])
        assertEquals(0x18.toByte(), begin[1])
        assertEquals(0x00.toByte(), begin[2])

        val keymapCmd = Aula04Protocol.encodeUsbCommand(Aula04Protocol.UsbOp.KEYMAP, b2 = 0x02, count = 0x0109)
        assertEquals(0x04.toByte(), keymapCmd[0])
        assertEquals(0x11.toByte(), keymapCmd[1])
        assertEquals(0x02.toByte(), keymapCmd[2])
        assertEquals(0x09.toByte(), keymapCmd[8])
        assertEquals(0x01.toByte(), keymapCmd[9])
    }

    @Test
    fun `decodeUsbFeatureResponse handles 64B, 65B with leading zero, busy 0xFF, and errors`() {
        val raw64 = ByteArray(64)
        raw64[0] = 0x04
        raw64[1] = Aula04Protocol.UsbOp.USER_LIGHT_READ.toByte()
        raw64[3] = 0x01
        val ack = Aula04Protocol.decodeUsbFeatureResponse(raw64, expectedOp = Aula04Protocol.UsbOp.USER_LIGHT_READ)
        assertTrue(ack.isSuccessAck)
        assertFalse(ack.isRetryableBusy)

        val raw65 = ByteArray(65)
        raw65[0] = 0x00
        raw65[1] = 0x04
        raw65[2] = Aula04Protocol.UsbOp.BEGIN.toByte()
        raw65[4] = 0xFF.toByte()
        val busyAck = Aula04Protocol.decodeUsbFeatureResponse(raw65, expectedOp = Aula04Protocol.UsbOp.BEGIN)
        assertTrue(busyAck.isRetryableBusy)
        assertFalse(busyAck.isSuccessAck)

        assertThrows(IllegalArgumentException::class.java) {
            Aula04Protocol.decodeUsbFeatureResponse(ByteArray(32))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Aula04Protocol.decodeUsbFeatureResponse(raw64, expectedOp = Aula04Protocol.UsbOp.END)
        }
    }

    @Test
    fun `encodeDongleBatteryRequest produces exact 32-byte frame and checksum`() {
        val frame = Aula04Protocol.encodeDongleBatteryRequest(seq = 0)
        assertEquals(32, frame.size)
        assertEquals(0x20.toByte(), frame[0])
        assertEquals(0x01.toByte(), frame[1])
        assertEquals(0x00.toByte(), frame[2])
        // Checksum = (0x20 + 0x01 + 0x00) & 0xFF = 0x21
        assertEquals(0x21.toByte(), frame[31])

        val decoded = Aula04Protocol.decodeDongleFrame(frame, requireValidChecksum = true)
        assertTrue(decoded.checksumValid)
        assertEquals(0x20, decoded.cmd)
        assertEquals(0x01, decoded.len)
        assertEquals(0x00, decoded.seq)
    }

    @Test
    fun `encodeDongleShort carries 14-byte USB prefix plus AA 55 tag and valid checksum`() {
        val light = Aula04Protocol.encodeUsbLightPayload(
            mode = 11,
            red = 10,
            green = 20,
            blue = 30,
            colorful = true,
            brightness = 5,
            speed = 3,
            direction = 1
        )
        assertEquals(64, light.size)
        assertEquals(0xAA.toByte(), light[62])
        assertEquals(0x55.toByte(), light[63])

        val frame = Aula04Protocol.encodeDongleShort(Aula04Protocol.DongleCmd.LIGHT, light)
        assertEquals(32, frame.size)
        assertEquals(0x05.toByte(), frame[0])
        assertEquals(0x10.toByte(), frame[1])
        assertEquals(0x00.toByte(), frame[2])
        assertArrayEquals(light.copyOfRange(0, 14), frame.copyOfRange(3, 17))
        assertEquals(0xAA.toByte(), frame[17])
        assertEquals(0x55.toByte(), frame[18])

        val decoded = Aula04Protocol.decodeDongleFrame(frame, requireValidChecksum = true)
        assertTrue(decoded.checksumValid)
    }

    @Test
    fun `encodeDongleBlock splits 576-byte block into 21 sequenced frames`() {
        val block = ByteArray(Aula04Protocol.BLOCK_SIZE) { (it and 0xFF).toByte() }
        val frames = Aula04Protocol.encodeDongleBlock(Aula04Protocol.DongleCmd.KEYMAP, block)
        assertEquals(21, frames.size)
        frames.forEachIndexed { idx, frame ->
            assertEquals(32, frame.size)
            assertEquals(Aula04Protocol.DongleCmd.KEYMAP.toByte(), frame[0])
            val expectedLen = if (idx == 20) 0x10 else 0x1C
            assertEquals(expectedLen.toByte(), frame[1])
            assertEquals(idx.toByte(), frame[2])
            assertTrue(Aula04Protocol.decodeDongleFrame(frame, requireValidChecksum = true).checksumValid)
        }
    }

    @Test
    fun `decodeDongleFrame rejects invalid length and bad checksum and decodes battery`() {
        assertThrows(IllegalArgumentException::class.java) {
            Aula04Protocol.decodeDongleFrame(ByteArray(31))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Aula04Protocol.encodeDongleFrame(0x20, 0x01, 0x00, ByteArray(29))
        }

        val badFrame = Aula04Protocol.encodeDongleBatteryRequest(seq = 2)
        badFrame[31] = (badFrame[31].toInt() xor 0x01).toByte()
        assertFalse(Aula04Protocol.decodeDongleFrame(badFrame, requireValidChecksum = false).checksumValid)
        assertThrows(IllegalArgumentException::class.java) {
            Aula04Protocol.decodeDongleFrame(badFrame, requireValidChecksum = true)
        }

        val batteryRsp = Aula04Protocol.encodeDongleFrame(
            cmd = Aula04Protocol.DongleCmd.BATTERY,
            len = 0x01,
            seq = 0x00,
            data = byteArrayOf(85)
        )
        assertTrue(Aula04Protocol.matchesDongleRequest(Aula04Protocol.encodeDongleBatteryRequest(0), batteryRsp))
        assertEquals(85, Aula04Protocol.decodeBatteryPercent(Aula04Protocol.decodeDongleFrame(batteryRsp, true)))

        val zeroBatteryRsp = Aula04Protocol.encodeDongleFrame(
            cmd = Aula04Protocol.DongleCmd.BATTERY,
            len = 0x01,
            seq = 0x00,
            data = byteArrayOf(0)
        )
        assertNull(Aula04Protocol.decodeBatteryPercent(Aula04Protocol.decodeDongleFrame(zeroBatteryRsp, true)))
    }
}
