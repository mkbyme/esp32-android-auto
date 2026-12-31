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
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Giữ hai kết nối: Bluetooth tới ESP32 và phiên Android Auto tới Headunit Server trên máy này.
 * Android Auto chỉ được nối khi ESP32 đã nối, để không tốn pin khi không dùng.
 */
class HudService : Service() {
    companion object {
        private const val TAG = "ESPHUD"
        private const val MIN_FRAME_MS = 120L
        @Volatile var status = "Chưa chạy"; private set
        @Volatile var stats = ""; private set
        @Volatile var preview: Bitmap? = null; private set
        @Volatile var running = false; private set
        /** Chế độ mũi tên lớn, dùng khi Android Auto không hiện bản đồ (tuyến xe máy). */
        fun arrowMode(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getBoolean("arrow", false)
        fun setArrowMode(c: Context, on: Boolean) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putBoolean("arrow", on).apply()
        /** Chu kỳ làm mới của chế độ mũi tên, mili giây. */
        val INTERVALS = intArrayOf(500, 1000, 2000, 5000)
        fun interval(c: Context) = c.getSharedPreferences("hud", MODE_PRIVATE).getInt("interval", 1000)
        fun setInterval(c: Context, ms: Int) = c.getSharedPreferences("hud", MODE_PRIVATE).edit().putInt("interval", ms).apply()
        fun start(c: Context, demo: Boolean = false) = c.startForegroundService(Intent(c, HudService::class.java).putExtra("demo", demo))
        fun stop(c: Context) = c.stopService(Intent(c, HudService::class.java))
    }

    @Volatile private var alive = false
    @Volatile private var session: AaSession? = null
    @Volatile private var link: BtLink? = null
    @Volatile private var nav = NavInfo()
    @Volatile private var decoder: MapDecoder? = null
    /** Có hình bản đồ thuộc phiên hiện tại; false thì phải gửi màn hình trạng thái, không giữ hình cũ. */
    @Volatile private var mapReady = false
    @Volatile private var aaConnected = false
    @Volatile private var aaStatus = "Đang kết nối Android Auto"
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
        thread(name = "bt") { btLoop() }
        thread(name = "aa") { aaLoop() }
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
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

    private fun setStatus(s: String) {
        if (s == status) return
        status = s; Log.i(TAG, s)
        if (alive) getSystemService(NotificationManager::class.java).notify(1, notification(s))
    }

    private fun pause(ms: Long) { val end = SystemClock.elapsedRealtime() + ms; while (alive && SystemClock.elapsedRealtime() < end) Thread.sleep(100) }

    // ---- Bluetooth ----

    private fun btLoop() {
        val r = HudRenderer(); val px = IntArray(MapDecoder.SIZE * MapDecoder.SIZE)
        while (alive) {
            try {
                val d = BtLink.findDevice(this)
                if (d == null) { setStatus("Chưa ghép nối \"${BtLink.DEVICE_NAME}\" trong cài đặt Bluetooth"); pause(3000); continue }
                setStatus("Đang nối ESP32…")
                BtLink.connect(d).use { l ->
                    link = l; wake.acquire(); setStatus("Đã nối ESP32")
                    pump(l, r, px)
                }
            } catch (e: IOException) {
                setStatus("ESP32: ${e.message}")
            } catch (e: SecurityException) {
                setStatus("Thiếu quyền Bluetooth")
            } finally {
                link = null; speed.set(false); if (wake.isHeld) wake.release()
            }
            pause(4000)
        }
    }

    private fun pump(l: BtLink, r: HudRenderer, px: IntArray) {
        var lastSend = 0L; var lastKey = ""; var statT = SystemClock.elapsedRealtime(); var statA = 0; var statB = 0L; var dumpT = 0L
        var timeT = 0L; var aliveT = 0L; var creditFail = 0; var wasArrow = arrowMode(this)
        while (alive && l.alive) {
            val changed = dirty.tryAcquire(if (wasArrow) 100 else 300, TimeUnit.MILLISECONDS); dirty.drainPermits()
            // Giới hạn tốc độ để bớt nóng và tốn pin; luôn gửi khung mới nhất.
            val early = MIN_FRAME_MS - (SystemClock.elapsedRealtime() - lastSend)
            if (changed && early > 0) Thread.sleep(early)
            val dec = decoder; val arrow = arrowMode(this)
            if (arrow != wasArrow) { wasArrow = arrow; mapReady = false }
            dec?.wantFrames = !arrow; speed.set(arrow && located)
            val kmh = if (demo) (SystemClock.elapsedRealtime() / 1000 % 60).toInt() else speed.kmh()
            val nv = if (demo) demoNav() else nav
            val live = mapReady && !arrow
            val minute = System.currentTimeMillis() / 60_000
            val key = "$minute " + when {
                live -> "map"
                arrow && aaConnected -> "$nv $kmh"
                else -> aaStatus
            }
            val now = SystemClock.elapsedRealtime()
            if (timeT == 0L || now - timeT > 60_000) { timeT = now; l.sendTime() }
            if ((changed && live) || key != lastKey || now - lastSend >= (if (arrow) interval(this) else 5000)) {
                if (!l.awaitCredit(3000)) { if (++creditFail >= 3) throw IOException("ESP32 không phản hồi"); continue }
                creditFail = 0
                if (live && dec != null) { dec.copyLatest(px); r.map(px, nv) }
                else if (arrow && aaConnected) r.arrowOnly(nv, kmh)
                else r.status("ESP HUD", aaStatus)
                l.sendJpeg(r.jpeg())
                lastKey = key; lastSend = now
                preview = r.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (BuildConfig.DEBUG && now - dumpT > 2000) { dumpT = now; File(filesDir, "last.jpg").writeBytes(r.jpeg()) }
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
            aaStatus = "Đang kết nối Android Auto"; dirty.release()
            val dec = MapDecoder { mapReady = session != null; dirty.release() }
            val s = AaSession(object : AaListener {
                override fun log(s: String) { Log.i(TAG, "AA: $s") }
                override fun onMapVideo(data: ByteArray, offset: Int, config: Boolean) = dec.feed(data, offset, config)
                override fun onNav(nav: NavInfo) { this@HudService.nav = nav; dirty.release() }
                override fun onConnected() { aaConnected = true; aaStatus = "Đang chờ bản đồ" }
            }, night = { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES })
            decoder = dec; session = s
            // Người dùng tắt ESP32 thì đóng phiên Android Auto.
            thread(name = "aa-watch", isDaemon = true) {
                var gone = 0
                while (session === s) { Thread.sleep(1000); gone = if (link == null) gone + 1 else 0; if (gone > 20 || !alive) { s.close(); break } }
            }
            try {
                s.run("127.0.0.1")
            } catch (e: ConnectException) {
                aaStatus = "Hãy bật Headunit Server trong Android Auto"; wait = 5000
            } catch (e: SocketTimeoutException) {
                // Server nhận kết nối rồi im: thử lại dồn dập chỉ làm nó kẹt thêm.
                if (SystemClock.elapsedRealtime() - started < 15000) { aaStatus = "Headunit Server bị kẹt, hãy tắt rồi bật lại"; wait = 30000 }
                else aaStatus = "Mất kết nối Android Auto"
            } catch (e: Exception) {
                Log.w(TAG, "phiên AA kết thúc", e); aaStatus = "Mất kết nối Android Auto"
            } finally {
                session = null; aaConnected = false; mapReady = false; nav = NavInfo(); decoder = null; dec.close(); dirty.release()
            }
            pause(wait)
        }
    }

    override fun onDestroy() {
        alive = false; running = false; speed.set(false)
        thread { session?.close(); link?.close() }
        status = "Đã dừng"; stats = ""; preview = null
        super.onDestroy()
    }
}
