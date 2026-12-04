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
    fun `validateOutgoingReport enforces exact length and declared reportId`() {
        // 64-byte unnumbered Output report
        val bytes = byteArrayOf(
            0x06, 0x59, 0xFF.toByte(), 0x09, 0x61, 0xA1.toByte(), 0x01,
            0x09, 0x63, 0x75, 0x08, 0x95.toByte(), 0x40, 0x91.toByte(), 0x02,
            0xC0.toByte()
        )
        val desc = HidReportDescriptorParser.parse(bytes)

        // Exact length passes
        HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 64)

        // Shorter than 64 bytes throws (no silent padding)
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 32)
        }

        // Longer than 64 bytes throws
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0, 65)
        }

        // Undeclared Report ID throws
        assertThrows(IllegalArgumentException::class.java) {
            HidrawReportCodec.validateOutgoingReport(desc, HidReportType.OUTPUT, 0x2A, 64)
        }
    }

    @Test
    fun `shellSingleQuote safely escapes spaces and single quotes`() {
        assertEquals("'/data/app/a b/base.apk'", HidrawReportCodec.shellSingleQuote("/data/app/a b/base.apk"))
        assertEquals("'/data/o'\"'\"'clock/lib.so'", HidrawReportCodec.shellSingleQuote("/data/o'clock/lib.so"))
    }
}
