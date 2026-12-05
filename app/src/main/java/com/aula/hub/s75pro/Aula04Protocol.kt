package com.aula.hub.s75pro

/**
 * Pure Kotlin implementation of the AULA "04" keyboard protocol (S75 Pro),
 * derived from verified frames in Livvaa AulaToolkit (`src/shared/protocols/aula04.ts`
 * and `src/main/hid/drivers/aula04Driver.ts`).
 *
 * Independent of Android UI and HIDRAW transport.
 */
object Aula04Protocol {

    const val USB_REPORT_SIZE = 64
    const val DONGLE_REPORT_SIZE = 32
    const val DONGLE_MAX_DATA_BYTES = 28
    const val DONGLE_SHORT_USB_PREFIX_BYTES = 14
    const val DONGLE_BLOCK_FRAMES = 21
    const val DONGLE_BLOCK_CHUNK_BYTES = 28
    const val DONGLE_LAST_CHUNK_LEN = 0x10
    const val BLOCK_SIZE = 0x240 // 576 bytes = 9 x 64-byte packets
    const val LIVE_PACKETS = 8

    const val CMD_DELAY_MS = 35L
    const val DONGLE_RESPONSE_TIMEOUT_MS = 300L
    const val USER_LIGHT_MODE = 0x80

    const val USB_CMD_HEADER: Byte = 0x04
    const val USB_ACK_OK: Int = 0x01
    const val USB_ACK_BUSY: Int = 0xFF
    const val TAG_BYTE_0: Byte = 0xAA.toByte()
    const val TAG_BYTE_1: Byte = 0x55.toByte()

    object UsbOp {
        const val BEGIN = 0x18
        const val END = 0x02
        const val APPLY = 0xF0
        const val LIGHT = 0x13
        const val SETTINGS = 0x17
        const val TIME = 0x28
        const val KEYMAP = 0x11
        const val KEYMAP_FN = 0x27
        const val USER_LIGHT = 0x23
        const val USER_LIGHT_READ = 0xF5
        const val LIVE_LIGHT = 0x20
        const val MACRO_BEGIN = 0x19
        const val MACRO = 0x15
        const val SCREEN = 0x72
    }

    object DongleCmd {
        const val LIGHT = 0x05
        const val SETTINGS = 0x07
        const val MACRO = 0x09
        const val TIME = 0x0C
        const val KEYMAP = 0x10
        const val KEYMAP_FN = 0x12
        const val USER_LIGHT = 0x14
        const val BATTERY = 0x20
    }

