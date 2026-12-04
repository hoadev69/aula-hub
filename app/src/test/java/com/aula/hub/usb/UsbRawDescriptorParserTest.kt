package com.aula.hub.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbRawDescriptorParserTest {

    private fun configDescriptor(configValue: Int, totalLength: Int): ByteArray = byteArrayOf(
        0x09, 0x02,
        (totalLength and 0xFF).toByte(), ((totalLength ushr 8) and 0xFF).toByte(),
        0x01, configValue.toByte(), 0x00, 0x80.toByte(), 0x32
    )

    private fun interfaceDescriptor(
        interfaceNumber: Int,
        altSetting: Int,
        numEndpoints: Int,
        interfaceClass: Int = 0x03,
        subclass: Int = 0x00,
        protocol: Int = 0x00
    ): ByteArray = byteArrayOf(
        0x09, 0x04,
        interfaceNumber.toByte(),
        altSetting.toByte(),
        numEndpoints.toByte(),
        interfaceClass.toByte(),
        subclass.toByte(),
        protocol.toByte(),
        0x00
    )

    private fun hidDescriptor(
        bcdHid: Int = 0x0111,
        countryCode: Int = 0x00,
        subordinates: List<Pair<Int, Int>>
    ): ByteArray {
        val length = 6 + subordinates.size * 3
        val bytes = ByteArray(length)
        bytes[0] = length.toByte()
        bytes[1] = 0x21
        bytes[2] = (bcdHid and 0xFF).toByte()
        bytes[3] = ((bcdHid ushr 8) and 0xFF).toByte()
        bytes[4] = countryCode.toByte()
        bytes[5] = subordinates.size.toByte()
        subordinates.forEachIndexed { idx, (type, len) ->
            val base = 6 + idx * 3
            bytes[base] = type.toByte()
            bytes[base + 1] = (len and 0xFF).toByte()
            bytes[base + 2] = ((len ushr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun endpointDescriptor(address: Int = 0x81, maxPacket: Int = 64): ByteArray = byteArrayOf(
        0x07, 0x05,
        address.toByte(), 0x03,
        (maxPacket and 0xFF).toByte(), ((maxPacket ushr 8) and 0xFF).toByte(),
        0x01
    )

    private fun concat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (p in parts) {
            p.copyInto(out, pos)
            pos += p.size
        }
        return out
    }

    @Test
    fun `valid configuration with one HID interface`() {
        val intf = interfaceDescriptor(0, 0, 1, 0x03, 0x01, 0x01)
        val hid = hidDescriptor(0x0111, 0, listOf(0x22 to 65))
        val ep = endpointDescriptor(0x81, 8)
        val totalLen = 9 + intf.size + hid.size + ep.size
        val raw = concat(configDescriptor(1, totalLen), intf, hid, ep)

        val result = UsbRawDescriptorParser.parse(raw)
        assertTrue(result.isAvailable)
        assertTrue(result.isComplete)
        assertEquals(1, result.configurationCount)
        assertEquals(1, result.interfaceCount)
        assertEquals(1, result.endpointCount)
        assertEquals(1, result.hidDescriptors.size)

        val info = result.findHidDescriptor(0, 0)
        assertNotNull(info)
        assertEquals("1.11", info!!.bcdHidFormatted)
        assertEquals(65, info.reportDescriptorLength)
        assertEquals(0x01, info.interfaceSubclass)
        assertEquals(0x01, info.interfaceProtocol)
    }

    @Test
    fun `multiple HID interfaces`() {
        val i0 = interfaceDescriptor(0, 0, 1, 0x03, 0x01, 0x01)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x22 to 65))
        val e0 = endpointDescriptor(0x81, 8)

        val i1 = interfaceDescriptor(1, 0, 2, 0x03, 0x00, 0x00)
        val h1 = hidDescriptor(0x0110, 0, listOf(0x22 to 34))
        val e1 = endpointDescriptor(0x82, 32)
        val e2 = endpointDescriptor(0x02, 32)

        val body = concat(i0, h0, e0, i1, h1, e1, e2)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertTrue(result.isComplete)
        assertEquals(2, result.hidDescriptors.size)
        assertEquals(65, result.findHidDescriptor(0, 0)?.reportDescriptorLength)
        assertEquals(34, result.findHidDescriptor(1, 0)?.reportDescriptorLength)
    }

    @Test
    fun `multiple alternate settings`() {
        val i0Alt0 = interfaceDescriptor(0, 0, 1, 0x03, 0x01, 0x02)
        val h0Alt0 = hidDescriptor(0x0111, 0, listOf(0x22 to 50))
        val i0Alt1 = interfaceDescriptor(0, 1, 1, 0x03, 0x00, 0x00)
        val h0Alt1 = hidDescriptor(0x0111, 0, listOf(0x22 to 120))

        val body = concat(i0Alt0, h0Alt0, i0Alt1, h0Alt1)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertEquals(2, result.hidDescriptors.size)
        assertEquals(50, result.findHidDescriptor(0, 0)?.reportDescriptorLength)
        assertEquals(120, result.findHidDescriptor(0, 1)?.reportDescriptorLength)
    }

    @Test
    fun `multiple subordinate descriptors`() {
        val i0 = interfaceDescriptor(0, 0, 1, 0x03, 0x00, 0x00)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x23 to 16, 0x22 to 88))
        val body = concat(i0, h0)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        val info = result.findHidDescriptor(0, 0)
        assertNotNull(info)
        assertEquals(2, info!!.numDescriptors)
        assertEquals(2, info.subordinateDescriptors.size)
        assertEquals(88, info.reportDescriptorLength)
    }

    @Test
    fun `truncated descriptors are handled safely`() {
        val i0 = interfaceDescriptor(0, 0, 1)
        val full = concat(configDescriptor(1, 27), i0, byteArrayOf(0x09, 0x21, 0x11)) // truncated HID

        val result = UsbRawDescriptorParser.parse(full)
        assertTrue(result.isAvailable)
        assertFalse(result.isComplete)
        assertTrue(result.warnings.isNotEmpty())
        assertTrue(result.hidDescriptors.isEmpty())
    }

    @Test
    fun `invalid bLength stops parser without infinite loop`() {
        val raw = byteArrayOf(
            0x09, 0x02, 0x12, 0x00, 0x01, 0x01, 0x00, 0x80.toByte(), 0x32,
            0x00, 0x04 // bLength = 0 is invalid
        )

        val result = UsbRawDescriptorParser.parse(raw)
        assertTrue(result.isAvailable)
        assertFalse(result.isComplete)
        assertTrue(result.warnings.any { it.contains("bLength=0") })
    }

    @Test
    fun `HID descriptor with no Report Descriptor entry`() {
        val i0 = interfaceDescriptor(0, 0, 0)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x23 to 24)) // Physical descriptor only, no 0x22
        val body = concat(i0, h0)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        val info = result.findHidDescriptor(0, 0)
        assertNotNull(info)
        assertNull(info!!.reportDescriptorLength)
    }

    @Test
    fun `unknown descriptor types are skipped cleanly`() {
        val i0 = interfaceDescriptor(0, 0, 0)
        val unknown = byteArrayOf(0x05, 0x29, 0x01, 0x02, 0x03)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x22 to 42))
        val body = concat(i0, unknown, h0)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertTrue(result.isComplete)
        assertTrue(0x29 in result.unknownDescriptorTypes)
        assertEquals(42, result.findHidDescriptor(0, 0)?.reportDescriptorLength)
    }

    @Test
    fun `interface number not equal to its array position`() {
        val i3 = interfaceDescriptor(interfaceNumber = 3, altSetting = 0, numEndpoints = 1)
        val h3 = hidDescriptor(0x0111, 0, listOf(0x22 to 34))
        val body = concat(i3, h3)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertNull(result.findHidDescriptor(0, 0))
        assertEquals(34, result.findHidDescriptor(3, 0)?.reportDescriptorLength)
    }

    @Test
    fun `two configurations with correct boundaries`() {
        val i0 = interfaceDescriptor(0, 0, 0)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x22 to 30))
        val body1 = concat(i0, h0)
        val cfg1 = concat(configDescriptor(1, 9 + body1.size), body1)

        val i1 = interfaceDescriptor(0, 0, 0)
        val h1 = hidDescriptor(0x0111, 0, listOf(0x22 to 55))
        val body2 = concat(i1, h1)
        val cfg2 = concat(configDescriptor(2, 9 + body2.size), body2)

        val result = UsbRawDescriptorParser.parse(concat(cfg1, cfg2))
        assertTrue(result.isComplete)
        assertEquals(2, result.configurationCount)
        assertEquals(2, result.hidDescriptors.size)
        assertEquals(1, result.hidDescriptors[0].configurationValue)
        assertEquals(2, result.hidDescriptors[1].configurationValue)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `incorrect configuration wTotalLength triggers boundary warning`() {
        val i0 = interfaceDescriptor(0, 0, 0)
        val h0 = hidDescriptor(0x0111, 0, listOf(0x22 to 30))
        val body1 = concat(i0, h0)
        // Declare wTotalLength larger than actual config1 bytes before config2 starts
        val cfg1 = concat(configDescriptor(1, 9 + body1.size + 10), body1)
        val cfg2 = concat(configDescriptor(2, 9 + body1.size), body1)

        val result = UsbRawDescriptorParser.parse(concat(cfg1, cfg2))
        assertFalse(result.isComplete)
        assertTrue(result.warnings.any { it.contains("Configuration 1") && it.contains("ended at offset") })
    }

    @Test
    fun `wTotalLength smaller than configuration bLength`() {
        val raw = configDescriptor(1, 4)
        val result = UsbRawDescriptorParser.parse(raw)
        assertFalse(result.isComplete)
        assertTrue(result.warnings.any { it.contains("smaller than bLength") })
    }

    @Test
    fun `truncated HID subordinate descriptor entries`() {
        val i0 = interfaceDescriptor(0, 0, 0)
        // bLength=9 holds only 1 subordinate entry, but bNumDescriptors=2
        val malformedHid = byteArrayOf(
            0x09, 0x21,
            0x11, 0x01,
            0x00,
            0x02,
            0x22, 0x22, 0x00
        )
        val body = concat(i0, malformedHid)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertFalse(result.isComplete)
        assertTrue(result.warnings.any { it.contains("bNumDescriptors=2") })
        assertEquals(1, result.hidDescriptors.first().subordinateDescriptors.size)
    }

    @Test
    fun `HID descriptor before any interface`() {
        val orphanHid = hidDescriptor(0x0111, 0, listOf(0x22 to 34))
        val raw = concat(configDescriptor(1, 9 + orphanHid.size), orphanHid)

        val result = UsbRawDescriptorParser.parse(raw)
        assertFalse(result.isComplete)
        assertTrue(result.hidDescriptors.isEmpty())
        assertTrue(result.warnings.any { it.contains("without a preceding Interface descriptor") })
    }

    @Test
    fun `HID descriptor under non-HID interface is rejected`() {
        val vendorIntf = interfaceDescriptor(0, 0, 0, interfaceClass = 0xFF)
        val hid = hidDescriptor(0x0111, 0, listOf(0x22 to 34))
        val body = concat(vendorIntf, hid)
        val raw = concat(configDescriptor(1, 9 + body.size), body)

        val result = UsbRawDescriptorParser.parse(raw)
        assertFalse(result.isComplete)
        assertTrue(result.hidDescriptors.isEmpty())
        assertTrue(result.warnings.any { it.contains("non-HID interface") })
    }

    @Test
    fun `empty and undersized raw descriptor arrays`() {
        val emptyRes = UsbRawDescriptorParser.parse(ByteArray(0))
        assertFalse(emptyRes.isAvailable)
        assertFalse(emptyRes.isComplete)

        val nullRes = UsbRawDescriptorParser.parse(null)
        assertFalse(nullRes.isAvailable)

        val oneByteRes = UsbRawDescriptorParser.parse(byteArrayOf(0x09))
        assertTrue(oneByteRes.isAvailable)
        assertFalse(oneByteRes.isComplete)
        assertTrue(oneByteRes.warnings.any { it.contains("Truncated descriptor header") })

        val shortIntfRes = UsbRawDescriptorParser.parse(byteArrayOf(0x05, 0x04, 0x00, 0x00, 0x00))
        assertFalse(shortIntfRes.isComplete)
        assertTrue(shortIntfRes.warnings.any { it.contains("too short") })
    }
}
