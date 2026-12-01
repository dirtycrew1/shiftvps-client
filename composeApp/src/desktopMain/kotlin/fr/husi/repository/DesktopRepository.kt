package fr.husi.repository

import fr.husi.ktx.invariantDirectoryPathString
import fr.husi.platform.PlatformInfo
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.UUID

fun resolveDesktopRepository(): DesktopRepository = resolveRepository() as DesktopRepository

open class DesktopRepository(
    val dataDir: File,
    /**
     * Identifies a secondary instance started with `--many`, which owns a
     * private core host instead of the well-known one. Null for the primary
     * instance — the single-instance lock guarantees there is only one, so it
     * keeps `core/` itself and stays the host CLI subcommands dial.
     */
    private val instanceId: String? = null,
) : Repository {

    override val isMainProcess: Boolean = true
    override val isBgProcess: Boolean = true
    override val isTv = false

    /**
     * Root of everything the out-of-process core host owns, and the working
     * directory of the primary instance's host. See [coreRunDir].
     */
    val coreDir: File by lazy {
        dataDir.resolve("core").apply { mkdirs() }
    }

    /**
     * Where this instance's session host keeps plugin files and, on Unix, the
     * socket. Secondary instances own a private directory.
     */
    val coreRunDir: File by lazy {
        val dir = instanceId?.let { coreDir.resolve(INSTANCE_DIR_NAME).resolve(it) } ?: coreDir
        dir.apply { mkdirs() }
    }

    /**
     * Directory or Windows pipe that the core client dials. The controller can
     * point it at the daemon endpoint while a privileged daemon is live.
     */
    @Volatile
    private var coreSocketBasePathOverride: String? = null

    val sessionSocketBasePath: String by lazy { newSessionEndpoint(coreRunDir) }

    fun releaseCoreRunDir() {
        if (instanceId == null) return
        coreRunDir.deleteRecursively()
    }

    fun pruneStaleCoreRunDirs() {
        val instancesDir = coreDir.resolve(INSTANCE_DIR_NAME)
        val leftovers = instancesDir.listFiles() ?: return
        for (dir in leftovers) {
            if (dir == coreRunDir) continue
            val pid = dir.name.toLongOrNull() ?: continue
            if (ProcessHandle.of(pid).map { it.isAlive }.orElse(false)) continue
            dir.deleteRecursively()
        }
    }

    var coreSocketBasePath: String
        get() = coreSocketBasePathOverride ?: sessionSocketBasePath
        set(value) {
            coreSocketBasePathOverride = value
        }

    fun resetCoreSocketBasePath() {
        coreSocketBasePathOverride = null
    }

    internal val coreHostController by lazy {
        CoreHostController(this)
    }

    val coreHostState: StateFlow<CoreHostState>
        get() = coreHostController.hostState

    /**
     * Re-probe / attach to a system daemon after elevated install or update.
     * Stops a session-mode service if one was running; leaves a daemon-hosted
     * service alone. See [CoreHostController.reattachDaemon].
     */
    suspend fun reattachDaemon() {
        coreHostController.reattachDaemon()
    }

    suspend fun attachDaemonWhileStopped(): CoreHostState = coreHostController.attachDaemonWhileStopped()

    val isServiceActiveForManagedConnect: Boolean
        get() = coreHostController.serviceActive

    /**
     * Take over a daemon owned by another local user. See
     * [CoreHostController.takeOverDaemon].
     */
    suspend fun takeOverDaemon() {
        coreHostController.takeOverDaemon()
    }

    override val cacheDir: File by lazy {
        dataDir.resolve("cache").apply { mkdirs() }
    }

    override val filesDir: File by lazy {
        dataDir.resolve("files").apply { mkdirs() }
    }

    override val externalAssetsDir: File by lazy {
        dataDir.resolve("external").apply { mkdirs() }
    }

    override fun resolveDatabaseFile(name: String): File {
        return dataDir.resolve(name)
    }

    override fun startService() {
        coreHostController.start()
    }

    override fun reloadService() {
        coreHostController.reload()
    }

    override fun reloadServiceIfRunning() {
        coreHostController.reloadIfRunning()
    }

    override fun stopService() {
        coreHostController.stop()
    }

    companion object {
        private const val INSTANCE_DIR_NAME = "instances"

        fun currentInstanceId(): String = ProcessHandle.current().pid().toString()
    }
}

internal fun newSessionEndpoint(directory: File): String {
    return if (PlatformInfo.isWindows) {
        // A per-instance name avoids collisions and does not expose a predictable pipe.
        val id = UUID.randomUUID().toString().replace("-", "")
        """\\.\pipe\shiftvps-session-$id"""
    } else {
        directory.invariantDirectoryPathString()
    }
}
