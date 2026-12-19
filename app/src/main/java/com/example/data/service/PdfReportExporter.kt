package com.example.data.service

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.model.ScanRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PdfExportPeriod(val label: String, val daysBack: Int?) {
    ALL("Semua Data", null),
    TODAY("Hari Ini", 0),
    WEEK("7 Hari Terakhir", 7),
    MONTH("30 Hari Terakhir", 30)
}

/**
 * Generates clean offline A4 PDF reports using Android's native PdfDocument API.
 * Works completely without internet connection.
 */
class PdfReportExporter(private val context: Context) {

    suspend fun exportReport(
        records: List<ScanRecord>,
        periodLabel: String,
        adminLabel: String
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            if (records.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Tidak ada data pada periode yang dipilih untuk diekspor.")
                )
            }

            val pageWidth = 842 // A4 landscape for crisp 16-digit NIK & No. KK columns
            val pageHeight = 595
            val margin = 36f
            val contentWidth = pageWidth - (margin * 2)

            val doc = PdfDocument()
            val dateFmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id", "ID"))
            val shortDateFmt = SimpleDateFormat("dd/MM/yy HH:mm", Locale("id", "ID"))
            val fileStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C61D23")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#5A5253")
                textSize = 10f
            }
            val headerBgPaint = Paint().apply {
                color = Color.parseColor("#C61D23")
            }
            val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 9.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val rowTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1A1718")
                textSize = 9f
            }
            val monoTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1A1718")
                textSize = 8.5f
                typeface = Typeface.MONOSPACE
            }
            val syncedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#15803D")
                textSize = 8.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val pendingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#B45309")
                textSize = 8.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val stripePaint = Paint().apply {
                color = Color.parseColor("#FAF6F6")
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#E5DBDC")
                strokeWidth = 0.8f
            }
            val cardBgPaint = Paint().apply {
                color = Color.parseColor("#FDE8E8")
            }

            // Column X offsets summing to contentWidth (770f)
            val colX = floatArrayOf(
                margin,              // No (34)
                margin + 34f,        // Jenis (50)
                margin + 84f,        // No. KK (138)
                margin + 222f,       // NIK (138)
                margin + 360f,       // Nama Lengkap (206)
                margin + 566f,       // Status Sinkron (108)
                margin + 674f        // Waktu Scan (96)
            )

            val syncedCount = records.count { it.sheetSynced }
            val pendingCount = records.size - syncedCount

            fun drawHeader(canvas: Canvas, pageNum: Int, totalPages: Int) {
                canvas.drawText("LAPORAN PEMINDAIAN KTP & KARTU KELUARGA", margin, 44f, titlePaint)
                canvas.drawText(
                    "PindaiKTP • Periode: $periodLabel • Admin: $adminLabel • Dicetak: ${dateFmt.format(Date())}",
                    margin,
                    60f,
                    subPaint
                )

                // Summary bar
                canvas.drawRoundRect(margin, 70f, pageWidth - margin, 94f, 6f, 6f, cardBgPaint)
                canvas.drawText(
                    "Total Data: ${records.size}    |    Tersinkron Spreadsheet: $syncedCount    |    Menunggu Sinkronisasi: $pendingCount    |    Privasi: Tanpa Penyimpanan Foto",
                    margin + 12f,
                    85.5f,
                    subPaint
                )

                // Table header
                val tableTop = 108f
                canvas.drawRect(margin, tableTop, pageWidth - margin, tableTop + 24f, headerBgPaint)
                val headers = arrayOf("No", "Jenis", "No. KK", "NIK", "Nama Lengkap", "Status Sheets", "Waktu Scan")
                for (i in headers.indices) {
                    canvas.drawText(headers[i], colX[i] + 5f, tableTop + 15.5f, headerTextPaint)
                }

                // Footer
                canvas.drawLine(margin, pageHeight - 30f, pageWidth - margin, pageHeight - 30f, linePaint)
                canvas.drawText(
                    "Dokumen dihasilkan secara offline oleh aplikasi PindaiKTP",
                    margin,
                    pageHeight - 16f,
                    subPaint
                )
                canvas.drawText(
                    "Halaman $pageNum / $totalPages",
                    pageWidth - margin - 68f,
                    pageHeight - 16f,
                    subPaint
                )
            }

            val rowsPerPage = 19
            val totalPages = ((records.size + rowsPerPage - 1) / rowsPerPage).coerceAtLeast(1)
            val rowHeight = 22f

            for (pageIndex in 0 until totalPages) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas
                drawHeader(canvas, pageIndex + 1, totalPages)

                val startIdx = pageIndex * rowsPerPage
                val endIdx = minOf(startIdx + rowsPerPage, records.size)
                var y = 132f

                for (i in startIdx until endIdx) {
                    val rec = records[i]
                    if ((i - startIdx) % 2 == 1) {
                        canvas.drawRect(margin, y, margin + contentWidth, y + rowHeight, stripePaint)
                    }
                    val baseline = y + 14.5f
                    canvas.drawText("${i + 1}", colX[0] + 5f, baseline, rowTextPaint)
                    canvas.drawText(rec.docType, colX[1] + 5f, baseline, rowTextPaint)
                    canvas.drawText(rec.noKk.ifBlank { "-" }, colX[2] + 5f, baseline, monoTextPaint)
                    canvas.drawText(rec.nik.ifBlank { "-" }, colX[3] + 5f, baseline, monoTextPaint)
                    val safeName = if (rec.nama.length > 34) rec.nama.take(31) + "..." else rec.nama
                    canvas.drawText(safeName, colX[4] + 5f, baseline, rowTextPaint)
                    if (rec.sheetSynced) {
                        canvas.drawText("✓ Tersinkron", colX[5] + 5f, baseline, syncedPaint)
                    } else {
                        canvas.drawText("• Belum", colX[5] + 5f, baseline, pendingPaint)
                    }
                    val timeText = rec.createdAt?.toDate()?.let { shortDateFmt.format(it) } ?: "-"
                    canvas.drawText(timeText, colX[6] + 4f, baseline, rowTextPaint)
                    canvas.drawLine(margin, y + rowHeight, margin + contentWidth, y + rowHeight, linePaint)
                    y += rowHeight
                }

                doc.finishPage(page)
            }

            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val pdfFile = File(exportDir, "Laporan_PindaiKTP_$fileStamp.pdf")
            FileOutputStream(pdfFile).use { out ->
                doc.writeTo(out)
            }
            doc.close()
            Result.success(pdfFile)
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Gagal membuat laporan PDF: ${e.localizedMessage ?: "Kesalahan penyimpanan."}")
            )
        }
    }

    suspend fun exportCsvForSheets(
        records: List<ScanRecord>
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            if (records.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Belum ada data untuk diekspor ke Google Sheets.")
                )
            }
            val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale("id", "ID"))
            val fileStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val sb = StringBuilder()
            // UTF-8 BOM so Excel/Google Sheets preserves characters cleanly
            sb.append('\uFEFF')
            sb.appendLine("Waktu Scan,Jenis,No. KK,NIK,Nama Lengkap,Sumber,Status Sinkron")
            records.forEach { rec ->
                val ts = rec.createdAt?.toDate()?.let { dateFmt.format(it) } ?: ""
                val noKk = if (rec.noKk.isNotBlank()) "'${rec.noKk}" else ""
                val nik = if (rec.nik.isNotBlank()) "'${rec.nik}" else ""
                val status = if (rec.sheetSynced) "Tersinkron" else "Menunggu"
                sb.appendLine(
                    listOf(
                        ts,
                        rec.docType,
                        noKk,
                        nik,
                        rec.nama,
                        rec.parsedSource.label,
                        status
                    ).joinToString(",") { cell -> escapeCsv(cell) }
                )
            }
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val csvFile = File(exportDir, "Rekap_PindaiKTP_$fileStamp.csv")
            csvFile.writeText(sb.toString(), Charsets.UTF_8)
            Result.success(csvFile)
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Gagal membuat file CSV: ${e.localizedMessage ?: "Kesalahan penyimpanan."}")
            )
        }
    }

    fun buildCsvShareIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Rekap Data PindaiKTP (Google Sheets)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }

    fun buildShareIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Laporan Pemindaian KTP & Kartu Keluarga")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
