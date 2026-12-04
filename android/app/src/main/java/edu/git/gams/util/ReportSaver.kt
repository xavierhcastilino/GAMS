package edu.git.gams.util

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

const val XLSX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

data class SavedReportResult(
    val uri: Uri,
    val fileName: String,
    val displayLocation: String
)

private val FULL_MONTH_NAMES = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December"
)

fun sanitizeReportFileName(raw: String): String {
    val cleaned = raw
        .replace(Regex("""[/\\:*?"<>|]"""), "_")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifEmpty { "Attendance.xlsx" }
    return if (cleaned.endsWith(".xlsx", ignoreCase = true)) cleaned else "$cleaned.xlsx"
}

private fun formatIsoDisplayDate(isoDate: String): String {
    val m = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(isoDate.trim()) ?: return isoDate.trim()
    return "${m.groupValues[3]}-${m.groupValues[2]}-${m.groupValues[1]}"
}

private fun formatMonthDisplay(ym: String): String {
    val m = Regex("""^(\d{4})-(\d{2})$""").matchEntire(ym.trim()) ?: return ym.trim()
    val monthIdx = m.groupValues[2].toIntOrNull()?.minus(1) ?: -1
    val monthName = FULL_MONTH_NAMES.getOrNull(monthIdx) ?: m.groupValues[2]
    return "$monthName ${m.groupValues[1]}"
}

fun buildExportFileName(
    courseCode: String?,
    division: String?,
    date: String? = null,
    month: String? = null,
    startDate: String? = null,
    endDate: String? = null
): String {
    val subjectPart = courseCode?.trim()?.takeIf { it.isNotEmpty() } ?: "All Subjects"
    val divPart = division?.trim()?.takeIf { it.isNotEmpty() && !it.equals("ALL", ignoreCase = true) }
        ?.let { "Div ${it.uppercase()}" } ?: "All Divs"

    val cleanStart = startDate?.trim()?.takeIf { it.isNotEmpty() }
    val cleanEnd = endDate?.trim()?.takeIf { it.isNotEmpty() }
    val cleanMonth = month?.trim()?.takeIf { it.isNotEmpty() }
    val cleanDate = date?.trim()?.takeIf { it.isNotEmpty() }

    val baseName = when {
        cleanStart != null && cleanEnd != null ->
            "Attendance of $subjectPart $divPart ${formatIsoDisplayDate(cleanStart)} - ${formatIsoDisplayDate(cleanEnd)}"
        cleanMonth != null ->
            "Attendance $subjectPart $divPart ${formatMonthDisplay(cleanMonth)}"
        cleanDate != null ->
            "Attendance $subjectPart $divPart ${formatIsoDisplayDate(cleanDate)}"
        else ->
            "Attendance of $subjectPart $divPart All Dates"
    }
    return sanitizeReportFileName("$baseName.xlsx")
}

fun extractFilenameFromDisposition(header: String?): String? {
    if (header.isNullOrBlank()) return null
    val match = Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE).find(header)
    return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
}

fun saveXlsxToDownloads(
    context: Context,
    bytes: ByteArray,
    fileName: String
): SavedReportResult {
    val sanitized = sanitizeReportFileName(fileName)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, sanitized)
            put(MediaStore.MediaColumns.MIME_TYPE, XLSX_MIME_TYPE)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GAMS")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create Downloads entry.")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: throw IllegalStateException("Could not open Downloads output stream.")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return SavedReportResult(
                uri = uri,
                fileName = sanitized,
                displayLocation = "Downloads/GAMS/$sanitized"
            )
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {}
            throw e
        }
    }

    val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
    val targetDir = File(baseDir, "GAMS").apply { mkdirs() }
    val outFile = File(targetDir, sanitized)
    outFile.writeBytes(bytes)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    return SavedReportResult(
        uri = uri,
        fileName = sanitized,
        displayLocation = outFile.absolutePath
    )
}

fun openXlsxReport(context: Context, uri: Uri, fileName: String) {
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, XLSX_MIME_TYPE)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(viewIntent)
    } catch (_: ActivityNotFoundException) {
        shareXlsxReport(context, uri, fileName)
    }
}

fun shareXlsxReport(context: Context, uri: Uri, fileName: String) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = XLSX_MIME_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "Share Attendance Report").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
