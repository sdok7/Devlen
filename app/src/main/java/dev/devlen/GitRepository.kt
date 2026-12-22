package dev.devlen

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.errors.GitAPIException
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.AbstractTreeIterator
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

internal data class GitChange(
    val path: String,
    val state: String,
    val diff: String,
)

internal data class GitHistoryEntry(
    val id: String,
    val shortId: String,
    val message: String,
    val author: String,
    val timestamp: Long,
    val changedPaths: List<String>,
    val diff: String,
)

internal object GitRepository {
    fun cloneProject(
        context: android.content.Context,
        projectName: String,
        remote: GitHubRepository,
        token: String,
    ): Project {
        val project = ProjectStorage.create(context, projectName, initializeAgentsFile = false)
        try {
            validateCloneUrl(remote.cloneUrl)
            Git.cloneRepository()
                .setURI(remote.cloneUrl)
                .setDirectory(project.directory)
                .setCredentialsProvider(credentials(token))
                .call()
                .use { }
            ProjectStorage.ensureAgentsFile(context, project.directory)
            return project
        } catch (failure: GitAPIException) {
            removeFailedClone(context, project, failure)
            throw IOException(
                failure.message ?: "Could not clone ${remote.fullName}.",
                failure,
            )
        } catch (failure: IOException) {
            removeFailedClone(context, project, failure)
            throw failure
        } catch (failure: IllegalArgumentException) {
            removeFailedClone(context, project, failure)
            throw failure
        } catch (failure: IllegalStateException) {
            removeFailedClone(context, project, failure)
            throw failure
        } catch (failure: SecurityException) {
            removeFailedClone(context, project, failure)
            throw failure
        }
    }

    fun changes(project: Project): List<GitChange> {
        val git = openOrNull(project) ?: return emptyList()
        git.use {
            val status = it.status().call()
            val states = linkedMapOf<String, MutableList<String>>()
            fun add(paths: Set<String>, label: String) {
                paths.forEach { path -> states.getOrPut(path, ::mutableListOf).add(label) }
            }
            add(status.added, "Added")
            add(status.changed, "Staged")
            add(status.removed, "Staged deletion")
            add(status.modified, "Modified")
            add(status.missing, "Deleted")
            add(status.untracked, "Untracked")
            add(status.conflicting, "Conflict")
            return states.keys.sorted().map { path ->
                GitChange(
                    path = path,
                    state = states.getValue(path).distinct().joinToString(", "),
                    diff = fileDiff(it, path, path in status.untracked),
                )
            }
        }
    }

    fun commit(project: Project, user: GitHubUser, message: String): String {
        val normalizedMessage = message.trim()
        require(normalizedMessage.isNotEmpty()) { "Enter a commit message." }
        val git = if (isRepository(project)) {
            try {
                Git.open(project.directory)
            } catch (failure: IOException) {
                throw IOException("Could not open this Git repository.", failure)
            }
        } else {
            try {
                Git.init().setDirectory(project.directory).call()
            } catch (failure: GitAPIException) {
                throw IOException("Could not initialize Git for this project.", failure)
            }
        }
        git.use {
            try {
                it.add().addFilepattern(".").call()
                it.add().setUpdate(true).addFilepattern(".").call()
                if (it.status().call().isClean) {
                    throw IOException("There are no changes to commit.")
                }
                val identity = PersonIdent(user.gitName, user.gitEmail)
                val commit = it.commit()
                    .setMessage(normalizedMessage)
                    .setAuthor(identity)
                    .setCommitter(identity)
                    .call()
                return commit.name
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not create the commit.", failure)
            }
        }
    }

    fun pull(project: Project, user: GitHubUser, token: String): String {
        val git = open(project)
        git.use {
            try {
                configureIdentity(it.repository, user)
                val result = it.pull()
                    .setCredentialsProvider(credentials(token))
                    .setRebase(true)
                    .call()
                if (!result.isSuccessful) {
                    throw IOException("Pull could not be completed. Resolve any conflicts and retry.")
                }
                return "Pull completed."
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not pull from GitHub.", failure)
            }
        }
    }

