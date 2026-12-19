package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.core.AdminLockStatus
import com.example.data.model.ProfileSettings
import com.example.data.model.ScanRecord
import com.example.data.service.PdfReportExporter
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.components.PrivacyBannerChip
import com.example.ui.theme.SyncPendingAmber
import com.example.ui.theme.SyncSuccessGreen
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    isGoogleLinked: Boolean,
    googleEmail: String,
    googleDisplayName: String,
    settings: ProfileSettings,
    records: List<ScanRecord>,
    lockStatus: AdminLockStatus,
    isSaving: Boolean,
    onGoogleLinkedSuccess: () -> Unit,
    onSaveSettings: (String, String, Boolean) -> Unit,
    onConnectSpreadsheet: () -> Unit,
    onSaveAdminLock: suspend (String, String) -> Result<Unit>,
    onSignOutGoogle: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val exporter = remember(context) { PdfReportExporter(context) }

    var isLinkingGoogle by remember { mutableStateOf(false) }
    var isExportingCsv by remember { mutableStateOf(false) }

    var adminName by remember(settings.adminDisplayName) {
        mutableStateOf(settings.adminDisplayName.ifBlank { googleDisplayName })
    }
    var sheetUrl by remember(settings.spreadsheetUrl) { mutableStateOf(settings.spreadsheetUrl) }
    var autoSync by remember(settings.autoSyncEnabled) { mutableStateOf(settings.autoSyncEnabled) }
    var showAdminLockDialog by remember { mutableStateOf(false) }

    LaunchedEffect(settings) {
        if (settings.adminDisplayName.isNotBlank()) adminName = settings.adminDisplayName
        sheetUrl = settings.spreadsheetUrl
        autoSync = settings.autoSyncEnabled
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = "Profil & Akun",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Link / Linked Google Account Card (automatically syncs all data after linking)
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isGoogleLinked) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isGoogleLinked) {
                                        Icons.Rounded.AccountCircle
                                    } else {
                                        Icons.Rounded.CloudOff
                                    },
                                    contentDescription = if (isGoogleLinked) {
                                        "Akun Google tertaut"
                                    } else {
                                        "Akun Google belum tertaut"
                                    },
                                    tint = if (isGoogleLinked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        SyncPendingAmber
                                    },
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isGoogleLinked) {
                                        googleDisplayName.ifBlank { "Akun Google Tertaut" }
                                    } else {
                                        "Tautkan Akun Google"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isGoogleLinked) {
                                        googleEmail.ifBlank { "Terhubung ke Akun Google" }
                                    } else {
                                        "Setelah ditautkan, semua data otomatis tersinkron ke cloud akun Google Anda."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isGoogleLinked) {
                                            Icons.Rounded.CheckCircle
                                        } else {
                                            Icons.Rounded.CloudOff
                                        },
                                        contentDescription = null,
                                        tint = if (isGoogleLinked) SyncSuccessGreen else SyncPendingAmber,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = if (isGoogleLinked) {
                                            "Sinkronisasi Otomatis Aktif"
                                        } else {
                                            "Belum ditautkan (Mode Lokal)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isGoogleLinked) SyncSuccessGreen else SyncPendingAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (isGoogleLinked) {
                            OutlinedButton(
                                onClick = onSignOutGoogle,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("profile_unlink_google_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Lepas Tautan / Ganti Akun Google")
                            }
                        } else {
                            Button(
                                onClick = {
                                    isLinkingGoogle = true
                                    onGoogleSignInClicked(
                                        context = context,
                                        credentialManager = credentialManager,
                                        onAuthSuccess = {
                                            isLinkingGoogle = false
                                            onGoogleLinkedSuccess()
                                            onShowMessage("✓ Akun Google berhasil ditautkan.")
                                        },
                                        onAuthError = { msg ->
                                            isLinkingGoogle = false
                                            onShowMessage(msg)
                                        },
                                        scope = scope,
                                        onAuthCancelled = {
                                            isLinkingGoogle = false
                                        }
                                    )
                                },
                                enabled = !isLinkingGoogle,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("profile_link_google_button")
                            ) {
                                if (isLinkingGoogle) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Menautkan...")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Tautkan Akun Google")
                                }
                            }
                        }
                    }
                }
            }

            // Simplified Spreadsheet & Sync Preferences Card (no Apps Script URL, no Guide, no Sheet Name boxes)
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TableChart,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Google Spreadsheet & Profil",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = when {
                                        sheetUrl.startsWith("https://") ->
                                            "Terhubung otomatis ke 1 Google Spreadsheet."
                                        isGoogleLinked ->
                                            "Spreadsheet otomatis dibuat saat Simpan & Sinkron pertama."
                                        else ->
                                            "Tautkan Akun Google di atas untuk sinkron otomatis ke Spreadsheet."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedTextField(
                            value = adminName,
                            onValueChange = { adminName = it.take(80) },
                            label = { Text("Nama Tampilan Admin") },
                            leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_admin_name_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = sheetUrl,
                            onValueChange = { sheetUrl = it.take(500) },
                            label = { Text("Link Google Spreadsheet (Opsional)") },
                            placeholder = { Text("https://docs.google.com/spreadsheets/d/...") },
                            leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_sheet_url_input")
                        )

                        if (sheetUrl.startsWith("https://")) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(sheetUrl))
                                        )
                                    }.onFailure {
                                        onShowMessage("Link Spreadsheet tidak valid.")
                                    }
                                },
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Buka Google Spreadsheet")
                            }
                        } else if (isGoogleLinked) {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = onConnectSpreadsheet,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("profile_create_spreadsheet_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.TableChart,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Buat Spreadsheet Otomatis Sekarang")
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sinkron Otomatis Real-time",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Langsung sinkron saat admin menekan Simpan.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = autoSync,
                                onCheckedChange = { autoSync = it },
                                modifier = Modifier.testTag("profile_auto_sync_switch")
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        FilledTonalButton(
                            onClick = {
                                isExportingCsv = true
                                scope.launch {
                                    val res = exporter.exportCsvForSheets(records)
                                    isExportingCsv = false
                                    res.fold(
                                        onSuccess = { file ->
                                            val shareIntent = exporter.buildCsvShareIntent(file)
                                            runCatching {
                                                context.startActivity(
                                                    Intent.createChooser(
                                                        shareIntent,
                                                        "Kirim / Buka di Google Sheets"
                                                    )
                                                )
                                            }.onFailure {
                                                onShowMessage("CSV dibuat: ${file.name}")
                                            }
                                        },
                                        onFailure = { e ->
                                            onShowMessage(e.message ?: "Gagal mengekspor CSV.")
                                        }
                                    )
                                }
                            },
                            enabled = !isExportingCsv && records.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("export_csv_sheets_button")
                        ) {
                            if (isExportingCsv) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FileDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ekspor CSV untuk Google Sheets")
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = { onSaveSettings(adminName, sheetUrl, autoSync) },
                            enabled = !isSaving,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("save_profile_settings_button")
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Simpan Pengaturan")
                            }
                        }
                    }
                }
            }

            // Local Admin Username & Password Card (no on/off switch, no logout button)
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Kunci Admin",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (lockStatus.isConfigured) {
                                        "Username aktif: ${lockStatus.username}"
                                    } else {
                                        "Belum aktif. Amankan akses dashboard dengan akun admin."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = { showAdminLockDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("configure_admin_lock_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (lockStatus.isConfigured) {
                                    "Ubah Username & Password"
                                } else {
                                    "Buat Username & Password"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            item { PrivacyBannerChip() }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    // Admin Username & Password Setup/Change Dialog
    if (showAdminLockDialog) {
        var newUser by remember(lockStatus.username) { mutableStateOf(lockStatus.username) }
        var newPass by remember { mutableStateOf("") }
        var confirmPass by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        var dialogError by remember { mutableStateOf<String?>(null) }
        var isSavingAdmin by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isSavingAdmin) showAdminLockDialog = false },
            title = {
                Text(
                    if (lockStatus.isConfigured) "Ubah Username & Password"
                    else "Buat Username & Password"
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Password disimpan terenkripsi (PBKDF2-SHA256) di perangkat Anda.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newUser,
                        onValueChange = {
                            newUser = it.take(50)
                            dialogError = null
                        },
                        label = { Text("Username Admin") },
                        placeholder = { Text("Minimal 3 karakter") },
                        leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setup_admin_username_input")
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = {
                            newPass = it.take(100)
                            dialogError = null
                        },
                        label = { Text("Password Baru") },
                        placeholder = { Text("Minimal 6 karakter") },
                        leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPass) "Sembunyikan password" else "Tampilkan password"
                                )
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setup_admin_password_input")
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = {
                            confirmPass = it.take(100)
                            dialogError = null
                        },
                        label = { Text("Ulangi Password Baru") },
                        placeholder = { Text("Ketik ulang password baru") },
                        leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    imageVector = if (showPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPass) "Sembunyikan password" else "Tampilkan password"
                                )
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setup_admin_confirm_input")
                    )
                    if (dialogError != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = dialogError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanUser = newUser.trim()
                        if (cleanUser.length < 3) {
                            dialogError = "Username minimal 3 karakter."
                            return@Button
                        }
                        if (newPass.length < 6) {
                            dialogError = "Password baru minimal 6 karakter."
                            return@Button
                        }
                        if (newPass != confirmPass) {
                            dialogError = "Konfirmasi password tidak cocok."
                            return@Button
                        }
                        isSavingAdmin = true
                        scope.launch {
                            onSaveAdminLock(cleanUser, newPass).fold(
                                onSuccess = {
                                    isSavingAdmin = false
                                    showAdminLockDialog = false
                                    onShowMessage("✓ Username & password admin berhasil diubah.")
                                },
                                onFailure = { e ->
                                    isSavingAdmin = false
                                    dialogError = e.message ?: "Gagal menyimpan kredensial."
                                }
                            )
                        }
                    },
                    enabled = !isSavingAdmin,
                    modifier = Modifier.testTag("save_admin_lock_button")
                ) {
                    if (isSavingAdmin) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Menyimpan...")
                    } else {
                        Text("Simpan")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAdminLockDialog = false },
                    enabled = !isSavingAdmin
                ) {
                    Text("Batal")
                }
            }
        )
    }
}
