package espauto.core

import java.util.zip.CRC32

/** Gói gửi sang ESP32; định dạng mô tả ở firmware/src/packet.h. */
object Link {
    const val JPEG = 1
    const val KEEPALIVE = 2
    const val TIME = 3
    const val MAX_PAYLOAD = 24000
    const val HEADER = 10

    /** Giây epoch theo giờ địa phương, để ESP32 không cần biết múi giờ. */
    fun timePayload(utcMillis: Long, tz: java.util.TimeZone): ByteArray {
        val s = (utcMillis + tz.getOffset(utcMillis)) / 1000
        return ByteArray(4) { (s ushr (8 * it)).toByte() }
    }

    fun packet(type: Int, seq: Int, data: ByteArray = ByteArray(0)): ByteArray {
        require(data.size <= MAX_PAYLOAD) { "gói ${data.size} byte vượt giới hạn" }
        val p = ByteArray(HEADER + data.size)
        p[0] = 0xA5.toByte(); p[1] = 0x5A; p[2] = type.toByte(); p[3] = seq.toByte()
        p[4] = data.size.toByte(); p[5] = (data.size ushr 8).toByte()
        val crc = CRC32().apply { update(p, 2, 4); update(data) }.value
        for (i in 0..3) p[6 + i] = (crc ushr (8 * i)).toByte()
        data.copyInto(p, HEADER)
        return p
    }
}

/** Đơn vị khoảng cách của Android Auto thành chữ. */
fun distanceText(value: String?, unit: Int?): String? {
    if (value.isNullOrBlank()) return null
    val u = when (unit) { 1 -> "m"; 2, 3 -> "km"; 4, 5 -> "mi"; 6 -> "ft"; 7 -> "yd"; else -> "" }
    return if (u.isEmpty()) value else "$value $u"
}