    fun push(project: Project, token: String): String {
        val git = open(project)
        git.use {
            try {
                val results = it.push()
                    .setCredentialsProvider(credentials(token))
                    .call()
                    .toList()
                if (results.isEmpty()) throw IOException("No Git remote is configured.")
                val rejected = results.asSequence()
                    .flatMap { result -> result.remoteUpdates.asSequence() }
                    .firstOrNull { update ->
                        update.status != org.eclipse.jgit.transport.RemoteRefUpdate.Status.OK &&
                            update.status != org.eclipse.jgit.transport.RemoteRefUpdate.Status.UP_TO_DATE
                    }
                if (rejected != null) {
                    throw IOException(
                        "GitHub rejected the push (${rejected.status}). Pull changes and retry.",
                    )
                }
                return "Push completed."
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not push to GitHub.", failure)
            }
        }
    }

    fun discard(project: Project, path: String) {
        val safePath = validatePath(path)
        val git = open(project)
        git.use {
            try {
                val status = it.status().call()
                if (safePath in status.untracked) {
                    it.clean()
                        .setForce(true)
                        .setCleanDirectories(true)
                        .setPaths(setOf(safePath))
                        .call()
                } else {
                    it.reset()
                        .setMode(ResetCommand.ResetType.HARD)
                        .addPath(safePath)
                        .call()
                }
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not revert $safePath.", failure)
            }
        }
    }

    fun history(project: Project, limit: Int = 50): List<GitHistoryEntry> {
        val git = openOrNull(project) ?: return emptyList()
        git.use {
            try {
                return it.log().setMaxCount(limit).call().map { commit ->
                    val (paths, patch) = commitDiff(it.repository, commit)
                    GitHistoryEntry(
                        id = commit.name,
                        shortId = commit.abbreviate(8).name(),
                        message = commit.fullMessage.trim(),
                        author = commit.authorIdent?.name.orEmpty(),
                        timestamp = commit.commitTime.toLong() * 1000,
                        changedPaths = paths,
                        diff = patch,
                    )
                }
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not read Git history.", failure)
            }
        }
    }

    fun restore(project: Project, user: GitHubUser, commitId: String): String {
        val git = open(project)
        git.use {
            try {
                val repository = it.repository
                configureIdentity(repository, user)
                val objectId = repository.resolve("$commitId^{commit}")
                    ?: throw IOException("That history entry is no longer available.")
                val revertCommit = it.revert().include(objectId).call()
                    ?: throw IOException(
                        "Restore could not complete because of conflicts. Resolve them and commit manually.",
                    )
                return revertCommit.name
            } catch (failure: GitAPIException) {
                throw IOException(failure.message ?: "Could not restore this commit.", failure)
            }
        }
    }

    private fun fileDiff(git: Git, path: String, untracked: Boolean): String {
        val output = ByteArrayOutputStream()
        DiffFormatter(output).use { formatter ->
            formatter.setRepository(git.repository)
            formatter.setDiffComparator(RawTextComparator.DEFAULT)
            formatter.setDetectRenames(true)
            val filter = PathFilter.create(path)
            (git.diff().setCached(true).setPathFilter(filter).call() +
                git.diff().setCached(false).setPathFilter(filter).call())
                .forEach(formatter::format)
        }
        if (output.size() > 0 || !untracked) return output.toString(StandardCharsets.UTF_8.name())
        return untrackedDiff(git.repository.workTree, path)
    }

    private fun untrackedDiff(workTree: File, path: String): String {
        val file = File(workTree, path)
        if (Files.isSymbolicLink(file.toPath())) return "Symbolic link: $path"
        if (!file.isFile) return "Untracked directory: $path"
        if (file.length() > MAX_TEXT_DIFF_BYTES) return "Untracked file is too large to preview."
        val bytes = file.readBytes()
        if (bytes.any { it == 0.toByte() }) return "Binary file: $path"
        val text = String(bytes, StandardCharsets.UTF_8)
        val lines = if (text.isEmpty()) {
            emptyList()
        } else {
            text.split('\n').let { if (text.endsWith('\n')) it.dropLast(1) else it }
        }
        return buildString {
            appendLine("diff --git a/$path b/$path")
            appendLine("new file mode 100644")
            appendLine("--- /dev/null")
            appendLine("+++ b/$path")
            appendLine("@@ -0,0 +1,${lines.size} @@")
            lines.forEach { line -> appendLine("+$line") }
        }
    }

