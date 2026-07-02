package com.corelink.sniffer

import com.corelink.sniffer.capture.FrameSplitter
import com.corelink.sniffer.capture.FrameTiming
import com.corelink.sniffer.modbus.Crc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramerTest {

    private fun bytes(hex: String) =
        hex.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun splitsMergedRequestAndResponse() {
        // Build the request with a correct CRC (spec's literal "15 5F" is wrong),
        // then glue it to the valid sentinel response — one merged buffer.
        val req = Crc.appendTo(bytes("08 03 9E 21 00 01"))     // -> ... FB 71
        val resp = bytes("08 03 02 7F FF 04 35")
        val merged = req + resp

        val frames = FrameSplitter.split(merged, crcWalk = true, showMalformed = false)

        assertEquals(2, frames.size)
        assertTrue(frames.all { Crc.isValid(it.bytes) })
        assertEquals(8, frames[0].bytes.size)
        assertEquals(7, frames[1].bytes.size)
    }

    @Test
    fun singleValidFrameTakesFastPath() {
        val resp = bytes("08 03 02 7F FF 04 35")
        val frames = FrameSplitter.split(resp, crcWalk = true, showMalformed = false)
        assertEquals(1, frames.size)
        assertTrue(Crc.isValid(frames[0].bytes))
        assertEquals(null, frames[0].note)
    }

    @Test
    fun gapMathMatchesSpec() {
        // 3.5 chars at 9600 baud ~= 4.01 ms; floor does not raise it here.
        val nanos = FrameTiming.gapNanos(9600, floorMs = 3)
        val ms = nanos / 1_000_000.0
        assertEquals(4.01, ms, 0.05)
    }
}
