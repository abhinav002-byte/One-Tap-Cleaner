package com.example.foldercleaner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class FolderInfo(
    val uri: Uri,
    val displayPath: String,
    val customName: String?,
    val sizeBytes: Long,
    val fileCount: Int
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    FolderCleanerScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderCleanerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var folders by remember { mutableStateOf<List<FolderInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var folderToRename by remember { mutableStateOf<FolderInfo?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val totalSizeBytes = remember(folders) { folders.sumOf { it.sizeBytes } }
    val totalFileCount = remember(folders) { folders.sumOf { it.fileCount } }

    fun reloadAllFolders() {
        scope.launch {
            isLoading = true
            val savedUris = loadSavedFolderUris(context)
            val scanned = withContext(Dispatchers.IO) {
                savedUris.mapNotNull { uri -> scanFolder(context, uri) }
            }
            folders = scanned
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        reloadAllFolders()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: SecurityException) {
            }
            saveFolderUri(context, uri)
            reloadAllFolders()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "One-Tap Cleaner",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(
                        onClick = { reloadAllFolders() },
                        enabled = !isLoading
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh sizes")
                    }
                    IconButton(onClick = { showAboutDialog = true }) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_company_logo),
                            contentDescription = "About",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { folderPickerLauncher.launch(null) },
                icon = { Icon(Icons.Default.Add, contentDescription = "Add folder") },
                text = { Text("Add Folder") }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Total Size (${folders.size} folders)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = formatFileSize(totalSizeBytes),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$totalFileCount files across all added paths",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { showDeleteDialog = true },
                        enabled = !isLoading && totalFileCount > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Delete All Files Together")
                    }
                }
            }

            if (statusMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = statusMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (isLoading) {
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Added Folder Paths",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (folders.isEmpty() && !isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No folders added yet.\nTap 'Add Folder' to select paths.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 80.dp)
                ) {
                    items(folders, key = { it.uri.toString() }) { folder ->
                        FolderItemCard(
                            folder = folder,
                            onEditName = {
                                folderToRename = folder
                                renameInput = folder.customName ?: ""
                            },
                            onRemoveFromList = {
                                removeFolderUri(context, folder.uri)
                                reloadAllFolders()
                            }
                        )
                    }
                }
            }
        }
    }

    // Rename Folder Dialog
    if (folderToRename != null) {
        val targetFolder = folderToRename!!
        AlertDialog(
            onDismissRequest = { folderToRename = null },
            title = { Text("Custom Folder Name") },
            text = {
                Column {
                    Text(
                        text = targetFolder.displayPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = { renameInput = it },
                        label = { Text("Custom Name") },
                        placeholder = { Text("e.g. WhatsApp Temp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        saveCustomFolderName(context, targetFolder.uri, renameInput.trim())
                        folderToRename = null
                        reloadAllFolders()
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { folderToRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // About Dialog
    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_company_logo),
                        contentDescription = "Company Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("About")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "One-Tap Cleaner",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Abhinav Vijay",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "abhinav002@gmail.com",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Delete Confirmation Dialog
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete All Files?") },
            text = {
                Text(
                    "This will permanently delete $totalFileCount files (${formatFileSize(totalSizeBytes)}) " +
                            "inside all ${folders.size} added folders. The folders themselves will remain in your list."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    onClick = {
                        showDeleteDialog = false
                        scope.launch {
                            isLoading = true
                            val deletedCount = withContext(Dispatchers.IO) {
                                var count = 0
                                folders.forEach { folder ->
                                    val root = DocumentFile.fromTreeUri(context, folder.uri)
                                    if (root != null && root.exists()) {
                                        count += deleteAllContents(root)
                                    }
                                }
                                count
                            }
                            statusMessage = "Deleted $deletedCount files."
                            reloadAllFolders()
                        }
                    }
                ) {
                    Text("Delete All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun FolderItemCard(
    folder: FolderInfo,
    onEditName: () -> Unit,
    onRemoveFromList: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (!folder.customName.isNullOrBlank()) {
                    Text(
                        text = folder.customName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = folder.displayPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = folder.displayPath,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatFileSize(folder.sizeBytes)}  •  ${folder.fileCount} files",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(onClick = onEditName) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Set custom name"
                )
            }
            IconButton(onClick = onRemoveFromList) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove path from list"
                )
            }
        }
    }
}

private const val PREFS_NAME = "folder_cleaner_prefs"
private const val KEY_URIS = "saved_folder_uris"
private const val KEY_CUSTOM_NAME_PREFIX = "custom_name_"

private fun saveFolderUri(context: Context, uri: Uri) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val current = prefs.getStringSet(KEY_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
    current.add(uri.toString())
    prefs.edit().putStringSet(KEY_URIS, current).apply()
}

private fun removeFolderUri(context: Context, uri: Uri) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val current = prefs.getStringSet(KEY_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
    current.remove(uri.toString())
    prefs.edit()
        .putStringSet(KEY_URIS, current)
        .remove(KEY_CUSTOM_NAME_PREFIX + uri.toString())
        .apply()
}

private fun saveCustomFolderName(context: Context, uri: Uri, customName: String) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val editor = prefs.edit()
    if (customName.isBlank()) {
        editor.remove(KEY_CUSTOM_NAME_PREFIX + uri.toString())
    } else {
        editor.putString(KEY_CUSTOM_NAME_PREFIX + uri.toString(), customName)
    }
    editor.apply()
}

private fun loadCustomFolderName(context: Context, uri: Uri): String? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getString(KEY_CUSTOM_NAME_PREFIX + uri.toString(), null)
}

private fun loadSavedFolderUris(context: Context): List<Uri> {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getStringSet(KEY_URIS, emptySet())
        ?.map { Uri.parse(it) }
        ?.sortedBy { it.toString() }
        ?: emptyList()
}

private fun getReadablePath(uri: Uri): String {
    return try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        docId.replace("primary:", "Internal Storage/")
    } catch (_: Exception) {
        uri.lastPathSegment ?: uri.toString()
    }
}

private fun scanFolder(context: Context, uri: Uri): FolderInfo? {
    val root = DocumentFile.fromTreeUri(context, uri) ?: return null
    if (!root.exists()) return null

    var totalBytes = 0L
    var fileCount = 0

    fun traverse(dir: DocumentFile) {
        for (file in dir.listFiles()) {
            if (file.isDirectory) {
                traverse(file)
            } else if (file.isFile) {
                totalBytes += file.length()
                fileCount++
            }
        }
    }

    traverse(root)
    return FolderInfo(
        uri = uri,
        displayPath = getReadablePath(uri),
        customName = loadCustomFolderName(context, uri),
        sizeBytes = totalBytes,
        fileCount = fileCount
    )
}

private fun deleteAllContents(rootDir: DocumentFile): Int {
    var deletedFiles = 0
    for (item in rootDir.listFiles()) {
        if (item.isDirectory) {
            deletedFiles += deleteAllContents(item)
            item.delete()
        } else if (item.isFile) {
            if (item.delete()) {
                deletedFiles++
            }
        }
    }
    return deletedFiles
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return String.format(Locale.US, "%.2f %s", value, units[unitIndex])
}
