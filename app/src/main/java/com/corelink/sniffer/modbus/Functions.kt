package com.corelink.sniffer.modbus

/** Function-code and exception-code reference tables (Sections 12-13). */
object Functions {

    private val names: Map<Int, String> = mapOf(
        1 to "Read Coils",
        2 to "Read Discrete Inputs",
        3 to "Read Holding Registers",
        4 to "Read Input Registers",
        5 to "Write Single Coil",
        6 to "Write Single Register",
        15 to "Write Multiple Coils",
        16 to "Write Multiple Registers",
        22 to "Mask Write Register",
        23 to "Read/Write Multiple Registers",
    )

    private val exceptions: Map<Int, Pair<String, String>> = mapOf(
        0x01 to ("Illegal Function" to "Function not supported by the slave"),
        0x02 to ("Illegal Data Address" to "Register/coil address not present in the map"),
        0x03 to ("Illegal Data Value" to "Value out of range for the register"),
        0x04 to ("Slave Device Failure" to "Unrecoverable error in the slave"),
        0x05 to ("Acknowledge" to "Long operation accepted, still processing"),
        0x06 to ("Slave Device Busy" to "Retry later"),
        0x08 to ("Memory Parity Error" to "Slave detected a parity error in memory"),
        0x0A to ("Gateway Path Unavailable" to "Gateway could not route the request"),
        0x0B to ("Gateway Target No Response" to "Target device failed to respond via gateway"),
    )

    private val readFunctions = intArrayOf(1, 2, 3, 4, 23)
    private val writeFunctions = intArrayOf(5, 6, 15, 16, 22, 23)

    fun name(code: Int): String = names[code] ?: "Unknown (FC $code)"

    fun exceptionName(code: Int): String? = exceptions[code]?.first

    fun exceptionMeaning(code: Int): String? = exceptions[code]?.second

    fun isRead(code: Int): Boolean = code in readFunctions

    fun isWrite(code: Int): Boolean = code in writeFunctions

    /** READ / WRITE / EXC family tag for the compact log row. */
    fun family(code: Int, isException: Boolean): String = when {
        isException -> "EXC"
        isWrite(code) && !isRead(code) -> "WRITE"
        isRead(code) -> "READ"
        else -> "FC$code"
    }
}
