package com.corelink.sniffer

import com.corelink.sniffer.decode.CoreLinkProfile
import com.corelink.sniffer.decode.DecodeEngine
import com.corelink.sniffer.decode.ProfileLoader
import com.corelink.sniffer.model.DecodedPoint
import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.modbus.Crc
import com.corelink.sniffer.modbus.ModbusParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {

    private val profile: CoreLinkProfile = ProfileLoader.fromJson(
        File("src/main/assets/corelink_5270551_profile.json").readText()
    )
    private val engine = DecodeEngine(profile)

    private fun readReq(slave: Int, reg: Int, count: Int) = Crc.appendTo(
        byteArrayOf(
            slave.toByte(), 3,
            ((reg ushr 8) and 0xFF).toByte(), (reg and 0xFF).toByte(),
            ((count ushr 8) and 0xFF).toByte(), (count and 0xFF).toByte(),
        )
    )

    private fun readResp(slave: Int, values: IntArray): ByteArray {
        val body = ArrayList<Byte>()
        body.add(slave.toByte()); body.add(3); body.add((values.size * 2).toByte())
        for (v in values) {
            body.add(((v ushr 8) and 0xFF).toByte()); body.add((v and 0xFF).toByte())
        }
        return Crc.appendTo(body.toByteArray())
    }

    private fun decodeOne(reg: Int, raw: Int): DecodedPoint {
        val req = ModbusParser.parse(readReq(8, reg, 1), Direction.TX, 0, 0)
        val resp = ModbusParser.parse(readResp(8, intArrayOf(raw)), Direction.RX, 0, 0)
        return engine.decode(resp, req).points.first()
    }

    @Test
    fun profileLoads() {
        assertEquals(256, profile.registers.size)
        assertEquals("5270551", profile.version)
    }

    @Test
    fun decodesTemperature() {
        val p = decodeOne(36868, 280)
        assertEquals("SETPOINT1", p.name)
        assertEquals("28.0", p.decoded)
        assertEquals("F", p.units)
    }

    @Test
    fun decodesSentinel() {
        val p = decodeOne(40481, 32767)
        assertEquals("CONTROLTEMP", p.name)
        assertEquals("--- (no sensor)", p.decoded)
    }

    @Test
    fun decodesFlag() {
        val p = decodeOne(8195, 0)
        assertEquals("SH1_HI_ALM", p.name)
        assertEquals("OFF", p.decoded)
    }

    @Test
    fun decodesSignedNegativeTemperature() {
        // 0xFF9C = 65436 unsigned -> -100 signed -> -10.0 F
        val p = decodeOne(40464, 0xFF9C)
        assertEquals("DISCHARGETEMP1", p.name)
        assertEquals("-10.0", p.decoded)
        assertEquals("F", p.units)
    }

    @Test
    fun malformedFrameIsMinimalAndFlagged() {
        // ColdTap D1: noise becomes a raw-hex display row, nothing decoded.
        val f = engine.malformedFrame(byteArrayOf(0x7F, 0x00), Direction.UNKNOWN, "runt")
        assertTrue(f.malformed)
        assertEquals("7F 00", f.rawHex)
        assertTrue(f.points.isEmpty())
        assertEquals("runt", f.note)
    }

    @Test
    fun exceptionDecodesName() {
        val exc = ModbusParser.parse(
            byteArrayOf(0x08, 0x83.toByte(), 0x02, 0x10, 0xF3.toByte()),
            Direction.RX, 0, 0,
        )
        val frame = engine.decode(exc, null)
        assertTrue(frame.isException)
        assertEquals("Illegal Data Address", frame.exceptionName)
    }
}
