package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DocType
import com.example.data.model.ScanRecord
import com.example.data.model.UiState
import com.example.data.service.PdfExportPeriod
import com.example.data.service.PdfReportExporter
import com.example.ui.components.ScanRecordCard
import kotlinx.coroutines.launch
import java.util.Calendar

private enum class HistoryFilter(val label: String) {
    ALL("Semua"),
    KTP("KTP"),
    KK("KK")
}

@Composable
fun HistoryScreen(
    adminLabel: String,
    recordsState: UiState<List<ScanRecord>>,
    syncingRecordIds: Set<String>,
    isSheetConfigured: Boolean,
    onEditRecord: (ScanRecord) -> Unit,
    onRetrySyncRecord: (ScanRecord) -> Unit,
    onSyncAllPending: () -> Unit,
    onDeleteRecord: (ScanRecord) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfExporter = remember(context) { PdfReportExporter(context) }

    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(HistoryFilter.ALL) }
    var recordToDelete by remember { mutableStateOf<ScanRecord?>(null) }
    var showPdfDialog by remember { mutableStateOf(false) }
    var isExportingPdf by remember { mutableStateOf(false) }
    var isExportingCsv by remember { mutableStateOf(false) }

    val allRecords = (recordsState as? UiState.Success)?.data.orEmpty()
    val pendingCount = allRecords.count { !it.sheetSynced }

    val filteredRecords by remember(allRecords, searchQuery, activeFilter) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            allRecords.filter { rec ->
                val matchesFilter = when (activeFilter) {
                    HistoryFilter.ALL -> true
                    HistoryFilter.KTP -> rec.parsedDocType == DocType.KTP
                    HistoryFilter.KK -> rec.parsedDocType == DocType.KK
                }
                val matchesQuery = q.isEmpty() ||
                    rec.nama.lowercase().contains(q) ||
                    rec.nik.contains(q) ||
                    rec.noKk.contains(q) ||
                    rec.notes.lowercase().contains(q)
                matchesFilter && matchesQuery
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            // Top Header & Actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Riwayat",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val target = filteredRecords.ifEmpty { allRecords }
                                isExportingCsv = true
                                scope.launch {
                                    val res = pdfExporter.exportCsvForSheets(target)
                                    isExportingCsv = false
                                    res.fold(
                                        onSuccess = { file ->
                                            val shareIntent = pdfExporter.buildCsvShareIntent(file)
                                            runCatching {
                                                context.startActivity(
                                                    Intent.createChooser(
                                                        shareIntent,
                                                        "Buka / Kirim ke Google Sheets"
                                                    )
                                                )
                                            }.onFailure {
                                                onShowMessage("CSV siap: ${file.name}")
                                            }
                                        },
                                        onFailure = { e ->
                                            onShowMessage(e.message ?: "Gagal membuat file Sheets.")
                                        }
                                    )
                                }
                            },
                            enabled = allRecords.isNotEmpty() && !isExportingCsv,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF15803D),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFF15803D).copy(alpha = 0.35f),
                                disabledContentColor = Color.White.copy(alpha = 0.8f)
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("history_export_sheets_button")
                        ) {
                            if (isExportingCsv) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.TableChart,
                                    contentDescription = "Ekspor Google Sheets",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Sheets",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = { showPdfDialog = true },
                            enabled = allRecords.isNotEmpty() && !isExportingPdf,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFD32F2F),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFD32F2F).copy(alpha = 0.35f),
                                disabledContentColor = Color.White.copy(alpha = 0.8f)
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("export_pdf_button")
                        ) {
                            if (isExportingPdf) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PictureAsPdf,
                                    contentDescription = "Ekspor PDF",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "PDF",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Search bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Cari nama, NIK, atau No. KK...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Hapus pencarian")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_search_input")
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Symmetrical full-width filter chips row (Semua | KTP | KK)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HistoryFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = {
                                Text(
                                    text = filter.label,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("history_filter_${filter.name.lowercase()}")
                        )
                    }
                }

                if (pendingCount > 0 && isSheetConfigured) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        onClick = onSyncAllPending,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_sync_all_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Sinkronkan $pendingCount data yang menunggu ke Spreadsheet",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            when (recordsState) {
                is UiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Text(
                            text = recordsState.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
                is UiState.Success -> {
                    if (filteredRecords.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = if (allRecords.isEmpty()) {
                                        "Belum ada riwayat pemindaian"
                                    } else {
                                        "Data tidak ditemukan"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (allRecords.isEmpty()) {
                                        "Data KTP dan KK yang sudah disimpan akan tampil di sini."
                                    } else {
                                        "Coba kata kunci atau filter lain."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(filteredRecords, key = { it.id }) { record ->
                                ScanRecordCard(
                                    record = record,
                                    isSyncing = record.id in syncingRecordIds,
                                    onEdit = { onEditRecord(record) },
                                    onRetrySync = { onRetrySyncRecord(record) },
                                    onDelete = { recordToDelete = record }
                                )
                            }
                            item { Spacer(modifier = Modifier.height(16.dp)) }
                        }
                    }
                }
            }
        }
    }

    // Delete Confirmation Dialog
    recordToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { recordToDelete = null },
            title = { Text("Hapus Data?") },
            text = {
                Text(
                    if (isSheetConfigured) {
                        "Data atas nama ${target.nama} akan dihapus dari riwayat cloud."
                    } else {
                        "Data atas nama ${target.nama} akan dihapus dari riwayat."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRecord(target)
                        recordToDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_button")
                ) {
                    Text("Hapus", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { recordToDelete = null }) {
                    Text("Batal")
                }
            }
        )
    }

    // Offline PDF Export Period Picker Dialog
    if (showPdfDialog) {
        var selectedPeriod by remember { mutableStateOf(PdfExportPeriod.ALL) }
        AlertDialog(
            onDismissRequest = { showPdfDialog = false },
            title = { Text("Ekspor Laporan PDF (Offline)") },
            text = {
                Column {
                    Text(
                        text = "Pilih periode laporan yang ingin dicetak ke file PDF. Fitur ini berjalan penuh tanpa jaringan internet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    PdfExportPeriod.entries.forEach { period ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedPeriod == period,
                                onClick = { selectedPeriod = period }
                            )
                            Text(
                                text = period.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPdfDialog = false
                        val filteredForPdf = filterRecordsByPeriod(allRecords, selectedPeriod)
                        isExportingPdf = true
                        scope.launch {
                            val res = pdfExporter.exportReport(
                                records = filteredForPdf,
                                periodLabel = selectedPeriod.label,
                                adminLabel = adminLabel.ifBlank { "Admin" }
                            )
                            isExportingPdf = false
                            res.fold(
                                onSuccess = { pdfFile ->
                                    val shareIntent = pdfExporter.buildShareIntent(pdfFile)
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent.createChooser(
                                                shareIntent,
                                                "Bagikan / Simpan Laporan PDF"
                                            )
                                        )
                                    }.onFailure {
                                        onShowMessage("PDF tersimpan: ${pdfFile.name}")
                                    }
                                },
                                onFailure = { e ->
                                    onShowMessage(e.message ?: "Gagal mengekspor PDF.")
                                }
                            )
                        }
                    },
                    modifier = Modifier.testTag("confirm_export_pdf_button")
                ) {
                    Text("Buat PDF")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPdfDialog = false }) {
                    Text("Batal")
                }
            }
        )
    }
}

private fun filterRecordsByPeriod(
    records: List<ScanRecord>,
    period: PdfExportPeriod
): List<ScanRecord> {
    val days = period.daysBack ?: return records
    val cal = Calendar.getInstance()
    if (days == 0) {
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
    } else {
        cal.add(Calendar.DAY_OF_YEAR, -days)
    }
    val cutoffMs = cal.timeInMillis
    return records.filter { rec ->
        val ts = rec.createdAt?.toDate()?.time ?: System.currentTimeMillis()
        ts >= cutoffMs
    }
}
