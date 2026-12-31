package espauto.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult.HandshakeStatus
import javax.net.ssl.SSLEngineResult.Status
import javax.net.ssl.X509TrustManager

/** Chỉ dẫn hiện tại; null nghĩa là Android Auto chưa gửi trường đó. */
data class NavInfo(
    val active: Boolean = false,
    val maneuver: Int? = null,
    val road: String? = null,
    val stepMeters: Int? = null,
    val stepText: String? = null,
    val stepUnit: Int? = null,
    val eta: String? = null,
    val remainText: String? = null,
    val remainUnit: Int? = null,
    val remainSeconds: Long? = null,
)

interface AaListener {
    fun log(s: String)
    /** Dữ liệu H.264 Annex-B của màn hình bản đồ. config = SPS/PPS. */
    fun onMapVideo(data: ByteArray, offset: Int, config: Boolean)
    fun onNav(nav: NavInfo)
    fun onConnected() {}
}

/**
 * Đầu xe Android Auto ảo. Màn hình chính bắt buộc phải có nhưng hình bị bỏ đi;
 * màn hình phụ (AUXILIARY, nội dung NAVIGATION) chỉ hiện bản đồ.
 *
 * Định nghĩa giao thức và chứng chỉ lấy từ Open Headunit (AGPL-3.0).
 */
class AaSession(private val listener: AaListener, private val night: () -> Boolean = { false }) {
    companion object {
        const val PORT = 5277
        private const val CH_SENSOR = 1
        private const val CH_VIDEO = 2
        private const val CH_INPUT = 3
        private const val CH_AUDIO_SYS = 5
        private const val CH_NAV = 10
        private const val CH_MAP = 14
        private const val CH_MAP_INPUT = 15
        private const val KEYCODE_NAVIGATION = 65538
        const val MAP_WIDTH = 800
        const val MAP_HEIGHT = 480
        /** Lề khai báo: Android Auto chỉ vẽ trong ô vuông 480x480 ở giữa. */
        const val MAP_MARGIN_W = MAP_WIDTH - MAP_HEIGHT
        private const val MAX_MESSAGE = 4 * 1024 * 1024
    }

    @Volatile private var socket: Socket? = null
    @Volatile private var closed = false
    private lateinit var input: DataInputStream
    private lateinit var tls: SSLEngine
    private val writeLock = Any()
    private var netOut = ByteBuffer.allocate(0)
    private var plainIn = ByteBuffer.allocate(0)
    private val partial = HashMap<Int, ByteArrayOutputStream>()
    private val mediaSession = HashMap<Int, Int>()
    private var nav = NavInfo()

