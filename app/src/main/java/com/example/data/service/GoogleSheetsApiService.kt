package com.example.data.service

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.model.ScanRecord
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface SheetsAuthOutcome {
    data class Authorized(val accessToken: String) : SheetsAuthOutcome
    data class NeedsConsent(val pendingIntent: PendingIntent) : SheetsAuthOutcome
    data class Failed(val message: String) : SheetsAuthOutcome
}

data class CreatedSpreadsheet(
    val spreadsheetId: String,
    val spreadsheetUrl: String
)

class UnauthorizedSheetsTokenException(message: String) : IllegalStateException(message)

class SpreadsheetInaccessibleException(message: String) : IllegalStateException(message)

/**
 * Handles Google Sheets OAuth authorization via Google Identity AuthorizationClient
 * and direct REST v4 calls to auto-create one spreadsheet and continuously append scan rows.
 */
class GoogleSheetsApiService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun authorizeSheets(context: Context): SheetsAuthOutcome {
        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SHEETS_SCOPE)))
                .build()
            val result = Identity.getAuthorizationClient(context)
                .authorize(request)
                .await()

            val token = result.accessToken
            val pending = result.pendingIntent
            when {
                result.hasResolution() && pending != null -> SheetsAuthOutcome.NeedsConsent(pending)
                !token.isNullOrBlank() -> SheetsAuthOutcome.Authorized(token)
                else -> SheetsAuthOutcome.Failed("Gagal mendapatkan izin akses Google Sheets.")
            }
        } catch (e: ApiException) {
            Log.w(TAG, "Sheets authorization failed: ${e.statusCode}", e)
            SheetsAuthOutcome.Failed(
                when (e.statusCode) {
                    CommonStatusCodes.SIGN_IN_REQUIRED ->
                        "Silakan tautkan Akun Google di menu Profil terlebih dahulu."
                    CommonStatusCodes.NETWORK_ERROR ->
                        "Koneksi internet bermasalah saat meminta izin Google Sheets."
                    CommonStatusCodes.DEVELOPER_ERROR, 12500 ->
                        "Sinkronisasi otomatis Google dibatasi untuk akun ini. Gunakan tombol Sheets (CSV) di Riwayat untuk kirim langsung ke Google Sheets."
                    else -> "Izin Google Sheets otomatis belum tersedia (${e.statusCode}). Gunakan tombol Sheets (CSV) di Riwayat."
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during Sheets authorization", e)
            SheetsAuthOutcome.Failed("Sinkronisasi otomatis belum tersedia. Anda tetap dapat ekspor ke Google Sheets lewat tombol Sheets (CSV).")
        }
    }

    fun parseAuthorizationResult(context: Context, resultCode: Int, data: Intent?): SheetsAuthOutcome {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return SheetsAuthOutcome.Failed("Izin akses Google Sheets dibatalkan. Gunakan tombol Sheets (CSV) di Riwayat jika ingin ekspor langsung.")
        }
        return try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) {
                SheetsAuthOutcome.Authorized(token)
            } else {
                SheetsAuthOutcome.Failed("Token Google Sheets tidak diterima.")
            }
        } catch (e: ApiException) {
            Log.w(TAG, "Failed parsing Sheets auth intent: ${e.statusCode}", e)
            SheetsAuthOutcome.Failed(
                if (e.statusCode == CommonStatusCodes.CANCELED || e.statusCode == 12501) {
                    "Izin akses Google Sheets dibatalkan."
                } else {
                    "Akses otomatis Google Sheets ditolak (${e.statusCode}). Gunakan tombol Sheets (CSV) di Riwayat."
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing Sheets auth intent", e)
            SheetsAuthOutcome.Failed(e.localizedMessage ?: "Gagal memverifikasi izin Google Sheets.")
        }
    }

    suspend fun clearInvalidToken(context: Context, token: String) {
        runCatching {
            Identity.getAuthorizationClient(context)
                .clearToken(ClearTokenRequest.builder().setToken(token).build())
                .await()
        }
    }

    fun extractSpreadsheetId(urlOrId: String): String? {
        val trimmed = urlOrId.trim()
        if (trimmed.isEmpty()) return null
        val match = SPREADSHEET_ID_REGEX.find(trimmed)
        return match?.groupValues?.getOrNull(1)
    }

    suspend fun createSpreadsheet(
        accessToken: String,
        title: String = DEFAULT_SPREADSHEET_TITLE
    ): Result<CreatedSpreadsheet> = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("properties", JSONObject().apply {
                    put("title", title)
                })
                put("sheets", JSONArray().apply {
                    put(JSONObject().apply {
                        put("properties", JSONObject().apply {
                            put("title", DEFAULT_SHEET_TAB)
                            put("gridProperties", JSONObject().apply {
                                put("frozenRowCount", 1)
                            })
                        })
                    })
                })
            }

            val req = Request.Builder()
                .url(SHEETS_BASE_URL)
                .header("Authorization", "Bearer $accessToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(req).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@withContext Result.failure(UnauthorizedSheetsTokenException("Token kadaluarsa."))
                }
                if (!resp.isSuccessful) {
                    val errMsg = parseGoogleApiError(
                        bodyText,
                        if (resp.code == 403) {
                            "Akses Google Sheets API ditolak (403). Pastikan izin Google Drive disetujui."
                        } else {
                            "Gagal membuat Google Spreadsheet (${resp.code})."
                        }
                    )
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }

                val json = JSONObject(bodyText)
                val spreadsheetId = json.optString("spreadsheetId")
                if (spreadsheetId.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("ID Google Spreadsheet tidak ditemukan."))
                }
                val spreadsheetUrl = json.optString("spreadsheetUrl")
                    .ifBlank { "https://docs.google.com/spreadsheets/d/$spreadsheetId/edit" }

                // Write clean header row into the newly created spreadsheet
                writeHeaderRow(accessToken, spreadsheetId)

                Result.success(
                    CreatedSpreadsheet(
                        spreadsheetId = spreadsheetId,
                        spreadsheetUrl = spreadsheetUrl
                    )
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed creating spreadsheet", e)
            Result.failure(e)
        }
    }

    private fun writeHeaderRow(accessToken: String, spreadsheetId: String) {
        val headerValues = JSONArray().apply {
            put(JSONArray().apply {
                put("Jenis Dokumen")
                put("No. KK")
                put("NIK")
                put("Nama Lengkap")
                put("Sumber")
                put("Waktu Scan")
            })
        }
        val body = JSONObject().apply {
            put("range", "$DEFAULT_SHEET_TAB!A1:F1")
            put("majorDimension", "ROWS")
            put("values", headerValues)
        }
        val req = Request.Builder()
            .url("$SHEETS_BASE_URL/$spreadsheetId/values/${DEFAULT_SHEET_TAB.replace(" ", "%20")}!A1:F1?valueInputOption=USER_ENTERED")
            .header("Authorization", "Bearer $accessToken")
            .put(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            client.newCall(req).execute().close()
        }
    }

    suspend fun appendRecords(
        accessToken: String,
        spreadsheetId: String,
        records: List<ScanRecord>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (records.isEmpty()) return@withContext Result.success(Unit)
        try {
            val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("id", "ID"))
            val rowsArray = JSONArray()
            records.forEach { rec ->
                val timeStr = dateFmt.format(rec.createdAt?.toDate() ?: Date())
                rowsArray.put(JSONArray().apply {
                    put(rec.parsedDocType.label)
                    put(rec.noKk)
                    put(rec.nik)
                    put(rec.nama)
                    put(rec.parsedSource.label)
                    put(timeStr)
                })
            }

            val body = JSONObject().apply {
                put("majorDimension", "ROWS")
                put("values", rowsArray)
            }

            val url = "$SHEETS_BASE_URL/$spreadsheetId/values/A:F:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(req).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@withContext Result.failure(UnauthorizedSheetsTokenException("Token kadaluarsa."))
                }
                if (resp.code == 403 || resp.code == 404) {
                    val errMsg = parseGoogleApiError(
                        bodyText,
                        "Spreadsheet tidak dapat diakses oleh aplikasi (${resp.code})."
                    )
                    return@withContext Result.failure(SpreadsheetInaccessibleException(errMsg))
                }
                if (!resp.isSuccessful) {
                    val errMsg = parseGoogleApiError(bodyText, "Gagal mengirim data ke Google Sheets (${resp.code}).")
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed appending rows to spreadsheet", e)
            Result.failure(e)
        }
    }

    private fun parseGoogleApiError(rawBody: String, fallback: String): String {
        return runCatching {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: fallback
        }.getOrDefault(fallback)
    }

    companion object {
        private const val TAG = "GoogleSheetsApi"
        // drive.file is non-sensitive and allows creating and appending to spreadsheets created by this app
        const val SHEETS_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val SHEETS_BASE_URL = "https://sheets.googleapis.com/v4/spreadsheets"
        private const val DEFAULT_SPREADSHEET_TITLE = "Data Scan Kopdes Merah Putih"
        private const val DEFAULT_SHEET_TAB = "Data Scan"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SPREADSHEET_ID_REGEX = Regex("/spreadsheets/d/([a-zA-Z0-9-_]+)")
    }
}
