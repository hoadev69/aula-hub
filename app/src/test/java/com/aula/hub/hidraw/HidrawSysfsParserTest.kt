package com.aula.hub.hidraw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidrawSysfsParserTest {

    @Test
    fun `parses V9 Pro Plus uevent dynamically`() {
        val uevent = """
            DRIVER=hid-generic
            HID_ID=0003:0000320F:000022BA
            HID_NAME=AULA V9 Pro+
            HID_PHYS=usb-0000:00:14.0-1/input2
            MODALIAS=hid:b0003g0001v0000320Fp000022BA
        """.trimIndent()

        val parsed = HidrawSysfsParser.parseUevent(uevent)
        assertNotNull(parsed)
        assertEquals(0x03, parsed!!.busType)
        assertEquals(0x320F, parsed.vendorId)
        assertEquals(0x22BA, parsed.productId)
        assertEquals("AULA V9 Pro+", parsed.hidName)
        assertEquals("usb-0000:00:14.0-1/input2", parsed.hidPhys)
    }

    @Test
    fun `parses interface number hex and matches S75 and V9 profiles including keyboard interface 0`() {
        assertEquals(0, HidrawSysfsParser.parseInterfaceNumber("00\n"))
        assertEquals(2, HidrawSysfsParser.parseInterfaceNumber("02"))
        assertEquals(4, HidrawSysfsParser.parseInterfaceNumber("04"))
        assertNull(HidrawSysfsParser.parseInterfaceNumber(""))

        assertTrue(
            HidrawSysfsParser.matchKnownProfileLabel(0x05AC, 0x024F, 0, null)!!.contains("Keyboard")
        )
        assertTrue(
            HidrawSysfsParser.matchKnownProfileLabel(0x05AC, 0x024F, 4, null)!!.contains("Vendor-Defined")
        )
        assertTrue(
            HidrawSysfsParser.matchKnownProfileLabel(0x320F, 0x22BA, 2, null)!!.contains("Vendor-Defined")
        )
    }

    @Test
    fun `missing HID_ID returns null`() {
        assertNull(HidrawSysfsParser.parseUevent("HID_NAME=Test\n"))
    }

    @Test
    fun `logical device ID is independent of hidrawN and distinguishes duplicate VID PID`() {
        val idA = HidrawSysfsParser.buildLogicalDeviceId(
            vendorId = 0x05AC,
            productId = 0x024F,
            interfaceNumber = 4,
            hidPhys = "usb-0000:00:14.0-1/input4",
            sysfsPath = "/sys/devices/usb1/1-1/1-1:1.4/0003:05AC:024F.0001/hidraw/hidraw7"
        )
        val idAReconnected = HidrawSysfsParser.buildLogicalDeviceId(
            vendorId = 0x05AC,
            productId = 0x024F,
            interfaceNumber = 4,
            hidPhys = "usb-0000:00:14.0-1/input4",
            sysfsPath = "/sys/devices/usb1/1-1/1-1:1.4/0003:05AC:024F.0002/hidraw/hidraw11"
        )
        assertEquals(idA, idAReconnected)

        // Empty HID_PHYS falls back to sysfs device path and separates two identical devices on different ports
        val port1 = HidrawSysfsParser.buildLogicalDeviceId(
            vendorId = 0x320F,
            productId = 0x22BA,
            interfaceNumber = 2,
            hidPhys = "",
            sysfsPath = "/sys/devices/usb1/1-1/1-1:1.2/0003:320F:22BA.0001/hidraw/hidraw2"
        )
        val port2 = HidrawSysfsParser.buildLogicalDeviceId(
            vendorId = 0x320F,
            productId = 0x22BA,
            interfaceNumber = 2,
            hidPhys = "",
            sysfsPath = "/sys/devices/usb1/1-2/1-2:1.2/0003:320F:22BA.0002/hidraw/hidraw5"
        )
        assertTrue(port1 != port2)
    }
}
