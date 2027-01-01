package espauto.app

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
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

    private const val WIFI_DEBUG = "adb_wifi_enabled"
    private const val GRANT = android.Manifest.permission.WRITE_SECURE_SETTINGS
    private const val RETRY_MS = 10 * 60_000L
    /** Lỗi của lần khởi động gần nhất, null là không có. */
    @Volatile var problem: String? = null; private set
    /** Chính app đã bật Gỡ lỗi qua Wi-Fi nên phải tắt lại; người dùng tự bật thì không đụng tới. */
    private var turnedOn = false
    @Volatile private var quietUntil = 0L

    /** App tự bật được Gỡ lỗi qua Wi-Fi. */
    fun automatic(c: Context) = c.checkSelfPermission(GRANT) == PackageManager.PERMISSION_GRANTED
    private fun wifiDebug(c: Context) = runCatching { Settings.Global.getInt(c.contentResolver, WIFI_DEBUG, 0) == 1 }.getOrDefault(false)
    /** Tắt hết gỡ lỗi thì adbd dừng, và Android giết luôn tiến trình màn hình ảo. Gỡ lỗi USB giữ adbd sống khi mất Wi-Fi. */
    fun usbDebug(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    private fun setWifiDebug(c: Context, on: Boolean) { Settings.Global.putInt(c.contentResolver, WIFI_DEBUG, if (on) 1 else 0) }
    @Suppress("DEPRECATION")
    private fun onWifi(c: Context) = c.getSystemService(ConnectivityManager::class.java).let { m ->
        m.allNetworks.any { m.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    /** Người dùng vừa bấm Bắt đầu: cho phép tự bật lại Gỡ lỗi qua Wi-Fi ngay. */
    fun retryNow() { quietUntil = 0 }

    /** Trả về tiến trình màn hình ảo, khởi động nếu chưa chạy. Chỉ cần Wi-Fi khi phải khởi động. */
    @Synchronized fun ensureServer(c: Context): IVirtualScreen {
        ScreenServer.get(c)?.let { problem = null; return it }
        try {
            if (!paired(c)) throw NotPaired()
            if (!onWifi(c)) throw IOException("Chưa nối Wi-Fi")
            // Ở mạng lạ Android hiện hộp thoại hỏi; không thử dồn dập kẻo hộp thoại hiện mãi.
            if (!wifiDebug(c) && automatic(c) && SystemClock.elapsedRealtime() >= quietUntil) {
                quietUntil = SystemClock.elapsedRealtime() + RETRY_MS
                turnedOn = true; setWifiDebug(c, true)
            }
            startServer(c)
            val s = ScreenServer.get(c) ?: throw IOException("Tiến trình màn hình ảo không phản hồi")
            problem = null; quietUntil = 0
            return s
        } catch (e: Exception) { problem = explain(c, e); throw e }
        finally { if (turnedOn && automatic(c) && wifiDebug(c) && (usbDebug(c) || !ScreenServer.ready)) { turnedOn = false; runCatching { setWifiDebug(c, false) } } }
    }

    /** Khởi động tiến trình màn hình ảo; nó sống tiếp khi mất Wi-Fi nếu Gỡ lỗi USB đang bật, xem [usbDebug]. */
    private fun startServer(c: Context) {
        val port = findPort(c, "_adb-tls-connect._tcp", 8); val apk = c.applicationInfo.sourceDir
        Manager(c).use { m ->
            m.setTimeout(10, TimeUnit.SECONDS)
            if (!m.connect("127.0.0.1", port)) throw IOException("Gỡ lỗi qua Wi-Fi từ chối kết nối")
            fun run(cmd: String) = m.openStream("shell:$cmd").use { s -> s.openInputStream().bufferedReader().readLine() }
            if (!automatic(c)) Log.i("ESPHUD", "cấp quyền tự bật gỡ lỗi: " + run("pm grant ${c.packageName} $GRANT 2>&1 && echo ok"))
            run("CLASSPATH='$apk' setsid nohup app_process / --nice-name=esphud_screen ${VirtualScreenServer::class.java.name} " +
                "${c.packageName} ${android.os.Process.myUid()} ${ScreenServer.port(c)} '$apk' </dev/null >/dev/null 2>&1 & sleep 1; echo ok")
        }
    }

    fun explain(c: Context, e: Exception) = when {
        e is NotPaired -> "Mở app ESP HUD để ghép nối gỡ lỗi Wi-Fi"
        e is io.github.muntashirakon.adb.AdbPairingRequiredException -> { prefs(c).edit().putBoolean("adbPaired", false).apply(); "Mở app ESP HUD để ghép nối lại gỡ lỗi Wi-Fi" }
        automatic(c) -> "Hãy nối Wi-Fi một lần"
        else -> "Hãy nối Wi-Fi và bật Gỡ lỗi qua Wi-Fi"
    }
}
