package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DocType
import com.example.data.model.ProfileSettings
import com.example.data.model.ScanRecord
import com.example.data.model.ScanSource
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date
import java.util.UUID

private val Context.localScanDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pindaiktp_local_records"
)

/**
 * Lightweight device-local persistence used while the admin has not yet linked a Google account.
 * Once Google is linked in Profile, records are migrated to Firestore automatically.
 * Never stores any image/photo bytes — only No. KK, NIK, Nama, and sync metadata.
 */
class LocalScanStore(private val context: Context) {

    private object Keys {
        val RECORDS_JSON = stringPreferencesKey("local_scan_records_json")
        val SETTINGS_JSON = stringPreferencesKey("local_profile_settings_json")
    }

    val recordsFlow: Flow<List<ScanRecord>> = context.localScanDataStore.data.map { prefs ->
        decodeRecords(prefs[Keys.RECORDS_JSON])
    }

    val settingsFlow: Flow<ProfileSettings> = context.localScanDataStore.data.map { prefs ->
        decodeSettings(prefs[Keys.SETTINGS_JSON])
    }

    suspend fun getAllRecordsSnapshot(): List<ScanRecord> =
        decodeRecords(context.localScanDataStore.data.first()[Keys.RECORDS_JSON])

    suspend fun getSettingsSnapshot(): ProfileSettings =
        decodeSettings(context.localScanDataStore.data.first()[Keys.SETTINGS_JSON])

    suspend fun addRecord(
        docType: DocType,
        noKk: String,
        nik: String,
        nama: String,
        source: ScanSource,
        notes: String
    ): Result<String> {
        val cleanNoKk = noKk.filter { it.isDigit() }.take(16)
        val cleanNik = nik.filter { it.isDigit() }.take(16)
        val cleanNama = nama.trim().take(120)
        val cleanNotes = notes.trim().take(300)
        if (cleanNoKk.isEmpty() && cleanNik.isEmpty()) {
            return Result.failure(IllegalArgumentException("Isi minimal No. KK atau NIK."))
        }
        if (cleanNama.isEmpty()) {
            return Result.failure(IllegalArgumentException("Nama lengkap wajib diisi."))
        }

        val id = "local_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val now = Timestamp(Date())
        val newRecord = ScanRecord(
            id = id,
            userId = "local",
            docType = docType.code,
            noKk = cleanNoKk,
            nik = cleanNik,
            nama = cleanNama,
            source = source.code,
            sheetSynced = false,
            sheetSyncedAt = null,
            notes = cleanNotes,
            createdAt = now,
            updatedAt = now
        )
        context.localScanDataStore.edit { prefs ->
            val current = decodeRecords(prefs[Keys.RECORDS_JSON]).toMutableList()
            current.add(0, newRecord)
            prefs[Keys.RECORDS_JSON] = encodeRecords(current)
        }
        return Result.success(id)
    }

    suspend fun updateRecord(
        recordId: String,
        docType: DocType,
        noKk: String,
        nik: String,
        nama: String,
        notes: String
    ): Result<Unit> {
        val cleanNoKk = noKk.filter { it.isDigit() }.take(16)
        val cleanNik = nik.filter { it.isDigit() }.take(16)
        val cleanNama = nama.trim().take(120)
        val cleanNotes = notes.trim().take(300)
        if (cleanNoKk.isEmpty() && cleanNik.isEmpty()) {
            return Result.failure(IllegalArgumentException("Isi minimal No. KK atau NIK."))
        }
        if (cleanNama.isEmpty()) {
            return Result.failure(IllegalArgumentException("Nama lengkap wajib diisi."))
        }

        context.localScanDataStore.edit { prefs ->
            val updated = decodeRecords(prefs[Keys.RECORDS_JSON]).map { rec ->
                if (rec.id == recordId) {
                    rec.copy(
                        docType = docType.code,
                        noKk = cleanNoKk,
                        nik = cleanNik,
                        nama = cleanNama,
                        notes = cleanNotes,
                        updatedAt = Timestamp(Date())
                    )
                } else rec
            }
            prefs[Keys.RECORDS_JSON] = encodeRecords(updated)
        }
        return Result.success(Unit)
    }

    suspend fun markSheetSynced(recordId: String, synced: Boolean): Result<Unit> {
        context.localScanDataStore.edit { prefs ->
            val now = Timestamp(Date())
            val updated = decodeRecords(prefs[Keys.RECORDS_JSON]).map { rec ->
                if (rec.id == recordId) {
                    rec.copy(
                        sheetSynced = synced,
                        sheetSyncedAt = if (synced) now else null,
                        updatedAt = now
                    )
                } else rec
            }
            prefs[Keys.RECORDS_JSON] = encodeRecords(updated)
        }
        return Result.success(Unit)
    }

    suspend fun deleteRecord(recordId: String): Result<Unit> {
        context.localScanDataStore.edit { prefs ->
            val filtered = decodeRecords(prefs[Keys.RECORDS_JSON]).filterNot { it.id == recordId }
            prefs[Keys.RECORDS_JSON] = encodeRecords(filtered)
        }
        return Result.success(Unit)
    }

