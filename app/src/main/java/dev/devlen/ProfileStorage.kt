package dev.devlen

import android.content.Context
import java.io.File

internal object ProfileStorage {
    const val DEFAULT_ID = "default"

    fun initialize(context: Context): File {
        val profile = File(context.filesDir, "profiles/$DEFAULT_ID")
        val directories = listOf(
            profile,
            File(profile, "projects"),
            File(profile, "git-config"),
            File(profile, "tokens"),
            File(profile, "agent-logins"),
        )
        directories.forEach { directory ->
            check(directory.isDirectory || directory.mkdirs()) {
                "Could not create the default profile storage."
            }
        }
        return profile.canonicalFile
    }

    fun projectsDirectory(context: Context): File =
        File(initialize(context), "projects").canonicalFile

    fun gitConfigDirectory(context: Context): File =
        File(initialize(context), "git-config")

    fun tokensDirectory(context: Context): File =
        File(initialize(context), "tokens")

    fun agentLoginsDirectory(context: Context): File =
        File(initialize(context), "agent-logins")
}
