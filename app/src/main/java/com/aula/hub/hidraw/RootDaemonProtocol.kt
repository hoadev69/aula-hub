package com.aula.hub.hidraw

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

object RootDaemonProtocol {
    const val MAGIC = 0x41554C41 // "AULA"
    const val MAX_FRAME_SIZE = 1024 * 1024

    // Requests (App -> Root Daemon)
    const val CMD_PING: Byte = 0x01
    const val CMD_ENUMERATE: Byte = 0x02
    const val CMD_OPEN: Byte = 0x03
    const val CMD_CLOSE: Byte = 0x04
    const val CMD_SEND_OUTPUT: Byte = 0x05
    const val CMD_SEND_FEATURE: Byte = 0x06
    const val CMD_GET_FEATURE: Byte = 0x07
    const val CMD_SHUTDOWN: Byte = 0x0F

    // Responses & Async Events (Root Daemon -> App)
    const val RSP_OK: Byte = 0x50
    const val RSP_ERROR: Byte = 0x51
    const val EVT_INPUT_REPORT: Byte = 0x60
    const val EVT_DEVICE_DISCONNECTED: Byte = 0x61

    data class Frame(
        val requestId: Int,
        val opcode: Byte,
        val payload: ByteArray
    )

    fun writeFrame(out: OutputStream, frame: Frame) {
        val bodyLen = 4 + 1 + frame.payload.size
        val header = ByteArrayOutputStream(8 + frame.payload.size)
        val dos = DataOutputStream(header)
        dos.writeInt(MAGIC)
        dos.writeInt(bodyLen)
        dos.writeInt(frame.requestId)
        dos.writeByte(frame.opcode.toInt())
        dos.write(frame.payload)
        dos.flush()
        synchronized(out) {
            out.write(header.toByteArray())
            out.flush()
        }
    }

    fun readFrame(input: InputStream): Frame? {
        val dis = DataInputStream(input)
        val magic = try {
            dis.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (magic != MAGIC) {
            throw IllegalStateException("Invalid RootDaemonProtocol magic: 0x%08X".format(magic))
        }
        val bodyLen = dis.readInt()
        if (bodyLen < 5 || bodyLen > MAX_FRAME_SIZE) {
            throw IllegalStateException("Invalid frame bodyLen: $bodyLen")
        }
        val requestId = dis.readInt()
        val opcode = dis.readByte()
        val payloadLen = bodyLen - 5
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            dis.readFully(payload)
        }
        return Frame(requestId = requestId, opcode = opcode, payload = payload)
    }

    fun encodeStringAndBytes(first: String, second: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeUTF(first)
        dos.writeInt(second.size)
        dos.write(second)
        dos.flush()
        return baos.toByteArray()
    }

    fun decodeStringAndBytes(payload: ByteArray): Pair<String, ByteArray> {
        val dis = DataInputStream(ByteArrayInputStream(payload))
        val str = dis.readUTF()
        val len = dis.readInt()
        val bytes = ByteArray(len.coerceAtLeast(0))
        if (len > 0) dis.readFully(bytes)
        return str to bytes
    }

    fun encodeFeatureRequest(nodePath: String, reportId: Int, length: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeUTF(nodePath)
        dos.writeInt(reportId)
        dos.writeInt(length)
        dos.flush()
        return baos.toByteArray()
    }

    fun decodeFeatureRequest(payload: ByteArray): Triple<String, Int, Int> {
        val dis = DataInputStream(ByteArrayInputStream(payload))
        val path = dis.readUTF()
        val reportId = dis.readInt()
        val length = dis.readInt()
        return Triple(path, reportId, length)
    }
}
