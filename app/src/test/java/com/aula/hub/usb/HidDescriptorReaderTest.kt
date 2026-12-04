package com.aula.hub.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidDescriptorReaderTest {

    @Test
    fun `alternate setting keys do not collide in inspection map`() {
        val key0 = UsbInterfaceKey(interfaceNumber = 0, alternateSetting = 0)
        val key1 = UsbInterfaceKey(interfaceNumber = 0, alternateSetting = 1)
        val map = mapOf(
            key0 to "alt0",
            key1 to "alt1"
        )
        assertEquals("alt0", map[UsbInterfaceKey(0, 0)])
        assertEquals("alt1", map[UsbInterfaceKey(0, 1)])
        assertEquals(2, map.size)
    }

    @Test
    fun `wDescriptorLength boundary values are validated`() {
        assertNotNull(HidDescriptorReader.validateExpectedReportLength(0))
        assertNotNull(HidDescriptorReader.validateExpectedReportLength(-1))
        assertNull(HidDescriptorReader.validateExpectedReportLength(1))
        assertNull(HidDescriptorReader.validateExpectedReportLength(16384))
        assertNotNull(HidDescriptorReader.validateExpectedReportLength(16385))
        assertNotNull(HidDescriptorReader.validateExpectedReportLength(65535))
    }

    @Test
    fun `short Report Descriptor read generates warning and preserves truncated parse`() {
        val warnings = HidDescriptorReader.evaluateReportReadLength(actualBytes = 10, expectedLength = 34)
        assertEquals(1, warnings.size)
        assertTrue(warnings.first().contains("Short Report Descriptor read"))

        // Parse truncated 10-byte prefix of a 34-byte descriptor safely
        val truncated = byteArrayOf(0x06, 0x60, 0xFF.toByte(), 0x09, 0x61, 0xA1.toByte(), 0x01, 0x09, 0x62, 0x15)
        val parsed = HidDescriptorReader.parseReportDescriptor(truncated)
        assertEquals(10, parsed.rawBytes.size)
        assertTrue(parsed.warnings.isNotEmpty())
    }
}
