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
    val packageName: String,
    val appUid: Int,
    val appPid: Int,
    val pathEnv: String?,
    val candidateProbes: List<SuCandidateProbe>,
    val mountInfoLines: List<String>,
    val execProbe: SuExecProbeResult?,
    val classification: String
) {
    fun formatReport(): String = buildString {
        appendLine("Package=$packageName, UID=$appUid, PID=$appPid")
        appendLine("PATH=${pathEnv ?: "<null>"}")
        appendLine("Classification=$classification")
        appendLine("--- Candidate Probes ---")
        candidateProbes.forEach { p ->
            appendLine(
                "${p.path}: exists=${p.exists}, isFile=${p.isFile}, canExec=${p.canExecute}, " +
                    "abs=${p.absolutePath}, canon=${p.canonicalPath ?: "N/A"}" +
                    (p.error?.let { ", err=$it" } ?: "")
            )
        }
        appendLine("--- /proc/self/mountinfo (filtered) ---")
        if (mountInfoLines.isEmpty()) {
            appendLine("<no matching mountinfo lines>")
        } else {
            mountInfoLines.forEach { appendLine(it) }
        }
        appendLine("--- Exec Probe (${execProbe?.attemptedPath ?: "/system/bin/su"} -c id) ---")
        if (execProbe == null) {
            appendLine("Skipped.")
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

    fun readFilteredMountInfo(): List<String> {
        val keywords = listOf("system", "/su", "ksu", "kernelsu", "overlay", "magisk", "apatch")
        return runCatching {
            File("/proc/self/mountinfo").useLines { lines ->
                lines.filter { line ->
                    val lower = line.lowercase()
                    keywords.any { kw -> lower.contains(kw) }
                }.take(25).toList()
            }
        }.getOrElse { err ->
            listOf("Failed to read /proc/self/mountinfo: ${err.javaClass.simpleName}: ${err.message}")
        }
    }

    fun classifyDiagnostic(
        probes: List<SuCandidateProbe>,
        execProbe: SuExecProbeResult?
    ): String {
        if (execProbe != null && execProbe.exitCode == 0 && execProbe.stdout.contains("uid=0")) {
            return "ROOT_GRANTED"
        }
        val anyExists = probes.any { it.exists }
        val anyExec = probes.any { it.canExecute }
        val excLower = (execProbe?.exception ?: "").lowercase()
        val stderrLower = (execProbe?.stderr ?: "").lowercase()
        return when {
            !anyExists && (excLower.contains("no such file") || excLower.contains("error=2")) ->
                "BINARY_NOT_VISIBLE (su absent in app namespace / KernelSU sucompat inactive for this UID)"
            anyExists && !anyExec ->
                "PERMISSION_DENIED (su visible but not executable)"
            execProbe != null && (excLower.contains("permission") || stderrLower.contains("denied") || execProbe.exitCode != null) ->
                "PERMISSION_DENIED (exec failed or su denied)"
            else -> "BINARY_NOT_VISIBLE"
        }
    }

    suspend fun runFullDiagnostics(
        packageName: String = "unknown",
        launcher: RootLauncher = RootLauncher(),
        probeFn: (String) -> SuCandidateProbe = ::probeCandidate
    ): RootDiagnosticReport = withContext(Dispatchers.IO) {
        val uid = runCatching { Process.myUid() }.getOrDefault(-1)
        val pid = runCatching { Process.myPid() }.getOrDefault(-1)
        val pathEnv = System.getenv("PATH")

        val probes = launcher.candidatePaths().map(probeFn)
        val mountLines = readFilteredMountInfo()
        val probeTarget = probes.firstOrNull { it.exists }?.path ?: "/system/bin/su"
        val execProbe = probeSuId(probeTarget)
        val classification = classifyDiagnostic(probes, execProbe)

        val report = RootDiagnosticReport(
            packageName = packageName,
            appUid = uid,
            appPid = pid,
            pathEnv = pathEnv,
            candidateProbes = probes,
            mountInfoLines = mountLines,
            execProbe = execProbe,
            classification = classification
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
