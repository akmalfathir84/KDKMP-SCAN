package com.example.data.service

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.DocType
import com.example.data.model.ExtractedIdData
import com.example.data.model.ExtractedMember
import com.example.data.model.ScanSource
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "DocumentAiScanner"
private const val PRIMARY_TIMEOUT_MS = 18_000L
private const val FALLBACK_TIMEOUT_MS = 28_000L
private const val MAX_DIMENSION_KTP_PX = 1280
private const val MAX_DIMENSION_KK_PX = 1440

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

/**
 * Fast-scan extractor focusing strictly on No. KK, Nama column, and NIK column
 * from Indonesian KTP or Kartu Keluarga images in memory via Firebase AI Logic.
 * Photos are never persisted to disk or cloud.
 */
class DocumentAiScanner {

    private val extractionSchema = Schema.obj(
        properties = mapOf(
            "detectedType" to Schema.enumeration(
                values = listOf("KTP", "KK"),
                description = "Jenis dokumen: KTP atau KK."
            ),
            "noKk" to Schema.string(
                description = "Nomor Kartu Keluarga (16 digit angka tanpa spasi). Kosongkan '' jika KTP."
            ),
            "members" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "nik" to Schema.string(
                            description = "NIK dari kolom NIK (16 digit angka tanpa spasi)."
                        ),
                        "nama" to Schema.string(
                            description = "Nama lengkap dari kolom Nama Lengkap (huruf kapital)."
                        )
                    )
                ),
                description = "Daftar baris berisi kolom NIK dan kolom Nama Lengkap saja (1 baris untuk KTP, semua baris anggota untuk KK)."
            )
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = extractionSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Ultra-fast primary model for low-latency focused OCR (No. KK, Nama, NIK only)
    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            }
        )
    }

    // Automatic fallback model on transient timeouts, 429, or 503 errors
    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            }
        )
    }

    suspend fun extractFromBitmap(
        bitmap: Bitmap,
        preferredType: DocType,
        source: ScanSource
    ): Result<ExtractedIdData> {
        val maxDim = if (preferredType == DocType.KK || source == ScanSource.GALERI) {
            MAX_DIMENSION_KK_PX
        } else {
            MAX_DIMENSION_KTP_PX
        }
        val scaledBitmap = withContext(Dispatchers.Default) {
            downscaleForInference(bitmap, maxDim)
        }
        return try {
            val focusPrompt = when {
                preferredType == DocType.KK ->
                    "Scan cepat KK: ambil HANYA No. KK (16 digit) serta seluruh baris kolom Nama Lengkap dan kolom NIK (16 digit) ke 'members'. Abaikan semua kolom lain."
                source == ScanSource.GALERI ->
                    "Scan cepat KTP/KK: deteksi jenis dokumen, lalu ambil HANYA No. KK (jika ada) serta seluruh baris kolom Nama Lengkap dan kolom NIK (16 digit) ke 'members'. Abaikan data lain."
                else ->
                    "Scan cepat KTP: ambil HANYA NIK (16 digit) dan Nama Lengkap ke 'members' (serta No. KK jika tercantum). Abaikan alamat, TTL, dan field lain."
            }

            val userPrompt = content {
                image(scaledBitmap)
                text(focusPrompt)
            }

            val jsonString = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(userPrompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                return Result.failure(
                    IllegalStateException("No. KK, NIK, atau Nama tidak terbaca. Ulangi scan dengan pencahayaan cukup.")
                )
            }

            val json = JSONObject(jsonString)
            val rawType = json.optString("detectedType", preferredType.code)
            val detectedType = DocType.fromCode(rawType)
            val cleanNoKk = sanitizeDigits(json.optString("noKk", ""))

            val parsedMembers = buildList {
                val membersArr = json.optJSONArray("members")
                val seenNiks = mutableSetOf<String>()
                if (membersArr != null) {
                    for (i in 0 until membersArr.length()) {
                        val item = membersArr.optJSONObject(i) ?: continue
                        val mNik = sanitizeDigits(item.optString("nik", ""))
                        val mNama = item.optString("nama", "").trim().uppercase().take(120)
                        if (mNik.isBlank() && mNama.isBlank()) continue
                        if (mNik.isNotBlank() && !seenNiks.add(mNik)) continue
                        add(ExtractedMember(nik = mNik, nama = mNama))
                    }
                }
            }

            val primaryNik = parsedMembers.firstOrNull()?.nik.orEmpty()
            val primaryNama = parsedMembers.firstOrNull()?.nama.orEmpty()

            val finalType = if (parsedMembers.size > 1 || (preferredType == DocType.KK && cleanNoKk.isNotBlank())) {
                DocType.KK
            } else {
                detectedType
            }

            Result.success(
                ExtractedIdData(
                    docType = finalType,
                    noKk = cleanNoKk,
                    nik = primaryNik,
                    nama = primaryNama,
                    members = parsedMembers,
                    source = source,
                    note = ""
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Document extraction timed out after fallback", e)
            Result.failure(
                IllegalStateException("Waktu pemindaian habis. Periksa koneksi internet dan coba lagi.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI document scan failed", e)
            Result.failure(
                IllegalStateException(
                    e.localizedMessage ?: "Gagal membaca dokumen. Silakan coba lagi atau input manual."
                )
            )
        } finally {
            if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
                scaledBitmap.recycle()
            }
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun downscaleForInference(source: Bitmap, maxDimPx: Int): Bitmap {
        val width = source.width
        val height = source.height
        val maxSide = maxOf(width, height)
        if (maxSide <= maxDimPx) return source
        val scale = maxDimPx.toFloat() / maxSide.toFloat()
        val targetW = (width * scale).toInt().coerceAtLeast(1)
        val targetH = (height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun sanitizeDigits(raw: String): String =
        raw.filter { it.isDigit() }.take(16)

    private companion object {
        const val SYSTEM_PROMPT =
            "Anda OCR cepat dokumen KTP & Kartu Keluarga (KK) Indonesia. " +
                "FOKUS HANYA PADA: (1) No. KK (16 digit di bagian atas KK), " +
                "(2) kolom 'Nama Lengkap' dan kolom 'NIK' (16 digit) untuk setiap baris anggota keluarga (semua baris dari 1 sampai akhir, bukan 1 orang saja). " +
                "ABAIKAN sepenuhnya alamat, RT/RW, tempat/tanggal lahir, jenis kelamin, agama, pendidikan, pekerjaan, status, kewarganegaraan, nama orang tua, dan tanda tangan."
    }
}
