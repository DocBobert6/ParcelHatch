package app.parcelhatch

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.annotation.Keep
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

/**
 * Runs as shell UID 2000 in a Shevery UserService process (spec §5.3, §6.2).
 *
 * One operation only: stream the staged APK bytes into a `pm` install
 * session. Commands run as argument arrays via [ProcessBuilder], never as
 * shell strings, so no filename or package name can inject commands. The
 * flag set comes from [InstallPolicy], which never emits installer
 * attribution (`-i` / `--originating-uri` / `--referrer`).
 */
class InstallUserService : IInstallService.Stub {

    /** Required by the server. */
    constructor()

    /** Context constructor, available from API v13; kept for R8. */
    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context)

    override fun destroy() {
        System.exit(0)
    }

    override fun uid(): Int = Os.getuid()

    override fun install(apk: ParcelFileDescriptor, size: Long, progress: IInstallProgress?): String {
        val log = StringBuilder()
        var sessionId: Int? = null
        try {
            val create = runPm(InstallPolicy.installCreateArgs(size), timeoutSeconds = 60)
            log.append(create.output)
            sessionId = InstallPolicy.parseSessionId(create.output)
            if (create.exitCode != 0 || sessionId == null) {
                return failure(log, sessionId)
            }

            val write = runPmStreaming(
                InstallPolicy.installWriteArgs(sessionId, size),
                apk,
                size,
                progress,
                timeoutSeconds = 600,
            )
            log.append(write.output)
            if (write.exitCode != 0) {
                return failure(log, sessionId)
            }

            val commit = runPm(InstallPolicy.installCommitArgs(sessionId), timeoutSeconds = 300)
            log.append(commit.output)
            // After commit the session is consumed either way; no abandon.
            sessionId = null
            return if (commit.exitCode == 0 && commit.output.contains("Success")) {
                "SUCCESS\n$log"
            } else {
                "FAILURE\n$log"
            }
        } catch (t: Throwable) {
            log.append("\nParcelHatch service error: ").append(t.toString())
            return failure(log, sessionId)
        } finally {
            runCatching { apk.close() }
        }
    }

    private fun failure(log: StringBuilder, sessionId: Int?): String {
        if (sessionId != null) {
            val abandon = runCatching {
                runPm(InstallPolicy.installAbandonArgs(sessionId), timeoutSeconds = 30)
            }.getOrNull()
            if (abandon != null) log.append(abandon.output)
        }
        return "FAILURE\n$log"
    }

    private data class PmResult(val exitCode: Int, val output: String)

    private fun runPm(args: List<String>, timeoutSeconds: Long): PmResult {
        val process = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().forEachLine { line ->
                synchronized(output) { output.append(line).append('\n') }
            }
        }
        reader.start()
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            reader.join(2_000)
            synchronized(output) {
                output.append("\nTimed out after ").append(timeoutSeconds).append("s: ")
                    .append(args.joinToString(" ")).append('\n')
            }
            return PmResult(-1, output.toString())
        }
        reader.join(2_000)
        return PmResult(process.exitValue(), output.toString())
    }

    private fun runPmStreaming(
        args: List<String>,
        apk: ParcelFileDescriptor,
        size: Long,
        progress: IInstallProgress?,
        timeoutSeconds: Long,
    ): PmResult {
        val process = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().forEachLine { line ->
                synchronized(output) { output.append(line).append('\n') }
            }
        }
        reader.start()
        var streamError: Throwable? = null
        try {
            FileInputStream(apk.fileDescriptor).use { input ->
                process.outputStream.use { stdin ->
                    val buffer = ByteArray(256 * 1024)
                    var remaining = size
                    var written = 0L
                    var lastReported = 0L
                    while (remaining > 0) {
                        val read = input.read(
                            buffer, 0,
                            minOf(buffer.size.toLong(), remaining).toInt(),
                        )
                        if (read < 0) break
                        stdin.write(buffer, 0, read)
                        remaining -= read
                        written += read
                        // Real streamed bytes for the sheet's progress seam,
                        // throttled so binder traffic stays trivial.
                        if (written - lastReported >= 1024 * 1024 || remaining == 0L) {
                            lastReported = written
                            runCatching { progress?.onProgress(written, size) }
                        }
                    }
                    stdin.flush()
                }
            }
        } catch (t: Throwable) {
            streamError = t
        }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            reader.join(2_000)
            synchronized(output) {
                output.append("\nTimed out streaming APK bytes.\n")
            }
            return PmResult(-1, output.toString())
        }
        reader.join(2_000)
        if (streamError != null) {
            synchronized(output) {
                output.append("\nStream error: ").append(streamError.toString()).append('\n')
            }
            return PmResult(-1, output.toString())
        }
        return PmResult(process.exitValue(), output.toString())
    }
}
