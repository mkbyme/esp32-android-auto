package espauto.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import espauto.core.AaListener
import espauto.core.AaSession
import espauto.core.NavInfo
import espauto.core.ScreenSize
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Giữ hai kết nối: Bluetooth tới ESP32 và nguồn hình. Nguồn hình là phiên Android Auto tới Headunit Server trên máy này,
 * hoặc Google Maps trên màn hình ảo. Nguồn chỉ được mở khi ESP32 đã nối, để không tốn pin khi không dùng.
 */
class HudService : Service() {
    companion object {
        private const val TAG = "ESPHUD"
        private const val MIN_FRAME_MS = 120L
        private const val MAPS_AWAY = "Mở app ESP HUD, chọn Đưa Maps lên"
        @Volatile var status = "Chưa chạy"; private set
        @Volatile var stats = ""; private set
        @Volatile var preview: Bitmap? = null; private set
        @Volatile var running = false; private set
        /** ESP32 đang nối. */
        @Volatile var linked = false; private set
        /** Nguồn hình: Google Maps trên màn hình ảo thay cho Android Auto. Đổi khi đang dừng. */
        fun virtualScreen(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getBoolean("virtual", false)
        fun setVirtualScreen(c: Context, on: Boolean) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putBoolean("virtual", on).apply()
        /** Cỡ màn hình gắn với ESP32. Đổi khi đang dừng. */
        fun screenSize(c: Context) = ScreenSize.parse(c.getSharedPreferences("hud", MODE_PRIVATE).getString("screen", null)) ?: ScreenSize.DEFAULT
        fun setScreenSize(c: Context, s: ScreenSize) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putString("screen", s.toString()).apply()
        /** Màn hình ảo phủ hết màn tròn, góc bị cắt; false thì thu nhỏ để thấy đủ chỉ dẫn. */
        fun fullFrame(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getBoolean("full", false)
        fun setFullFrame(c: Context, on: Boolean) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putBoolean("full", on).apply()
        /** Màn hình ảo đang chạy, để MainActivity điều khiển. */
        @Volatile var screen: VirtualDisplaySource? = null; private set
        /** Chế độ mũi tên lớn, dùng khi Android Auto không hiện bản đồ (tuyến xe máy). */
        fun arrowMode(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getBoolean("arrow", false)
        fun setArrowMode(c: Context, on: Boolean) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putBoolean("arrow", on).apply()
        /** Chu kỳ làm mới của chế độ mũi tên, mili giây. */
        val INTERVALS = intArrayOf(500, 1000, 2000, 5000)
        fun interval(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getInt("interval", 1000)
        fun setInterval(c: Context, ms: Int) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putInt("interval", ms).apply()
        /** Chất lượng JPEG gửi sang ESP32. */
        val QUALITY = 30..95
        fun quality(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getInt("quality", 72).coerceIn(QUALITY)
        fun setQuality(c: Context, q: Int) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putInt("quality", q.coerceIn(QUALITY)).apply()
        fun start(c: Context, demo: Boolean = false) = c.startForegroundService(Intent(c, HudService::class.java).putExtra("demo", demo))
        fun stop(c: Context) = c.stopService(Intent(c, HudService::class.java))
    }

    @Volatile private var alive = false
    @Volatile private var session: AaSession? = null
    @Volatile private var link: BtLink? = null
    @Volatile private var nav = NavInfo()
    @Volatile private var decoder: MapDecoder? = null
    private var virtual = false
    private var size = ScreenSize.DEFAULT
    /** Có hình bản đồ thuộc phiên hiện tại; false thì phải gửi màn hình trạng thái, không giữ hình cũ. */
    @Volatile private var mapReady = false
    @Volatile private var aaConnected = false
    @Volatile private var sourceStatus = "Đang kết nối Android Auto"
    @Volatile private var demo = false
    private val dirty = Semaphore(0)
    @Volatile private var located = false
    private val speed by lazy { SpeedSource(this) { dirty.release() } }
    private lateinit var wake: PowerManager.WakeLock

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (alive && !located) foreground()  // vừa được cấp quyền vị trí
        i?.let { demo = it.getBooleanExtra("demo", false) }
        if (alive) return START_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("hud", "Đang chạy", NotificationManager.IMPORTANCE_LOW))
        try {
            foreground()
        } catch (e: SecurityException) {
            status = "Thiếu quyền Bluetooth"; stopSelf(); return START_NOT_STICKY
        }
        alive = true; running = true
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "esphud:run")
        virtual = virtualScreen(this); size = screenSize(this)
        thread(name = "bt") { btLoop() }
        if (virtual) thread(name = "vd") { screenLoop() } else thread(name = "aa") { aaLoop() }
        return START_STICKY
    }

    /** Thêm loại "vị trí" khi được phép, để GPS vẫn chạy lúc tắt màn hình. */
    private fun foreground() {
        val n = notification(if (alive) status else "Đang khởi động")
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (SpeedSource.allowed(this)) try {
            startForeground(1, n, base or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION); located = true; return
        } catch (e: SecurityException) { Log.w(TAG, "chưa dùng được vị trí khi chạy nền", e) }
        startForeground(1, n, base)
    }

    private fun notification(s: String): Notification =
        Notification.Builder(this, "hud").setSmallIcon(R.drawable.ic_hud).setContentTitle("ESP HUD").setContentText(s).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).apply {
                if (virtualScreen(this@HudService)) addAction(Notification.Action.Builder(null, "Làm tối màn hình",
                    PendingIntent.getActivity(this@HudService, 1, Intent(this@HudService, DarkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)).build())
            }.build()

    private fun setStatus(s: String) {
        if (s == status) return
        status = s; Log.i(TAG, s)
        if (alive) getSystemService(NotificationManager::class.java).notify(1, notification(s))
    }

    private fun pause(ms: Long) { val end = SystemClock.elapsedRealtime() + ms; while (alive && SystemClock.elapsedRealtime() < end) Thread.sleep(100) }

    // ---- Bluetooth ----

    private fun btLoop() {
        val r = HudRenderer(size); val px = IntArray(size.width * size.height)
        while (alive) {
            try {
                val d = BtLink.findDevice(this)
                if (d == null) { setStatus("Chưa ghép nối \"${BtLink.DEVICE_NAME}\" trong cài đặt Bluetooth"); pause(3000); continue }
                setStatus("Đang nối ESP32…")
                BtLink.connect(d).use { l ->
                    link = l; linked = true; wake.acquire(); setStatus("Đã nối ESP32")
                    pump(l, r, px)
                }
            } catch (e: IOException) {
                setStatus("ESP32: ${e.message}")
            } catch (e: SecurityException) {
                setStatus("Thiếu quyền Bluetooth")
            } finally {
                link = null; linked = false; speed.set(false); if (wake.isHeld) wake.release()
            }
            pause(4000)
        }
    }

    private fun pump(l: BtLink, r: HudRenderer, px: IntArray) {
        var lastSend = 0L; var lastKey = ""; var statT = SystemClock.elapsedRealtime(); var statA = 0; var statB = 0L; var dumpT = 0L
        var timeT = 0L; var aliveT = 0L; var creditFail = 0; var wasArrow = arrowMode(this) && !virtual
        while (alive && l.alive) {
            val changed = dirty.tryAcquire(if (wasArrow) 100 else 300, TimeUnit.MILLISECONDS); dirty.drainPermits()
            // Giới hạn tốc độ để bớt nóng và tốn pin; luôn gửi khung mới nhất.
            val early = MIN_FRAME_MS - (SystemClock.elapsedRealtime() - lastSend)
            if (changed && early > 0) Thread.sleep(early)
            val dec = decoder; val arrow = arrowMode(this) && !virtual; val src: FrameSource? = if (virtual) screen else dec
            if (arrow != wasArrow) { wasArrow = arrow; mapReady = false }
            dec?.wantFrames = !arrow; speed.set(arrow && located)
            val kmh = if (demo) (SystemClock.elapsedRealtime() / 1000 % 60).toInt() else speed.kmh()
            val nv = if (demo) demoNav() else nav
            var live = mapReady && !arrow && src != null
            if (live && virtual) { // hình một màu: Maps đã rời màn hình ảo, không gửi khung trống
                src!!.copyLatest(px)
                if (screen?.asleep == true) { live = false; sourceStatus = "Màn hình điện thoại đã tắt" }
                else if (screen?.blank == true) { live = false; sourceStatus = MAPS_AWAY }
            }
            val minute = System.currentTimeMillis() / 60_000
            val quality = quality(this)
            val key = "$minute $quality " + when {
                live -> "map"
                arrow && aaConnected -> "$nv $kmh"
                else -> sourceStatus
            }
            val now = SystemClock.elapsedRealtime()
            if (timeT == 0L || now - timeT > 60_000) { timeT = now; l.sendTime() }
            if ((changed && live) || key != lastKey || now - lastSend >= (if (arrow) interval(this) else 5000)) {
                if (!l.awaitCredit(3000)) { if (++creditFail >= 3) throw IOException("ESP32 không phản hồi"); continue }
                creditFail = 0
                if (live) { src!!.copyLatest(px); r.map(px, nv) }
                else if (arrow && aaConnected) r.arrowOnly(nv, kmh)
                else r.status("ESP HUD", sourceStatus)
                val jpeg = r.jpeg(quality)
                if (jpeg == null) { Log.w(TAG, "ảnh quá lớn, bỏ khung"); l.returnCredit(); lastKey = key; lastSend = now; continue }
                l.sendJpeg(jpeg)
                lastKey = key; lastSend = now
                preview = r.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (BuildConfig.DEBUG && now - dumpT > 2000) { dumpT = now; File(filesDir, "last.jpg").writeBytes(jpeg) }
            } else if (now - aliveT > 500) { aliveT = now; l.keepAlive() }
            if (now - statT >= 5000) {
                val dt = (now - statT) / 1000.0
                stats = "%.1f hình/giây, %.1f kB/s, lỗi %d".format((l.acked - statA) / dt, (l.sentBytes - statB) / 1024 / dt, l.rejected)
                Log.i(TAG, stats); statT = now; statA = l.acked; statB = l.sentBytes
            }
        }
        if (alive) throw IOException("Mất kết nối, đang thử lại")
    }

    private fun demoNav(): NavInfo {
        val k = (SystemClock.elapsedRealtime() / 4000 % 6).toInt()
        val m = intArrayOf(7, 8, 36, 32, 11, 39)[k]
        val road = arrayOf("Đường Nguyễn Trãi", "Phố Trần Duy Hưng", "Đại lộ Thăng Long kéo dài rất xa", "Vòng xuyến Mỹ Đình", "Quay đầu", "Điểm đến")[k]
        return NavInfo(true, m, road, 250, arrayOf("250", "1,2", "12", "80", "400", "30")[k], if (k in 1..2) 2 else 1, "10:42", "5,2", 2, 840)
    }

    // ---- Android Auto ----

    private fun aaLoop() {
        while (alive) {
            if (link == null) { pause(500); continue }
            var wait = 5000L
            val started = SystemClock.elapsedRealtime()
            sourceStatus = "Đang kết nối Android Auto"; dirty.release()
            val dec = MapDecoder(size) { mapReady = session != null; dirty.release() }
            val s = AaSession(object : AaListener {
                override fun log(s: String) { Log.i(TAG, "AA: $s") }
                override fun onMapVideo(data: ByteArray, offset: Int, config: Boolean) = dec.feed(data, offset, config)
                override fun onNav(nav: NavInfo) { this@HudService.nav = nav; dirty.release() }
                override fun onConnected() { aaConnected = true; sourceStatus = "Đang chờ bản đồ" }
            }, size, night = { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES })
            decoder = dec; session = s
            // Người dùng tắt ESP32 thì đóng phiên Android Auto.
            thread(name = "aa-watch", isDaemon = true) {
                var gone = 0
                while (session === s) { Thread.sleep(1000); gone = if (link == null) gone + 1 else 0; if (gone > 20 || !alive) { s.close(); break } }
            }
            try {
                s.run("127.0.0.1")
            } catch (e: ConnectException) {
                sourceStatus = "Hãy bật Headunit Server trong Android Auto"; wait = 5000
            } catch (e: SocketTimeoutException) {
                // Server nhận kết nối rồi im: thử lại dồn dập chỉ làm nó kẹt thêm.
                if (SystemClock.elapsedRealtime() - started < 15000) { sourceStatus = "Headunit Server bị kẹt, hãy tắt rồi bật lại"; wait = 30000 }
                else sourceStatus = "Mất kết nối Android Auto"
            } catch (e: Exception) {
                Log.w(TAG, "phiên AA kết thúc", e); sourceStatus = "Mất kết nối Android Auto"
            } finally {
                session = null; aaConnected = false; mapReady = false; nav = NavInfo(); decoder = null; dec.close(); dirty.release()
            }
            pause(wait)
        }
    }

    // ---- Màn hình ảo ----

    private fun screenLoop() {
        while (alive) {
            // Khởi động ngay cả khi chưa nối ESP32: lúc nối được thì có thể đã ra khỏi vùng Wi-Fi.
            if (!ScreenServer.ready) { sourceStatus = "Đang khởi động màn hình ảo"; dirty.release() }
            val remote = try { AdbShell.ensureServer(this) }
                catch (e: Exception) { Log.w(TAG, "không khởi động được màn hình ảo", e); sourceStatus = AdbShell.explain(this, e); null }
            if (remote == null) { dirty.release(); pause(5000); continue }
            if (link == null) { pause(500); continue }
            sourceStatus = "Đang mở Google Maps"; dirty.release()
            var s: VirtualDisplaySource? = null
            val v = VirtualDisplaySource(this, remote, size) { mapReady = s != null && screen === s; dirty.release() }
            s = v; screen = v
            // Người dùng tắt ESP32 thì đóng màn hình ảo.
            thread(name = "vd-watch", isDaemon = true) {
                var gone = 0
                while (screen === v) { Thread.sleep(1000); gone = if (link == null) gone + 1 else 0; if (gone > 20 || !alive) { v.close(); break } }
            }
            try {
                v.run { sourceStatus = "Đang chờ Google Maps" }
                sourceStatus = "Màn hình ảo đã đóng, đang mở lại"
            } catch (e: Exception) {
                Log.w(TAG, "màn hình ảo lỗi", e); sourceStatus = e.message ?: "Không mở được màn hình ảo"
            } finally {
                screen = null; mapReady = false; v.close(); dirty.release()
            }
            pause(4000)
        }
    }

    override fun onDestroy() {
        alive = false; running = false; linked = false; speed.set(false)
        thread { session?.close(); screen?.close(); link?.close() }
        status = "Đã dừng"; stats = ""; preview = null
        super.onDestroy()
    }
}
