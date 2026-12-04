package com.aula.hub.hidraw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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

    @Test
    fun `findUsbProductName reads nearest USB device product and ignores parent hub or missing product`() {
        val tmpRoot = Files.createTempDirectory("sysfs_test").toFile()
        try {
            val hubDir = File(tmpRoot, "usb2/2-1").apply { mkdirs() }
            File(hubDir, "idVendor").writeText("1d6b\n")
            File(hubDir, "idProduct").writeText("0002\n")
            File(hubDir, "product").writeText("USB Hub\n")

            val usbDevDir = File(hubDir, "2-1.2").apply { mkdirs() }
            File(usbDevDir, "idVendor").writeText("320f\n")
            File(usbDevDir, "idProduct").writeText("22ba\n")
            File(usbDevDir, "product").writeText("AULA-V9Pro+\n")

            val hidDevDir = File(usbDevDir, "2-1.2:1.1/0003:320F:22BA.00F3").apply { mkdirs() }
            assertEquals("AULA-V9Pro+", HidrawSysfsParser.findUsbProductName(hidDevDir))

            // Missing product on nearest USB device must not fall back to parent hub's product
            File(usbDevDir, "product").delete()
            assertEquals("", HidrawSysfsParser.findUsbProductName(hidDevDir))

            // Non-USB device without idVendor/idProduct returns empty
            val btDir = File(tmpRoot, "bt/0005:1234:5678.0001").apply { mkdirs() }
            assertEquals("", HidrawSysfsParser.findUsbProductName(btDir))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
