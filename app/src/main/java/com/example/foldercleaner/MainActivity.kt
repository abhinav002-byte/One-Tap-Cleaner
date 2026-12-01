package com.example.foldercleaner

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FolderInfo(
    val uri: Uri,
    val displayPath: String,
    val customName: String?,
    val sizeBytes: Long,
    val fileCount: Int,
    val hasPermission: Boolean
)

data class ExportResult(
    val success: Boolean,
    val location: String,
    val errorMessage: String? = null
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestAllFoldersPermissionOnFirstLaunch()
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

    private fun requestAllFoldersPermissionOnFirstLaunch() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isFirstLaunch = prefs.getBoolean(KEY_FIRST_LAUNCH_PERM_REQUESTED, true)
        if (!isFirstLaunch) return

        prefs.edit().putBoolean(KEY_FIRST_LAUNCH_PERM_REQUESTED, false).apply()

        if (!hasAllFilesAccess(this)) {
            requestAllFilesAccess(this)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderCleanerScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var allFilesAccessGranted by remember { mutableStateOf(hasAllFilesAccess(context)) }

    var folders by remember { mutableStateOf<List<FolderInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var exportResult by remember { mutableStateOf<ExportResult?>(null) }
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
                savedUris.map { uri -> scanFolder(context, uri) }
            }
            folders = scanned
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        reloadAllFolders()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = hasAllFilesAccess(context)
                if (nowGranted != allFilesAccessGranted) {
                    allFilesAccessGranted = nowGranted
                    reloadAllFolders()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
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

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isLoading = true
                val result = withContext(Dispatchers.IO) {
                    importFoldersFromUri(context, uri)
                }
                showSettingsDialog = false
                statusMessage = result
                reloadAllFolders()
            }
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
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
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
                            onGrantAccess = {
                                folderPickerLauncher.launch(folder.uri)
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

    // Settings Dialog (Export & Import)
    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Settings")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Folder Permissions",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (allFilesAccessGranted) {
                            "All folders access is granted. Individual folder permissions are not needed."
                        } else {
                            "Grant access to all folders at once so you don't need to approve each folder individually."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (allFilesAccessGranted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Button(
                        onClick = {
                            showSettingsDialog = false
                            requestAllFilesAccess(context)
                        },
                        enabled = !allFilesAccessGranted,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (allFilesAccessGranted) {
                                Icons.Default.CheckCircle
                            } else {
                                Icons.Default.LockOpen
                            },
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (allFilesAccessGranted) {
                                "All Folders Access Granted"
                            } else {
                                "Grant All Folders Access"
                            }
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Backup & Restore Folder Paths",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Export your saved folder paths and custom names to your phone, or import a previously exported backup file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    exportFoldersToLocalPhone(context, folders)
                                }
                                showSettingsDialog = false
                                exportResult = res
                            }
                        },
                        enabled = folders.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Folder Paths")
                    }
                    OutlinedButton(
                        onClick = {
                            importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Import Folder Paths")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Export Success / Result Dialog
    if (exportResult != null) {
        val result = exportResult!!
        AlertDialog(
            onDismissRequest = { exportResult = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CloudUpload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (result.success) "Export Successful" else "Export Failed")
                }
            },
            text = {
                if (result.success) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Your saved folder paths have been exported to your phone:",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = result.location,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Text(
                            text = "Suggestion: Move or upload this file to Google Drive so you can easily restore all your folder paths if you reinstall the app or switch phones.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Text(
                        text = result.errorMessage ?: "Could not export folder paths.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Button(onClick = { exportResult = null }) {
                    Text("OK")
                }
            }
        )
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "One-Tap Cleaner",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Developer",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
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
                                val useDirectFile = hasAllFilesAccess(context)
                                folders.filter { it.hasPermission }.forEach { folder ->
                                    val localDir = if (useDirectFile) resolveLocalFile(folder.uri) else null
                                    if (localDir != null && localDir.exists() && localDir.isDirectory) {
                                        count += deleteAllContentsFile(localDir)
                                    } else {
                                        val root = DocumentFile.fromTreeUri(context, folder.uri)
                                        if (root != null && root.exists()) {
                                            count += deleteAllContents(root)
                                        }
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
    onGrantAccess: () -> Unit,
    onRemoveFromList: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = if (folder.hasPermission) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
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
                    if (folder.hasPermission) {
                        Text(
                            text = "${formatFileSize(folder.sizeBytes)}  •  ${folder.fileCount} files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = "Access needed after import",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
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
            if (!folder.hasPermission) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onGrantAccess,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Grant Folder Access")
                }
            }
        }
    }
}

// --- Storage, Export, Import & File Helpers ---

private const val PREFS_NAME = "folder_cleaner_prefs"
private const val KEY_FIRST_LAUNCH_PERM_REQUESTED = "first_launch_all_files_permission_requested"
private const val KEY_URIS = "saved_folder_uris"
private const val KEY_CUSTOM_NAME_PREFIX = "custom_name_"
private const val KEY_DISPLAY_PATH_PREFIX = "display_path_"

private fun saveFolderUri(context: Context, uri: Uri, displayPathOverride: String? = null) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val current = prefs.getStringSet(KEY_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
    current.add(uri.toString())
    val path = displayPathOverride ?: getReadablePath(uri)
    prefs.edit()
        .putStringSet(KEY_URIS, current)
        .putString(KEY_DISPLAY_PATH_PREFIX + uri.toString(), path)
        .apply()
}

private fun removeFolderUri(context: Context, uri: Uri) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val current = prefs.getStringSet(KEY_URIS, emptySet())?.toMutableSet() ?: mutableSetOf()
    current.remove(uri.toString())
    prefs.edit()
        .putStringSet(KEY_URIS, current)
        .remove(KEY_CUSTOM_NAME_PREFIX + uri.toString())
        .remove(KEY_DISPLAY_PATH_PREFIX + uri.toString())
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

private fun loadSavedDisplayPath(context: Context, uri: Uri): String {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getString(KEY_DISPLAY_PATH_PREFIX + uri.toString(), null) ?: getReadablePath(uri)
}

private fun loadSavedFolderUris(context: Context): List<Uri> {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getStringSet(KEY_URIS, emptySet())
        ?.map { Uri.parse(it) }
        ?.sortedBy { it.toString() }
        ?: emptyList()
}

private fun exportFoldersToLocalPhone(context: Context, folders: List<FolderInfo>): ExportResult {
    return try {
        val rootJson = JSONObject()
        rootJson.put("app", "One-Tap Cleaner")
        rootJson.put("version", 1)

        val foldersArray = JSONArray()
        folders.forEach { folder ->
            val obj = JSONObject()
            obj.put("uri", folder.uri.toString())
            obj.put("displayPath", folder.displayPath)
            obj.put("customName", folder.customName ?: "")
            foldersArray.put(obj)
        }
        rootJson.put("folders", foldersArray)

        val jsonBytes = rootJson.toString(2).toByteArray(Charsets.UTF_8)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "OneTapCleaner_folders_$timestamp.json"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return ExportResult(false, "", "Unable to create file in Downloads folder.")

            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(jsonBytes)
            } ?: return ExportResult(false, "", "Unable to write backup file.")

            ExportResult(
                success = true,
                location = "Internal Storage/Download/$fileName"
            )
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val outFile = File(dir, fileName)
            outFile.writeBytes(jsonBytes)
            ExportResult(
                success = true,
                location = outFile.absolutePath
            )
        }
    } catch (e: Exception) {
        ExportResult(false, "", "Export error: ${e.message}")
    }
}

