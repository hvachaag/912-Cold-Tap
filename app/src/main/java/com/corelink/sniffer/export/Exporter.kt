package com.corelink.sniffer.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.corelink.sniffer.model.DecodedFrame
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Session persistence + CSV / raw-hex export (Section 17). */
object Exporter {

    private val tsFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private const val HEADER =
        "timestamp,direction,slave,function,function_name,is_request,exception," +
            "start_address,quantity,register,point_name,raw_value,decoded,units,crc_ok,raw_hex"

    /** Build a CSV with one row per decoded point (Section 17). */
    fun toCsv(frames: List<DecodedFrame>): String = buildString {
        append(HEADER).append('\n')
        for (f in frames) {
            val ts = tsFormat.format(Date(f.timestamp))
            val exception = f.exceptionName ?: ""
            if (f.points.isEmpty()) {
                appendRow(ts, f, exception, register = "", name = "", raw = "", decoded = "", units = "")
            } else {
                for (p in f.points) {
                    appendRow(
                        ts, f, exception,
                        register = p.register.toString(),
                        name = p.name,
                        raw = p.rawValue.toString(),
                        decoded = p.decoded,
                        units = p.units ?: "",
                    )
                }
            }
        }
    }

    private fun StringBuilder.appendRow(
        ts: String, f: DecodedFrame, exception: String,
        register: String, name: String, raw: String, decoded: String, units: String,
    ) {
        val fields = listOf(
            ts,
            f.direction.name,
            f.slaveAddress.toString(),
            f.functionCode.toString(),
            f.functionName,
            f.isRequest.toString(),
            exception,
            f.startAddress?.toString() ?: "",
            f.quantity?.toString() ?: "",
            register, name, raw, decoded, units,
            f.crcOk.toString(),
            f.rawHex,
        )
        append(fields.joinToString(",") { escape(it) }).append('\n')
    }

    /** Raw hex log: one frame per line, prefixed with a timestamp (Section 17). */
    fun toRawHexLog(frames: List<DecodedFrame>): String = buildString {
        for (f in frames) {
            append(tsFormat.format(Date(f.timestamp)))
            append(' ')
            append(if (f.direction.name.length >= 2) f.direction.name.take(2) else f.direction.name)
            append("  ")
            append(f.rawHex)
            append('\n')
        }
    }

    private fun escape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + s.replace("\"", "\"\"") + "\""
        } else s

    /** Write [content] to app storage and return a shareable content Uri. */
    fun writeAndShare(context: Context, fileName: String, content: String, mime: String) {
        val dir = File(context.getExternalFilesDir(null), "exports").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(content)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(share, "Export capture").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
