package com.corelink.sniffer

import com.corelink.sniffer.modbus.Crc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrcTest {

    private fun bytes(hex: String) =
        hex.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun crcOfReadRequestBody() {
        // NOTE: the build spec's example (0x5F15 / trailing "15 5F") is a
        // transcription error. The correct CRC-16/Modbus of these six bytes is
        // 0x71FB, which is confirmed by the response frame below validating.
        assertEquals(0x71FB, Crc.crc16(bytes("08 03 9E 21 00 01")))
    }

    @Test
    fun responseFrameValidates() {
        // Sentinel response example from the spec (Appendix A) — CRC is correct.
        assertTrue(Crc.isValid(bytes("08 03 02 7F FF 04 35")))
    }

    @Test
    fun exceptionFrameValidates() {
        assertTrue(Crc.isValid(bytes("08 83 02 10 F3")))
    }

    @Test
    fun appendToProducesValidFrame() {
        val frame = Crc.appendTo(bytes("08 03 9E 21 00 01"))
        assertTrue(Crc.isValid(frame))
        // low byte first
        assertEquals(0xFB.toByte(), frame[frame.size - 2])
        assertEquals(0x71.toByte(), frame[frame.size - 1])
    }

    @Test
    fun corruptedFrameFailsValidation() {
        assertFalse(Crc.isValid(bytes("08 03 02 7F FF 04 36")))
    }
}