    /** Chạy tới khi mất kết nối. Ném IOException nêu lý do. */
    fun run(host: String, port: Int = PORT, mapDpi: Int = 200) {
        val s = Socket()
        socket = s
        if (closed) { s.close(); throw IOException("đã đóng") }
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), 5000)
            s.soTimeout = 10_000
            input = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
            handshake()
            s.soTimeout = 20_000
            var lastPing = System.nanoTime()
            while (!closed) {
                readMessage(mapDpi)
                if (System.nanoTime() - lastPing > 3_000_000_000L) {
                    lastPing = System.nanoTime()
                    send(0, 11, pb { int(1, System.nanoTime() / 1000) })
                }
            }
        } finally {
            closed = true
            s.close()
        }
    }

    /** Báo tạm biệt để Headunit Server không bị kẹt, rồi đóng. */
    fun close() {
        if (!closed && ::tls.isInitialized) runCatching { send(0, 15, pb { int(1, 1) }); Thread.sleep(300) }
        closed = true
        runCatching { socket?.close() }
    }

    // ---- khung và TLS ----

    private fun rawWrite(ch: Int, flags: Int, body: ByteArray, len: Int = body.size) {
        val f = ByteArray(4 + len)
        f[0] = ch.toByte(); f[1] = flags.toByte(); f[2] = (len ushr 8).toByte(); f[3] = len.toByte()
        System.arraycopy(body, 0, f, 4, len)
        socket!!.getOutputStream().write(f)
    }

    private fun withType(type: Int, p: ByteArray) =
        byteArrayOf((type ushr 8).toByte(), type.toByte()) + p

    private fun send(ch: Int, type: Int, payload: ByteArray) = synchronized(writeLock) {
        netOut.clear()
        val r = tls.wrap(ByteBuffer.wrap(withType(type, payload)), netOut)
        if (r.status != Status.OK) throw IOException("TLS wrap ${r.status}")
        val control = ch != 0 && type in 1..26
        rawWrite(ch, if (control) 0x0f else 0x0b, netOut.array(), netOut.position())
    }

    private fun readPlainFrame(): Pair<Int, ByteArray> {
        input.readUnsignedByte(); input.readUnsignedByte()
        val b = ByteArray(input.readUnsignedShort()); input.readFully(b)
        if (b.size < 2) throw IOException("khung bắt tay ngắn")
        return (((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)) to b.copyOfRange(2, b.size)
    }

    private fun handshake() {
        rawWrite(0, 3, withType(1, byteArrayOf(0, 1, 0, 7)))
        val (t, v) = readPlainFrame()
        if (t != 2 || v.size < 6 || v[4].toInt() != 0 || v[5].toInt() != 0) throw IOException("Android Auto từ chối phiên bản")
        listener.log("Giao thức ${v[1]}.${v[3]}")
        tls = sslContext().createSSLEngine("android-auto", PORT).apply { useClientMode = true }
        netOut = ByteBuffer.allocate(tls.session.packetBufferSize + 1024)
        plainIn = ByteBuffer.allocate(tls.session.applicationBufferSize + 1024)
        tls.beginHandshake()
        var pending = ByteBuffer.allocate(0)
        while (true) when (tls.handshakeStatus) {
            HandshakeStatus.NEED_TASK -> { while (true) (tls.delegatedTask ?: break).run() }
            HandshakeStatus.NEED_WRAP -> {
                netOut.clear()
                tls.wrap(ByteBuffer.allocate(0), netOut)
                rawWrite(0, 3, withType(3, netOut.array().copyOf(netOut.position())))
            }
            HandshakeStatus.NEED_UNWRAP -> {
                if (!pending.hasRemaining()) pending = more(pending)
                plainIn.clear()
                val r = tls.unwrap(pending, plainIn)
                if (r.status == Status.BUFFER_UNDERFLOW) pending = more(pending)
                else if (r.status != Status.OK) throw IOException("TLS ${r.status}")
            }
            else -> break
        }
        rawWrite(0, 3, withType(4, byteArrayOf(8, 0)))
        listener.log("TLS xong: ${tls.session.cipherSuite}")
    }

    private fun more(old: ByteBuffer): ByteBuffer {
        val (t, d) = readPlainFrame()
        if (t != 3) throw IOException("mong đợi gói TLS, nhận loại $t")
        val rest = ByteArray(old.remaining()); old.get(rest)
        return ByteBuffer.wrap(rest + d)
    }

    private fun sslContext(): SSLContext {
        fun res(n: String) = AaSession::class.java.getResourceAsStream("/$n") ?: throw IOException("thiếu $n")
        val cert = res("aa_cert.pem").use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val pem = res("aa_key.pem").use { it.readBytes().toString(Charsets.US_ASCII) }
        val der = decodeBase64(pem.lines().filter { !it.startsWith("-----") }.joinToString(""))
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null); setKeyEntry("aa", key, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, CharArray(0)) }
        // Bên kia là Android Auto trên chính máy này, dùng CA nội bộ của Google nên không kiểm tra được chuỗi.
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLSv1.2").apply { init(kmf.keyManagers, arrayOf(trust), null) }
    }

    private fun decodeBase64(s: String): ByteArray {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val o = ByteArrayOutputStream(); var acc = 0; var bits = 0
        for (c in s) {
            val v = abc.indexOf(c); if (v < 0) continue
            acc = (acc shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; o.write((acc ushr bits) and 0xff) }
        }
        return o.toByteArray()
    }

    private fun readMessage(mapDpi: Int) {
        val ch = input.readUnsignedByte(); val flags = input.readUnsignedByte(); val len = input.readUnsignedShort()
        val first = flags and 1 != 0; val last = flags and 2 != 0
        if (first && !last && input.readInt() !in 0..MAX_MESSAGE) throw IOException("gói quá lớn")
        val body = ByteArray(len); input.readFully(body)
        if (first) partial[ch] = ByteArrayOutputStream(len + 64)
        val acc = partial[ch] ?: throw IOException("mảnh lạc kênh $ch")
        if (flags and 8 != 0) {
            val src = ByteBuffer.wrap(body)
            while (src.hasRemaining()) {
                plainIn.clear()
                val r = tls.unwrap(src, plainIn)
                if (r.status != Status.OK) throw IOException("TLS unwrap ${r.status}")
                acc.write(plainIn.array(), 0, plainIn.position())
            }
        } else acc.write(body)
        if (acc.size() > MAX_MESSAGE) throw IOException("gói quá lớn")
        if (!last) return
        partial.remove(ch)
        val m = acc.toByteArray()
        if (m.size < 2) return
        val type = ((m[0].toInt() and 0xff) shl 8) or (m[1].toInt() and 0xff)
        handle(ch, type, m, mapDpi)
    }

    // ---- xử lý thông điệp ----

    private fun handle(ch: Int, type: Int, m: ByteArray, mapDpi: Int) {
        val media = ch == CH_VIDEO || ch == CH_MAP || ch == CH_AUDIO_SYS
        if (media && type <= 1) {
            if (ch == CH_MAP) listener.onMapVideo(m, if (type == 0) 10 else 2, type == 1)
            if (type == 0) send(ch, 0x8004, pb { int(1, mediaSession[ch] ?: 0); int(2, 1) })
            return
        }
        val b = PbReader(m.copyOfRange(2, m.size))
        when {
            type == 7 -> { listener.log("Mở kênh $ch"); send(ch, 8, pb { int(1, 0) }) }
            ch == 0 -> control(type, b, mapDpi)
            media -> media(ch, type, b)
            ch == CH_SENSOR && type == 0x8001 -> sensor(b.int(1) ?: 0)
            (ch == CH_INPUT || ch == CH_MAP_INPUT) && type == 0x8002 -> send(ch, 0x8003, pb { int(1, 0) })
            ch == CH_NAV -> navigation(type, b)
            else -> listener.log("Bỏ qua kênh $ch loại $type")
        }
    }

    private fun control(type: Int, b: PbReader, mapDpi: Int) {
        when (type) {
            5 -> { listener.log("Điện thoại: ${b.str(4)}"); send(0, 6, discovery(mapDpi)); listener.onConnected() }
            11 -> send(0, 12, pb { int(1, b.long(1) ?: 0) })
            13 -> send(0, 14, pb { int(1, 2) })
            15 -> { send(0, 16, ByteArray(0)); throw IOException("Android Auto kết thúc phiên (lý do ${b.int(1)})") }
            16 -> throw IOException("Đã ngắt")
            18 -> send(0, 19, pb { int(1, if (b.int(1) == 4) 3 else 1) })
            255, 65535 -> listener.log("Android Auto báo lỗi giao thức $type")
        }
    }

    private fun media(ch: Int, type: Int, b: PbReader) {
        when (type) {
            0x8000 -> {
                send(ch, 0x8003, pb { int(1, 2); int(2, if (ch == CH_AUDIO_SYS) 16 else 4); int(3, 0) })
                if (ch != CH_AUDIO_SYS) send(ch, 0x8008, pb { int(1, 1); bool(2, false) })
            }
            0x8001 -> { mediaSession[ch] = b.int(1) ?: 0; listener.log("Bắt đầu phát kênh $ch") }
            0x8002 -> listener.log("Dừng phát kênh $ch")
            0x8007 -> {
                val mode = b.int(2)
                listener.log("Kênh $ch xin chế độ hình $mode, lý do ${b.int(3)}")
                // Luôn giữ hình: không có màn hình "gốc" nào để trả về.
                send(ch, 0x8008, pb { int(1, 1); bool(2, false) })
            }
        }
    }

    private fun sensor(kind: Int) {
        send(CH_SENSOR, 0x8002, pb { int(1, 0) })
        when (kind) {
            13 -> send(CH_SENSOR, 0x8003, pb { msg(13) { int(1, 0) } })
            10 -> send(CH_SENSOR, 0x8003, pb { msg(10) { bool(1, night()) } })
        }
    }

    private fun navigation(type: Int, b: PbReader) {
        when (type) {
            0x8003 -> { val st = b.int(1); nav = if (st == 1 || st == 3) nav.copy(active = true) else NavInfo() }
            0x8006 -> {
                val step = b.msg(1)
                nav = nav.copy(active = true, maneuver = step?.msg(1)?.int(1), road = step?.msg(2)?.str(1))
            }
            0x8007 -> {
                val d = b.msg(1)?.msg(1); val dest = b.msg(2); val dd = dest?.msg(1)
                nav = nav.copy(
                    active = true, stepMeters = d?.int(1), stepText = d?.str(2), stepUnit = d?.int(3),
                    eta = dest?.str(2), remainText = dd?.str(2), remainUnit = dd?.int(3), remainSeconds = dest?.long(3),
                )
            }
            0x8002 -> nav = NavInfo()
            else -> { listener.log("Chỉ dẫn loại ${type.toString(16)}"); return }
        }
        listener.onNav(nav)
    }

    private fun discovery(mapDpi: Int): ByteArray {
        fun PbWriter.video(dpi: Int, marginW: Int) = msg(4) {
            int(1, 1); int(2, 2); int(3, marginW); int(4, 0); int(5, dpi); int(10, 3)
        }
        return pb {
            msg(1) { int(1, CH_SENSOR); msg(2) { msg(1) { int(1, 13) }; msg(1) { int(1, 10) } } }
            msg(1) { int(1, CH_VIDEO); msg(3) { int(1, 3); int(2, 0); video(160, 0); bool(5, true); int(6, 0); int(7, 0) } }
            msg(1) { int(1, CH_MAP); msg(3) { int(1, 3); int(2, 0); video(mapDpi, MAP_MARGIN_W); bool(5, true); int(6, 1); int(7, 2); int(8, KEYCODE_NAVIGATION) } }
            msg(1) { int(1, CH_MAP_INPUT); msg(4) { int(5, 1) } }
            msg(1) { int(1, CH_INPUT); msg(4) { msg(2) { int(1, 800); int(2, 480) } } }
            // Chỉ khai báo tiếng hệ thống: tiếng chỉ đường và nhạc vẫn phát ra điện thoại/tai nghe.
            msg(1) { int(1, CH_AUDIO_SYS); msg(3) { int(1, 1); int(2, 2); msg(3) { int(1, 16000); int(2, 16); int(3, 1) } } }
            msg(1) { int(1, CH_NAV); msg(8) { int(1, 1000); int(2, 2) } }
            str(2, "ESP"); str(3, "HUD"); str(4, "2027"); str(5, "esp-hud-1"); int(6, 0)
            str(7, "ESP"); str(8, "HUD"); str(9, "1"); str(10, "1.0"); bool(11, false); str(14, "ESP HUD")
            // Loại xe 3 = xe máy: Android Auto dùng micro của điện thoại, nên không cần khai báo micro.
            msg(17) { str(1, "ESP"); str(2, "HUD"); str(3, "2027"); str(4, "esp-hud-1"); str(5, "ESP"); str(6, "HUD"); str(7, "1"); str(8, "1.0"); int(9, 3) }
        }
    }
}
