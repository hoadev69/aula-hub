package com.aula.hub.hidraw

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root-privileged daemon entry point invoked via:
 *   su -c "CLASSPATH=<apk> /system/bin/app_process /system/bin com.aula.hub.hidraw.RootDaemonMain <jniLibPath>"
 *
 * Communicates with RootHidService over stdin/stdout binary framing.
 */
object RootDaemonMain {

    private class OpenHandle(
        val nodePath: String,
        val fd: Int,
        val running: AtomicBoolean = AtomicBoolean(true),
        @Volatile var readerThread: Thread? = null
    )

    private val openHandles = ConcurrentHashMap<String, OpenHandle>()

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("Missing native library path argument.")
            return
        }
        NativeHidraw.loadFrom(args[0])

        val input = System.`in`
        // Reserve raw fd 1 for binary IPC frames and redirect System.out to stderr
        // so any accidental stdout log cannot corrupt the protocol stream.
        val output = FileOutputStream(FileDescriptor.out)
        System.setOut(System.err)

        while (true) {
            val frame = try {
                RootDaemonProtocol.readFrame(input) ?: break
            } catch (t: Throwable) {
                break
            }

            if (frame.opcode == RootDaemonProtocol.CMD_SHUTDOWN) {
                closeAllHandles()
                RootDaemonProtocol.writeFrame(
                    output,
                    RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, ByteArray(0))
                )
                break
            }

            try {
                when (frame.opcode) {
                    RootDaemonProtocol.CMD_PING -> {
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, "OK".toByteArray())
                        )
                    }
                    RootDaemonProtocol.CMD_ENUMERATE -> {
                        val payload = enumerateSysfsHidraw()
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, payload)
                        )
                    }
                    RootDaemonProtocol.CMD_OPEN -> {
                        val nodePath = String(frame.payload, Charsets.UTF_8)
                        openNode(nodePath, output)
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, ByteArray(0))
                        )
                    }
                    RootDaemonProtocol.CMD_CLOSE -> {
                        val nodePath = String(frame.payload, Charsets.UTF_8)
                        closeNode(nodePath)
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, ByteArray(0))
                        )
                    }
                    RootDaemonProtocol.CMD_SEND_OUTPUT -> {
                        val (nodePath, data) = RootDaemonProtocol.decodeStringAndBytes(frame.payload)
                        val handle = openHandles[nodePath]
                            ?: throw IllegalStateException("HIDRAW device not opened: $nodePath")
                        val written = NativeHidraw.nativeWrite(handle.fd, data, data.size)
                        if (written < 0) {
                            throw IllegalStateException(
                                "write($nodePath) failed: ${NativeHidraw.nativeStrError(written)} ($written)"
                            )
                        }
                        val outBuf = ByteArrayOutputStream(4).apply {
                            DataOutputStream(this).writeInt(written)
                        }.toByteArray()
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, outBuf)
                        )
                    }
                    RootDaemonProtocol.CMD_SEND_FEATURE -> {
                        val (nodePath, data) = RootDaemonProtocol.decodeStringAndBytes(frame.payload)
                        val handle = openHandles[nodePath]
                            ?: throw IllegalStateException("HIDRAW device not opened: $nodePath")
                        val rc = NativeHidraw.nativeSendFeatureReport(handle.fd, data, data.size)
                        if (rc < 0) {
                            throw IllegalStateException(
                                "HIDIOCSFEATURE($nodePath) failed: ${NativeHidraw.nativeStrError(rc)} ($rc)"
                            )
                        }
                        val outBuf = ByteArrayOutputStream(4).apply {
                            DataOutputStream(this).writeInt(rc)
                        }.toByteArray()
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, outBuf)
                        )
                    }
                    RootDaemonProtocol.CMD_GET_FEATURE -> {
                        val (nodePath, reportId, length) = RootDaemonProtocol.decodeFeatureRequest(frame.payload)
                        val handle = openHandles[nodePath]
                            ?: throw IllegalStateException("HIDRAW device not opened: $nodePath")
                        val bufSize = length.coerceIn(2, 4096)
                        val buf = ByteArray(bufSize)
                        buf[0] = (reportId and 0xFF).toByte()
                        val rc = NativeHidraw.nativeReceiveFeatureReport(handle.fd, buf, buf.size)
                        if (rc < 0) {
                            throw IllegalStateException(
                                "HIDIOCGFEATURE($nodePath, id=0x%02X) failed: ${NativeHidraw.nativeStrError(rc)} ($rc)"
                                    .format(reportId)
                            )
                        }
                        val resultBytes = buf.copyOf(rc.coerceAtMost(buf.size))
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_OK, resultBytes)
                        )
                    }
                    else -> {
                        throw IllegalArgumentException("Unknown opcode: ${frame.opcode}")
                    }
                }
            } catch (t: Throwable) {
                val msg = (t.message ?: t.javaClass.simpleName).toByteArray(Charsets.UTF_8)
                RootDaemonProtocol.writeFrame(
                    output,
                    RootDaemonProtocol.Frame(frame.requestId, RootDaemonProtocol.RSP_ERROR, msg)
                )
            }
        }
        closeAllHandles()
    }

    private fun enumerateSysfsHidraw(): ByteArray {
        val sysfsRoot = File("/sys/class/hidraw")
        val nodes = sysfsRoot.listFiles()
            ?.filter { it.name.startsWith("hidraw") }
            ?.sortedBy { it.name.removePrefix("hidraw").toIntOrNull() ?: Int.MAX_VALUE }
            ?: emptyList()

        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeInt(nodes.size)

        for (nodeDir in nodes) {
            val nodeName = nodeDir.name
            val devNodePath = "/dev/$nodeName"
            val ueventFile = File(nodeDir, "device/uevent")
            val ueventText = runCatching { ueventFile.readText() }.getOrElse { "" }
            val interfaceNumHex = findInterfaceNumberHex(nodeDir) ?: ""
            val usbProductName = HidrawSysfsParser.findUsbProductName(File(nodeDir, "device"))
            val reportDescFile = File(nodeDir, "device/report_descriptor")
            val descBytes = runCatching { reportDescFile.readBytes() }.getOrElse { ByteArray(0) }
            val canonicalSysfs = runCatching { nodeDir.canonicalPath }.getOrElse { nodeDir.absolutePath }

            dos.writeUTF(nodeName)
            dos.writeUTF(devNodePath)
            dos.writeUTF(canonicalSysfs)
            dos.writeUTF(ueventText)
            dos.writeUTF(interfaceNumHex)
            dos.writeUTF(usbProductName)
            dos.writeInt(descBytes.size)
            dos.write(descBytes)
        }
        dos.flush()
        return baos.toByteArray()
    }

    private fun findInterfaceNumberHex(hidrawDir: File): String? {
        var current: File? = runCatching { File(hidrawDir, "device").canonicalFile }.getOrNull()
        repeat(6) {
            if (current == null) return null
            val bInterfaceNum = File(current, "bInterfaceNumber")
            if (bInterfaceNum.exists() && bInterfaceNum.isFile) {
                return runCatching { bInterfaceNum.readText().trim() }.getOrNull()
            }
            current = current?.parentFile
        }
        return null
    }

    private fun openNode(nodePath: String, output: java.io.OutputStream) {
        if (openHandles.containsKey(nodePath)) return
        val fd = NativeHidraw.nativeOpen(nodePath)
        if (fd < 0) {
            throw IllegalStateException("open($nodePath) failed: ${NativeHidraw.nativeStrError(fd)} ($fd)")
        }
        val handle = OpenHandle(nodePath = nodePath, fd = fd)
        openHandles[nodePath] = handle

        val thread = Thread({
            val buf = ByteArray(1024)
            while (handle.running.get()) {
                val n = NativeHidraw.nativeReadPoll(handle.fd, buf, 200)
                if (n > 0) {
                    val payload = RootDaemonProtocol.encodeStringAndBytes(nodePath, buf.copyOf(n))
                    runCatching {
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(0, RootDaemonProtocol.EVT_INPUT_REPORT, payload)
                        )
                    }
                } else if (n < 0) {
                    // Device disconnected or fatal I/O error
                    handle.running.set(false)
                    openHandles.remove(nodePath)
                    NativeHidraw.nativeClose(handle.fd)
                    runCatching {
                        RootDaemonProtocol.writeFrame(
                            output,
                            RootDaemonProtocol.Frame(
                                0,
                                RootDaemonProtocol.EVT_DEVICE_DISCONNECTED,
                                nodePath.toByteArray(Charsets.UTF_8)
                            )
                        )
                    }
                    break
                }
            }
        }, "hidraw-reader-$nodePath").apply {
            isDaemon = true
            start()
        }
        handle.readerThread = thread
    }

    private fun closeNode(nodePath: String) {
        val handle = openHandles.remove(nodePath) ?: return
        handle.running.set(false)
        runCatching { handle.readerThread?.join(500) }
        NativeHidraw.nativeClose(handle.fd)
    }

    private fun closeAllHandles() {
        val keys = openHandles.keys.toList()
        keys.forEach { closeNode(it) }
    }
}
