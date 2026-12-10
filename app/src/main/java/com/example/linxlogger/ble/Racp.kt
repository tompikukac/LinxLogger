package com.example.linxlogger.ble

/**
 * Record Access Control Point (0x2A52) encoding — pure, unit-tested.
 * Only *report* requests are ever built here (read-only; see CLAUDE.md).
 */
object Racp {
    private const val OP_REPORT_STORED = 0x01
    private const val OP_NUMBER_OF_RECORDS_RESPONSE = 0x05
    private const val OP_RESPONSE_CODE = 0x06
    private const val OPERATOR_GREATER_OR_EQUAL = 0x03
    private const val FILTER_TIME_OFFSET = 0x01

    const val CODE_SUCCESS = 0x01
    const val CODE_NO_RECORDS = 0x06

    /** "Report stored records with time offset ≥ [from]": `01 03 01 <u16 LE>`. */
    fun reportFrom(from: Int): ByteArray = byteArrayOf(
        OP_REPORT_STORED.toByte(), OPERATOR_GREATER_OR_EQUAL.toByte(), FILTER_TIME_OFFSET.toByte(),
        (from and 0xFF).toByte(), (from shr 8 and 0xFF).toByte(),
    )

    /** "Number of all stored records": `04 01` (answer `05 00 <u16 count>`). Diagnostics only. */
    fun countAll(): ByteArray = byteArrayOf(0x04, 0x01)

    /** "Report all stored records": `01 01`. Diagnostics only. */
    fun reportAll(): ByteArray = byteArrayOf(OP_REPORT_STORED.toByte(), 0x01)

    /** Record count from a `05 00 <u16>` answer, else null. */
    fun count(v: ByteArray): Int? =
        if (v.size >= 4 && (v[0].toInt() and 0xFF) == OP_NUMBER_OF_RECORDS_RESPONSE)
            (v[2].toInt() and 0xFF) or ((v[3].toInt() and 0xFF) shl 8) else null

    /** Response code of a finished procedure (`06 00 <req op> <code>`), or null for anything else. */
    fun responseCode(v: ByteArray): Int? =
        if (v.size >= 4 && (v[0].toInt() and 0xFF) == OP_RESPONSE_CODE) v[3].toInt() and 0xFF else null

    /** Human-readable text for the event log (Bluetooth SIG RACP spec). */
    fun describe(v: ByteArray): String {
        if (v.isEmpty()) return "empty"
        return when (v[0].toInt() and 0xFF) {
            OP_NUMBER_OF_RECORDS_RESPONSE -> if (v.size >= 4) {
                val count = (v[2].toInt() and 0xFF) or ((v[3].toInt() and 0xFF) shl 8)
                "$count stored records"
            } else "count response (short)"
            OP_RESPONSE_CODE -> if (v.size >= 4) {
                val req = v[2].toInt() and 0xFF
                val code = v[3].toInt() and 0xFF
                val text = when (code) {
                    0x01 -> "success"
                    0x02 -> "op code not supported"
                    0x03 -> "invalid operator"
                    0x04 -> "operator not supported"
                    0x05 -> "invalid operand"
                    0x06 -> "no new records"
                    0x07 -> "abort unsuccessful"
                    0x08 -> "procedure not completed"
                    0x09 -> "operand not supported"
                    else -> "code 0x%02X".format(code)
                }
                "response to op 0x%02X → %s".format(req, text)
            } else "response (short)"
            else -> "op 0x%02X: %s".format(v[0].toInt() and 0xFF, v.toHex())
        }
    }
}
