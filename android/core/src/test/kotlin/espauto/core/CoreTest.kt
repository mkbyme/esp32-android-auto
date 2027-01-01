package espauto.core

import kotlin.test.*

class CoreTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Cùng vector với firmware/test/test_packet.cpp. */
    @Test fun packetMatchesFirmware() = assertEquals("a55a01070300adc743cb010203", hex(Link.packet(1, 7, byteArrayOf(1, 2, 3))))
    @Test fun packetTooLarge() { assertFailsWith<IllegalArgumentException> { Link.packet(1, 0, ByteArray(Link.MAX_PAYLOAD + 1)) } }
    @Test fun localTime() { // 2027-01-01 01:30 giờ Việt Nam
        val b = Link.timePayload(1798741800_000L, java.util.TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
        val s = (0..3).sumOf { (b[it].toLong() and 255) shl (8 * it) }
        assertEquals("2027-01-01T01:30:00Z", java.time.Instant.ofEpochSecond(s).toString())
    }
    @Test fun protobufRoundTrip() {
        val r = PbReader(pb { int(1, 300); str(2, "Đường Láng"); msg(3) { int(1, -1) }; bool(4, true) })
        assertEquals(300, r.int(1)); assertEquals("Đường Láng", r.str(2)); assertEquals(-1, r.msg(3)!!.int(1)); assertEquals(1, r.int(4)); assertNull(r.int(9))
    }
    @Test fun protobufTruncated() { assertFailsWith<IllegalArgumentException> { PbReader(byteArrayOf(0x12, 10, 1)) } }
    @Test fun selfSignedCertificate() {
        val k = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val c = SelfSigned.create(k, "ESP HUD"); c.verify(k.public); c.checkValidity()
        assertEquals("CN=ESP HUD", c.subjectX500Principal.name); assertEquals(k.public, c.publicKey)
    }
    @Test fun distance() { assertEquals("250 m", distanceText("250", 1)); assertEquals("1,2 km", distanceText("1,2", 3)); assertNull(distanceText("", 1)) }
}
