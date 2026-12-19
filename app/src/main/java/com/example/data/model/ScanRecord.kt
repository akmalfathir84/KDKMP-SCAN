package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class DocType(val code: String, val label: String) {
    KTP("KTP", "KTP"),
    KK("KK", "Kartu Keluarga");

    companion object {
        fun fromCode(raw: String?): DocType =
            entries.firstOrNull { it.code.equals(raw, ignoreCase = true) } ?: KTP
    }
}

enum class ScanSource(val code: String, val label: String) {
    KAMERA("KAMERA", "Kamera"),
    GALERI("GALERI", "Upload Foto"),
    MANUAL("MANUAL", "Input Manual");

    companion object {
        fun fromCode(raw: String?): ScanSource =
            entries.firstOrNull { it.code.equals(raw, ignoreCase = true) } ?: KAMERA
    }
}

@Keep
@IgnoreExtraProperties
data class ScanRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val docType: String = DocType.KTP.code,
    val noKk: String = "",
    val nik: String = "",
    val nama: String = "",
    val source: String = ScanSource.KAMERA.code,
    val sheetSynced: Boolean = false,
    val sheetSyncedAt: Timestamp? = null,
    val notes: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedDocType: DocType get() = DocType.fromCode(docType)
    val parsedSource: ScanSource get() = ScanSource.fromCode(source)
}

@Keep
@IgnoreExtraProperties
data class ProfileSettings(
    @DocumentId val id: String = "",
    val userId: String = "",
    val adminDisplayName: String = "",
    val spreadsheetName: String = "",
    val spreadsheetUrl: String = "",
    val webhookUrl: String = "",
    val autoSyncEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ExtractedMember(
    val nik: String = "",
    val nama: String = ""
)

data class ExtractedIdData(
    val docType: DocType = DocType.KTP,
    val noKk: String = "",
    val nik: String = "",
    val nama: String = "",
    val members: List<ExtractedMember> = emptyList(),
    val source: ScanSource = ScanSource.KAMERA,
    val note: String = ""
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data object Scanning : ScanUiState
    data class Error(val message: String) : ScanUiState
}
