package com.example.ui.viewmodel

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.LocalScanStore
import com.example.data.model.DocType
import com.example.data.model.ExtractedIdData
import com.example.data.model.ProfileSettings
import com.example.data.model.ScanRecord
import com.example.data.model.ScanSource
import com.example.data.model.ScanUiState
import com.example.data.model.UiState
import com.example.data.repository.ScanRepository
import com.example.data.service.DocumentAiScanner
import com.example.data.service.GoogleSheetsApiService
import com.example.data.service.SheetsAuthOutcome
import com.example.data.service.SpreadsheetInaccessibleException
import com.example.data.service.UnauthorizedSheetsTokenException
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ReviewSaveEntry(
    val docType: DocType,
    val noKk: String,
    val nik: String,
    val nama: String
)

fun findDuplicateError(
    candidate: ReviewSaveEntry,
    existingRecords: List<ScanRecord>,
    excludeId: String? = null
): String? {
    val cleanNoKk = candidate.noKk.trim()
    val cleanNik = candidate.nik.trim()
    if (cleanNoKk.isNotEmpty() && cleanNik.isNotEmpty() && cleanNoKk == cleanNik) {
        return "No. KK dan NIK tidak boleh sama ($cleanNik)."
    }
    existingRecords.forEach { rec ->
        if (excludeId != null && rec.id == excludeId) return@forEach
        val existingNoKk = rec.noKk.trim()
        val existingNik = rec.nik.trim()
        if (cleanNik.isNotEmpty() && existingNik.isNotEmpty() && cleanNik == existingNik) {
            return "Data ganda: NIK $cleanNik sudah terdaftar atas nama ${rec.nama}."
        }
        if (cleanNik.isNotEmpty() && existingNoKk.isNotEmpty() && cleanNik == existingNoKk) {
            return "Data ganda: NIK $cleanNik sama dengan No. KK yang sudah terdaftar (${rec.nama})."
        }
        if (cleanNoKk.isNotEmpty() && existingNik.isNotEmpty() && cleanNoKk == existingNik) {
            return "Data ganda: No. KK $cleanNoKk sama dengan NIK yang sudah terdaftar (${rec.nama})."
        }
        if (cleanNik.isEmpty() && cleanNoKk.isNotEmpty() && existingNoKk == cleanNoKk && existingNik.isEmpty()) {
            return "Data ganda: No. KK $cleanNoKk sudah terdaftar atas nama ${rec.nama}."
        }
    }
    return null
}

/**
 * Unified ViewModel supporting:
 * - Local Mode (currentUserId == null): uses LocalScanStore ONLY (zero Firestore calls).
 * - Cloud Linked Mode (currentUserId != null): stores records in Firestore and automatically
 *   creates/connects ONE Google Spreadsheet via Google Sheets API v4 on first save & sync,
 *   continuously appending all subsequent synced records into that exact same spreadsheet.
 */
