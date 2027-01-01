package espauto.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import espauto.core.SelfSigned
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Nối tới "Gỡ lỗi qua Wi-Fi" của chính điện thoại này, chỉ để khởi động [VirtualScreenServer]. */
object AdbShell {
    class NotPaired : IOException("Chưa ghép nối")

    /** Khóa adb nằm trong thư mục riêng của app và không được sao lưu. */
    private class Manager(c: Context) : AbsAdbConnectionManager() {
        private val key: PrivateKey
        private val cert: Certificate
        init {
            api = Build.VERSION.SDK_INT
            val kf = File(c.filesDir, "adb.key"); val cf = File(c.filesDir, "adb.crt")
            if (!kf.exists() || !cf.exists()) {
                val p = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                kf.writeBytes(p.private.encoded); cf.writeBytes(SelfSigned.create(p, "ESP HUD").encoded)
            }
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(kf.readBytes()))
            cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cf.readBytes()))
        }
        override fun getPrivateKey() = key
        override fun getCertificate() = cert
        override fun getDeviceName() = "ESP HUD"
    }

    private fun prefs(c: Context) = c.getSharedPreferences("hud", Context.MODE_PRIVATE)
    fun paired(c: Context) = prefs(c).getBoolean("adbPaired", false)

    /** Cổng của dịch vụ adb mà chính máy này quảng bá qua mDNS. */
    private fun findPort(c: Context, type: String, seconds: Long): Int {
        val nsd = c.getSystemService(NsdManager::class.java); val found = CompletableFuture<Int>()
        val own = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.toSet()
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(s: NsdServiceInfo) { if (s.host in own) found.complete(s.port) } // bỏ qua máy khác trong mạng
                })
            }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { found.completeExceptionally(IOException("mDNS lỗi $e")) }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
        try { return found.get(seconds, TimeUnit.SECONDS) }
        catch (e: java.util.concurrent.TimeoutException) { throw IOException("Không thấy Gỡ lỗi qua Wi-Fi") }
        finally { runCatching { nsd.stopServiceDiscovery(l) } }
    }

    fun pair(c: Context, code: String) {
        val port = findPort(c, "_adb-tls-pairing._tcp", 10)
        Manager(c).use { if (!it.pair("127.0.0.1", port, code)) throw IOException("Mã không đúng") }
        prefs(c).edit().putBoolean("adbPaired", true).apply()
    }

    /** Khởi động tiến trình màn hình ảo; nó tách khỏi adb nên sống tiếp khi mất Wi-Fi. */
    @Synchronized fun startServer(c: Context) {
        if (!paired(c)) throw NotPaired()
        val port = findPort(c, "_adb-tls-connect._tcp", 8); val apk = c.applicationInfo.sourceDir
        Manager(c).use { m ->
            m.setTimeout(10, TimeUnit.SECONDS)
            if (!m.connect("127.0.0.1", port)) throw IOException("Gỡ lỗi qua Wi-Fi từ chối kết nối")
            val cmd = "CLASSPATH='$apk' setsid nohup app_process / --nice-name=esphud_screen ${VirtualScreenServer::class.java.name} " +
                "${c.packageName} ${android.os.Process.myUid()} ${ScreenServer.port(c)} '$apk' </dev/null >/dev/null 2>&1 & sleep 1; echo ok"
            m.openStream("shell:$cmd").use { s -> s.openInputStream().bufferedReader().readLine() }
        }
    }

    fun explain(c: Context, e: Exception) = when {
        e is NotPaired -> "Mở app ESP HUD để ghép nối gỡ lỗi Wi-Fi"
        e is io.github.muntashirakon.adb.AdbPairingRequiredException -> { prefs(c).edit().putBoolean("adbPaired", false).apply(); "Mở app ESP HUD để ghép nối lại gỡ lỗi Wi-Fi" }
        else -> "Hãy nối Wi-Fi và bật Gỡ lỗi qua Wi-Fi"
    }
}
