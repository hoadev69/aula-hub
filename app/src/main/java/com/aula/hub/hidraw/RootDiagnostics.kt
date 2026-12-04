package com.aula.hub.hidraw

import android.os.Process
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class SuCandidateProbe(
    val path: String,
    val exists: Boolean,
    val isFile: Boolean,
    val canExecute: Boolean,
    val absolutePath: String,
    val canonicalPath: String?,
    val error: String?
)

data class SuExecProbeResult(
    val attemptedPath: String,
    val exitCode: Int?,
    val timedOut: Boolean,
    val stdout: String,
    val stderr: String,
    val exception: String?
)

data class RootDiagnosticReport(
    val appUid: Int,
    val appPid: Int,
    val pathEnv: String?,
    val candidateProbes: List<SuCandidateProbe>,
    val execProbe: SuExecProbeResult?
) {
    fun formatReport(): String = buildString {
        appendLine("App UID=$appUid, PID=$appPid")
        appendLine("PATH=${pathEnv ?: "<null>"}")
        appendLine("--- Candidate Probes ---")
        candidateProbes.forEach { p ->
            appendLine(
                "${p.path}: exists=${p.exists}, isFile=${p.isFile}, canExec=${p.canExecute}, " +
                    "abs=${p.absolutePath}, canon=${p.canonicalPath ?: "N/A"}" +
                    (p.error?.let { ", err=$it" } ?: "")
            )
        }
        appendLine("--- Exec Probe (${execProbe?.attemptedPath ?: "candidate"} -c id) ---")
        if (execProbe == null) {
            appendLine("Skipped (no visible candidate).")
        } else {
            appendLine(
                "path=${execProbe.attemptedPath}, exit=${execProbe.exitCode}, timedOut=${execProbe.timedOut}, " +
                    "stdout='${execProbe.stdout.trim()}', stderr='${execProbe.stderr.trim()}'" +
                    (execProbe.exception?.let { ", exc=$it" } ?: "")
            )
        }
    }
}

object RootDiagnostics {
    private const val TAG = "RootDiagnostics"
    private const val PROBE_TIMEOUT_SECONDS = 5L

    fun probeCandidate(path: String): SuCandidateProbe {
        val file = File(path)
        var exists = false
        var isFile = false
        var canExec = false
        var absPath = path
        var canonPath: String? = null
        var errMsg: String? = null

        try {
            absPath = file.absolutePath
            exists = file.exists()
            isFile = file.isFile
            canExec = file.canExecute()
            if (exists) {
                canonPath = file.canonicalPath
            }
        } catch (t: Throwable) {
            errMsg = "${t.javaClass.simpleName}: ${t.message}"
        }

        return SuCandidateProbe(
            path = path,
            exists = exists,
            isFile = isFile,
            canExecute = canExec,
            absolutePath = absPath,
            canonicalPath = canonPath,
            error = errMsg
        )
    }

    suspend fun runFullDiagnostics(
        launcher: RootLauncher = RootLauncher(),
        probeFn: (String) -> SuCandidateProbe = ::probeCandidate
    ): RootDiagnosticReport = withContext(Dispatchers.IO) {
        val uid = runCatching { Process.myUid() }.getOrDefault(-1)
        val pid = runCatching { Process.myPid() }.getOrDefault(-1)
        val pathEnv = System.getenv("PATH")

        val probes = launcher.candidatePaths().map(probeFn)
        val visibleCandidate = probes.firstOrNull { it.exists }?.path
            ?: if (probes.any { it.path == "/system/bin/su" }) "/system/bin/su" else null

        val execProbe = visibleCandidate?.let { suPath ->
            if (probes.firstOrNull { it.path == suPath }?.exists == true) {
                probeSuId(suPath)
            } else {
                null
            }
        }

        val report = RootDiagnosticReport(
            appUid = uid,
            appPid = pid,
            pathEnv = pathEnv,
            candidateProbes = probes,
            execProbe = execProbe
        )
        runCatching { Log.d(TAG, report.formatReport()) }
        report
    }

    private fun probeSuId(suPath: String): SuExecProbeResult {
        var proc: java.lang.Process? = null
        return try {
            proc = ProcessBuilder(listOf(suPath, "-c", "id"))
                .redirectErrorStream(false)
                .start()

            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val outThread = Thread({
                runCatching {
                    proc.inputStream.bufferedReader().use { stdoutBuf.append(it.readText()) }
                }
            }, "diag-stdout").apply { isDaemon = true; start() }
            val errThread = Thread({
                runCatching {
                    proc.errorStream.bufferedReader().use { stderrBuf.append(it.readText()) }
                }
            }, "diag-stderr").apply { isDaemon = true; start() }

            val finished = proc.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                outThread.join(300)
                errThread.join(300)
                SuExecProbeResult(
                    attemptedPath = suPath,
                    exitCode = null,
                    timedOut = true,
                    stdout = stdoutBuf.toString(),
                    stderr = stderrBuf.toString(),
                    exception = "Timed out after ${PROBE_TIMEOUT_SECONDS}s"
                )
            } else {
                outThread.join(500)
                errThread.join(500)
                SuExecProbeResult(
                    attemptedPath = suPath,
                    exitCode = proc.exitValue(),
                    timedOut = false,
                    stdout = stdoutBuf.toString(),
                    stderr = stderrBuf.toString(),
                    exception = null
                )
            }
        } catch (t: Throwable) {
            SuExecProbeResult(
                attemptedPath = suPath,
                exitCode = null,
                timedOut = false,
                stdout = "",
                stderr = "",
                exception = "${t.javaClass.simpleName}: ${t.message}"
            )
        } finally {
            proc?.let { p ->
                runCatching { p.outputStream.close() }
                runCatching { p.inputStream.close() }
                runCatching { p.errorStream.close() }
                if (p.isAlive) {
                    runCatching { p.destroyForcibly() }
                }
            }
        }
    }
}
