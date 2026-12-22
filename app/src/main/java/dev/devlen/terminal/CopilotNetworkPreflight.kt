package dev.devlen.terminal

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Base64
import dev.devlen.bootstrap.InstalledEnvironment
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal object CopilotNetworkPreflight {
    fun prepare(context: Context, environment: InstalledEnvironment) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
            ?: throw IOException("Android could not check the network. Tap Retry.")
        val network = manager.activeNetwork
            ?: throw IOException("No active internet connection. Connect and tap Retry.")
        val capabilities = manager.getNetworkCapabilities(network)
            ?: throw IOException("The active network is unavailable. Tap Retry.")
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            throw IOException("The active network has no internet access. Tap Retry.")
        }
        val linkProperties = manager.getLinkProperties(network)
            ?: throw IOException("Android could not read the active network DNS settings. Tap Retry.")

        installResolver(environment.rootfs, resolverConfig(linkProperties))
        installCertificates(environment.rootfs)
        checkDebianDns(environment)
        checkHttps(network)
    }

    private fun resolverConfig(linkProperties: LinkProperties): ByteArray {
        val androidDns = linkProperties.dnsServers
            .mapNotNull(::usableAddress)
            .distinct()
            .take(2)
        val nameservers = (androidDns + PUBLIC_DNS).distinct().take(MAX_NAMESERVERS)
        if (nameservers.isEmpty()) {
            throw IOException("No usable DNS servers are available. Connect and tap Retry.")
        }
        return buildString {
            appendLine("# Android active DNS, followed by public fallback resolvers")
            nameservers.forEach { appendLine("nameserver $it") }
            appendLine("options timeout:2 attempts:1")
        }.toByteArray(Charsets.US_ASCII)
    }

    private fun usableAddress(address: InetAddress): String? {
        if (address.isAnyLocalAddress || address.isLoopbackAddress) {
            return null
        }
        return address.hostAddress
    }

    private fun installResolver(rootfs: File, content: ByteArray) {
        val root = rootfs.canonicalFile.toPath()
        val etc = File(rootfs, "etc")
        if (!etc.isDirectory) throw IOException("Debian's /etc directory is missing.")
        ensureInsideRoot(root, etc)
        replaceFileInsideRoot(root, File(etc, "resolv.conf"), content)
    }

    private fun installCertificates(rootfs: File) {
        val root = rootfs.canonicalFile.toPath()
        val sslDirectory = File(rootfs, "etc/ssl")
        val certDirectory = File(sslDirectory, "certs")
        ensureDirectoryInsideRoot(root, sslDirectory)
        ensureDirectoryInsideRoot(root, certDirectory)

        val bundle = File(certDirectory, "ca-certificates.crt")
        if (!isInsideRoot(root, bundle) || !hasCertificates(bundle)) {
            replaceFileInsideRoot(root, bundle, androidTrustBundle())
        }
        val standardBundle = File(sslDirectory, "cert.pem")
        if (!isInsideRoot(root, standardBundle) || !hasCertificates(standardBundle)) {
            replaceFileInsideRoot(root, standardBundle, bundle.readBytes())
        }
    }

    private fun androidTrustBundle(): ByteArray {
        val trustManager = try {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not load Android's trusted certificates.", failure)
        } ?: throw IOException("Android did not provide a trusted certificate store.")

        val certificates = trustManager.acceptedIssuers
        if (certificates.isEmpty()) {
            throw IOException("Android's trusted certificate store is empty.")
        }
        val pem = try {
            buildString {
                certificates.forEach { certificate: X509Certificate ->
                    appendLine("-----BEGIN CERTIFICATE-----")
                    append(Base64.encodeToString(certificate.encoded, Base64.DEFAULT))
                    if (!endsWith("\n")) appendLine()
                    appendLine("-----END CERTIFICATE-----")
                }
            }
        } catch (failure: GeneralSecurityException) {
            throw IOException("Could not export Android's trusted certificates.", failure)
        }
        return pem.toByteArray(Charsets.US_ASCII)
    }

    private fun hasCertificates(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        return try {
            file.inputStream().use { input ->
                CertificateFactory.getInstance("X.509").generateCertificates(input).isNotEmpty()
            }
        } catch (failure: IOException) {
            false
        } catch (failure: CertificateException) {
            false
        }
    }

    private fun ensureDirectoryInsideRoot(root: java.nio.file.Path, directory: File) {
        val path = directory.absoluteFile.toPath().normalize()
        if (!path.startsWith(root) || Files.isSymbolicLink(path)) {
            throw IOException("A Debian certificate directory is unsafe.")
        }
        directory.parentFile?.let { ensureInsideRoot(root, it) }
        Files.createDirectories(path)
        ensureInsideRoot(root, directory)
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Debian's certificate directory is unavailable.")
        }
    }

    private fun ensureInsideRoot(root: java.nio.file.Path, file: File) {
        if (!isInsideRoot(root, file)) {
            throw IOException("A Debian system path points outside its environment.")
        }
    }

    private fun isInsideRoot(root: java.nio.file.Path, file: File): Boolean =
        file.canonicalFile.toPath().startsWith(root)

    private fun replaceFileInsideRoot(root: java.nio.file.Path, file: File, content: ByteArray) {
        ensureInsideRoot(root, file.parentFile)
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("${file.name} is not a regular file.")
        }
        if (Files.isSymbolicLink(path)) Files.delete(path)
        Files.write(
            path,
            content,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
    }

    private fun checkDebianDns(environment: InstalledEnvironment) {
        val prefix = environment.prootPrefix
        val rootfs = environment.rootfs
        val tempDirectory = File(environment.proot.parentFile, "proot-tmp-copilot-network")
        if (!tempDirectory.isDirectory && !tempDirectory.mkdirs()) {
            throw IOException("Could not prepare Debian's network check.")
        }
        val log = File(tempDirectory, "dns-check.log")
        val process = try {
            ProcessBuilder(
                environment.proot.absolutePath,
                "--kill-on-exit",
                "--link2symlink",
                "-0",
                "-r",
                rootfs.absolutePath,
                "-b",
                "/dev",
                "-b",
                "/proc",
                "-b",
                "/sys",
                "-w",
                "/",
                "/usr/bin/getent",
                "hosts",
                "github.com",
            ).redirectErrorStream(true).redirectOutput(log).apply {
                environment().apply {
                    put("ANDROID_ROOT", "/system")
                    put("ANDROID_DATA", "/data")
                    put("LD_LIBRARY_PATH", File(prefix, "lib").absolutePath)
                    put("PROOT_LOADER", environment.loader.absolutePath)
                    put("PROOT_TMP_DIR", tempDirectory.absolutePath)
                    put("TMPDIR", tempDirectory.absolutePath)
                    put("PATH", "${File(prefix, "bin").absolutePath}:/system/bin")
                }
            }.start()
        } catch (failure: IOException) {
            throw IOException("Could not start Debian's DNS check. Tap Retry.", failure)
        }
        try {
            if (!process.waitFor(DNS_CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IOException("Debian DNS timed out resolving github.com. Check the network and tap Retry.")
            }
            if (process.exitValue() != 0) {
                val detail = log.takeIf { it.isFile }?.readText()?.trim()?.take(240).orEmpty()
                val suffix = detail.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                throw IOException(
                    "Debian could not resolve github.com. Check the network and tap Retry.$suffix",
                )
            }
        } catch (failure: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
            throw IOException("Debian's DNS check was interrupted. Tap Retry.", failure)
        } finally {
            log.delete()
        }
    }

    private fun checkHttps(network: Network) {
        val connection = try {
            network.openConnection(URL(GITHUB_CHECK_URL)) as HttpsURLConnection
        } catch (failure: IOException) {
            throw IOException("Could not connect securely to GitHub. Check the network and tap Retry.", failure)
        }
        val status = try {
            connection.connectTimeout = HTTPS_TIMEOUT_MS
            connection.readTimeout = HTTPS_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Devlen-Android")
            connection.responseCode
        } catch (failure: javax.net.ssl.SSLException) {
            throw IOException(
                "GitHub's TLS certificate could not be verified. Check the device date and network, then tap Retry.",
                failure,
            )
        } catch (failure: IOException) {
            throw IOException("Could not reach GitHub securely. Check the network and tap Retry.", failure)
        } finally {
            connection.disconnect()
        }
        if (status !in 200..399) {
            throw IOException(
                "GitHub's secure connection returned HTTP $status. Check the network and tap Retry.",
            )
        }
    }

    private const val DNS_CHECK_TIMEOUT_SECONDS = 20L
    private const val HTTPS_TIMEOUT_MS = 10_000
    private const val MAX_NAMESERVERS = 3
    private const val GITHUB_CHECK_URL = "https://github.com/"
    private val PUBLIC_DNS = listOf("1.1.1.1", "8.8.8.8")
}
