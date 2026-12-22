package dev.devlen

import android.content.Context
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class ProjectFileEntry(
    val file: File,
    val isDirectory: Boolean,
    val isSymbolicLink: Boolean,
)

internal object ProjectFiles {
    fun listChildren(
        context: Context,
        project: Project,
        directory: File,
    ): List<ProjectFileEntry> {
        val path = checkedPath(context, project, directory.toPath())
        require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            "The selected folder is invalid."
        }
        return Files.newDirectoryStream(path).use { children ->
            children.map { child ->
                ProjectFileEntry(
                    child.toFile(),
                    Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS),
                    Files.isSymbolicLink(child),
                )
            }.sortedWith(
                compareBy<ProjectFileEntry> { !it.isDirectory }
                    .thenBy { it.file.name.lowercase() },
            )
        }
    }

    fun readText(
        context: Context,
        project: Project,
        file: File,
    ): String {
        val path = checkedPath(context, project, file.toPath())
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            "Only regular files can be edited."
        }
        return path.toFile().readText(Charsets.UTF_8)
    }

    fun writeText(
        context: Context,
        project: Project,
        file: File,
        content: String,
    ) {
        val path = checkedPath(context, project, file.toPath())
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            "Only regular files can be edited."
        }
        path.toFile().writeText(content, Charsets.UTF_8)
    }

    fun rename(
        context: Context,
        project: Project,
        file: File,
        newName: String,
    ): File {
        requireValidName(newName)
        val source = checkedPath(context, project, file.toPath())
        require(source != projectRoot(context, project)) {
            "The project folder cannot be renamed here."
        }
        if (file.name == newName) return file
        require(!Files.isSymbolicLink(source)) {
            "Symbolic links cannot be renamed."
        }
        val destination = source.resolveSibling(newName)
        require(!Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            "An item with that name already exists."
        }
        Files.move(source, destination)
        return destination.toFile()
    }

    fun delete(context: Context, project: Project, file: File) {
        val path = checkedPath(context, project, file.toPath(), allowFinalSymbolicLink = true)
        require(path != projectRoot(context, project)) {
            "The project folder cannot be deleted here."
        }
        if (Files.isSymbolicLink(path)) {
            Files.delete(path)
            return
        }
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

    fun resolveDocument(context: Context, documentId: String): File {
        val path = File(documentId).absoluteFile.toPath().normalize()
        val project = ProjectStorage.list(context).firstOrNull { candidate ->
            path.startsWith(projectRoot(context, candidate))
        } ?: throw FileNotFoundException("The selected project file does not exist.")
        val checked = checkedPath(context, project, path)
        if (!Files.exists(checked, LinkOption.NOFOLLOW_LINKS)) {
            throw FileNotFoundException("The selected project file does not exist.")
        }
        return checked.toFile()
    }

    private fun checkedPath(
        context: Context,
        project: Project,
        target: Path,
        allowFinalSymbolicLink: Boolean = false,
    ): Path {
        val root = projectRoot(context, project)
        val path = target.toAbsolutePath().normalize()
        require(path.startsWith(root)) {
            "The selected project file is invalid."
        }
        var current = root
        for (part in root.relativize(path)) {
            current = current.resolve(part)
            if (Files.isSymbolicLink(current) &&
                !(allowFinalSymbolicLink && current == path)
            ) {
                throw IllegalArgumentException("Symbolic links cannot be opened.")
            }
        }
        return path
    }

    private fun projectRoot(context: Context, project: Project): Path {
        val path = project.directory.toPath().toAbsolutePath().normalize()
        require(!Files.isSymbolicLink(path) && ProjectStorage.isManagedProject(context, project.directory)) {
            "The selected project folder is invalid."
        }
        return project.directory.canonicalFile.toPath()
    }

    private fun requireValidName(name: String) {
        require(
            name.isNotBlank() && name != "." && name != ".." &&
                !name.contains('/') && !name.contains('\\') && '\u0000' !in name,
        ) { "Enter a valid file name." }
    }
}