    suspend fun clearAllRecords() {
        context.localScanDataStore.edit { prefs ->
            prefs.remove(Keys.RECORDS_JSON)
        }
    }

    suspend fun clearSpreadsheetUrl() {
        val current = getSettingsSnapshot()
        if (current.spreadsheetUrl.isNotBlank()) {
            saveSettings(
                adminDisplayName = current.adminDisplayName,
                spreadsheetName = "",
                spreadsheetUrl = "",
                webhookUrl = "",
                autoSyncEnabled = current.autoSyncEnabled
            )
        }
    }

    suspend fun saveSettings(
        adminDisplayName: String,
        spreadsheetName: String,
        spreadsheetUrl: String,
        webhookUrl: String,
        autoSyncEnabled: Boolean
    ): Result<Unit> {
        val cleanWebhook = webhookUrl.trim().take(500)
        val cleanSheetUrl = spreadsheetUrl.trim().take(500)
        if (cleanWebhook.isNotEmpty() && !cleanWebhook.startsWith("https://")) {
            return Result.failure(
                IllegalArgumentException("URL Web App Apps Script harus diawali dengan https://")
            )
        }
        if (cleanSheetUrl.isNotEmpty() && !cleanSheetUrl.startsWith("https://")) {
            return Result.failure(
                IllegalArgumentException("Link Google Spreadsheet harus diawali dengan https://")
            )
        }
        val settings = ProfileSettings(
            id = "settings",
            userId = "local",
            adminDisplayName = adminDisplayName.trim().take(80),
            spreadsheetName = spreadsheetName.trim().take(120),
            spreadsheetUrl = cleanSheetUrl,
            webhookUrl = cleanWebhook,
            autoSyncEnabled = autoSyncEnabled
        )
        context.localScanDataStore.edit { prefs ->
            prefs[Keys.SETTINGS_JSON] = encodeSettings(settings)
        }
        return Result.success(Unit)
    }

    private fun encodeRecords(records: List<ScanRecord>): String {
        val array = JSONArray()
        records.forEach { rec ->
            val obj = JSONObject().apply {
                put("id", rec.id)
                put("docType", rec.docType)
                put("noKk", rec.noKk)
                put("nik", rec.nik)
                put("nama", rec.nama)
                put("source", rec.source)
                put("sheetSynced", rec.sheetSynced)
                put("sheetSyncedAtMs", rec.sheetSyncedAt?.toDate()?.time ?: 0L)
                put("notes", rec.notes)
                put("createdAtMs", rec.createdAt?.toDate()?.time ?: System.currentTimeMillis())
                put("updatedAtMs", rec.updatedAt?.toDate()?.time ?: System.currentTimeMillis())
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeRecords(raw: String?): List<ScanRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val syncedAtMs = obj.optLong("sheetSyncedAtMs", 0L)
                    val createdMs = obj.optLong("createdAtMs", 0L)
                    val updatedMs = obj.optLong("updatedAtMs", 0L)
                    add(
                        ScanRecord(
                            id = obj.optString("id"),
                            userId = "local",
                            docType = obj.optString("docType", DocType.KTP.code),
                            noKk = obj.optString("noKk"),
                            nik = obj.optString("nik"),
                            nama = obj.optString("nama"),
                            source = obj.optString("source", ScanSource.KAMERA.code),
                            sheetSynced = obj.optBoolean("sheetSynced", false),
                            sheetSyncedAt = if (syncedAtMs > 0L) Timestamp(Date(syncedAtMs)) else null,
                            notes = obj.optString("notes"),
                            createdAt = if (createdMs > 0L) Timestamp(Date(createdMs)) else Timestamp(Date()),
                            updatedAt = if (updatedMs > 0L) Timestamp(Date(updatedMs)) else Timestamp(Date())
                        )
                    )
                }
            }.sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
        }.getOrDefault(emptyList())
    }

    private fun encodeSettings(s: ProfileSettings): String = JSONObject().apply {
        put("adminDisplayName", s.adminDisplayName)
        put("spreadsheetName", s.spreadsheetName)
        put("spreadsheetUrl", s.spreadsheetUrl)
        put("webhookUrl", s.webhookUrl)
        put("autoSyncEnabled", s.autoSyncEnabled)
    }.toString()

    private fun decodeSettings(raw: String?): ProfileSettings {
        if (raw.isNullOrBlank()) return ProfileSettings(userId = "local", autoSyncEnabled = true)
        return runCatching {
            val obj = JSONObject(raw)
            ProfileSettings(
                id = "settings",
                userId = "local",
                adminDisplayName = obj.optString("adminDisplayName"),
                spreadsheetName = obj.optString("spreadsheetName"),
                spreadsheetUrl = obj.optString("spreadsheetUrl"),
                webhookUrl = obj.optString("webhookUrl"),
                autoSyncEnabled = obj.optBoolean("autoSyncEnabled", true)
            )
        }.getOrDefault(ProfileSettings(userId = "local", autoSyncEnabled = true))
    }
}
