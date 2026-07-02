package com.corelink.sniffer

import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.modbus.ModbusParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTest {

    private fun bytes(hex: String) =
        hex.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun parsesReadResponse() {
        val f = ModbusParser.parse(bytes("08 03 02 7F FF 04 35"), Direction.RX, 0, 0)
        assertFalse(f.isRequest)
        assertEquals(3, f.functionCode)
        assertEquals(2, f.byteCount)
        assertTrue(f.crcOk)
        assertEquals(1, f.payloadRegisters?.size)
        assertEquals(32767, f.payloadRegisters?.get(0))
    }

    @Test
    fun parsesException() {
        val f = ModbusParser.parse(bytes("08 83 02 10 F3"), Direction.RX, 0, 0)
        assertTrue(f.isException)
        assertEquals(3, f.functionCode)
        assertEquals(2, f.exceptionCode)
    }

    @Test
    fun infersRequestShapeInPassiveMode() {
        // 8-byte FC3 frame with no direction hint should read as a request.
        val f = ModbusParser.parse(bytes("08 03 90 04 00 01 3B AB"), Direction.UNKNOWN, 0, 0)
        assertTrue(f.isRequest)
        assertEquals(36868, f.startAddress) // 0x9004
        assertEquals(1, f.quantity)
    }

    @Test
    fun runtBuffersParseAsMalformedInsteadOfThrowing() {
        // ColdTap D1: "Show malformed" hands 1-3 byte noise buffers to the
        // parser; they must come back flagged, never crash on indexing.
        for (hex in listOf("08", "08 03", "08 03 02")) {
            val f = ModbusParser.parse(bytes(hex), Direction.UNKNOWN, 0, 0)
            assertFalse(f.crcOk)
            assertTrue(f.note!!.contains("malformed"))
        }
    }

    @Test
    fun emptyBufferParsesAsMalformed() {
        val f = ModbusParser.parse(ByteArray(0), Direction.UNKNOWN, 0, 0)
        assertFalse(f.crcOk)
        assertTrue(f.note!!.contains("malformed"))
        assertEquals(0, f.slaveAddress)
    }
}
