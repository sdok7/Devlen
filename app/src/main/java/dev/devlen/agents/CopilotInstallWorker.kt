package dev.devlen.agents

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
import dev.devlen.bootstrap.InstalledEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

internal class CopilotInstallWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val environment = InstalledEnvironment.find(applicationContext)
            ?: return Result.failure(errorData("Install Debian before installing Copilot CLI."))
        val platform = when (environment.architecture) {
            "aarch64" -> "arm64"
            "x86_64" -> "x64"
            else -> return Result.failure(
                errorData("Copilot CLI requires a 64-bit ARM or x86_64 Debian environment."),
            )
        }

        val downloadDirectory = File(applicationContext.cacheDir, "copilot-download")
        val stagingDirectory = File(applicationContext.filesDir, "copilot-cli.staging")
        return try {
            setForeground(createForegroundInfo())
            Files.createDirectories(downloadDirectory.toPath())
            deleteTree(stagingDirectory)
            report(0, "Checking the latest Copilot CLI release")
            val release = getRelease(platform)
            val archive = File(downloadDirectory, "copilot-${release.version}-$platform.tar.gz")
            downloadAndVerify(release, archive)

            report(92, "Extracting Copilot CLI")
            Files.createDirectories(stagingDirectory.toPath())
            val stagedBinary = File(stagingDirectory, "copilot")
            extractBinary(archive, stagedBinary)

            val binary = File(environment.rootfs, "usr/local/bin/copilot")
            Files.createDirectories(binary.parentFile!!.toPath())
            moveReplacing(stagedBinary, binary)
            File(environment.rootfs, "usr/local/bin/copilot.version")
                .writeText(release.version)
            deleteTree(stagingDirectory)
            deleteTree(downloadDirectory)
            report(100, "Copilot CLI is ready")
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            deleteTree(stagingDirectory)
            deleteTree(downloadDirectory)
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                Result.failure(errorData(error.message ?: "Copilot CLI installation failed."))
            }
        }
    }

    private suspend fun getRelease(platform: String): Release = withContext(Dispatchers.IO) {
        val connection = (URL(RELEASE_API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECTION_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Devlen-Android")
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IOException("Could not check the Copilot CLI release.")
            }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val version = json.getString("tag_name")
            val expectedName = "copilot-linux-$platform.tar.gz"
            val assets = json.getJSONArray("assets")
            val asset = (0 until assets.length())
                .map(assets::getJSONObject)
                .firstOrNull { it.optString("name") == expectedName }
                ?: throw IOException("The latest Copilot CLI release has no $expectedName asset.")
            val digest = asset.optString("digest")
                .removePrefix("sha256:")
                .takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
                ?: throw IOException("The Copilot CLI release did not provide a valid SHA-256.")
            val url = asset.getString("browser_download_url")
            if (!url.startsWith(RELEASE_DOWNLOAD_PREFIX)) {
                throw IOException("The Copilot CLI release asset URL is not trusted.")
            }
            val size = asset.getLong("size")
            if (version.isBlank() || size <= 0) {
                throw IOException("The Copilot CLI release metadata is invalid.")
            }
            Release(version, url, digest.lowercase(), size)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadAndVerify(release: Release, target: File) =
        withContext(Dispatchers.IO) {
            if (target.isFile && target.length() == release.size &&
                sha256(target) == release.sha256
            ) {
                return@withContext
            }
            Files.deleteIfExists(target.toPath())
            val partial = File(target.parentFile, "${target.name}.partial")
            Files.deleteIfExists(partial.toPath())
            val connection = (URL(release.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECTION_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                if (connection.responseCode !in 200..299) {
                    throw IOException("Copilot CLI download failed with HTTP ${connection.responseCode}.")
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
                            if (downloaded > release.size) {
                                throw IOException("The Copilot CLI download is larger than expected.")
                            }
                            output.write(buffer, 0, read)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                                report(
                                    (downloaded * DOWNLOAD_PROGRESS_MAX / release.size)
                                        .toInt()
                                        .coerceIn(0, DOWNLOAD_PROGRESS_MAX),
                                    "Downloading Copilot CLI ${release.version}",
                                )
                                lastReport = now
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            if (partial.length() != release.size) {
                Files.deleteIfExists(partial.toPath())
                throw IOException("The Copilot CLI download size did not match the release.")
            }
            report(85, "Verifying Copilot CLI checksum")
            if (sha256(partial) != release.sha256) {
                Files.deleteIfExists(partial.toPath())
                throw IOException("Copilot CLI checksum verification failed.")
            }
            Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }

    private fun extractBinary(archive: File, destination: File) {
        var foundBinary = false
        GzipCompressorInputStream(archive.inputStream()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    val name = entry.name.removePrefix("./").trimEnd('/')
                    if (name != "copilot") continue
                    if (foundBinary || !entry.isFile || entry.size <= 0) {
                        throw IOException("The Copilot CLI archive contains an invalid binary entry.")
                    }
                    destination.outputStream().buffered().use { output ->
                        tar.copyTo(output)
                    }
                    foundBinary = true
                }
            }
        }
        if (!foundBinary) throw IOException("The Copilot CLI archive did not contain its executable.")
        Files.setPosixFilePermissions(
            destination.toPath(),
            setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
            ),
        )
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
                    "Copilot CLI installation",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Installing Copilot CLI")
            .setContentText("Downloading and verifying the official release.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private fun moveReplacing(source: File, destination: File) {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun deleteTree(directory: File) {
        if (directory.exists()) {
            Files.walk(directory.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder<java.nio.file.Path>())
                    .forEach { path -> Files.deleteIfExists(path) }
            }
        }
    }

    private fun errorData(message: String): Data =
        Data.Builder().putString(ERROR_KEY, message).build()

    private data class Release(
        val version: String,
        val url: String,
        val sha256: String,
        val size: Long,
    )

    companion object {
        const val WORK_NAME = "install-copilot-cli"
        const val PROGRESS_KEY = "progress"
        const val PHASE_KEY = "phase"
        const val ERROR_KEY = "error"
        private const val RELEASE_API_URL =
            "https://api.github.com/repos/github/copilot-cli/releases/latest"
        private const val RELEASE_DOWNLOAD_PREFIX =
            "https://github.com/github/copilot-cli/releases/download/"
        private const val NOTIFICATION_CHANNEL = "copilot-cli-install"
        private const val NOTIFICATION_ID = 103
        private const val CONNECTION_TIMEOUT_MS = 30_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 500
        private const val DOWNLOAD_PROGRESS_MAX = 80
        private const val MAX_RETRIES = 3
    }
}
