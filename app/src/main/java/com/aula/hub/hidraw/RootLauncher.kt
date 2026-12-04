package com.aula.hub.hidraw

import java.io.File

enum class RootErrorCode {
    ROOT_BINARY_NOT_FOUND,
    ROOT_PERMISSION_DENIED,
    ROOT_DAEMON_START_FAILED,
    ROOT_START_TIMEOUT
}

class RootLaunchException(
    val code: RootErrorCode,
    message: String,
    cause: Throwable? = null
) : IllegalStateException("[$code] $message", cause)

interface ExecutableResolver {
    fun isExecutable(path: String): Boolean
}

interface RootProcessStarter {
    fun start(command: List<String>): Process
}

object DefaultExecutableResolver : ExecutableResolver {
    override fun isExecutable(path: String): Boolean {
        val file = File(path)
        return file.exists() && file.canExecute()
    }
}

object DefaultRootProcessStarter : RootProcessStarter {
    override fun start(command: List<String>): Process =
        ProcessBuilder(command).redirectErrorStream(false).start()
}

/**
 * Discovers the `su` executable across common Android root locations (KernelSU / KernelSU Next / Magisk)
 * without relying solely on the app's PATH, and builds the root daemon launch command.
 */
class RootLauncher(
    private val executableResolver: ExecutableResolver = DefaultExecutableResolver,
    private val processStarter: RootProcessStarter = DefaultRootProcessStarter,
    private val pathEnvProvider: () -> String? = { System.getenv("PATH") }
) {
    fun candidatePaths(): List<String> {
        val candidates = linkedSetOf<String>()
        candidates.addAll(STANDARD_SU_PATHS)

        val pathEnv = pathEnvProvider()
        if (!pathEnv.isNullOrBlank()) {
            pathEnv.split(File.pathSeparatorChar)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { dir ->
                    candidates.add("${dir.trimEnd('/')}/su")
                }
        }
        return candidates.toList()
    }

    fun resolveSuExecutable(): String? =
        candidatePaths().firstOrNull { executableResolver.isExecutable(it) }

    fun buildDaemonCommand(
        suPath: String,
        apkPath: String,
        nativeLibPath: String
    ): List<String> {
        val quotedApk = HidrawReportCodec.shellSingleQuote(apkPath)
        val quotedLib = HidrawReportCodec.shellSingleQuote(nativeLibPath)
        val shellCmd =
            "CLASSPATH=$quotedApk /system/bin/app_process /system/bin com.aula.hub.hidraw.RootDaemonMain $quotedLib"
        return listOf(suPath, "-c", shellCmd)
    }

    fun launchDaemonProcess(apkPath: String, nativeLibPath: String): Process {
        val suPath = resolveSuExecutable()
            ?: throw RootLaunchException(
                RootErrorCode.ROOT_BINARY_NOT_FOUND,
                "No su executable found in standard locations (${STANDARD_SU_PATHS.joinToString()}) or PATH."
            )
        val command = buildDaemonCommand(suPath, apkPath, nativeLibPath)
        return try {
            processStarter.start(command)
        } catch (t: Throwable) {
            throw RootLaunchException(
                RootErrorCode.ROOT_DAEMON_START_FAILED,
                "Failed to execute $suPath: ${t.message}",
                t
            )
        }
    }

    companion object {
        val STANDARD_SU_PATHS = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/debug_ramdisk/su"
        )

        fun classifyEarlyExitError(exitCode: Int?, stderr: String): RootErrorCode {
            val lower = stderr.lowercase()
            val daemonFailureHint = lower.contains("unsatisfiedlinkerror") ||
                lower.contains("classnotfoundexception") ||
                lower.contains("noclassdeffounderror") ||
                lower.contains("app_process") ||
                lower.contains("missing native library")
            if (daemonFailureHint) {
                return RootErrorCode.ROOT_DAEMON_START_FAILED
            }
            val deniedHint = lower.contains("denied") ||
                lower.contains("permission") ||
                lower.contains("not allowed") ||
                exitCode == 1 ||
                exitCode == 13
            return if (deniedHint) {
                RootErrorCode.ROOT_PERMISSION_DENIED
            } else {
                RootErrorCode.ROOT_DAEMON_START_FAILED
            }
        }
    }
}
