package com.potpal.mirrortrack.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.Result
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.potpal.mirrortrack.collectors.AccessTier
import com.potpal.mirrortrack.collectors.Category
import com.potpal.mirrortrack.collectors.Collector
import com.potpal.mirrortrack.collectors.CollectorRegistry
import com.potpal.mirrortrack.collectors.Ingestor
import com.potpal.mirrortrack.data.CryptoManager
import com.potpal.mirrortrack.data.DatabaseHolder
import com.potpal.mirrortrack.data.DataPointDao
import com.potpal.mirrortrack.export.AnonymizedExportManager
import com.potpal.mirrortrack.export.ExportManager
import com.potpal.mirrortrack.export.ImportManager
import com.potpal.mirrortrack.export.TrackerPayloadGenerator
import com.potpal.mirrortrack.scheduling.CollectionForegroundService
import com.potpal.mirrortrack.scheduling.CollectionScheduler
import com.potpal.mirrortrack.scheduling.CollectorHealthTracker
import com.potpal.mirrortrack.settings.CollectorPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@OptIn(ExperimentalMaterial3Api::class)
data class CollectorUiState(
    val collector: Collector,
    val enabled: Boolean,
    val available: Boolean
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val registry: CollectorRegistry,
    private val prefs: CollectorPreferences,
    private val scheduler: CollectionScheduler,
    private val ingestor: Ingestor,
    private val dao: DataPointDao,
    private val databaseHolder: DatabaseHolder,
    private val exportManager: ExportManager,
    private val importManager: ImportManager,
    private val trackerPayloadGenerator: TrackerPayloadGenerator,
    private val anonymizedExportManager: AnonymizedExportManager,
    private val cryptoManager: CryptoManager
) : ViewModel() {

    fun getCollectorsByCategory(): Map<Category, List<Collector>> =
        registry.all().groupBy { it.category }

    fun isEnabled(collectorId: String): Flow<Boolean> = prefs.isEnabled(collectorId)

    fun toggleCollector(collectorId: String, enabled: Boolean) {
        viewModelScope.launch {
            CollectorHealthTracker.clear(collectorId)
            prefs.setEnabled(collectorId, enabled)
            scheduler.refreshAll()
            if (enabled) {
                val collector = registry.byId(collectorId)
                if (collector != null) {
                    try {
                        if (collector.isAvailable(context)) {
                            val points = withContext(Dispatchers.IO) {
                                collector.collect(context)
                            }
                            if (points.isNotEmpty()) {
                                ingestor.submitAll(points)
                                ingestor.flush()
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    fun getStorageStats(): Flow<String> = callbackFlow {
        try {
            val count = dao.count()
            val mb = (count * 200L) / (1024 * 1024)
            trySend("$count records (~${mb}MB)")
        } catch (e: Exception) {
            close(e)
        }
        awaitClose {}
    }

    fun clearAllData() {
        viewModelScope.launch {
            dao.purgeAll()
            prefs.clearAll()
            CollectorHealthTracker.clear()
        }
    }

    fun exportData(): Flow<Result<Uri>> = callbackFlow {
        try {
            throw UnsupportedOperationException("Export requires file URI")
        } catch (e: Exception) {
            close(e)
        }
    }

    fun importData(uri: Uri) {
        _pendingImportUri.value = uri
        viewModelScope.launch {
            val result = importManager.validateArchive(uri)
            if (result.isSuccess) {
                val salt = result.getOrNull() as ByteArray?
                _importSalt.value = salt
                _showImportPassphraseDialog.value = true
            } else {
                _importError.value = result.exceptionOrNull()?.message ?: "Validation failed"
                _showImportErrorDialog.value = true
            }
        }
    }

    // Called from UI after user enters passphrase
    fun importWithPassphrase(passphrase: String) {
        val uri = _pendingImportUri.value
            ?: return
        viewModelScope.launch {
            val result = importManager.importValidated(uri, passphrase.toCharArray())
            if (result is ImportManager.ImportResult.Success) {
                _showImportPassphraseDialog.value = false
                _importSalt.value = null
                scheduler.refreshAll()
                _importSuccess.value = true
            } else if (result is ImportManager.ImportResult.Error) {
                _showImportPassphraseDialog.value = false
                _importError.value = result.message
                _showImportErrorDialog.value = true
            }
        }
    }

    // State for import flow
    private val _importSalt = MutableStateFlow<ByteArray?>(null)
    val importSalt: Flow<ByteArray?> = _importSalt

    private val _pendingImportUri = MutableStateFlow<Uri?>(null)
    val pendingImportUri: Flow<Uri?> = _pendingImportUri

    private val _showImportPassphraseDialog = MutableStateFlow(false)
    val showImportPassphraseDialog: Flow<Boolean> = _showImportPassphraseDialog

    private val _importError = MutableStateFlow<String?>(null)
    val importError: Flow<String?> = _importError

    private val _showImportErrorDialog = MutableStateFlow(false)
    val showImportErrorDialog: Flow<Boolean> = _showImportErrorDialog

    private val _importSuccess = MutableStateFlow(false)
    val importSuccess: Flow<Boolean> = _importSuccess

    fun dismissImportPassphraseDialog() {
        _showImportPassphraseDialog.value = false
        _importSalt.value = null
    }

    fun dismissImportErrorDialog() {
        _showImportErrorDialog.value = false
        _importError.value = null
    }

    fun dismissImportSuccessDialog() {
        _importSuccess.value = false
    }

    fun generateTrackerPayload(): Flow<Result<String>> = callbackFlow {
        try {
            throw UnsupportedOperationException("Tracker payload requires file URI")
        } catch (e: Exception) {
            close(e)
        }
    }

    suspend fun derivePanicHash(pin: String, salt: ByteArray): String {
        return withContext(Dispatchers.IO) {
            val key = cryptoManager.deriveKey(context, pin.toCharArray())
            val hash = key.joinToString("") { "%02x".format(it) }
            key.fill(0)
            hash
        }
    }

    suspend fun setPanicPin(pin: String) {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val hash = derivePanicHash(pin, salt)
        prefs.setPanicPinHash(hash)
        prefs.setPanicPinSalt(salt)
    }

    fun copyTrackerPayloadToClipboard(payload: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Tracker Payload", payload))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: SettingsViewModel = hiltViewModel()
    val collectorsByCategory = viewModel.getCollectorsByCategory()
    val storageStats = viewModel.getStorageStats().collectAsStateWithLifecycle("")
    val scope = rememberCoroutineScope()

    var showClearConfirm by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showAnonExportDialog by remember { mutableStateOf(false) }
    var showImportPicker by remember { mutableStateOf(false) }
    var showTrackerPayload by remember { mutableStateOf(false) }
    var trackerPayloadText by remember { mutableStateOf("") }
    var showPanicDialog by remember { mutableStateOf(false) }
    var panicPin by remember { mutableStateOf("") }
    var panicPinError by remember { mutableStateOf(false) }

    // Import flow state
    var showImportPassphraseDialog by remember { mutableStateOf(false) }
    var importPassphrase by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var showImportErrorDialog by remember { mutableStateOf(false) }
    var showImportSuccessDialog by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importData(it) }
    }

    // Collect import flow state from ViewModel
    val showImportPassphraseDialogVm by viewModel.showImportPassphraseDialog.collectAsStateWithLifecycle(false)
    val importErrorVm by viewModel.importError.collectAsStateWithLifecycle<String?>(null)
    val showImportErrorDialogVm by viewModel.showImportErrorDialog.collectAsStateWithLifecycle(false)
    val showImportSuccessDialogVm by viewModel.importSuccess.collectAsStateWithLifecycle(false)

    // Sync ViewModel state to local state for dialog display
    LaunchedEffect(showImportPassphraseDialogVm) { showImportPassphraseDialog = showImportPassphraseDialogVm }
    LaunchedEffect(importErrorVm) { importError = importErrorVm }
    LaunchedEffect(showImportErrorDialogVm) { showImportErrorDialog = showImportErrorDialogVm }
    LaunchedEffect(showImportSuccessDialogVm) { showImportSuccessDialog = showImportSuccessDialogVm }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSection(title = "Collectors") {
                collectorsByCategory.toList().sortedBy { it.first.ordinal }.forEach { (category, collectors) ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = category.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        collectors.forEach { collector ->
                            CollectorToggleRow(
                                collector = collector,
                                isEnabled = viewModel.isEnabled(collector.id).collectAsStateWithLifecycle(false).value,
                                available = true,
                                onToggle = { enabled ->
                                    viewModel.toggleCollector(collector.id, enabled)
                                }
                            )
                        }
                    }
                    Divider()
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsSection(title = "Data") {
                SettingsRow(
                    title = "Storage",
                    subtitle = storageStats.value,
                    icon = { Icon(Icons.Default.Storage, contentDescription = null) }
                )
                SettingsRow(
                    title = "Export data (encrypted)",
                    subtitle = "Full backup with encryption keys",
                    icon = { Icon(Icons.Default.Download, contentDescription = null) },
                    onClick = { showExportDialog = true }
                )
                SettingsRow(
                    title = "Export anonymized (JSONL)",
                    subtitle = "No encryption keys, for analysis/sharing",
                    icon = { Icon(Icons.Default.FileDownload, contentDescription = null) },
                    onClick = { showAnonExportDialog = true }
                )
                SettingsRow(
                    title = "Import data",
                    subtitle = "Restore from encrypted backup",
                    icon = { Icon(Icons.Default.Upload, contentDescription = null) },
                    onClick = { showImportPicker = true }
                )
                SettingsRow(
                    title = "Generate tracker payload",
                    subtitle = "QR-importable snapshot for another device",
                    icon = { Icon(Icons.Default.QrCode, contentDescription = null) },
                    onClick = { showTrackerPayload = true }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsSection(title = "Panic / Duress") {
                SettingsRow(
                    title = "Set panic PIN",
                    subtitle = "Enter this PIN to wipe all data instantly",
                    icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { showPanicDialog = true }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsSection(title = "Danger Zone", titleColor = MaterialTheme.colorScheme.error) {
                SettingsRow(
                    title = "Clear ALL data",
                    subtitle = "Deletes all records, preferences, and insights",
                    icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { showClearConfirm = true },
                    titleColor = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear all data?") },
            text = {
                Text("This permanently deletes all collected data, preferences, and insights. This cannot be undone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllData()
                    showClearConfirm = false
                }) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export encrypted backup") },
            text = {
                Text("This creates an encrypted backup file containing all your data and encryption keys. Store it securely.")
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAnonExportDialog) {
        AlertDialog(
            onDismissRequest = { showAnonExportDialog = false },
            title = { Text("Export anonymized JSONL") },
            text = {
                Text("This exports data without encryption keys, suitable for analysis or sharing. No personally identifiable information is included.")
            },
            confirmButton = {
                TextButton(onClick = { showAnonExportDialog = false }) {
                    Text("Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAnonExportDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showImportPicker) {
        importLauncher.launch(arrayOf("*/*"))
        showImportPicker = false
    }

    if (showTrackerPayload) {
        AlertDialog(
            onDismissRequest = { showTrackerPayload = false },
            title = { Text("Tracker Payload") },
            text = {
                Column(modifier = Modifier.widthIn(min = 280.dp)) {
                    Text("Share this code with another device to import your tracker setup:")
                    TextField(
                        value = trackerPayloadText,
                        onValueChange = { },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = true,
                        singleLine = false,
                        maxLines = 8,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.copyTrackerPayloadToClipboard(trackerPayloadText)
                    showTrackerPayload = false
                }) {
                    Text("Copy")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTrackerPayload = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showPanicDialog) {
        AlertDialog(
            onDismissRequest = { showPanicDialog = false; panicPin = ""; panicPinError = false },
            title = { Text("Set Panic PIN", color = MaterialTheme.colorScheme.error) },
            text = {
                Column(modifier = Modifier.widthIn(min = 280.dp)) {
                    Text("Enter a 4-8 digit PIN. If you ever enter this PIN instead of your unlock method, ALL DATA WILL BE WIPED INSTANTLY.")
                    OutlinedTextField(
                        value = panicPin,
                        onValueChange = { panicPin = it.filter { it.isDigit() }.take(8) },
                        label = { Text("Panic PIN") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = panicPinError,
                        supportingText = { if (panicPinError) Text("PIN must be 4-8 digits", color = MaterialTheme.colorScheme.error) }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (panicPin.length in 4..8) {
                        scope.launch {
                            viewModel.setPanicPin(panicPin)
                        }
                        showPanicDialog = false
                        panicPin = ""
                    } else {
                        panicPinError = true
                    }
                }) {
                    Text("Set", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPanicDialog = false; panicPin = "" }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Import passphrase dialog
    if (showImportPassphraseDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissImportPassphraseDialog() },
            title = { Text("Enter Passphrase to Import") },
            text = {
                Column(modifier = Modifier.widthIn(min = 280.dp)) {
                    Text("Enter your current passphrase to decrypt the backup. The backup is encrypted with the same passphrase you use to unlock MirrorTrack.")
                    OutlinedTextField(
                        value = importPassphrase,
                        onValueChange = { importPassphrase = it },
                        label = { Text("Passphrase") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (importPassphrase.isNotEmpty()) {
                        scope.launch {
                            viewModel.importWithPassphrase(importPassphrase)
                        }
                        importPassphrase = ""
                    }
                }) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.dismissImportPassphraseDialog()
                    importPassphrase = ""
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Import error dialog
    if (showImportErrorDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissImportErrorDialog() },
            title = { Text("Import Failed", color = MaterialTheme.colorScheme.error) },
            text = {
                Text(importError ?: "Unknown error occurred during import")
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissImportErrorDialog() }) {
                    Text("OK")
                }
            }
        )
    }

    // Import success dialog
    if (showImportSuccessDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissImportSuccessDialog() },
            title = { Text("Import Successful") },
            text = {
                Text("Backup imported successfully. Please re-enter your passphrase to unlock the database.")
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissImportSuccessDialog() }) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
fun SettingsSection(
    title: String,
    titleColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = titleColor
        )
        content()
    }
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
    titleColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceContainerLow,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick ?: {})
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center
            ) {
                icon()
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = titleColor
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun CollectorToggleRow(
    collector: Collector,
    isEnabled: Boolean,
    available: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val accessTierColor = when (collector.accessTier) {
        AccessTier.NONE -> MaterialTheme.colorScheme.primary
        AccessTier.RUNTIME -> MaterialTheme.colorScheme.secondary
        AccessTier.SPECIAL_ACCESS -> MaterialTheme.colorScheme.tertiary
        AccessTier.RESTRICTED -> MaterialTheme.colorScheme.error
        AccessTier.ADB -> MaterialTheme.colorScheme.outline
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (available) MaterialTheme.colorScheme.surfaceContainerLow
            else MaterialTheme.colorScheme.surfaceContainerHighest
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = collector.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (available) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier
                            .width(8.dp)
                            .height(8.dp)
                            .background(accessTierColor, CircleShape)
                    )
                }
                Text(
                    text = collector.rationale,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = isEnabled,
                onCheckedChange = { onToggle(it) },
                enabled = available,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = accessTierColor,
                    checkedTrackColor = accessTierColor.copy(alpha = 0.3f),
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    disabledCheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    disabledCheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.38f),
                    disabledUncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    disabledUncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.38f)
                )
            )
        }
    }
}