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
    @Test fun releaseVersion() {
        val page = "https://github.com/mkbyme/esp32-android-auto/releases"
        assertEquals("1.10.0", Release.version("$page/tag/v1.10.0"))
        for (bad in listOf(null, page, "$page/tag/v1.2", "$page/tag/v1.2.3-beta", "https://github.com/login")) assertNull(Release.version(bad), "$bad")
        assertTrue(Release.newer("1.10.0", "1.9.9")); assertTrue(Release.newer("2.0.0", "1.9.9"))
        assertFalse(Release.newer("1.4.0", "1.4.0")); assertFalse(Release.newer("1.4.9", "1.5.0"))
    }
    @Test fun protobufTruncated() { assertFailsWith<IllegalArgumentException> { PbReader(byteArrayOf(0x12, 10, 1)) } }
    @Test fun selfSignedCertificate() {
        val k = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val c = SelfSigned.create(k, "ESP HUD"); c.verify(k.public); c.checkValidity()
        assertEquals("CN=ESP HUD", c.subjectX500Principal.name); assertEquals(k.public, c.publicKey)
    }
    @Test fun distance() { assertEquals("250 m", distanceText("250", 1)); assertEquals("1,2 km", distanceText("1,2", 3)); assertNull(distanceText("", 1)) }

    private val sizes = ScreenSize.PRESETS.map { it.first }.flatMap { listOf(it, it.turned) } +
        listOf(ScreenSize(80, 80), ScreenSize(480, 480, true), ScreenSize(80, 480), ScreenSize(480, 80), ScreenSize(479, 480), ScreenSize(333, 201))

    /** Màn tròn 240x240 phải giữ đúng thông số cũ. */
    @Test fun defaultScreen() {
        assertEquals(ScreenSize.Area(480, 480, 200), ScreenSize.DEFAULT.autoArea); assertEquals(ScreenSize.Area(400, 400, 160), ScreenSize.DEFAULT.virtualArea)
    }
    @Test fun autoAreas() = sizes.forEach {
        val a = it.autoArea
        assertTrue(a.width in 4..800 && a.height in 4..480 && a.width % 4 == 0 && a.height % 4 == 0, "$it $a")
        assertTrue(a.width == 800 || a.height == 480, "$it $a")
        val skew = a.width.toDouble() / a.height * it.height / it.width
        assertTrue(skew in 0.97..1.03, "$it $a lệch $skew")
    }
    @Test fun virtualAreas() = sizes.forEach {
        val a = it.virtualArea; val k = a.width.toDouble() / it.width
        assertTrue(k in 0.99..2.01 && Math.abs(a.height - it.height * k) <= 2, "$it $a")
        assertTrue(minOf(a.width, a.height) * 160 / a.dpi in 395..405, "$it $a")
    }
    @Test fun screenText() {
        sizes.forEach { assertEquals(it, ScreenSize.parse(it.toString())) }
        for (bad in listOf(null, "", "240", "79x240", "240x481", "240x320r", "-240x240", "9999x9999")) assertNull(ScreenSize.parse(bad), "$bad")
    }
    @Test fun boxScale() {
        val half = BoxScale(480, 240)
        for (i in 0 until 240) { assertEquals(2 * i, half.start[i]); assertContentEquals(intArrayOf(128, 128), half.weights[i]) }
        val x = BoxScale(720, 480) // 1,5:1
        assertEquals(listOf(0, 1, 3, 4), x.start.take(4)); assertContentEquals(intArrayOf(171, 85), x.weights[0]); assertContentEquals(intArrayOf(85, 171), x.weights[1])
        for (s in sizes) for ((src, dst) in listOf(s.autoArea.width to s.width, s.autoArea.height to s.height)) BoxScale(src, dst).run {
            for (i in 0 until dst) assertTrue(weights[i].sum() == 256 && weights[i].all { it >= 0 } && start[i] >= 0 && start[i] + weights[i].size <= src, "$s $i")
        }
    }
}
