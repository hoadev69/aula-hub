package com.aula.hub.hidraw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HidReportDescriptorParserTest {

    @Test
    fun `parses unnumbered 64-byte vendor descriptor (FF59 usage 61)`() {
        // Usage Page (0xFF59), Usage (0x61), Collection (App),
        // Usage (0x62), LogMin(0), LogMax(255), ReportCount(64), ReportSize(8), Input,
        // Usage (0x63), LogMin(0), LogMax(255), ReportCount(64), ReportSize(8), Output, EndCollection
        val bytes = byteArrayOf(
            0x06, 0x59, 0xFF.toByte(),
            0x09, 0x61,
            0xA1.toByte(), 0x01,
            0x09, 0x62, 0x15, 0x00, 0x26, 0xFF.toByte(), 0x00, 0x95.toByte(), 0x40, 0x75, 0x08, 0x81.toByte(), 0x02,
            0x09, 0x63, 0x15, 0x00, 0x26, 0xFF.toByte(), 0x00, 0x95.toByte(), 0x40, 0x75, 0x08, 0x91.toByte(), 0x02,
            0xC0.toByte()
        )
        val parsed = HidReportDescriptorParser.parse(bytes)
        assertTrue(parsed.warnings.isEmpty())
        assertEquals(1, parsed.collections.size)
        assertEquals(0xFF59, parsed.collections[0].usagePage)
        assertEquals(0x61, parsed.collections[0].usage)
        assertFalse(parsed.usesNumberedReports(HidReportType.INPUT))
        assertEquals(64, parsed.expectedReportBytes(HidReportType.INPUT, 0))
        assertEquals(64, parsed.expectedReportBytes(HidReportType.OUTPUT, 0))
    }

    @Test
    fun `parses numbered reports and detects numbered input`() {
        val bytes = byteArrayOf(
            0x06, 0x00, 0xFF.toByte(),
            0x09, 0x01,
            0xA1.toByte(), 0x01,
            0x85.toByte(), 0x2A,
            0x09, 0x02, 0x75, 0x08, 0x95.toByte(), 0x10, 0x81.toByte(), 0x02,
            0xB1.toByte(), 0x02,
            0x85.toByte(), 0x2B,
            0x09, 0x03, 0x75, 0x08, 0x95.toByte(), 0x08, 0xB1.toByte(), 0x02,
            0xC0.toByte()
        )
        val parsed = HidReportDescriptorParser.parse(bytes)
        assertTrue(parsed.usesNumberedReports(HidReportType.INPUT))
        assertTrue(parsed.hasReportId(HidReportType.FEATURE, 0x2A))
        assertTrue(parsed.hasReportId(HidReportType.FEATURE, 0x2B))
        assertEquals(16, parsed.expectedReportBytes(HidReportType.INPUT, 0x2A))
        assertEquals(8, parsed.expectedReportBytes(HidReportType.FEATURE, 0x2B))
    }

    @Test
    fun `handles truncated and excessive items safely`() {
        val truncated = byteArrayOf(0x06, 0x59, 0xFF.toByte(), 0x09)
        val parsed = HidReportDescriptorParser.parse(truncated)
        assertTrue(parsed.warnings.isNotEmpty())
    }
}
