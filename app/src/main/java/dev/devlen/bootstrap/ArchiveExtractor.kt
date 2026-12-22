package dev.devlen.bootstrap

import android.util.Log
import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission

internal object ArchiveExtractor {
    private data class PendingHardLink(
        val path: Path,
        val targetName: String,
        val entryName: String,
    )

    fun extractRootfs(archive: File, destination: File, architecture: String) {
        val archiveRoot = "debian-bookworm-$architecture"
        XZCompressorInputStream(archive.inputStream()).use { compressed ->
            TarArchiveInputStream(compressed).use { tar ->
                extractTar(tar, destination.toPath()) { entry ->
                    val name = normalizeEntryName(entry.name)
                    if (name.isEmpty() || name == ".") return@extractTar null
                    when {
                        name == archiveRoot -> null
                        name.startsWith("$archiveRoot/") ->
                            name.removePrefix("$archiveRoot/")
                        else -> rejectEntry(
                            entry.name,
                            "path is outside the expected root '$archiveRoot'",
                        )
                    }
                }
            }
        }
    }

    fun extractDebianPackage(archive: File, destination: File) {
        ArArchiveInputStream(archive.inputStream()).use { ar ->
            var entry: ArArchiveEntry? = ar.nextArEntry
            while (entry != null && !entry.name.startsWith("data.tar")) {
                entry = ar.nextArEntry
            }
            val dataEntry = entry ?: throw IOException("Package has no data archive")
            if (!dataEntry.name.endsWith(".xz")) {
                throw IOException("Unsupported package archive: ${dataEntry.name}")
            }

            XZCompressorInputStream(ar).use { compressed ->
                TarArchiveInputStream(compressed).use { tar ->
                    extractTar(tar, destination.toPath()) { tarEntry ->
                        val name = normalizeEntryName(tarEntry.name)
                        val prefix = "data/data/com.termux/files/usr/"
                        when {
                            name.isEmpty() || name == "." -> null
                            tarEntry.isDirectory && name in PACKAGE_PARENT_PATHS -> null
                            tarEntry.isDirectory && name == prefix.removeSuffix("/") -> null
                            name.startsWith(prefix) -> name.removePrefix(prefix)
                            else -> rejectEntry(
                                tarEntry.name,
                                "path is outside the expected PRoot package prefix",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun extractTar(
        tar: TarArchiveInputStream,
        destination: Path,
        mapPath: (TarArchiveEntry) -> String?,
    ) {
        Files.createDirectories(destination)
        val pendingHardLinks = mutableListOf<PendingHardLink>()
        val pendingSymbolicLinks = mutableListOf<Pair<Path, String>>()
        val directories = mutableMapOf<Path, Int>()

        while (true) {
            val entry = tar.nextTarEntry ?: break
            val relative = mapPath(entry) ?: continue
            val output = try {
                resolveInside(destination, relative)
            } catch (error: IOException) {
                rejectEntry(entry.name, error.message ?: "path is not safe")
            }
            when {
                entry.isDirectory -> {
                    Files.createDirectories(output)
                    directories[output] = entry.mode
                }
                entry.isSymbolicLink ->
                    pendingSymbolicLinks += output to entry.linkName
                entry.isLink ->
                    pendingHardLinks += PendingHardLink(output, entry.linkName, entry.name)
                entry.isFile -> {
                    Files.createDirectories(output.parent)
                    Files.newOutputStream(output).use { outputStream ->
                        copyEntry(tar, outputStream, entry.size)
                    }
                    setPermissions(output, entry.mode, directory = false)
                }
                else -> Unit
            }
        }

        pendingHardLinks.forEach { hardLink ->
            val target = try {
                resolveInside(destination, mapPathForLink(hardLink.targetName))
            } catch (error: IOException) {
                rejectEntry(hardLink.entryName, error.message ?: "hard-link target is not safe")
            }
            Files.createDirectories(hardLink.path.parent)
            if (!Files.exists(target)) {
                rejectEntry(
                    hardLink.entryName,
                    "hard-link target does not exist: ${hardLink.targetName}",
                )
            }
            Files.deleteIfExists(hardLink.path)
            Files.createLink(hardLink.path, target)
        }

        pendingSymbolicLinks.forEach { (output, targetName) ->
            Files.createDirectories(output.parent)
            Files.deleteIfExists(output)
            Files.createSymbolicLink(output, Paths.get(targetName))
        }

        directories.forEach { (path, mode) ->
            setPermissions(path, mode, directory = true)
        }
    }

    private fun mapPathForLink(name: String): String {
        val cleaned = normalizeEntryName(name)
        val prefix = "debian-bookworm-"
        if (cleaned.startsWith(prefix)) {
            val firstSlash = cleaned.indexOf('/')
            if (firstSlash >= 0) return cleaned.substring(firstSlash + 1)
        }

        val packagePrefix = "data/data/com.termux/files/usr/"
        return cleaned.removePrefix(packagePrefix)
    }

    private fun normalizeEntryName(name: String): String {
        var cleaned = name
        while (cleaned.startsWith("./")) cleaned = cleaned.removePrefix("./")
        return cleaned.trimEnd('/')
    }

    private fun rejectEntry(name: String, reason: String): Nothing {
        Log.e(TAG, "Rejected archive entry '$name': $reason")
        throw IOException("Rejected archive entry '$name': $reason")
    }

    private fun copyEntry(input: InputStream, output: java.io.OutputStream, size: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = size
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("Unexpected end of archive entry")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun resolveInside(root: Path, relative: String): Path {
        val path = Paths.get(relative)
        if (path.isAbsolute) throw IOException("Absolute archive path: $relative")
        val normalized = path.normalize()
        if (normalized.startsWith("..")) throw IOException("Archive path escapes destination: $relative")
        val resolvedRoot = root.toAbsolutePath().normalize()
        val resolved = resolvedRoot.resolve(normalized).normalize()
        if (!resolved.startsWith(resolvedRoot)) {
            throw IOException("Archive path escapes destination: $relative")
        }
        return resolved
    }

    private fun setPermissions(path: Path, mode: Int, directory: Boolean) {
        val permissions = mutableSetOf<PosixFilePermission>()
        permissions += PosixFilePermission.OWNER_READ
        permissions += PosixFilePermission.OWNER_WRITE
        if (directory || (mode and 0b001_001_001) != 0) {
            permissions += PosixFilePermission.OWNER_EXECUTE
        }
        if ((mode and 0b000_100_000) != 0) permissions += PosixFilePermission.GROUP_READ
        if ((mode and 0b000_010_000) != 0) permissions += PosixFilePermission.GROUP_WRITE
        if ((mode and 0b000_001_000) != 0) permissions += PosixFilePermission.GROUP_EXECUTE
        if ((mode and 0b000_000_100) != 0) permissions += PosixFilePermission.OTHERS_READ
        if ((mode and 0b000_000_010) != 0) permissions += PosixFilePermission.OTHERS_WRITE
        if ((mode and 0b000_000_001) != 0) permissions += PosixFilePermission.OTHERS_EXECUTE
        Files.setPosixFilePermissions(path, permissions)
    }

    private val PACKAGE_PARENT_PATHS = setOf(
        "data",
        "data/data",
        "data/data/com.termux",
        "data/data/com.termux/files",
    )

    private const val TAG = "ArchiveExtractor"
}
