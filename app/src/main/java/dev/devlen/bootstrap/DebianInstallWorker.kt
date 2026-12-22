package dev.devlen.bootstrap

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class DebianInstallWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val bootstrap = Build.SUPPORTED_ABIS.firstNotNullOfOrNull {
            BootstrapConfig.forAndroidAbi(it)
        } ?: return Result.failure(errorData("This device's CPU architecture is not supported."))

        if (InstalledEnvironment.find(applicationContext) != null) return Result.success()

        val stage = File(applicationContext.filesDir, "$ENVIRONMENT_DIR.staging")
        val destination = File(applicationContext.filesDir, ENVIRONMENT_DIR)
        val backup = File(applicationContext.filesDir, "$ENVIRONMENT_DIR.previous")
        val cache = File(applicationContext.filesDir, "debian-bootstrap-cache")

        return try {
            setForeground(createForegroundInfo())
            deleteTree(stage.toPath())
            Files.createDirectories(stage.toPath())
            Files.createDirectories(cache.toPath())
            report(0, "Preparing the Debian environment")

            val artifacts = bootstrap.packages + bootstrap.rootfs
            val totalBytes = artifacts.sumOf { it.size }
            var completedBytes = 0L
            val prootPrefix = File(stage, "proot")
            for (artifact in artifacts) {
                val phase = if (artifact == bootstrap.rootfs) {
                    "Downloading Debian"
                } else {
                    "Preparing the terminal runtime"
                }
                val archive = downloadArtifact(
                    artifact = artifact,
                    cache = cache,
                    phase = phase,
                    completedBytes = completedBytes,
                    totalBytes = totalBytes,
                )
                if (artifact == bootstrap.rootfs) {
                    report(82, "Extracting Debian")
                    ArchiveExtractor.extractRootfs(
                        archive = archive,
                        destination = File(stage, "rootfs"),
                        architecture = bootstrap.architecture,
                    )
                } else {
                    ArchiveExtractor.extractDebianPackage(archive, prootPrefix)
                    completedBytes += artifact.size
                    report(
                        (completedBytes * DOWNLOAD_PROGRESS_MAX / totalBytes)
                            .toInt()
                            .coerceIn(0, DOWNLOAD_PROGRESS_MAX),
                        phase,
                    )
                }
            }

            report(92, "Checking the Debian shell")
            verifyProot(stage)
            File(stage, ".complete").writeText(
                "${BootstrapConfig.ROOTFS_VERSION}:${bootstrap.architecture}",
            )
            publish(stage, destination, backup)
            deleteTree(cache.toPath())
            report(100, "Debian is ready")
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            deleteTree(stage.toPath())
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                Result.failure(errorData(error.message ?: "Debian installation failed."))
            }
        }
    }

    private suspend fun downloadArtifact(
        artifact: DownloadArtifact,
        cache: File,
        phase: String,
        completedBytes: Long,
        totalBytes: Long,
    ): File = withContext(Dispatchers.IO) {
        val target = File(cache, artifact.fileName)
        if (target.isFile && target.length() == artifact.size &&
            sha256(target).equals(artifact.sha256, ignoreCase = true)
        ) {
            return@withContext target
        }
        Files.deleteIfExists(target.toPath())

        val partial = File(cache, "${artifact.fileName}.partial")
        Files.deleteIfExists(partial.toPath())
        val connection = (URL(artifact.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECTION_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                throw IOException("Download failed with HTTP $responseCode.")
            }
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                    var downloaded = 0L
                    var lastReport = SystemClock.elapsedRealtime()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (downloaded > artifact.size) {
                            throw IOException("Downloaded file is larger than expected.")
                        }
                        output.write(buffer, 0, read)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                            val percent = ((completedBytes + downloaded) * DOWNLOAD_PROGRESS_MAX /
                                totalBytes).toInt().coerceIn(0, DOWNLOAD_PROGRESS_MAX)
                            report(percent, phase)
                            lastReport = now
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }

        if (partial.length() != artifact.size) {
            throw IOException("Downloaded file size did not match the expected size.")
        }
        report(
            ((completedBytes + artifact.size) * DOWNLOAD_PROGRESS_MAX / totalBytes)
                .toInt()
                .coerceIn(0, DOWNLOAD_PROGRESS_MAX),
            "Verifying checksum",
        )
        if (!sha256(partial).equals(artifact.sha256, ignoreCase = true)) {
            Files.deleteIfExists(partial.toPath())
            throw IOException("Checksum verification failed for ${artifact.fileName}.")
        }

        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        target
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }

    private fun verifyProot(stage: File) {
        val prefix = File(stage, "proot")
        val rootfs = File(stage, "rootfs")
        val proot = File(prefix, "bin/proot")
        val loader = File(prefix, "libexec/proot/loader")
        if (!proot.canExecute() || !loader.isFile) {
            throw IOException("The PRoot runtime is incomplete.")
        }
        if (!File(rootfs, "usr/bin/bash").isFile) {
            throw IOException("The Debian shell is missing from the downloaded system.")
        }

        val prootTmp = File(applicationContext.cacheDir, "proot-tmp").apply {
            mkdirs()
        }
        val log = File(applicationContext.cacheDir, "proot-check.log")
        val process = ProcessBuilder(
            proot.absolutePath,
            "--kill-on-exit",
            "--link2symlink",
            "-0",
            "-r",
            rootfs.absolutePath,
            "/usr/bin/true",
        ).redirectErrorStream(true).redirectOutput(log).apply {
            environment().apply {
                put("ANDROID_ROOT", "/system")
                put("ANDROID_DATA", "/data")
                put("LD_LIBRARY_PATH", File(prefix, "lib").absolutePath)
                put("PROOT_LOADER", loader.absolutePath)
                put("PROOT_TMP_DIR", prootTmp.absolutePath)
                put("TMPDIR", prootTmp.absolutePath)
            }
        }.start()

        if (!process.waitFor(PROOT_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("The Debian shell did not start in time.")
        }
        if (process.exitValue() != 0) {
            val detail = log.takeIf { it.isFile }?.readText()?.take(500).orEmpty()
            throw IOException(detail.ifBlank { "The Debian shell failed to start." })
        }
        Files.deleteIfExists(log.toPath())
    }

    private suspend fun report(progress: Int, phase: String) {
        setProgress(
            Data.Builder()
                .putInt(PROGRESS_KEY, progress)
                .putString(PHASE_KEY, phase)
                .build(),
        )
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL,
                    "Debian installation",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Installing Debian")
            .setContentText("Devlen is preparing the terminal environment.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private fun publish(stage: File, destination: File, backup: File) {
        deleteTree(backup.toPath())
        if (destination.exists()) moveDirectory(destination, backup)
        try {
            moveDirectory(stage, destination)
        } catch (error: Exception) {
            if (backup.exists() && !destination.exists()) moveDirectory(backup, destination)
            throw error
        }
        deleteTree(backup.toPath())
    }

    private fun moveDirectory(source: File, destination: File) {
        try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), destination.toPath())
        }
    }

    private fun deleteTree(path: Path) {
        if (!Files.exists(path)) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                if (error != null) throw error
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun errorData(message: String): Data =
        Data.Builder().putString(ERROR_KEY, message).build()

    companion object {
        const val PROGRESS_KEY = "progress"
        const val PHASE_KEY = "phase"
        const val ERROR_KEY = "error"

        private const val NOTIFICATION_CHANNEL = "debian-install"
        private const val NOTIFICATION_ID = 101
        private const val CONNECTION_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 500
        private const val DOWNLOAD_PROGRESS_MAX = 80
        private const val MAX_RETRIES = 3
        private const val PROOT_CHECK_TIMEOUT_SECONDS = 30L
    }
}
