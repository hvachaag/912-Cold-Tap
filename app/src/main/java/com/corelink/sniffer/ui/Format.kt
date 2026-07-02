package com.corelink.sniffer.ui

import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.modbus.Functions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
private val fullFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

object Format {

    fun time(millis: Long): String = timeFmt.format(Date(millis))
    fun fullTime(millis: Long): String = fullFmt.format(Date(millis))

    /**
     * Direction/type chip text (ColdTap E4). Unknown direction is a deliberate
     * muted "?" (passive capture, unpaired), never a broken-looking glyph.
     */
    fun directionLabel(d: Direction): String = when (d) {
        Direction.TX -> "TX ▶"
        Direction.RX -> "RX ◀"
        Direction.TX_ECHO -> "ECHO"
        Direction.UNKNOWN -> "?"
    }

    fun familyTag(f: DecodedFrame): String = when {
        f.isException -> "EXC"
        else -> "${Functions.family(f.functionCode, false)} FC${f.functionCode}"
    }

    fun validityTag(f: DecodedFrame): String = when {
        f.malformed -> "MALFORMED"
        f.isException -> "EXC"
        f.crcOk -> "OK"
        else -> "CRC FAIL"
    }

    fun summary(f: DecodedFrame): String = when {
        f.malformed -> f.rawHex
        f.isException -> f.exceptionName ?: "Exception 0x%02X".format(f.exceptionCode ?: 0)
        f.isRequest && !f.isWrite -> "read ${f.quantity ?: "?"} @${f.startAddress ?: "?"}"
        f.isWrite -> {
            val p = f.points.firstOrNull()
            if (p != null) "write ${p.name} = ${p.decoded}${unit(p.units)}" else "write @${f.startAddress ?: "?"}"
        }
        f.points.isNotEmpty() -> {
            val p = f.points.first()
            val head = "${p.name} = ${p.decoded}${unit(p.units)}"
            if (f.points.size > 1) "$head  (+${f.points.size - 1})" else head
        }
        else -> f.functionName
    }

    fun unit(u: String?): String = if (u.isNullOrBlank()) "" else " $u"

    /**
     * Inline value for a Read a Point row or Quick Poll face. Status is carried
     * by text (ColdTap: no red/green, no em dashes).
     */
    fun faceValue(frame: DecodedFrame?, register: Int): String {
        if (frame == null) return "not read"
        if (frame.isException) return frame.exceptionName ?: "exception"
        if (!frame.crcOk) return "CRC fail"
        val p = frame.points.firstOrNull { it.register == register }
            ?: frame.points.firstOrNull()
            ?: return "no data"
        return when {
            p.decoded.contains("no sensor") -> "no sensor"
            p.decoded.contains("invalid") -> "invalid"
            else -> p.decoded + unit(p.units)
        }
    }

    fun rangeText(f: DecodedFrame): String? {
        val start = f.startAddress ?: return null
        val qty = f.quantity ?: return null
        return if (qty <= 1) "$start" else "$start - ${start + qty - 1}"
    }
}
