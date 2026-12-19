package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.DocType
import com.example.data.model.ExtractedIdData
import com.example.data.model.ScanRecord
import com.example.ui.theme.IdNumberTextStyle
import com.example.ui.viewmodel.ReviewSaveEntry
import com.example.ui.viewmodel.findDuplicateError

private data class KkMemberDraft(
    val key: Int,
    val nik: String = "",
    val nama: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewEditSheet(
    extractedDraft: ExtractedIdData?,
    editingRecord: ScanRecord?,
    existingRecords: List<ScanRecord>,
    isSaving: Boolean,
    autoSyncEnabled: Boolean,
    isSheetConfigured: Boolean,
    onDismiss: () -> Unit,
    onSaveEntries: (List<ReviewSaveEntry>) -> Unit,
    onSaveAndLinkGoogle: ((List<ReviewSaveEntry>) -> Unit)? = null
) {
    val isEditMode = editingRecord != null
    val initialType = editingRecord?.parsedDocType ?: extractedDraft?.docType ?: DocType.KTP
    var docType by remember(editingRecord, extractedDraft) { mutableStateOf(initialType) }
    var noKk by remember(editingRecord, extractedDraft) {
        mutableStateOf((editingRecord?.noKk ?: extractedDraft?.noKk.orEmpty()).filter { it.isDigit() }.take(16))
    }
    var singleNik by remember(editingRecord, extractedDraft) {
        mutableStateOf((editingRecord?.nik ?: extractedDraft?.nik.orEmpty()).filter { it.isDigit() }.take(16))
    }
    var singleNama by remember(editingRecord, extractedDraft) {
        mutableStateOf(editingRecord?.nama ?: extractedDraft?.nama.orEmpty())
    }

    // Multi-NIK member rows for new Kartu Keluarga entries
    val initialMembers = remember(editingRecord, extractedDraft) {
        val fromScan = extractedDraft?.members.orEmpty()
            .filter { it.nik.isNotBlank() || it.nama.isNotBlank() }
        if (fromScan.isNotEmpty()) {
            fromScan.mapIndexed { idx, m ->
                KkMemberDraft(
                    key = idx + 1,
                    nik = m.nik.filter { it.isDigit() }.take(16),
                    nama = m.nama
                )
            }
        } else {
            listOf(
                KkMemberDraft(
                    key = 1,
                    nik = extractedDraft?.nik.orEmpty().filter { it.isDigit() }.take(16),
                    nama = extractedDraft?.nama.orEmpty()
                )
            )
        }
    }
    var nextMemberKey by remember(editingRecord, extractedDraft) {
        mutableIntStateOf(initialMembers.size + 1)
    }
    val kkMembers = remember(editingRecord, extractedDraft) {
        mutableStateListOf<KkMemberDraft>().apply { addAll(initialMembers) }
    }

    var validationError by remember { mutableStateOf<String?>(null) }
    val isMultiKkMode = !isEditMode && docType == DocType.KK
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEditMode) "Edit & Validasi Data" else "Periksa & Input Data",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isMultiKkMode) {
                            "Masukkan No. KK lalu tambahkan 1 atau lebih anggota (NIK & Nama)."
                        } else {
                            "Pastikan No. KK, NIK, dan Nama sudah sesuai dokumen asli."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier.testTag("close_review_sheet_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Tutup panel verifikasi"
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val aiNote = extractedDraft?.note.orEmpty()
            if (!isEditMode && aiNote.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = aiNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Foto sumber tidak disimpan; data ganda NIK/No. KK otomatis dicegah.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Document type selector
            Text(
                text = "Jenis Dokumen",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DocType.entries.forEach { type ->
                    FilterChip(
                        selected = docType == type,
                        onClick = {
                            if (docType != type) {
                                // Carry first member's data when switching between KTP and KK
                                if (type == DocType.KK && kkMembers.size == 1 && kkMembers[0].nik.isBlank() && singleNik.isNotBlank()) {
                                    kkMembers[0] = kkMembers[0].copy(nik = singleNik, nama = singleNama)
                                } else if (type == DocType.KTP && singleNik.isBlank() && kkMembers.isNotEmpty()) {
                                    singleNik = kkMembers[0].nik
                                    singleNama = kkMembers[0].nama
                                }
                                docType = type
                                validationError = null
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (type == DocType.KTP) Icons.Rounded.Badge else Icons.Rounded.FamilyRestroom,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(type.label) },
                        modifier = Modifier.testTag("review_doctype_${type.code.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Shared No. KK field
            OutlinedTextField(
                value = noKk,
                onValueChange = { raw ->
                    noKk = raw.filter { it.isDigit() }.take(16)
                    validationError = null
                },
                label = { Text("No. Kartu Keluarga (No. KK)") },
                placeholder = {
                    Text(if (isMultiKkMode) "16 digit No. KK" else "16 digit angka (opsional untuk KTP)")
                },
                textStyle = IdNumberTextStyle,
                supportingText = {
                    Text("${noKk.length}/16 digit" + if (noKk.length == 16) " ✓" else "")
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("review_no_kk_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (isMultiKkMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Daftar NIK / Anggota (${kkMembers.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    kkMembers.forEachIndexed { index, member ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Anggota ${index + 1}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (kkMembers.size > 1) {
                                        IconButton(
                                            onClick = {
                                                kkMembers.removeAt(index)
                                                validationError = null
                                            },
                                            modifier = Modifier.testTag("remove_kk_member_$index")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "Hapus anggota ${index + 1}",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = member.nik,
                                    onValueChange = { raw ->
                                        val clean = raw.filter { it.isDigit() }.take(16)
                                        kkMembers[index] = member.copy(nik = clean)
                                        validationError = null
                                    },
                                    label = { Text("NIK Anggota ${index + 1}") },
                                    placeholder = { Text("16 digit angka") },
                                    textStyle = IdNumberTextStyle,
                                    supportingText = {
                                        Text("${member.nik.length}/16 digit" + if (member.nik.length == 16) " ✓" else "")
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("kk_member_nik_input_$index")
                                )

                                Spacer(modifier = Modifier.height(6.dp))

                                OutlinedTextField(
                                    value = member.nama,
                                    onValueChange = { raw ->
                                        kkMembers[index] = member.copy(nama = raw.take(120))
                                        validationError = null
                                    },
                                    label = { Text("Nama Lengkap Anggota ${index + 1}") },
                                    placeholder = { Text("Sesuai Kartu Keluarga") },
                                    leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Characters,
                                        imeAction = ImeAction.Next
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("kk_member_nama_input_$index")
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                FilledTonalButton(
                    onClick = {
                        kkMembers.add(KkMemberDraft(key = nextMemberKey++))
                        validationError = null
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_kk_member_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Tambah NIK / Anggota Lagi")
                }
            } else {
                // Single NIK & Nama fields for KTP or Edit Mode
                OutlinedTextField(
                    value = singleNik,
                    onValueChange = { raw ->
                        singleNik = raw.filter { it.isDigit() }.take(16)
                        validationError = null
                    },
                    label = { Text("NIK") },
                    placeholder = { Text("16 digit angka") },
                    textStyle = IdNumberTextStyle,
                    supportingText = {
                        Text("${singleNik.length}/16 digit" + if (singleNik.length == 16) " ✓" else "")
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_nik_input")
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = singleNama,
                    onValueChange = {
                        singleNama = it.take(120)
                        validationError = null
                    },
                    label = { Text("Nama Lengkap") },
                    placeholder = { Text("Sesuai KTP atau Kartu Keluarga") },
                    leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("review_nama_input")
                )
            }

            if (validationError != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = validationError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            fun validateAndBuildEntries(): List<ReviewSaveEntry>? {
                val cleanNoKk = noKk.filter { it.isDigit() }.take(16)
                if (cleanNoKk.isNotEmpty() && cleanNoKk.length != 16) {
                    validationError = "No. KK harus terdiri dari tepat 16 digit angka."
                    return null
                }
                return if (isMultiKkMode) {
                    val list = mutableListOf<ReviewSaveEntry>()
                    val batchNiks = mutableSetOf<String>()
                    for ((idx, member) in kkMembers.withIndex()) {
                        val cleanNik = member.nik.filter { it.isDigit() }.take(16)
                        val cleanNama = member.nama.trim().uppercase()
                        if (cleanNoKk.isEmpty() && cleanNik.isEmpty()) {
                            validationError = "Isi No. KK atau NIK pada Anggota ${idx + 1}."
                            return null
                        }
                        if (cleanNik.isNotEmpty() && cleanNik.length != 16) {
                            validationError = "NIK Anggota ${idx + 1} harus terdiri dari tepat 16 digit angka."
                            return null
                        }
                        if (kkMembers.size > 1 && cleanNik.isEmpty()) {
                            validationError = "NIK Anggota ${idx + 1} wajib diisi saat menambahkan lebih dari 1 anggota."
                            return null
                        }
                        if (cleanNama.isEmpty()) {
                            validationError = "Nama lengkap Anggota ${idx + 1} wajib diisi."
                            return null
                        }
                        if (cleanNik.isNotEmpty() && !batchNiks.add(cleanNik)) {
                            validationError = "Data ganda di form: NIK $cleanNik tertulis lebih dari sekali."
                            return null
                        }
                        val entry = ReviewSaveEntry(
                            docType = DocType.KK,
                            noKk = cleanNoKk,
                            nik = cleanNik,
                            nama = cleanNama
                        )
                        val dupErr = findDuplicateError(entry, existingRecords)
                        if (dupErr != null) {
                            validationError = dupErr
                            return null
                        }
                        list.add(entry)
                    }
                    list
                } else {
                    val cleanNik = singleNik.filter { it.isDigit() }.take(16)
                    val cleanNama = singleNama.trim().uppercase()
                    if (cleanNoKk.isEmpty() && cleanNik.isEmpty()) {
                        validationError = "Masukkan minimal No. KK atau NIK sebelum menyimpan."
                        return null
                    }
                    if (cleanNik.isNotEmpty() && cleanNik.length != 16) {
                        validationError = "NIK harus terdiri dari tepat 16 digit angka."
                        return null
                    }
                    if (cleanNama.isEmpty()) {
                        validationError = "Nama lengkap wajib diisi."
                        return null
                    }
                    val entry = ReviewSaveEntry(
                        docType = docType,
                        noKk = cleanNoKk,
                        nik = cleanNik,
                        nama = cleanNama
                    )
                    val dupErr = findDuplicateError(entry, existingRecords, excludeId = editingRecord?.id)
                    if (dupErr != null) {
                        validationError = dupErr
                        return null
                    }
                    listOf(entry)
                }
            }

            val buttonLabel = when {
                isEditMode -> "Simpan Perubahan"
                !isSheetConfigured && onSaveAndLinkGoogle != null ->
                    if (isMultiKkMode && kkMembers.size > 1) {
                        "Simpan & Sinkron ${kkMembers.size} Anggota"
                    } else {
                        "Simpan & Buat Google Spreadsheet"
                    }
                isMultiKkMode && kkMembers.size > 1 -> "Simpan & Sinkron ${kkMembers.size} Anggota"
                autoSyncEnabled && isSheetConfigured -> "Simpan & Sinkronkan"
                else -> "Simpan Data"
            }

            Button(
                onClick = {
                    val entriesToSave = validateAndBuildEntries() ?: return@Button
                    if (!isEditMode && !isSheetConfigured && onSaveAndLinkGoogle != null) {
                        onSaveAndLinkGoogle(entriesToSave)
                    } else {
                        onSaveEntries(entriesToSave)
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_reviewed_data_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Menyimpan...")
                } else {
                    Icon(
                        imageVector = if (isSheetConfigured || onSaveAndLinkGoogle != null) {
                            Icons.Rounded.CloudUpload
                        } else {
                            Icons.Rounded.CheckCircle
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(buttonLabel, style = MaterialTheme.typography.labelLarge)
                }
            }

            if (!isEditMode && !isSheetConfigured && onSaveAndLinkGoogle != null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val entriesToSave = validateAndBuildEntries() ?: return@OutlinedButton
                        onSaveEntries(entriesToSave)
                    },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_local_only_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Simpan Lokal Saja")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onDismiss,
                enabled = !isSaving,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cancel_review_button")
            ) {
                Text("Batal")
            }
        }
    }
}