private fun importFoldersFromUri(context: Context, uri: Uri): String {
    return try {
        val jsonText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
            it.readText()
        } ?: return "Could not read the selected file."

        val rootJson = JSONObject(jsonText)
        val foldersArray = rootJson.optJSONArray("folders")
            ?: return "Invalid backup file format."

        var importedCount = 0
        for (i in 0 until foldersArray.length()) {
            val item = foldersArray.optJSONObject(i) ?: continue
            val uriStr = item.optString("uri", "")
            if (uriStr.isBlank()) continue

            val folderUri = Uri.parse(uriStr)
            val displayPath = item.optString("displayPath", "").ifBlank { null }
            val customName = item.optString("customName", "")

            saveFolderUri(context, folderUri, displayPath)
            if (customName.isNotBlank()) {
                saveCustomFolderName(context, folderUri, customName)
            }
            importedCount++
        }

        if (importedCount > 0) {
            "Imported $importedCount folder paths."
        } else {
            "No folder paths found in the selected file."
        }
    } catch (e: Exception) {
        "Import failed: ${e.message}"
    }
}

private fun getReadablePath(uri: Uri): String {
    return try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        docId.replace("primary:", "Internal Storage/")
    } catch (_: Exception) {
        uri.lastPathSegment ?: uri.toString()
    }
}

