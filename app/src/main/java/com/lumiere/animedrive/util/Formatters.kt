package com.lumiere.animedrive.util

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {
    private val wibZone: ZoneId = ZoneId.of("Asia/Jakarta")
    private val wibFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm 'WIB'", Locale.ENGLISH)

    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes <= 0L) return "-"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024.0 && index < units.lastIndex) {
            value /= 1024.0
            index++
        }
        return when (index) {
            0, 1 -> "${value.toLong()} ${units[index]}"
            2 -> String.format(Locale.US, "%.1f %s", value, units[index])
            else -> String.format(Locale.US, "%.2f %s", value, units[index])
        }
    }

    fun formatWibTimestamp(iso: String?): String {
        if (iso.isNullOrBlank()) return "-"
        return runCatching {
            val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }
                .getOrElse { Instant.parse(iso) }
            instant.atZone(wibZone).format(wibFormatter)
        }.getOrDefault(iso)
    }

    fun openInExternalPlayer(context: Context, filePath: String, container: String) {
        val file = File(filePath)
        if (!file.exists()) {
            Toast.makeText(context, "File lokal tidak ditemukan", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val mime = when (container.lowercase()) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            else -> "video/*"
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Open in External Player (MPV / VLC / MX)"))
        }.onFailure {
            Toast.makeText(context, "Tidak ada aplikasi video player eksternal", Toast.LENGTH_SHORT).show()
        }
    }
}