    private fun commitDiff(repository: Repository, commit: RevCommit): Pair<List<String>, String> {
        val parsedCommit = RevWalk(repository).use { it.parseCommit(commit.id) }
        val reader = repository.newObjectReader()
        reader.use {
            val newTree = CanonicalTreeParser().apply { reset(reader, parsedCommit.tree) }
            val oldTree: AbstractTreeIterator = if (parsedCommit.parentCount == 0) {
                EmptyTreeIterator()
            } else {
                val parent = RevWalk(repository).use { walk ->
                    walk.parseCommit(parsedCommit.getParent(0))
                }
                CanonicalTreeParser().apply { reset(reader, parent.tree) }
            }
            val output = ByteArrayOutputStream()
            val paths = mutableListOf<String>()
            DiffFormatter(output).use { formatter ->
                formatter.setRepository(repository)
                formatter.setDiffComparator(RawTextComparator.DEFAULT)
                formatter.setDetectRenames(true)
                formatter.scan(oldTree, newTree).forEach { entry ->
                    paths += if (entry.newPath == org.eclipse.jgit.diff.DiffEntry.DEV_NULL) {
                        entry.oldPath
                    } else {
                        entry.newPath
                    }
                    formatter.format(entry)
                }
            }
            return paths to output.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun open(project: Project): Git =
        openOrNull(project) ?: throw IOException("This project is not a Git repository.")

    private fun openOrNull(project: Project): Git? {
        if (!isRepository(project)) return null
        return try {
            Git.open(project.directory)
        } catch (failure: IOException) {
            throw IOException("Could not open this Git repository.", failure)
        }
    }

    private fun isRepository(project: Project): Boolean {
        val gitDirectory = File(project.directory, ".git")
        return gitDirectory.isDirectory || gitDirectory.isFile
    }

    private fun validatePath(path: String): String {
        val normalized = Paths.get(path).normalize()
        require(
            path.isNotBlank() && !Paths.get(path).isAbsolute &&
                !normalized.startsWith("..") && normalized.toString().isNotBlank(),
        ) { "The selected Git path is invalid." }
        return normalized.toString().replace(File.separatorChar, '/')
    }

    private fun credentials(token: String) =
        UsernamePasswordCredentialsProvider("x-access-token", token)

    private fun configureIdentity(repository: Repository, user: GitHubUser) {
        repository.config.setString("user", null, "name", user.gitName)
        repository.config.setString("user", null, "email", user.gitEmail)
        repository.config.save()
    }

    private fun validateCloneUrl(cloneUrl: String) {
        val uri = try {
            java.net.URI(cloneUrl)
        } catch (failure: java.net.URISyntaxException) {
            throw IOException("GitHub returned an invalid repository URL.", failure)
        }
        if (
            uri.scheme != "https" || uri.host != "github.com" || uri.userInfo != null ||
            uri.port != -1 || uri.query != null || uri.fragment != null ||
            !uri.path.matches(Regex("/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+\\.git"))
        ) {
            throw IOException("GitHub returned an invalid repository URL.")
        }
    }

    private fun removeFailedClone(
        context: android.content.Context,
        project: Project,
        failure: Exception,
    ) {
        try {
            ProjectStorage.delete(context, project, project.name)
        } catch (cleanup: IOException) {
            failure.addSuppressed(cleanup)
        } catch (cleanup: IllegalArgumentException) {
            failure.addSuppressed(cleanup)
        } catch (cleanup: SecurityException) {
            failure.addSuppressed(cleanup)
        }
    }

    private const val MAX_TEXT_DIFF_BYTES = 1_000_000L
}
