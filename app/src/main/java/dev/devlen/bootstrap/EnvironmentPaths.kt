package dev.devlen.bootstrap

import android.content.Context
import android.os.Build
import java.io.File

internal data class InstalledEnvironment(
    val architecture: String,
    val rootfs: File,
    val prootPrefix: File,
) {
    val proot: File
        get() = File(prootPrefix, "bin/proot")

    val loader: File
        get() = File(prootPrefix, "libexec/proot/loader")

    companion object {
        fun find(context: Context): InstalledEnvironment? {
            val bootstrap = Build.SUPPORTED_ABIS.firstNotNullOfOrNull {
                BootstrapConfig.forAndroidAbi(it)
            } ?: return null
            val environmentDir = File(context.filesDir, ENVIRONMENT_DIR)
            val rootfs = File(environmentDir, "rootfs")
            val prootPrefix = File(environmentDir, "proot")
            val marker = File(environmentDir, ".complete")
            if (!marker.isFile || !File(rootfs, "usr/bin/bash").isFile) return null

            val markerContents = marker.readText()
            if (markerContents != "${BootstrapConfig.ROOTFS_VERSION}:${bootstrap.architecture}") {
                return null
            }

            val environment = InstalledEnvironment(bootstrap.architecture, rootfs, prootPrefix)
            return environment.takeIf {
                it.proot.isFile && it.proot.canExecute() && it.loader.isFile
            }
        }
    }
}

internal const val ENVIRONMENT_DIR = "devlen-environment"
