package com.aula.hub.hidraw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class RootLauncherTest {

    private class FakeProcess : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() {}
    }

    @Test
    fun `discovers su across standard locations and PATH without relying only on PATH`() {
        val resolver1 = object : ExecutableResolver {
            override fun isExecutable(path: String): Boolean = path == "/debug_ramdisk/su"
        }
        val launcher1 = RootLauncher(
            executableResolver = resolver1,
            pathEnvProvider = { null }
        )
        assertEquals("/debug_ramdisk/su", launcher1.resolveSuExecutable())

        val resolver2 = object : ExecutableResolver {
            override fun isExecutable(path: String): Boolean = path == "/custom/ksu/bin/su"
        }
        val launcher2 = RootLauncher(
            executableResolver = resolver2,
            pathEnvProvider = { "/vendor/bin:/custom/ksu/bin" }
        )
        assertEquals("/custom/ksu/bin/su", launcher2.resolveSuExecutable())
    }

    @Test
    fun `throws ROOT_BINARY_NOT_FOUND when no su executable exists`() {
        val launcher = RootLauncher(
            executableResolver = object : ExecutableResolver {
                override fun isExecutable(path: String): Boolean = false
            },
            pathEnvProvider = { "/system/bin:/system/xbin" }
        )
        assertNull(launcher.resolveSuExecutable())

        val ex = assertThrows(RootLaunchException::class.java) {
            launcher.launchDaemonProcess("/data/app/base.apk", "/data/app/lib/arm64/libhidraw_jni.so")
        }
        assertEquals(RootErrorCode.ROOT_BINARY_NOT_FOUND, ex.code)
    }

    @Test
    fun `classifies root permission denied`() {
        assertEquals(
            RootErrorCode.ROOT_PERMISSION_DENIED,
            RootLauncher.classifyEarlyExitError(1, "su: Permission denied")
        )
        assertEquals(
            RootErrorCode.ROOT_PERMISSION_DENIED,
            RootLauncher.classifyEarlyExitError(13, "")
        )
    }

    @Test
    fun `classifies daemon startup failure when process fails or throws IOException`() {
        assertEquals(
            RootErrorCode.ROOT_DAEMON_START_FAILED,
            RootLauncher.classifyEarlyExitError(1, "java.lang.UnsatisfiedLinkError: dlopen failed")
        )

        val launcher = RootLauncher(
            executableResolver = object : ExecutableResolver {
                override fun isExecutable(path: String): Boolean = path == "/system/bin/su"
            },
            processStarter = object : RootProcessStarter {
                override fun start(command: List<String>): Process {
                    throw IOException("exec failed")
                }
            }
        )
        val ex = assertThrows(RootLaunchException::class.java) {
            launcher.launchDaemonProcess("/data/app/base.apk", "/data/app/lib/arm64/libhidraw_jni.so")
        }
        assertEquals(RootErrorCode.ROOT_DAEMON_START_FAILED, ex.code)
    }

    @Test
    fun `timeout exception carries ROOT_START_TIMEOUT code`() {
        val ex = RootLaunchException(RootErrorCode.ROOT_START_TIMEOUT, "Timed out waiting for PING")
        assertEquals(RootErrorCode.ROOT_START_TIMEOUT, ex.code)
        assertTrue(ex.message!!.contains("ROOT_START_TIMEOUT"))
    }

    @Test
    fun `builds quoted daemon launch command and launches process`() {
        var capturedCmd: List<String>? = null
        val launcher = RootLauncher(
            executableResolver = object : ExecutableResolver {
                override fun isExecutable(path: String): Boolean = path == "/system/bin/su"
            },
            processStarter = object : RootProcessStarter {
                override fun start(command: List<String>): Process {
                    capturedCmd = command
                    return FakeProcess()
                }
            }
        )

        launcher.launchDaemonProcess("/data/app/a b/base.apk", "/data/app/lib/arm64/libhidraw_jni.so")
        val cmd = capturedCmd!!
        assertEquals(3, cmd.size)
        assertEquals("/system/bin/su", cmd[0])
        assertEquals("-c", cmd[1])
        assertTrue(cmd[2].contains("CLASSPATH='/data/app/a b/base.apk'"))
        assertTrue(cmd[2].contains("/system/bin/app_process /system/bin com.aula.hub.hidraw.RootDaemonMain"))
        assertTrue(cmd[2].contains("'/data/app/lib/arm64/libhidraw_jni.so'"))
    }

    @Test
    fun `diagnostic report formats candidate probes, mountinfo, and classification`() {
        val report = RootDiagnosticReport(
            packageName = "com.aula.hub",
            appUid = 10444,
            appPid = 12345,
            pathEnv = "/product/bin:/apex/com.android.runtime/bin",
            candidateProbes = listOf(
                SuCandidateProbe(
                    path = "/system/bin/su",
                    exists = false,
                    isFile = false,
                    canExecute = false,
                    absolutePath = "/system/bin/su",
                    canonicalPath = null,
                    error = null
                )
            ),
            mountInfoLines = listOf("8409 8370 254:7 / /system_ext ro,relatime"),
            execProbe = SuExecProbeResult(
                attemptedPath = "/system/bin/su",
                exitCode = null,
                timedOut = false,
                stdout = "",
                stderr = "",
                exception = "IOException: error=2, No such file or directory"
            ),
            classification = "BINARY_NOT_VISIBLE"
        )
        val formatted = report.formatReport()
        assertTrue(formatted.contains("Package=com.aula.hub, UID=10444, PID=12345"))
        assertTrue(formatted.contains("/system/bin/su: exists=false"))
        assertTrue(formatted.contains("/system_ext"))
        assertTrue(formatted.contains("Classification=BINARY_NOT_VISIBLE"))
    }
}