class PindaiKtpViewModel(
    private val appContext: Context,
    private val localStore: LocalScanStore,
    private val repository: ScanRepository?,
    private val scanner: DocumentAiScanner,
    private val sheetsService: GoogleSheetsApiService,
    private val currentUserId: String?
) : ViewModel() {

    private val isCloudLinked: Boolean
        get() = repository != null && !currentUserId.isNullOrBlank()

    private val syncMutex = Mutex()
    private val pendingSyncQueue = mutableListOf<ScanRecord>()
    private var pendingCreateOnlyIfEmpty = false
    private var cachedSpreadsheetUrl: String = ""

    val recordsState: StateFlow<UiState<List<ScanRecord>>> = (
        if (repository != null && !currentUserId.isNullOrBlank()) {
            repository.observeScanRecords(currentUserId)
                .map<List<ScanRecord>, UiState<List<ScanRecord>>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing scan records", rootError)
                    emit(UiState.Error(rootError.message ?: "Gagal memuat riwayat pemindaian."))
                }
        } else {
            localStore.recordsFlow
                .map<List<ScanRecord>, UiState<List<ScanRecord>>> { UiState.Success(it) }
                .catch { error ->
                    if (error is CancellationException) throw error
                    emit(UiState.Error(error.message ?: "Gagal membaca data lokal."))
                }
        }
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading
    )

    val settingsState: StateFlow<ProfileSettings> = (
        if (repository != null && !currentUserId.isNullOrBlank()) {
            repository.observeProfileSettings(currentUserId)
                .map { it ?: ProfileSettings(userId = currentUserId, autoSyncEnabled = true) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing profile settings", error)
                    emit(ProfileSettings(userId = currentUserId, autoSyncEnabled = true))
                }
        } else {
            localStore.settingsFlow
        }
    ).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ProfileSettings(userId = currentUserId ?: "local", autoSyncEnabled = true)
    )

    private val _scanUiState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanUiState: StateFlow<ScanUiState> = _scanUiState.asStateFlow()

    private val _pendingReview = MutableStateFlow<ExtractedIdData?>(null)
    val pendingReview: StateFlow<ExtractedIdData?> = _pendingReview.asStateFlow()

    private val _editingRecord = MutableStateFlow<ScanRecord?>(null)
    val editingRecord: StateFlow<ScanRecord?> = _editingRecord.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _syncingRecordIds = MutableStateFlow<Set<String>>(emptySet())
    val syncingRecordIds: StateFlow<Set<String>> = _syncingRecordIds.asStateFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    private val _sheetsConsentEvent = MutableSharedFlow<PendingIntent>(extraBufferCapacity = 2)
    val sheetsConsentEvent: SharedFlow<PendingIntent> = _sheetsConsentEvent.asSharedFlow()

    init {
        if (repository != null && !currentUserId.isNullOrBlank()) {
            migrateLocalRecordsIfAny(repository, currentUserId)
        }
    }

    private fun migrateLocalRecordsIfAny(repo: ScanRepository, uid: String) {
        viewModelScope.launch {
            val localSettings = localStore.getSettingsSnapshot()
            val remoteSettings = repo.getProfileSettingsOnce(uid)
            val bestUrl = remoteSettings?.spreadsheetUrl?.takeIf { it.isNotBlank() }
                ?: localSettings.spreadsheetUrl
            if (bestUrl.isNotBlank()) {
                cachedSpreadsheetUrl = bestUrl
            }

            if (remoteSettings == null &&
                (localSettings.adminDisplayName.isNotBlank() || localSettings.spreadsheetUrl.isNotBlank())
            ) {
                repo.saveProfileSettings(
                    userId = uid,
                    adminDisplayName = localSettings.adminDisplayName,
                    spreadsheetName = "",
                    spreadsheetUrl = localSettings.spreadsheetUrl,
                    webhookUrl = "",
                    autoSyncEnabled = localSettings.autoSyncEnabled
                )
            }

            val localRecords = localStore.getAllRecordsSnapshot()
            if (localRecords.isNotEmpty()) {
                var migratedCount = 0
                localRecords.reversed().forEach { rec ->
                    val res = repo.addScanRecord(
                        userId = uid,
                        docType = rec.parsedDocType,
                        noKk = rec.noKk,
                        nik = rec.nik,
                        nama = rec.nama,
                        source = rec.parsedSource,
                        notes = ""
                    )
                    if (res.isSuccess) migratedCount++
                }
                if (migratedCount == localRecords.size) {
                    localStore.clearAllRecords()
                }
            }

            val autoSync = remoteSettings?.autoSyncEnabled ?: localSettings.autoSyncEnabled
            if (autoSync) {
                val allUnsynced = repo.getUnsyncedRecordsOnce(uid)
                if (allUnsynced.isNotEmpty()) {
                    syncRecordsToSpreadsheet(allUnsynced)
                }
            }
        }
    }

    fun scanBitmap(
        bitmap: Bitmap,
        docType: DocType,
        source: ScanSource,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _scanUiState.value = ScanUiState.Scanning
            val result = scanner.extractFromBitmap(bitmap, docType, source)
            result.fold(
                onSuccess = { extracted ->
                    _scanUiState.value = ScanUiState.Idle
                    _editingRecord.value = null
                    _pendingReview.value = extracted
                    onComplete()
                },
                onFailure = { error ->
                    val msg = error.message ?: "Gagal membaca dokumen."
                    _scanUiState.value = ScanUiState.Error(msg)
                    _toastMessage.tryEmit(msg)
                }
            )
        }
    }

    fun clearScanError() {
        if (_scanUiState.value is ScanUiState.Error) {
            _scanUiState.value = ScanUiState.Idle
        }
    }

    fun openManualEntry(docType: DocType = DocType.KTP) {
        _editingRecord.value = null
        _pendingReview.value = ExtractedIdData(
            docType = docType,
            source = ScanSource.MANUAL,
            note = ""
        )
    }

    fun openEditRecord(record: ScanRecord) {
        _pendingReview.value = null
        _editingRecord.value = record
    }

    fun dismissReviewOrEdit() {
        _pendingReview.value = null
        _editingRecord.value = null
    }

    fun saveReviewedEntries(entries: List<ReviewSaveEntry>) {
        if (entries.isEmpty()) return
        val editing = _editingRecord.value
        val draft = _pendingReview.value
        val existingRecords = (recordsState.value as? UiState.Success)?.data.orEmpty()

        val seenNiksInBatch = mutableSetOf<String>()
        entries.forEach { entry ->
            val dupError = findDuplicateError(
                candidate = entry,
                existingRecords = existingRecords,
                excludeId = editing?.id
            )
            if (dupError != null) {
                _toastMessage.tryEmit(dupError)
                return
            }
            val cleanNik = entry.nik.trim()
            if (cleanNik.isNotEmpty() && !seenNiksInBatch.add(cleanNik)) {
                _toastMessage.tryEmit("Data ganda: NIK $cleanNik dimasukkan lebih dari satu kali.")
                return
            }
        }

        viewModelScope.launch {
            _isSaving.value = true
            try {
                if (editing != null) {
                    val item = entries.first()
                    val result = if (isCloudLinked) {
                        repository!!.updateScanRecord(
                            userId = currentUserId!!,
                            recordId = editing.id,
                            docType = item.docType,
                            noKk = item.noKk,
                            nik = item.nik,
                            nama = item.nama,
                            notes = ""
                        )
                    } else {
                        localStore.updateRecord(
                            recordId = editing.id,
                            docType = item.docType,
                            noKk = item.noKk,
                            nik = item.nik,
                            nama = item.nama,
                            notes = ""
                        )
                    }
                    result.fold(
                        onSuccess = {
                            _editingRecord.value = null
                            if (isCloudLinked && !editing.sheetSynced && settingsState.value.autoSyncEnabled) {
                                val updatedRecord = editing.copy(
                                    docType = item.docType.code,
                                    noKk = item.noKk,
                                    nik = item.nik,
                                    nama = item.nama
                                )
                                syncRecordsToSpreadsheet(listOf(updatedRecord))
                            } else {
                                _toastMessage.tryEmit("Data berhasil diperbarui.")
                            }
                        },
                        onFailure = { e ->
                            _toastMessage.tryEmit(e.message ?: "Gagal memperbarui data.")
                        }
                    )
                } else {
                    val source = draft?.source ?: ScanSource.MANUAL
                    val savedRecords = mutableListOf<ScanRecord>()
                    var lastError: String? = null

                    entries.forEach { item ->
                        val result = if (isCloudLinked) {
                            repository!!.addScanRecord(
                                userId = currentUserId!!,
                                docType = item.docType,
                                noKk = item.noKk,
                                nik = item.nik,
                                nama = item.nama,
                                source = source,
                                notes = ""
                            )
                        } else {
                            localStore.addRecord(
                                docType = item.docType,
                                noKk = item.noKk,
                                nik = item.nik,
                                nama = item.nama,
                                source = source,
                                notes = ""
                            )
                        }
                        result.fold(
                            onSuccess = { newId ->
                                savedRecords.add(
                                    ScanRecord(
                                        id = newId,
                                        userId = currentUserId ?: "local",
                                        docType = item.docType.code,
                                        noKk = item.noKk,
                                        nik = item.nik,
                                        nama = item.nama,
                                        source = source.code,
                                        sheetSynced = false,
                                        createdAt = Timestamp.now()
                                    )
                                )
                            },
                            onFailure = { e ->
                                lastError = e.message ?: "Gagal menyimpan data."
                            }
                        )
                    }

                    if (savedRecords.isNotEmpty()) {
                        _pendingReview.value = null
                        if (isCloudLinked && settingsState.value.autoSyncEnabled) {
                            val allToSync = (existingRecords.filter { !it.sheetSynced } + savedRecords)
                                .distinctBy { it.id }
                                .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
                            syncRecordsToSpreadsheet(allToSync)
                        } else if (isCloudLinked) {
                            _toastMessage.tryEmit("${savedRecords.size} data tersimpan. Ketuk sinkron di Riwayat untuk kirim ke Spreadsheet.")
                        } else {
                            _toastMessage.tryEmit(
                                "${savedRecords.size} data tersimpan lokal. Ketuk Tautkan Google untuk otomatis buat & sinkron ke Spreadsheet."
                            )
                        }
                    } else if (lastError != null) {
                        _toastMessage.tryEmit(lastError!!)
                    }
                }
            } finally {
                _isSaving.value = false
            }
        }
    }

    /**
     * Saves reviewed entries locally before triggering Google Sign-In so that
     * when the Activity/ViewModel switches to the signed-in UID, migrateLocalRecordsIfAny
     * automatically creates ONE Google Spreadsheet and syncs all entries into it.
     */
    suspend fun saveEntriesToLocalForLinking(entries: List<ReviewSaveEntry>): Result<Unit> {
        if (entries.isEmpty()) return Result.failure(IllegalArgumentException("Data kosong."))
        val source = _pendingReview.value?.source ?: ScanSource.MANUAL
        var savedCount = 0
        var lastErr: Throwable? = null
        entries.forEach { item ->
            localStore.addRecord(
                docType = item.docType,
                noKk = item.noKk,
                nik = item.nik,
                nama = item.nama,
                source = source,
                notes = ""
            ).fold(
                onSuccess = { savedCount++ },
                onFailure = { e -> lastErr = e }
            )
        }
        return if (savedCount > 0) {
            _pendingReview.value = null
            Result.success(Unit)
        } else {
            Result.failure(lastErr ?: IllegalStateException("Gagal menyimpan data lokal."))
        }
    }

    suspend fun clearLocalSpreadsheetForSignOut() {
        cachedSpreadsheetUrl = ""
        localStore.clearSpreadsheetUrl()
    }

    fun emitMessage(message: String) {
        _toastMessage.tryEmit(message)
    }

    fun syncSingleRecord(record: ScanRecord) {
        if (!isCloudLinked) {
            _toastMessage.tryEmit("Tautkan Akun Google di menu Profil terlebih dahulu.")
            return
        }
        viewModelScope.launch {
            syncRecordsToSpreadsheet(listOf(record))
        }
    }

    fun syncAllPending() {
        if (!isCloudLinked) {
            _toastMessage.tryEmit("Tautkan Akun Google di menu Profil terlebih dahulu.")
            return
        }
        val currentList = (recordsState.value as? UiState.Success)?.data.orEmpty()
        val pending = currentList.filter { !it.sheetSynced }
        if (pending.isEmpty()) {
            _toastMessage.tryEmit("Semua data sudah tersinkron ke Google Spreadsheet.")
            return
        }
        viewModelScope.launch {
            syncRecordsToSpreadsheet(pending)
        }
    }

    fun connectOrCreateSpreadsheet() {
        if (!isCloudLinked) {
            _toastMessage.tryEmit("Tautkan Akun Google terlebih dahulu.")
            return
        }
        val currentList = (recordsState.value as? UiState.Success)?.data.orEmpty()
        val pending = currentList.filter { !it.sheetSynced }
        viewModelScope.launch {
            syncRecordsToSpreadsheet(pending, createOnlyIfEmpty = true)
        }
    }

    fun onSheetsConsentResult(resultCode: Int, data: Intent?) {
        val outcome = sheetsService.parseAuthorizationResult(appContext, resultCode, data)
        val queued = pendingSyncQueue.toList()
        val createOnly = pendingCreateOnlyIfEmpty
        pendingSyncQueue.clear()
        pendingCreateOnlyIfEmpty = false

        when (outcome) {
            is SheetsAuthOutcome.Authorized -> {
                if (queued.isNotEmpty() || createOnly) {
                    viewModelScope.launch {
                        performSpreadsheetSync(
                            accessToken = outcome.accessToken,
                            records = queued,
                            createOnlyIfEmpty = createOnly,
                            allowRetryAuth = true
                        )
                    }
                }
            }
            is SheetsAuthOutcome.Failed -> {
                _toastMessage.tryEmit(outcome.message)
            }
            is SheetsAuthOutcome.NeedsConsent -> Unit
        }
    }

    private suspend fun syncRecordsToSpreadsheet(
        records: List<ScanRecord>,
        createOnlyIfEmpty: Boolean = false
    ) {
        if (!isCloudLinked) return
        if (records.isEmpty() && !createOnlyIfEmpty) return

        val recordIds = records.map { it.id }.toSet()
        _syncingRecordIds.value = _syncingRecordIds.value + recordIds
        try {
            syncMutex.withLock {
                when (val auth = sheetsService.authorizeSheets(appContext)) {
                    is SheetsAuthOutcome.Authorized -> {
                        performSpreadsheetSyncLocked(
                            accessToken = auth.accessToken,
                            records = records,
                            createOnlyIfEmpty = createOnlyIfEmpty,
                            allowRetryAuth = true
                        )
                    }
                    is SheetsAuthOutcome.NeedsConsent -> {
                        records.forEach { rec ->
                            if (pendingSyncQueue.none { it.id == rec.id }) {
                                pendingSyncQueue.add(rec)
                            }
                        }
                        if (createOnlyIfEmpty) pendingCreateOnlyIfEmpty = true
                        _sheetsConsentEvent.tryEmit(auth.pendingIntent)
                    }
                    is SheetsAuthOutcome.Failed -> {
                        _toastMessage.tryEmit(auth.message)
                    }
                }
            }
        } finally {
            _syncingRecordIds.value = _syncingRecordIds.value - recordIds
        }
    }

    private suspend fun performSpreadsheetSync(
        accessToken: String,
        records: List<ScanRecord>,
        createOnlyIfEmpty: Boolean,
        allowRetryAuth: Boolean
    ) {
        val recordIds = records.map { it.id }.toSet()
        _syncingRecordIds.value = _syncingRecordIds.value + recordIds
        try {
            syncMutex.withLock {
                performSpreadsheetSyncLocked(accessToken, records, createOnlyIfEmpty, allowRetryAuth)
            }
        } finally {
            _syncingRecordIds.value = _syncingRecordIds.value - recordIds
        }
    }

    private suspend fun performSpreadsheetSyncLocked(
        accessToken: String,
        records: List<ScanRecord>,
        createOnlyIfEmpty: Boolean,
        allowRetryAuth: Boolean
    ) {
        val uid = currentUserId ?: return
        val repo = repository ?: return

        var activeToken = accessToken
        var currentUrl = resolveExistingSpreadsheetUrl(repo, uid)
        var spreadsheetId = sheetsService.extractSpreadsheetId(currentUrl)
        var createdNewSheet = false

        if (spreadsheetId == null) {
            val createResult = sheetsService.createSpreadsheet(activeToken)
            val err = createResult.exceptionOrNull()
            if (err is UnauthorizedSheetsTokenException && allowRetryAuth) {
                sheetsService.clearInvalidToken(appContext, activeToken)
                when (val retryAuth = sheetsService.authorizeSheets(appContext)) {
                    is SheetsAuthOutcome.Authorized -> {
                        activeToken = retryAuth.accessToken
                        val retryCreate = sheetsService.createSpreadsheet(activeToken)
                        if (retryCreate.isFailure) {
                            _toastMessage.tryEmit(
                                retryCreate.exceptionOrNull()?.message ?: "Gagal membuat Google Spreadsheet."
                            )
                            return
                        }
                        val created = retryCreate.getOrThrow()
                        spreadsheetId = created.spreadsheetId
                        currentUrl = created.spreadsheetUrl
                        createdNewSheet = true
                    }
                    is SheetsAuthOutcome.NeedsConsent -> {
                        records.forEach { rec ->
                            if (pendingSyncQueue.none { it.id == rec.id }) pendingSyncQueue.add(rec)
                        }
                        if (createOnlyIfEmpty) pendingCreateOnlyIfEmpty = true
                        _sheetsConsentEvent.tryEmit(retryAuth.pendingIntent)
                        return
                    }
                    is SheetsAuthOutcome.Failed -> {
                        _toastMessage.tryEmit(retryAuth.message)
                        return
                    }
                }
            } else if (createResult.isFailure) {
                _toastMessage.tryEmit(err?.message ?: "Gagal membuat Google Spreadsheet otomatis.")
                return
            } else {
                val created = createResult.getOrThrow()
                spreadsheetId = created.spreadsheetId
                currentUrl = created.spreadsheetUrl
                createdNewSheet = true
            }

            // Persist this ONE spreadsheet URL so all subsequent scans append to it
            persistSpreadsheetUrl(repo, uid, currentUrl)
        }

        val targetSheetId = spreadsheetId ?: return
        if (records.isEmpty()) {
            if (createdNewSheet) {
                _toastMessage.tryEmit("✓ Google Spreadsheet otomatis berhasil dibuat & terhubung!")
            } else {
                _toastMessage.tryEmit("✓ Google Spreadsheet sudah terhubung.")
            }
            return
        }

        var appendResult = sheetsService.appendRecords(activeToken, targetSheetId, records)
        val appendErr = appendResult.exceptionOrNull()
        if (appendErr is UnauthorizedSheetsTokenException && allowRetryAuth) {
            sheetsService.clearInvalidToken(appContext, activeToken)
            when (val retryAuth = sheetsService.authorizeSheets(appContext)) {
                is SheetsAuthOutcome.Authorized -> {
                    activeToken = retryAuth.accessToken
                    appendResult = sheetsService.appendRecords(activeToken, targetSheetId, records)
                }
                is SheetsAuthOutcome.NeedsConsent -> {
                    records.forEach { rec ->
                        if (pendingSyncQueue.none { it.id == rec.id }) pendingSyncQueue.add(rec)
                    }
                    _sheetsConsentEvent.tryEmit(retryAuth.pendingIntent)
                    return
                }
                is SheetsAuthOutcome.Failed -> {
                    _toastMessage.tryEmit(retryAuth.message)
                    return
                }
            }
        }

        if (appendResult.exceptionOrNull() is SpreadsheetInaccessibleException && !createdNewSheet) {
            // With drive.file scope, pre-existing manually pasted or deleted spreadsheets return 403/404.
            // Automatically create one app-owned spreadsheet and persist it for all future syncs.
            val fallbackCreate = sheetsService.createSpreadsheet(activeToken)
            if (fallbackCreate.isSuccess) {
                val created = fallbackCreate.getOrThrow()
                currentUrl = created.spreadsheetUrl
                createdNewSheet = true
                persistSpreadsheetUrl(repo, uid, currentUrl)
                appendResult = sheetsService.appendRecords(activeToken, created.spreadsheetId, records)
            }
        }

        appendResult.fold(
            onSuccess = {
                records.forEach { rec ->
                    repo.markSheetSynced(uid, rec.id, true)
                }
                val msg = when {
                    createdNewSheet ->
                        "✓ Spreadsheet otomatis dibuat & ${records.size} data tersinkron!"
                    records.size > 1 ->
                        "✓ ${records.size} data tersinkron ke Google Spreadsheet."
                    else ->
                        "✓ Data tersinkron ke Google Spreadsheet."
                }
                _toastMessage.tryEmit(msg)
            },
            onFailure = { e ->
                _toastMessage.tryEmit(e.message ?: "Gagal mengirim data ke Google Spreadsheet.")
            }
        )
    }

    private suspend fun persistSpreadsheetUrl(repo: ScanRepository, uid: String, url: String) {
        cachedSpreadsheetUrl = url
        val curSettings = settingsState.value
        repo.saveProfileSettings(
            userId = uid,
            adminDisplayName = curSettings.adminDisplayName,
            spreadsheetName = "",
            spreadsheetUrl = url,
            webhookUrl = "",
            autoSyncEnabled = curSettings.autoSyncEnabled
        )
        localStore.saveSettings(
            adminDisplayName = curSettings.adminDisplayName,
            spreadsheetName = "",
            spreadsheetUrl = url,
            webhookUrl = "",
            autoSyncEnabled = curSettings.autoSyncEnabled
        )
    }

    private suspend fun resolveExistingSpreadsheetUrl(repo: ScanRepository, uid: String): String {
        if (cachedSpreadsheetUrl.isNotBlank()) return cachedSpreadsheetUrl
        val fromFlow = settingsState.value.spreadsheetUrl
        if (fromFlow.isNotBlank()) {
            cachedSpreadsheetUrl = fromFlow
            return fromFlow
        }
        val fromRemote = repo.getProfileSettingsOnce(uid)?.spreadsheetUrl.orEmpty()
        if (fromRemote.isNotBlank()) {
            cachedSpreadsheetUrl = fromRemote
            return fromRemote
        }
        val fromLocal = localStore.getSettingsSnapshot().spreadsheetUrl
        if (fromLocal.isNotBlank()) {
            cachedSpreadsheetUrl = fromLocal
            return fromLocal
        }
        return ""
    }

    fun deleteRecord(record: ScanRecord) {
        viewModelScope.launch {
            val result = if (isCloudLinked) {
                repository!!.deleteScanRecord(currentUserId!!, record.id)
            } else {
                localStore.deleteRecord(record.id)
            }
            result.fold(
                onSuccess = { _toastMessage.tryEmit("Data ${record.nama} dihapus.") },
                onFailure = { e -> _toastMessage.tryEmit(e.message ?: "Gagal menghapus data.") }
            )
        }
    }

    fun saveSettings(
        adminDisplayName: String,
        spreadsheetUrl: String,
        autoSyncEnabled: Boolean
    ) {
        viewModelScope.launch {
            _isSaving.value = true
            try {
                val cleanUrl = spreadsheetUrl.trim()
                cachedSpreadsheetUrl = cleanUrl
                val result = if (isCloudLinked) {
                    repository!!.saveProfileSettings(
                        userId = currentUserId!!,
                        adminDisplayName = adminDisplayName,
                        spreadsheetName = "",
                        spreadsheetUrl = cleanUrl,
                        webhookUrl = "",
                        autoSyncEnabled = autoSyncEnabled
                    )
                } else {
                    localStore.saveSettings(
                        adminDisplayName = adminDisplayName,
                        spreadsheetName = "",
                        spreadsheetUrl = cleanUrl,
                        webhookUrl = "",
                        autoSyncEnabled = autoSyncEnabled
                    )
                }
                result.fold(
                    onSuccess = { _toastMessage.tryEmit("Pengaturan profil berhasil disimpan.") },
                    onFailure = { e -> _toastMessage.tryEmit(e.message ?: "Gagal menyimpan pengaturan.") }
                )
            } finally {
                _isSaving.value = false
            }
        }
    }

    private companion object {
        const val TAG = "PindaiKtpVM"
    }
}
