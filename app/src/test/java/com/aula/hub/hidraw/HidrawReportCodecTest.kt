package com.aula.hub.hidraw

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HidrawReportCodecTest {

    @Test
    fun `feature report unwrapping preserves leading zero byte when unnumbered`() {
        val unnumberedRaw = byteArrayOf(0x00, 0xAA.toByte(), 0xBB.toByte())
        val unwrapped = HidrawReportCodec.unwrapFeatureReportPayload(
            raw = unnumberedRaw,
            reportId = 0,
            usesNumberedFeatureReports = false
        )
        assertArrayEquals(unnumberedRaw, unwrapped)
    }

    @Test
    fun `feature report unwrapping strips reportId when numbered`() {
        val numberedRaw = byteArrayOf(0x2A, 0x11, 0x22, 0x33)
        val unwrapped = HidrawReportCodec.unwrapFeatureReportPayload(
            raw = numberedRaw,
            reportId = 0x2A,
            usesNumberedFeatureReports = true
        )
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33), unwrapped)
    }

    @Test
    fun `input report unwrapping distinguishes numbered vs unnumbered`() {
        val raw = byteArrayOf(0x2C, 0x01, 0x02)
        val (idNum, dataNum) = HidrawReportCodec.unwrapInputReportPayload(raw, usesNumberedInputReports = true)
        assertEquals(0x2C, idNum)
        assertArrayEquals(byteArrayOf(0x01, 0x02), dataNum)

        val (idUnnum, dataUnnum) = HidrawReportCodec.unwrapInputReportPayload(raw, usesNumberedInputReports = false)
        assertEquals(0, idUnnum)
        assertArrayEquals(raw, dataUnnum)
    }

    @Test
    fun `validateOutgoingReport allows shorter OUTPUT payload and still enforces FEATURE exact length and declared reportId`() {
        // 64-byte unnumbered Output report
        val bytes = byteArrayOf(
            0x06, 0x59, 0xFF.toByte(), 0x09, 0x61, 0xA1.toByte(), 0x01,
            0x09, 0x63, 0x75, 0x08, 0x95.toByte(), 0x40, 0x91.toByte(), 0x02,
            0xC0.toByte()
        )
        val desc = HidReportDescriptorParser.parse(bytes)

        // Exact and shorter OUTPUT lengths pass
        HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 64)
        HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 32)

        // Longer than 64 bytes throws
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 65)
        }

        // Undeclared Report ID throws
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0x2A, 64)
        }

        // FEATURE report keeps strict exact-length check
        val featBytes = byteArrayOf(
            0x06, 0x59, 0xFF.toByte(), 0x09, 0x61, 0xA1.toByte(), 0x01,
            0x85.toByte(), 0x2A, 0x09, 0x63, 0x75, 0x08, 0x95.toByte(), 0x08, 0xB1.toByte(), 0x02,
            0xC0.toByte()
        )
        val featDesc = HidReportDescriptorParser.parse(featBytes)
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(featDesc, HidReportType.FEATURE, 0x2A, 4)
        }
    }

    @Test
    fun `buildOutgoingOutputFrame zero-pads 31-byte payload to 63 bytes with single leading Report ID 0x04`() {
        // Vendor collection 0xFF1C:0x0092 with Report ID 0x04, 63-byte Output report
        val descBytes = byteArrayOf(
            0x06, 0x1C, 0xFF.toByte(), 0x09, 0x92.toByte(), 0xA1.toByte(), 0x01,
            0x85.toByte(), 0x04, 0x19, 0x00, 0x2A, 0xFF.toByte(), 0x00,
            0x15, 0x00, 0x26, 0xFF.toByte(), 0x00, 0x75, 0x08, 0x95.toByte(), 0x3F,
            0x91.toByte(), 0x00, 0xC0.toByte()
        )
        val desc = HidReportDescriptorParser.parse(descBytes)
        assertEquals(63, desc.expectedReportBytes(HidReportType.OUTPUT, 0x04))

        val original = ByteArray(31) { idx -> (idx + 1).toByte() }
        val originalCopy = original.copyOf()

        val frame = HidrawReportCodec.buildOutgoingOutputFrame(desc, 0x04, original)
        // 1 byte Report ID + 63 bytes payload = 64 bytes total
        assertEquals(64, frame.size)
        // Exactly one Report ID byte at index 0
        assertEquals(0x04.toByte(), frame[0])
        // Original 31 bytes preserved at [1..31]
        assertArrayEquals(originalCopy, frame.copyOfRange(1, 32))
        // Original input array not mutated
        assertArrayEquals(originalCopy, original)
        // Remaining 32 padding bytes are all 0x00
        assertArrayEquals(ByteArray(32), frame.copyOfRange(32, 64))

        // Exact-length 63-byte payload is unchanged and not double-padded
        val exactPayload = frame.copyOfRange(1, 64)
        val exactFrame = HidrawReportCodec.buildOutgoingOutputFrame(desc, 0x04, exactPayload)
        assertEquals(64, exactFrame.size)
        assertArrayEquals(frame, exactFrame)

        // Oversized payload (64 bytes for 63-byte report) is rejected
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.buildOutgoingOutputFrame(desc, 0x04, ByteArray(64))
        }

        // Undeclared Report ID is rejected
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.buildOutgoingOutputFrame(desc, 0x05, original)
        }
    }

    @Test
    fun `shellSingleQuote safely escapes spaces and single quotes`() {
        assertEquals("'/data/app/a b/base.apk'", HidrawReportCodec.shellSingleQuote("/data/app/a b/base.apk"))
        assertEquals("'/data/o'\"'\"'clock/lib.so'", HidrawReportCodec.shellSingleQuote("/data/o'clock/lib.so"))
    }
}
