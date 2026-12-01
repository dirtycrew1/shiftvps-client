package fr.husi.repository

import fr.husi.CORE_SOCKET_NAME
import fr.husi.core.CoreClient
import fr.husi.core.KurpcCoreClient
import fr.husi.ktx.Logs
import fr.husi.platform.PlatformInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val HOST_READY_TIMEOUT = 15.seconds

internal fun startCoreSession(binary: File, directory: File, endpoint: String): Process {
    val socket = if (PlatformInfo.isWindows) {
        endpoint
    } else {
        directory.resolve(CORE_SOCKET_NAME).absolutePath
    }
    val command = listOf(binary.absolutePath, "session", "--dir", directory.absolutePath, "--socket", socket)
    Logs.i("starting core host: ${command.joinToString(" ")}")
    return ProcessBuilder(command)
        .directory(directory)
        .redirectOutput(ProcessBuilder.Redirect.INHERIT)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
}

internal suspend fun waitForCoreSession(process: Process, client: CoreClient, endpoint: String) {
    var lastFailure: Exception? = null
    val ready = withTimeoutOrNull(HOST_READY_TIMEOUT) {
        var retryDelay = 50.milliseconds
        while (process.isAlive) {
            try {
                client.probe()
                return@withTimeoutOrNull true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
            }
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(500.milliseconds)
        }
        throw IOException("husi-core exited before becoming ready (code ${process.exitValue()})", lastFailure)
    }
    if (ready != true) throw IOException("timed out waiting for husi-core session on $endpoint", lastFailure)
}

/** Exercise the installed core and client transport without loading the user's account or settings. */
internal suspend fun checkInstalledCore() {
    val binary = resolvePackagedCoreSibling(husiCoreBinaryName())
        ?: throw IOException("husi-core is missing from the installed application")
    val directory = Files.createTempDirectory("shiftvps-core-check-").toFile()
    try {
        val endpoint = newSessionEndpoint(directory)
        val client = KurpcCoreClient.local { endpoint }
        val process = startCoreSession(binary, directory, endpoint)
        try {
            waitForCoreSession(process, client, endpoint)
        } finally {
            try {
                client.close()
            } finally {
                runCatching { process.outputStream.close() }
                if (!process.waitFor(3, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(3, TimeUnit.SECONDS)
                }
            }
        }
    } finally {
        directory.deleteRecursively()
    }
}
