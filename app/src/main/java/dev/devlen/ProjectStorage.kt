package dev.devlen

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class Project(
    val name: String,
    val directory: File,
    val isLegacy: Boolean = false,
)

internal object ProjectStorage {
    private val validName = Regex("[A-Za-z0-9][A-Za-z0-9 ._-]{0,39}")

    fun list(context: Context): List<Project> {
        val root = ProfileStorage.projectsDirectory(context)
        migrateLegacyProjects(context, root)
        return (root.listFiles().orEmpty().map { it to false } +
            legacyRoot(context).listFiles().orEmpty().map { it to true })
            .asSequence()
            .filter { (directory, _) ->
                Files.isDirectory(directory.toPath()) &&
                    !Files.isSymbolicLink(directory.toPath())
            }
            .sortedBy { (directory, _) -> directory.name.lowercase() }
            .map { (directory, isLegacy) -> Project(directory.name, directory, isLegacy) }
            .toList()
    }

    fun create(
        context: Context,
        name: String,
        initializeAgentsFile: Boolean = true,
    ): Project {
        val normalizedName = name.trim()
        require(validName.matches(normalizedName)) {
            "Use 1–40 letters, numbers, spaces, dots, underscores or hyphens. Start with a letter or number."
        }

        val root = ProfileStorage.projectsDirectory(context)
        migrateLegacyProjects(context, root)
        val directory = File(root, normalizedName)
        check(directory.mkdir()) { "A project with that name already exists." }
        val project = Project(normalizedName, directory.canonicalFile)
        if (initializeAgentsFile) ensureAgentsFile(context, project.directory)
        return project
    }

    fun delete(context: Context, project: Project, confirmation: String) {
        require(confirmation == project.name) { "Project name does not match." }
        val directory = project.directory.canonicalFile
        require(isManagedProject(context, directory)) { "The selected project folder is invalid." }
        require(!Files.isSymbolicLink(directory.toPath())) {
            "The selected project folder is invalid."
        }

        Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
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

    fun isManagedProject(context: Context, directory: File): Boolean {
        val canonical = directory.canonicalFile
        return canonical.isDirectory &&
            managedRoots(context).any { canonical.parentFile == it }
    }

    fun ensureAgentsFile(context: Context, projectDirectory: File): Boolean {
        val directory = projectDirectory.canonicalFile
        require(isManagedProject(context, directory) &&
            !Files.isSymbolicLink(projectDirectory.toPath())
        ) { "The selected project folder is invalid." }

        val agentsFile = File(directory, AGENTS_FILE_NAME)
        if (Files.exists(agentsFile.toPath(), LinkOption.NOFOLLOW_LINKS)) return false
        return agentsFile.createNewFile()
    }

    private fun migrateLegacyProjects(context: Context, destinationRoot: File) {
        val legacyRoot = legacyRoot(context)
        legacyRoot.listFiles()
            .orEmpty()
            .filter { Files.isDirectory(it.toPath()) && !Files.isSymbolicLink(it.toPath()) }
            .forEach { legacyProject ->
                val destination = availableMigrationTarget(destinationRoot, legacyProject.name)
                try {
                    Files.move(legacyProject.toPath(), destination.toPath())
                } catch (error: IOException) {
                    Log.w(TAG, "Leaving existing project at ${legacyProject.absolutePath}", error)
                }
            }
    }

    private fun availableMigrationTarget(root: File, originalName: String): File {
        var target = File(root, originalName)
        var suffix = 2
        while (target.exists()) {
            val label = " (imported $suffix)"
            target = File(root, originalName.take(MAX_PROJECT_NAME_LENGTH - label.length) + label)
            suffix++
        }
        return target
    }

    private fun managedRoots(context: Context): List<File> = listOf(
        ProfileStorage.projectsDirectory(context),
        legacyRoot(context),
    )

    private fun legacyRoot(context: Context): File =
        File(context.filesDir, PROJECTS_DIRECTORY).canonicalFile

    const val PROJECTS_DIRECTORY = "projects"
    const val AGENTS_FILE_NAME = "AGENTS.md"
    private const val MAX_PROJECT_NAME_LENGTH = 40
    private const val TAG = "ProjectStorage"
}
