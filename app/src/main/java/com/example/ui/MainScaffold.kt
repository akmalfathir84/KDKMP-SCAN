package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.AdminLockManager
import com.example.core.AdminLockStatus
import com.example.data.local.LocalScanStore
import com.example.data.model.DocType
import com.example.data.model.UiState
import com.example.data.repository.ScanRepository
import com.example.data.service.DocumentAiScanner
import com.example.data.service.GoogleSheetsApiService
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.auth.signOutGoogleAccount
import com.example.ui.screens.CameraScannerScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScanScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.ReviewEditSheet
import com.example.ui.viewmodel.PindaiKtpViewModel
import kotlinx.coroutines.launch

private enum class AppTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME("Beranda", Icons.Rounded.DocumentScanner, Icons.Outlined.DocumentScanner, "nav_home"),
    HISTORY("Riwayat", Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
    PROFILE("Profil", Icons.Rounded.ManageAccounts, Icons.Outlined.ManageAccounts, "nav_profile")
}

@Composable
fun MainAppScaffold(
    currentUserId: String?,
    googleEmail: String,
    googleDisplayName: String,
    adminLockManager: AdminLockManager,
    lockStatus: AdminLockStatus,
    onGoogleLinkedSuccess: () -> Unit,
    onLockAdminDashboard: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val vmKey = currentUserId ?: "local_admin"
    val viewModel: PindaiKtpViewModel = viewModel(
        key = vmKey,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                PindaiKtpViewModel(
                    appContext = app.applicationContext,
                    localStore = LocalScanStore(app),
                    repository = if (currentUserId != null) ScanRepository(app) else null,
                    scanner = DocumentAiScanner(),
                    sheetsService = GoogleSheetsApiService(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val sheetsConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onSheetsConsentResult(result.resultCode, result.data)
    }

    val recordsState by viewModel.recordsState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val scanUiState by viewModel.scanUiState.collectAsStateWithLifecycle()
    val pendingReview by viewModel.pendingReview.collectAsStateWithLifecycle()
    val editingRecord by viewModel.editingRecord.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val syncingRecordIds by viewModel.syncingRecordIds.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var activeScannerType by remember { mutableStateOf<DocType?>(null) }

    LaunchedEffect(viewModel) {
        viewModel.toastMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.sheetsConsentEvent.collect { pendingIntent ->
            sheetsConsentLauncher.launch(
                IntentSenderRequest.Builder(pendingIntent.intentSender).build()
            )
        }
    }

    val isGoogleLinked = currentUserId != null
    val effectiveAdminName = settings.adminDisplayName
        .ifBlank { lockStatus.username }
        .ifBlank { googleDisplayName }
    val currentRecords = (recordsState as? UiState.Success)?.data.orEmpty()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        if (activeScannerType != null) {
            CameraScannerScreen(
                initialDocType = activeScannerType!!,
                scanUiState = scanUiState,
                onDismiss = {
                    viewModel.clearScanError()
                    activeScannerType = null
                },
                onClearError = viewModel::clearScanError,
                onCaptureBitmap = { bitmap, docType, source ->
                    viewModel.scanBitmap(
                        bitmap = bitmap,
                        docType = docType,
                        source = source,
                        onComplete = { activeScannerType = null }
                    )
                }
            )
        } else {
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        when (currentTab) {
                            AppTab.HOME -> HomeScanScreen(
                                adminName = effectiveAdminName,
                                googleEmail = googleEmail,
                                isGoogleLinked = isGoogleLinked,
                                recordsState = recordsState,
                                scanUiState = scanUiState,
                                onStartCameraScan = { type -> activeScannerType = type },
                                onGalleryImageSelected = { bitmap, type, source ->
                                    viewModel.scanBitmap(bitmap, type, source)
                                },
                                onOpenManualInput = { viewModel.openManualEntry(DocType.KTP) },
                                onOpenProfileSettings = { currentTab = AppTab.PROFILE },
                                onLogoutAdmin = onLockAdminDashboard,
                                onSyncAllPending = viewModel::syncAllPending
                            )

                            AppTab.HISTORY -> HistoryScreen(
                                adminLabel = effectiveAdminName,
                                recordsState = recordsState,
                                syncingRecordIds = syncingRecordIds,
                                isSheetConfigured = isGoogleLinked,
                                onEditRecord = viewModel::openEditRecord,
                                onRetrySyncRecord = { rec -> viewModel.syncSingleRecord(rec) },
                                onSyncAllPending = viewModel::syncAllPending,
                                onDeleteRecord = viewModel::deleteRecord,
                                onShowMessage = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )

                            AppTab.PROFILE -> ProfileScreen(
                                isGoogleLinked = isGoogleLinked,
                                googleEmail = googleEmail,
                                googleDisplayName = googleDisplayName,
                                settings = settings,
                                records = currentRecords,
                                lockStatus = lockStatus,
                                isSaving = isSaving,
                                onGoogleLinkedSuccess = onGoogleLinkedSuccess,
                                onSaveSettings = viewModel::saveSettings,
                                onConnectSpreadsheet = viewModel::connectOrCreateSpreadsheet,
                                onSaveAdminLock = { u, p -> adminLockManager.saveCredentials(u, p) },
                                onSignOutGoogle = {
                                    scope.launch {
                                        viewModel.clearLocalSpreadsheetForSignOut()
                                        signOutGoogleAccount(
                                            credentialManager = credentialManager,
                                            scope = scope
                                        )
                                    }
                                },
                                onShowMessage = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )
                        }
                    }
                }
            }
        }

        if (pendingReview != null || editingRecord != null) {
            ReviewEditSheet(
                extractedDraft = pendingReview,
                editingRecord = editingRecord,
                existingRecords = currentRecords,
                isSaving = isSaving,
                autoSyncEnabled = settings.autoSyncEnabled,
                isSheetConfigured = isGoogleLinked,
                onDismiss = viewModel::dismissReviewOrEdit,
                onSaveEntries = viewModel::saveReviewedEntries,
                onSaveAndLinkGoogle = if (!isGoogleLinked) {
                    { entries ->
                        scope.launch {
                            val localResult = viewModel.saveEntriesToLocalForLinking(entries)
                            if (localResult.isFailure) {
                                viewModel.emitMessage(
                                    localResult.exceptionOrNull()?.message ?: "Gagal menyimpan data."
                                )
                                return@launch
                            }
                            onGoogleSignInClicked(
                                context = context,
                                credentialManager = credentialManager,
                                onAuthSuccess = {
                                    onGoogleLinkedSuccess()
                                },
                                onAuthError = { msg ->
                                    viewModel.emitMessage(
                                        "Data tersimpan lokal. $msg"
                                    )
                                },
                                scope = scope,
                                onAuthCancelled = {
                                    viewModel.emitMessage(
                                        "Data tersimpan lokal. Tautkan Akun Google kapan saja untuk buat & sinkron ke Spreadsheet."
                                    )
                                }
                            )
                        }
                    }
                } else {
                    null
                }
            )
        }
    }
}
