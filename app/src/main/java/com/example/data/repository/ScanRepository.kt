package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.example.data.model.DocType
import com.example.data.model.ProfileSettings
import com.example.data.model.ScanRecord
import com.example.data.model.ScanSource
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ScanRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String): String {
        val currentUid = auth.currentUser?.uid
            ?: throw IllegalStateException("Silakan masuk dengan akun Google terlebih dahulu.")
        check(currentUid == expectedUserId) { "Sesi akun berubah; operasi dibatalkan demi keamanan." }
        return currentUid
    }

    fun observeScanRecords(userId: String): Flow<List<ScanRecord>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/scan_records"
        emitAll(
            db.collection("users").document(uid).collection("scan_records")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ScanRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeProfileSettings(userId: String): Flow<ProfileSettings?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/profile/settings"
        emitAll(
            db.collection("users").document(uid).collection("profile").document("settings")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            ProfileSettings::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun getProfileSettingsOnce(userId: String): ProfileSettings? {
        val docPath = "users/$userId/profile/settings"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid)
                .collection("profile").document("settings")
                .get()
                .await()
            if (snap.exists()) {
                snap.toObject(
                    ProfileSettings::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            null
        }
    }

    suspend fun getUnsyncedRecordsOnce(userId: String): List<ScanRecord> {
        val path = "users/$userId/scan_records"
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid)
                .collection("scan_records")
                .whereEqualTo("sheetSynced", false)
                .get()
                .await()
            snap.toObjects(
                ScanRecord::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedBy { it.createdAt?.toDate()?.time ?: 0L }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            emptyList()
        }
    }

    suspend fun addScanRecord(
        userId: String,
        docType: DocType,
        noKk: String,
        nik: String,
        nama: String,
        source: ScanSource,
        notes: String
    ): Result<String> {
        var docPath = "users/$userId/scan_records"
        return try {
            val uid = requireUserId(userId)
            val cleanNoKk = noKk.filter { it.isDigit() }.take(16)
            val cleanNik = nik.filter { it.isDigit() }.take(16)
            val cleanNama = nama.trim().take(120)
            val cleanNotes = notes.trim().take(300)
            require(cleanNoKk.isNotEmpty() || cleanNik.isNotEmpty()) {
                "Isi minimal No. KK atau NIK."
            }
            require(cleanNama.isNotEmpty()) {
                "Nama lengkap wajib diisi."
            }

            val docRef = db.collection("users").document(uid).collection("scan_records").document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "docType" to docType.code,
                "noKk" to cleanNoKk,
                "nik" to cleanNik,
                "nama" to cleanNama,
                "source" to source.code,
                "sheetSynced" to false,
                "notes" to cleanNotes.ifEmpty { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateScanRecord(
        userId: String,
        recordId: String,
        docType: DocType,
        noKk: String,
        nik: String,
        nama: String,
        notes: String
    ): Result<Unit> {
        val docPath = "users/$userId/scan_records/$recordId"
        return try {
            val uid = requireUserId(userId)
            require(recordId.isNotBlank()) { "ID data tidak valid." }
            val cleanNoKk = noKk.filter { it.isDigit() }.take(16)
            val cleanNik = nik.filter { it.isDigit() }.take(16)
            val cleanNama = nama.trim().take(120)
            val cleanNotes = notes.trim().take(300)
            require(cleanNoKk.isNotEmpty() || cleanNik.isNotEmpty()) {
                "Isi minimal No. KK atau NIK."
            }
            require(cleanNama.isNotEmpty()) {
                "Nama lengkap wajib diisi."
            }

            val docRef = db.collection("users").document(uid)
                .collection("scan_records").document(recordId)
            val updates = mapOf<String, Any>(
                "docType" to docType.code,
                "noKk" to cleanNoKk,
                "nik" to cleanNik,
                "nama" to cleanNama,
                "notes" to cleanNotes,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markSheetSynced(
        userId: String,
        recordId: String,
        synced: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId/scan_records/$recordId"
        return try {
            val uid = requireUserId(userId)
            require(recordId.isNotBlank()) { "ID data tidak valid." }
            val docRef = db.collection("users").document(uid)
                .collection("scan_records").document(recordId)
            val updates = mutableMapOf<String, Any?>(
                "sheetSynced" to synced,
                "sheetSyncedAt" to if (synced) FieldValue.serverTimestamp() else null,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteScanRecord(userId: String, recordId: String): Result<Unit> {
        val docPath = "users/$userId/scan_records/$recordId"
        return try {
            val uid = requireUserId(userId)
            require(recordId.isNotBlank()) { "ID data tidak valid." }
            db.collection("users").document(uid)
                .collection("scan_records").document(recordId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveProfileSettings(
        userId: String,
        adminDisplayName: String,
        spreadsheetName: String,
        spreadsheetUrl: String,
        webhookUrl: String,
        autoSyncEnabled: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId/profile/settings"
        return try {
            val uid = requireUserId(userId)
            val cleanName = adminDisplayName.trim().take(80)
            val cleanSheetName = spreadsheetName.trim().take(120)
            val cleanSheetUrl = spreadsheetUrl.trim().take(500)
            val cleanWebhookUrl = webhookUrl.trim().take(500)
            if (cleanWebhookUrl.isNotEmpty() && !cleanWebhookUrl.startsWith("https://")) {
                return Result.failure(
                    IllegalArgumentException("URL Web App Apps Script harus diawali dengan https://")
                )
            }
            if (cleanSheetUrl.isNotEmpty() && !cleanSheetUrl.startsWith("https://")) {
                return Result.failure(
                    IllegalArgumentException("Link Google Spreadsheet harus diawali dengan https://")
                )
            }

            val docRef = db.collection("users").document(uid)
                .collection("profile").document("settings")
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "adminDisplayName" to cleanName,
                        "spreadsheetName" to cleanSheetName,
                        "spreadsheetUrl" to cleanSheetUrl,
                        "webhookUrl" to cleanWebhookUrl,
                        "autoSyncEnabled" to autoSyncEnabled,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "adminDisplayName" to cleanName,
                        "spreadsheetName" to cleanSheetName,
                        "spreadsheetUrl" to cleanSheetUrl,
                        "webhookUrl" to cleanWebhookUrl,
                        "autoSyncEnabled" to autoSyncEnabled,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
