package dev.devlen

import android.database.Cursor
import android.database.MatrixCursor
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption

class ProjectDocumentsProvider : DocumentsProvider() {
    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val columns = projection ?: DEFAULT_ROOT_PROJECTION
        val cursor = MatrixCursor(columns)
        val appContext = requireNotNull(context)
        ProjectStorage.list(appContext).forEach { project ->
            val root = project.directory.canonicalFile
            cursor.addProjected(
                columns,
                mapOf(
                    DocumentsContract.Root.COLUMN_ROOT_ID to root.absolutePath,
                    DocumentsContract.Root.COLUMN_DOCUMENT_ID to root.absolutePath,
                    DocumentsContract.Root.COLUMN_TITLE to project.name,
                    DocumentsContract.Root.COLUMN_FLAGS to (
                        DocumentsContract.Root.FLAG_LOCAL_ONLY or
                            DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD
                        ),
                    DocumentsContract.Root.COLUMN_MIME_TYPES to "*/*",
                    DocumentsContract.Root.COLUMN_AVAILABLE_BYTES to root.usableSpace,
                    DocumentsContract.Root.COLUMN_ICON to R.mipmap.ic_launcher,
                ),
            )
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        documentCursor(documentId, projection ?: DEFAULT_DOCUMENT_PROJECTION)

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val appContext = requireNotNull(context)
        return try {
            val parent = ProjectFiles.resolveDocument(appContext, parentDocumentId).toPath()
            val child = ProjectFiles.resolveDocument(appContext, documentId).toPath()
            parent != child && child.startsWith(parent) &&
                Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
        } catch (_: FileNotFoundException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val appContext = requireNotNull(context)
        val parent = ProjectFiles.resolveDocument(appContext, parentDocumentId)
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        ProjectFiles.listChildren(
            appContext,
            projectFor(appContext, parent),
            parent,
        ).filterNot(ProjectFileEntry::isSymbolicLink).forEach { entry ->
            addDocumentRow(cursor, entry.file, entry.isDirectory, entry.isSymbolicLink)
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: android.os.CancellationSignal?,
    ): ParcelFileDescriptor {
        val file = ProjectFiles.resolveDocument(requireNotNull(context), documentId)
        if (Files.isSymbolicLink(file.toPath()) ||
            !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        ) {
            throw FileNotFoundException("Only regular project files can be opened.")
        }
        val accessMode = when (mode) {
            "r" -> ParcelFileDescriptor.MODE_READ_ONLY
            "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_APPEND
            "rw" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            "rwt" -> ParcelFileDescriptor.MODE_READ_WRITE or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            else -> throw IllegalArgumentException("Unsupported file mode.")
        }
        if (mode == "r") return ParcelFileDescriptor.open(file, accessMode)
        return ParcelFileDescriptor.open(
            file,
            accessMode,
            Handler(Looper.getMainLooper()),
            ParcelFileDescriptor.OnCloseListener { notifyDocumentChanged(documentId) },
        )
    }

    override fun deleteDocument(documentId: String) {
        val appContext = requireNotNull(context)
        val file = ProjectFiles.resolveDocument(appContext, documentId)
        ProjectFiles.delete(appContext, projectFor(appContext, file), file)
        notifyParentChanged(file)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val appContext = requireNotNull(context)
        val file = ProjectFiles.resolveDocument(appContext, documentId)
        val renamed = ProjectFiles.rename(
            appContext,
            projectFor(appContext, file),
            file,
            displayName,
        )
        notifyParentChanged(file)
        notifyDocumentChanged(renamed.absolutePath)
        return renamed.absolutePath
    }

    private fun notifyDocumentChanged(documentId: String) {
        val appContext = requireNotNull(context)
        val authority = "${appContext.packageName}.documents"
        appContext.contentResolver.notifyChange(
            DocumentsContract.buildDocumentUri(authority, documentId),
            null,
        )
        File(documentId).parentFile?.let(::notifyParentChanged)
    }

    private fun notifyParentChanged(file: java.io.File) {
        val parent = file.parentFile ?: return
        val appContext = requireNotNull(context)
        appContext.contentResolver.notifyChange(
            DocumentsContract.buildChildDocumentsUri(
                "${appContext.packageName}.documents",
                parent.absolutePath,
            ),
            null,
        )
    }

    private fun documentCursor(documentId: String, projection: Array<out String>): Cursor {
        val file = ProjectFiles.resolveDocument(requireNotNull(context), documentId)
        val cursor = MatrixCursor(projection)
        addDocumentRow(
            cursor,
            file,
            Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS),
            Files.isSymbolicLink(file.toPath()),
        )
        return cursor
    }

    private fun addDocumentRow(
        cursor: MatrixCursor,
        file: java.io.File,
        directory: Boolean,
        symbolicLink: Boolean,
    ) {
        val isRoot = ProjectStorage.list(requireNotNull(context)).any {
            file.canonicalFile == it.directory.canonicalFile
        }
        val flags = when {
            symbolicLink -> 0
            directory && !isRoot -> DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                DocumentsContract.Document.FLAG_SUPPORTS_RENAME
            directory -> 0
            else -> DocumentsContract.Document.FLAG_SUPPORTS_WRITE or
                DocumentsContract.Document.FLAG_SUPPORTS_DELETE or
                DocumentsContract.Document.FLAG_SUPPORTS_RENAME
        }
        val mimeType = if (directory) {
            DocumentsContract.Document.MIME_TYPE_DIR
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                file.name.substringAfterLast('.', "").lowercase(),
            ) ?: "application/octet-stream"
        }
        cursor.addProjected(
            cursor.columnNames,
            mapOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID to file.absolutePath,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME to file.name,
                DocumentsContract.Document.COLUMN_MIME_TYPE to mimeType,
                DocumentsContract.Document.COLUMN_FLAGS to if (symbolicLink) 0 else flags,
                DocumentsContract.Document.COLUMN_SIZE to if (directory) null else file.length(),
                DocumentsContract.Document.COLUMN_LAST_MODIFIED to file.lastModified(),
            ),
        )
    }

    private fun MatrixCursor.addProjected(
        columns: Array<out String>,
        values: Map<String, Any?>,
    ) {
        addRow(columns.map { values[it] }.toTypedArray())
    }

    private fun projectFor(context: android.content.Context, file: java.io.File): Project =
        ProjectStorage.list(context).firstOrNull {
            file.toPath().toAbsolutePath().normalize()
                .startsWith(it.directory.canonicalFile.toPath())
        } ?: throw FileNotFoundException("The selected project folder does not exist.")

    companion object {
        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_MIME_TYPES,
            DocumentsContract.Root.COLUMN_AVAILABLE_BYTES,
            DocumentsContract.Root.COLUMN_ICON,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }
}
