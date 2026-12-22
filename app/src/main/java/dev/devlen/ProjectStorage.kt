package dev.devlen

import android.content.Context
import java.io.File

internal data class Project(
    val name: String,
    val directory: File,
)

internal object ProjectStorage {
    private val validName = Regex("[A-Za-z0-9][A-Za-z0-9 ._-]{0,39}")

    fun list(context: Context): List<Project> {
        val root = root(context)
        if (!root.exists()) return emptyList()
        return root.listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.isDirectory }
            .sortedBy { it.name.lowercase() }
            .map { Project(it.name, it) }
            .toList()
    }

    fun create(context: Context, name: String): Project {
        val normalizedName = name.trim()
        require(validName.matches(normalizedName)) {
            "Use 1–40 letters, numbers, spaces, dots, underscores or hyphens. Start with a letter or number."
        }

        val root = root(context)
        check(root.exists() || root.mkdirs()) { "Could not create the projects folder." }
        val directory = File(root, normalizedName)
        check(directory.mkdir()) { "A project with that name already exists." }
        return Project(normalizedName, directory.canonicalFile)
    }

    private fun root(context: Context): File =
        File(context.filesDir, PROJECTS_DIRECTORY).canonicalFile

    const val PROJECTS_DIRECTORY = "projects"
}