private fun hasAllFilesAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
    }
}

private fun requestAllFilesAccess(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            context.startActivity(intent)
        }
    } else if (context is Activity) {
        val permissions = arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(context, missing.toTypedArray(), 1001)
        }
    }
}

private fun resolveLocalFile(uri: Uri): File? {
    return try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val parts = docId.split(":", limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val relativePath = parts[1]
        if (volume.equals("primary", ignoreCase = true)) {
            val root = Environment.getExternalStorageDirectory()
            if (relativePath.isBlank()) root else File(root, relativePath)
        } else {
            val root = File("/storage/$volume")
            if (relativePath.isBlank()) root else File(root, relativePath)
        }
    } catch (_: Exception) {
        null
    }
}

private fun deleteAllContentsFile(rootDir: File): Int {
    var deletedFiles = 0
    val items = rootDir.listFiles() ?: return 0
    for (item in items) {
        if (item.isDirectory) {
            deletedFiles += deleteAllContentsFile(item)
            item.delete()
        } else if (item.isFile) {
            if (item.delete()) {
                deletedFiles++
            }
        }
    }
    return deletedFiles
}

private fun scanFolder(context: Context, uri: Uri): FolderInfo {
    val displayPath = loadSavedDisplayPath(context, uri)
    val customName = loadCustomFolderName(context, uri)

    if (hasAllFilesAccess(context)) {
        val localDir = resolveLocalFile(uri)
        if (localDir != null && localDir.exists() && localDir.canRead()) {
            var totalBytes = 0L
            var fileCount = 0

            fun traverseFile(dir: File) {
                val children = dir.listFiles() ?: return
                for (child in children) {
                    if (child.isDirectory) {
                        traverseFile(child)
                    } else if (child.isFile) {
                        totalBytes += child.length()
                        fileCount++
                    }
                }
            }

            traverseFile(localDir)
            return FolderInfo(
                uri = uri,
                displayPath = displayPath,
                customName = customName,
                sizeBytes = totalBytes,
                fileCount = fileCount,
                hasPermission = true
            )
        }
    }

    return try {
        val root = DocumentFile.fromTreeUri(context, uri)
        if (root == null || !root.exists() || !root.canRead()) {
            return FolderInfo(
                uri = uri,
                displayPath = displayPath,
                customName = customName,
                sizeBytes = 0L,
                fileCount = 0,
                hasPermission = false
            )
        }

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
        FolderInfo(
            uri = uri,
            displayPath = displayPath,
            customName = customName,
            sizeBytes = totalBytes,
            fileCount = fileCount,
            hasPermission = true
        )
    } catch (_: SecurityException) {
        FolderInfo(
            uri = uri,
            displayPath = displayPath,
            customName = customName,
            sizeBytes = 0L,
            fileCount = 0,
            hasPermission = false
        )
    }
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
