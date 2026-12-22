package dev.devlen

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
internal fun ProjectFilesPane(project: Project, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var directory by remember(project.directory) { mutableStateOf(project.directory) }
    var entries by remember(project.directory) { mutableStateOf(emptyList<ProjectFileEntry>()) }
    var editingFile by remember(project.directory) { mutableStateOf<File?>(null) }
    var editText by remember(project.directory) { mutableStateOf("") }
    var renameFile by remember(project.directory) { mutableStateOf<File?>(null) }
    var renameText by remember(project.directory) { mutableStateOf("") }
    var pendingDelete by remember(project.directory) { mutableStateOf<File?>(null) }
    var error by remember(project.directory) { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            try {
                entries = withContext(Dispatchers.IO) {
                    ProjectFiles.listChildren(context, project, directory)
                }
                error = null
            } catch (failure: IOException) {
                error = failure.message ?: "Could not list this folder."
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "Could not list this folder."
            } catch (failure: SecurityException) {
                error = failure.message ?: "Could not list this folder."
            }
        }
    }

    LaunchedEffect(directory) { refresh() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = directory != project.directory,
                onClick = { directory = directory.parentFile ?: project.directory },
            ) { Text("Up") }
            Text(
                if (directory == project.directory) project.name
                else directory.relativeTo(project.directory).path,
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        TextButton(onClick = {
            try {
                val rootUri = DocumentsContract.buildDocumentUri(
                    "${context.packageName}.documents",
                    project.directory.canonicalPath,
                )
                context.startActivity(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, rootUri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        .addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                        .setClipData(
                            android.content.ClipData.newUri(
                                context.contentResolver,
                                project.name,
                                rootUri,
                            ),
                        ),
                )
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "No Files app is available.", Toast.LENGTH_SHORT).show()
            } catch (failure: IOException) {
                error = failure.message ?: "Could not open this project in Files."
            } catch (failure: SecurityException) {
                error = failure.message ?: "Could not open this project in Files."
            }
        }) { Text("Open in Files") }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        if (entries.isEmpty() && error == null) {
            Text("This folder is empty.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(entries, key = { it.file.absolutePath }) { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TextButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (entry.isDirectory && !entry.isSymbolicLink) {
                                    directory = entry.file
                                } else if (!entry.isDirectory && !entry.isSymbolicLink) {
                                    scope.launch {
                                        try {
                                            editText = withContext(Dispatchers.IO) {
                                                ProjectFiles.readText(context, project, entry.file)
                                            }
                                            editingFile = entry.file
                                            error = null
                                        } catch (failure: IOException) {
                                            error = failure.message ?: "Could not open this file."
                                        } catch (failure: IllegalArgumentException) {
                                            error = failure.message ?: "Could not open this file."
                                        } catch (failure: SecurityException) {
                                            error = failure.message ?: "Could not open this file."
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(
                                (if (entry.isDirectory) "[Folder] " else "") + entry.file.name,
                                maxLines = 1,
                            )
                        }
                        TextButton(onClick = {
                            renameFile = entry.file
                            renameText = entry.file.name
                        }) { Text("Rename") }
                        TextButton(onClick = { pendingDelete = entry.file }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    editingFile?.let { file ->
        AlertDialog(
            onDismissRequest = { editingFile = null },
            title = { Text(file.name) },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    minLines = 8,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                ProjectFiles.writeText(context, project, file, editText)
                            }
                            editingFile = null
                            refresh()
                        } catch (failure: IOException) {
                            error = failure.message ?: "Could not save this file."
                        } catch (failure: IllegalArgumentException) {
                            error = failure.message ?: "Could not save this file."
                        } catch (failure: SecurityException) {
                            error = failure.message ?: "Could not save this file."
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingFile = null }) { Text("Cancel") }
            },
        )
    }

    renameFile?.let { file ->
        AlertDialog(
            onDismissRequest = { renameFile = null },
            title = { Text("Rename ${file.name}") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val renamed = withContext(Dispatchers.IO) {
                                ProjectFiles.rename(context, project, file, renameText)
                            }
                            entries = entries.map {
                                if (it.file == file) it.copy(file = renamed) else it
                            }
                            renameFile = null
                            error = null
                        } catch (failure: IOException) {
                            error = failure.message ?: "Could not rename this item."
                        } catch (failure: IllegalArgumentException) {
                            error = failure.message ?: "Could not rename this item."
                        } catch (failure: SecurityException) {
                            error = failure.message ?: "Could not rename this item."
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameFile = null }) { Text("Cancel") }
            },
        )
    }

    pendingDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${file.name}?") },
            text = { Text("This permanently deletes this item from the project.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                ProjectFiles.delete(context, project, file)
                            }
                            pendingDelete = null
                            refresh()
                        } catch (failure: IOException) {
                            error = failure.message ?: "Could not delete this item."
                        } catch (failure: IllegalArgumentException) {
                            error = failure.message ?: "Could not delete this item."
                        } catch (failure: SecurityException) {
                            error = failure.message ?: "Could not delete this item."
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}