    data class UsbFeatureAck(
        val raw: ByteArray,
        val header: Int,
        val op: Int,
        val b2: Int,
        val status: Int
    ) {
        val isSuccessAck: Boolean get() = status == USB_ACK_OK
        val isRetryableBusy: Boolean get() = status == USB_ACK_BUSY

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is UsbFeatureAck) return false
            return raw.contentEquals(other.raw)
        }

        override fun hashCode(): Int = raw.contentHashCode()
    }

    data class DongleFrame(
        val cmd: Int,
        val len: Int,
        val seq: Int,
        val data: ByteArray,
        val checksum: Int,
        val checksumValid: Boolean
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DongleFrame) return false
            return cmd == other.cmd &&
                len == other.len &&
                seq == other.seq &&
                checksum == other.checksum &&
                checksumValid == other.checksumValid &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = cmd
            result = 31 * result + len
            result = 31 * result + seq
            result = 31 * result + data.contentHashCode()
            result = 31 * result + checksum
            result = 31 * result + checksumValid.hashCode()
            return result
        }
    }

    // ---- USB Wired (64-byte Feature Report, Report ID 0) ----

    fun encodeUsbCommand(op: Int, b2: Int = 0, count: Int = 0): ByteArray {
        require(op in 0..0xFF) { "USB op out of byte range: $op" }
        require(b2 in 0..0xFF) { "USB b2 out of byte range: $b2" }
        require(count in 0..0xFFFF) { "USB count out of uint16 range: $count" }

        val buf = ByteArray(USB_REPORT_SIZE)
        buf[0] = USB_CMD_HEADER
        buf[1] = op.toByte()
        buf[2] = b2.toByte()
        buf[8] = (count and 0xFF).toByte()
        buf[9] = ((count ushr 8) and 0xFF).toByte()
        return buf
    }

    /**
     * Decodes a 64-byte USB Feature Report response (also tolerates a 65-byte buffer
     * with a leading 0x00 reportId byte if returned by a raw hidraw ioctl).
     */
    fun decodeUsbFeatureResponse(raw: ByteArray, expectedOp: Int? = null): UsbFeatureAck {
        val body = when (raw.size) {
            USB_REPORT_SIZE -> raw.copyOf()
            USB_REPORT_SIZE + 1 -> {
                require(raw[0].toInt() == 0) {
                    "Unexpected leading Report ID 0x%02X in 65-byte USB Feature response".format(raw[0].toInt() and 0xFF)
                }
                raw.copyOfRange(1, raw.size)
            }
            else -> throw IllegalArgumentException(
                "Invalid USB Feature response length: ${raw.size} (expected $USB_REPORT_SIZE)"
            )
        }
        val header = body[0].toInt() and 0xFF
        val op = body[1].toInt() and 0xFF
        val b2 = body[2].toInt() and 0xFF
        val status = body[3].toInt() and 0xFF
        if (expectedOp != null) {
            require(op == (expectedOp and 0xFF)) {
                "USB Feature response op mismatch: expected 0x%02X, got 0x%02X".format(expectedOp and 0xFF, op)
            }
        }
        return UsbFeatureAck(raw = body, header = header, op = op, b2 = b2, status = status)
    }

    fun encodeUsbLightPayload(
        mode: Int,
        red: Int = 255,
        green: Int = 255,
        blue: Int = 255,
        colorful: Boolean = false,
        brightness: Int = 5,
        speed: Int = 3,
        direction: Int = 0
    ): ByteArray {
        val buf = ByteArray(USB_REPORT_SIZE)
        buf[0] = (mode and 0xFF).toByte()
        buf[1] = (red and 0xFF).toByte()
        buf[2] = (green and 0xFF).toByte()
        buf[3] = (blue and 0xFF).toByte()
        buf[8] = if (colorful) 1 else 0
        buf[9] = (brightness and 0xFF).toByte()
        buf[10] = (speed and 0xFF).toByte()
        buf[11] = (direction and 0xFF).toByte()
        writeTag(buf, USB_REPORT_SIZE - 2)
        return buf
    }

    fun encodeUsbBarPayload(mode: Int): ByteArray {
        val buf = ByteArray(USB_REPORT_SIZE)
        buf[0] = (mode and 0xFF).toByte()
        writeTag(buf, USB_REPORT_SIZE - 2)
        return buf
    }

    fun encodeUsbSettingsPayload(
        winLock: Boolean = false,
        altF4: Boolean = false,
        altTab: Boolean = false,
        fnSwitch: Int = 0,
        sleep: Int = 0,
        response: Int = 1
    ): ByteArray {
        val buf = ByteArray(USB_REPORT_SIZE)
        buf[0] = 0x00
        buf[1] = 0x01
        buf[2] = if (winLock) 1 else 0
        buf[3] = if (altF4) 1 else 0
        buf[4] = if (altTab) 1 else 0
        buf[5] = (fnSwitch and 0xFF).toByte()
        buf[6] = (sleep and 0xFF).toByte()
        buf[8] = (response and 0xFF).toByte()
        writeTag(buf, USB_REPORT_SIZE - 2)
        return buf
    }

    fun encodeUsbTimePayload(
        yearTwoDigits: Int,
        month: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        second: Int,
        dayOfWeek: Int,
        slot: Int = 1
    ): ByteArray {
        val buf = ByteArray(USB_REPORT_SIZE)
        buf[0] = 0x00
        buf[1] = (slot and 0xFF).toByte()
        buf[2] = 0x5A
        buf[3] = (yearTwoDigits and 0xFF).toByte()
        buf[4] = (month and 0xFF).toByte()
        buf[5] = (dayOfMonth and 0xFF).toByte()
        buf[6] = (hour and 0xFF).toByte()
        buf[7] = (minute and 0xFF).toByte()
        buf[8] = (second and 0xFF).toByte()
        buf[9] = 0x00
        buf[10] = (dayOfWeek and 0xFF).toByte()
        writeTag(buf, USB_REPORT_SIZE - 2)
        return buf
    }

    // ---- 2.4G Receiver (32-byte Input/Output Report, Report ID 0) ----

    fun computeDongleChecksum(frame: ByteArray): Int {
        require(frame.size >= DONGLE_REPORT_SIZE - 1) {
            "Frame too short for 2.4G checksum: ${frame.size}"
        }
        var sum = 0
        for (i in 0 until DONGLE_REPORT_SIZE - 1) {
            sum += frame[i].toInt() and 0xFF
        }
        return sum and 0xFF
    }

    fun encodeDongleFrame(
        cmd: Int,
        len: Int,
        seq: Int,
        data: ByteArray = ByteArray(0)
    ): ByteArray {
        require(cmd in 0..0xFF) { "2.4G cmd out of byte range: $cmd" }
        require(len in 0..0xFF) { "2.4G len out of byte range: $len" }
        require(seq in 0..0xFF) { "2.4G seq out of byte range: $seq" }
        require(data.size <= DONGLE_MAX_DATA_BYTES) {
            "2.4G frame data exceeds $DONGLE_MAX_DATA_BYTES bytes: ${data.size}"
        }

        val buf = ByteArray(DONGLE_REPORT_SIZE)
        buf[0] = cmd.toByte()
        buf[1] = len.toByte()
        buf[2] = seq.toByte()
        data.copyInto(buf, destinationOffset = 3)
        buf[31] = computeDongleChecksum(buf).toByte()
        return buf
    }

    fun encodeDongleBatteryRequest(seq: Int = 0): ByteArray =
        encodeDongleFrame(cmd = DongleCmd.BATTERY, len = 0x01, seq = seq)

    /**
     * Short 2.4G command carrying the first 14 bytes of a 64-byte USB payload + AA 55.
     */
    fun encodeDongleShort(cmd: Int, usbPayload: ByteArray): ByteArray {
        require(usbPayload.size >= DONGLE_SHORT_USB_PREFIX_BYTES) {
            "USB payload too short for dongleShort: ${usbPayload.size}"
        }
        val data = ByteArray(DONGLE_MAX_DATA_BYTES)
        usbPayload.copyInto(data, destinationOffset = 0, startIndex = 0, endIndex = DONGLE_SHORT_USB_PREFIX_BYTES)
        writeTag(data, DONGLE_SHORT_USB_PREFIX_BYTES)
        return encodeDongleFrame(cmd = cmd, len = 0x10, seq = 0, data = data)
    }

    /**
     * Splits a 576-byte block into 21 x 28-byte 2.4G frames (seq 0..20; last frame len = 0x10).
     */
    fun encodeDongleBlock(cmd: Int, block: ByteArray): List<ByteArray> {
        require(block.size == BLOCK_SIZE) {
            "2.4G block must be $BLOCK_SIZE bytes, got ${block.size}"
        }
        return (0 until DONGLE_BLOCK_FRAMES).map { idx ->
            val start = idx * DONGLE_BLOCK_CHUNK_BYTES
            val end = (start + DONGLE_BLOCK_CHUNK_BYTES).coerceAtMost(block.size)
            val chunk = block.copyOfRange(start, end)
            val len = if (idx == DONGLE_BLOCK_FRAMES - 1) DONGLE_LAST_CHUNK_LEN else DONGLE_BLOCK_CHUNK_BYTES
            encodeDongleFrame(cmd = cmd, len = len, seq = idx, data = chunk)
        }
    }

    /**
     * Decodes a 32-byte 2.4G Input Report (also tolerates 33-byte buffer with leading 0x00 reportId).
     */
    fun decodeDongleFrame(raw: ByteArray, requireValidChecksum: Boolean = false): DongleFrame {
        val body = when (raw.size) {
            DONGLE_REPORT_SIZE -> raw.copyOf()
            DONGLE_REPORT_SIZE + 1 -> {
                require(raw[0].toInt() == 0) {
                    "Unexpected leading Report ID 0x%02X in 33-byte 2.4G response".format(raw[0].toInt() and 0xFF)
                }
                raw.copyOfRange(1, raw.size)
            }
            else -> throw IllegalArgumentException(
                "Invalid 2.4G frame length: ${raw.size} (expected $DONGLE_REPORT_SIZE)"
            )
        }
        val cmd = body[0].toInt() and 0xFF
        val len = body[1].toInt() and 0xFF
        val seq = body[2].toInt() and 0xFF
        val data = body.copyOfRange(3, 3 + DONGLE_MAX_DATA_BYTES)
        val checksum = body[31].toInt() and 0xFF
        val expectedChecksum = computeDongleChecksum(body)
        val valid = checksum == expectedChecksum
        if (requireValidChecksum) {
            require(valid) {
                "Invalid 2.4G frame checksum: expected 0x%02X, got 0x%02X".format(expectedChecksum, checksum)
            }
        }
        return DongleFrame(
            cmd = cmd,
            len = len,
            seq = seq,
            data = data,
            checksum = checksum,
            checksumValid = valid
        )
    }

    /**
     * Matches `radioOnce` in `aula04Driver.ts`: `body[0] === frame[0] && body[1] === frame[1] && body[2] === frame[2]`.
     */
    fun matchesDongleRequest(request: ByteArray, response: ByteArray): Boolean {
        if (request.size < 3 || response.size < 3) return false
        return request[0] == response[0] &&
            request[1] == response[1] &&
            request[2] == response[2]
    }

    /**
     * Extracts battery percentage from a 2.4G BATTERY (0x20) response:
     * `r[0] == 0x20 && r[3] != 0 -> min(100, r[3])`, otherwise null.
     */
    fun decodeBatteryPercent(frame: DongleFrame): Int? {
        if (frame.cmd != DongleCmd.BATTERY || frame.data.isEmpty()) return null
        val rawLevel = frame.data[0].toInt() and 0xFF
        return if (rawLevel > 0) rawLevel.coerceAtMost(100) else null
    }

    fun toHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    private fun writeTag(buf: ByteArray, offset: Int) {
        buf[offset] = TAG_BYTE_0
        buf[offset + 1] = TAG_BYTE_1
    }
}
