package espauto.app

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Màn hình ảo cho Google Maps. [AdbShell] chạy lớp này trong tiến trình riêng với quyền shell, nên dùng được API ẩn.
 * Tiến trình sống tới khi tắt máy hoặc app được cập nhật; không cần Wi-Fi nữa nếu Gỡ lỗi USB đang bật.
 * Cờ màn hình ảo và cách tắt tấm nền tham khảo scrcpy (Genymobile, Apache-2.0).
 *
 * Màn hình ảo ngủ theo điện thoại. Vì vậy khi người dùng bấm nút nguồn, service đánh thức máy lại rồi chỉ tắt tấm nền:
 * điện thoại vẫn khóa và tối, còn Google Maps vẫn vẽ. Bấm nút nguồn lần nữa thì tấm nền sáng lại.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
class VirtualScreenServer private constructor(private val appUid: Int) : IVirtualScreen.Stub() {
    companion object {
        /** args: tên gói, uid của app, cổng, đường dẫn apk. */
        @JvmStatic fun main(args: Array<String>) {
            val (pkg, uid, port, apk) = args
            Looper.prepareMainLooper()
            val server = VirtualScreenServer(uid.toInt()).apply { shell } // context hệ thống phải tạo ở luồng chính
            // Kết nối tới cổng này chỉ là lời nhắc trao binder cho app; không nhận lệnh nào qua mạng.
            val socket = try { ServerSocket(port.toInt(), 4, InetAddress.getByName("127.0.0.1")) } catch (e: IOException) { Log.w(TAG, "đã có tiến trình màn hình ảo", e); exitProcess(1) }
            thread(name = "vd-poke") {
                while (true) {
                    runCatching { socket.accept().close() }
                    if (!File(apk).exists()) { server.close(); exitProcess(0) } // app đã cập nhật hoặc gỡ
                    runCatching { server.deliver(pkg) }.onFailure { Log.w(TAG, "không trao được binder", it) }
                }
            }
            Looper.loop()
        }

        private const val TAG = "ESPHUD"
        private const val MAPS = "com.google.android.apps.maps"
        private const val SHELL = "com.android.shell"
        private const val FPS = 30f
        // Hằng số ẩn của DisplayManager.
        private const val SUPPORTS_TOUCH = 1 shl 6
        private const val TRUSTED = 1 shl 10
        private const val OWN_DISPLAY_GROUP = 1 shl 11
        private const val ALWAYS_UNLOCKED = 1 shl 12
        private const val TOUCH_FEEDBACK_DISABLED = 1 shl 13
        private const val OWN_FOCUS = 1 shl 14
        /** Chạm hay đặt chữ trên màn hình ảo không được giành bàn phím của màn hình thật. */
        private const val STEAL_TOP_FOCUS_DISABLED = 1 shl 16
    }

    private val system: Context by lazy {
        val at = Class.forName("android.app.ActivityThread")
        val t = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
        at.getMethod("getSystemContext").invoke(t) as Context
    }
    private val shell: Context by lazy {
        object : ContextWrapper(system) {
            override fun getPackageName() = SHELL
            override fun getOpPackageName() = SHELL
            override fun getApplicationContext(): Context = this
            override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(android.os.Process.myUid()).setPackageName(SHELL).build()
        }
    }
    private val displays: Any by lazy { Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!! }
    /** Có từ Android 15; tham số là boolean hoặc trạng thái màn hình tùy phiên bản. */
    private val panelMethod by lazy { displays.javaClass.methods.firstOrNull { it.name == "requestDisplayPower" && it.parameterTypes.size == 2 } }

    @Volatile private var vd: VirtualDisplay? = null
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var panelOff = false
    private var downTime = 0L
    private val typer = MapsTyper()
    private var black: SurfaceControl? = null
    @Volatile private var owner: IBinder? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (getCallingUid() != appUid) throw SecurityException("chỉ app ESP HUD được gọi")
        return super.onTransact(code, data, reply, flags)
    }

    /** Gọi ScreenProvider của app, kèm binder của tiến trình này. */
    private fun deliver(pkg: String) {
        val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val authority = "$pkg.screen"; val token = Binder(); val user = appUid / 100_000
        val amType = Class.forName("android.app.IActivityManager")
        val holder = amType.getMethod("getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
            .invoke(am, authority, user, token, "esphud") ?: throw IOException("không thấy $authority")
        try {
            val provider = holder.javaClass.getField("provider").get(holder)!!
            val extras = Bundle().apply { putBinder("binder", this@VirtualScreenServer) }
            val calls = Class.forName("android.content.IContentProvider").methods.filter { it.name == "call" }
            val m = calls.firstOrNull { it.parameterTypes.size == 5 && it.parameterTypes[0] != String::class.java }
            if (m != null) m.invoke(provider, shell.attributionSource, authority, "binder", null, extras)
            else calls.first { it.parameterTypes.size == 6 }.invoke(provider, SHELL, null, authority, "binder", null, extras) // Android 11
        } finally {
            runCatching { amType.getMethod("removeContentProviderExternal", String::class.java, IBinder::class.java).invoke(am, authority, token) }
        }
    }

    @Synchronized override fun open(surface: Surface, width: Int, height: Int, dpi: Int, client: IBinder): Int {
        close()
        client.linkToDeath({ if (owner === client) close() }, 0); owner = client
        var flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or SUPPORTS_TOUCH
        if (Build.VERSION.SDK_INT >= 33) flags = flags or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
        if (Build.VERSION.SDK_INT >= 34) flags = flags or OWN_FOCUS or STEAL_TOP_FOCUS_DISABLED
        val dm = DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(shell)
        val d = (if (Build.VERSION.SDK_INT >= 34)
            dm.createVirtualDisplay(android.hardware.display.VirtualDisplayConfig.Builder("esphud", width, height, dpi).setFlags(flags).setSurface(surface).setRequestedRefreshRate(FPS).build())
        else dm.createVirtualDisplay("esphud", width, height, dpi, surface, flags)) ?: throw IllegalStateException("không tạo được màn hình ảo")
        vd = d
        // Không để hết giờ chờ màn hình làm máy ngủ.
        @Suppress("DEPRECATION")
        wake = system.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "esphud:vd").apply { setReferenceCounted(false); acquire() }
        thread(name = "vd-power") { watchPower(d) }
        Log.i(TAG, "màn hình ảo ${d.display.displayId}")
        return d.display.displayId
    }

    /**
     * Máy vừa ngủ: đánh thức lại để màn hình ảo chạy tiếp. Nút nguồn đổi giữa tấm nền tắt và sáng;
     * màn hình khóa tự ngủ (ColorOS: sau 40 giây) thì chỉ được tắt, không được bật sáng.
     */
    private fun watchPower(d: VirtualDisplay) {
        // Máy có thể đang ngủ sẵn lúc bắt đầu; khi đó cũng coi như vừa ngủ.
        var lastPoke = 0L
        while (vd === d) {
            Thread.sleep(200)
            if (panelMethod == null) continue
            // Màn hình ảo đã đóng cũng báo không ON; đừng hiểu nhầm là máy ngủ.
            if (vd !== d) return
            if (!asleep(d)) {
                val now = SystemClock.uptimeMillis()
                if (panelOff && now - lastPoke > 2_000) {
                    lastPoke = now; stayAwake(now)
                    whileOpen(d) { panel(false) } // độ sáng tự động đổi là hệ thống bật lại tấm nền
                }
                continue
            }
            val off = !panelOff || !sleptByButton()
            if (!whileOpen(d) { if (off) cover(true) }) return // phủ trước khi đánh thức để không nháy sáng
            run("input", "keyevent", "WAKEUP")
            for (i in 0 until 20) { if (!asleep(d)) break; Thread.sleep(50) }
            if (!whileOpen(d) { panelOff = off; if (!off) { panel(true); cover(false) } }) return
            // Hệ thống có thể bật lại tấm nền khi chuyển trạng thái xong, nên nhắc lại vài lần.
            if (off) repeat(4) { if (!whileOpen(d) { panel(false) }) return; Thread.sleep(150) }
            Log.i(TAG, "tấm nền ${if (off) "tắt" else "sáng"}")
        }
    }

    /** Chỉ làm khi màn hình ảo còn mở, không xen vào giữa [close]: làm tối sau khi đóng thì không còn ai bật sáng lại. */
    @Synchronized private fun whileOpen(d: VirtualDisplay, body: () -> Unit): Boolean { if (vd !== d) return false; body(); return true }

    /** Báo còn hoạt động để màn hình khóa không cho máy ngủ; không làm sáng tấm nền. */
    private fun stayAwake(now: Long) {
        runCatching {
            PowerManager::class.java.getMethod("userActivity", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(system.getSystemService(PowerManager::class.java), now, 0, 0)
        }.onFailure { Log.w(TAG, "không giữ được máy thức", it) }
    }

    /** Không đọc được lý do thì coi như nút nguồn, để người dùng luôn bật sáng lại được. */
    private fun sleptByButton(): Boolean {
        val reason = run("dumpsys", "power").lineSequence().firstOrNull { "mLastSleepReason=" in it }?.substringAfter('=')?.trim()
        Log.i(TAG, "máy ngủ: $reason")
        return reason == null || reason == "power_button" || reason == "4"
    }

    /** Trạng thái của màn hình ảo, không phải màn hình chính: tắt tấm nền cũng làm màn hình chính báo OFF dù máy vẫn thức. */
    private fun asleep(d: VirtualDisplay) = d.display.state != Display.STATE_ON

    /** Lớp đen trên cùng màn hình chính; hệ thống tự gỡ khi tiến trình này chết. */
    @Synchronized private fun cover(on: Boolean) {
        if (on == (black != null)) return
        runCatching {
            val int = Int::class.javaPrimitiveType; val sc = SurfaceControl::class.java; val tx = SurfaceControl.Transaction()
            if (on) {
                val b = SurfaceControl.Builder().setName("esphud-black")
                b.javaClass.getMethod("setColorLayer").invoke(b)
                val l = b.build()
                tx.javaClass.getMethod("setLayerStack", sc, int).invoke(tx, l, 0)
                tx.javaClass.getMethod("setColor", sc, FloatArray::class.java).invoke(tx, l, floatArrayOf(0f, 0f, 0f))
                tx.setLayer(l, Int.MAX_VALUE).setVisibility(l, true).apply()
                black = l
            } else { val l = black!!; black = null; tx.reparent(l, null).apply(); l.release() }
        }.onFailure { Log.w(TAG, "không đổi được lớp đen", it) }
    }

    private fun panel(on: Boolean) {
        val m = panelMethod ?: return
        val arg: Any = if (m.parameterTypes[1] == Boolean::class.javaPrimitiveType) on else if (on) Display.STATE_ON else Display.STATE_OFF
        runCatching { m.invoke(displays, Display.DEFAULT_DISPLAY, arg) }.onFailure { Log.w(TAG, "không đổi được tấm nền", it) }
    }

    private fun run(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroy()
        return out
    }

    override fun launchMaps(): String? {
        val id = vd?.display?.displayId ?: return "màn hình ảo đã đóng"
        return start(id, "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", "$MAPS/com.google.android.maps.MapsActivity")
    }

    override fun search(query: String, mode: String?): String? {
        val id = vd?.display?.displayId ?: return "màn hình ảo đã đóng"
        val q = Uri.encode(query)
        val uri = when (mode) { null -> "geo:0,0?q=$q"; "d", "l" -> "google.navigation:q=$q&mode=$mode"; else -> return "kiểu dẫn đường không hợp lệ" }
        return start(id, "-a", "android.intent.action.VIEW", "-d", uri, "-p", MAPS)
    }

    override fun typeText(text: String, enter: Boolean): String? {
        val id = vd?.display?.displayId ?: return "màn hình ảo đã đóng"
        val t0 = SystemClock.uptimeMillis()
        val e = try { typer.type(id, text) } catch (t: Throwable) { Log.w(TAG, "không đặt được chữ", t); "không đặt được chữ vào Google Maps" }
        Log.i(TAG, "đặt chữ: ${SystemClock.uptimeMillis() - t0} ms${if (e == null) "" else ", không được"}")
        if (e == null && enter) run("input", "-d", "$id", "keyevent", "ENTER")
        return e
    }

    private fun start(id: Int, vararg intent: String) =
        run("am", "start", "--display", "$id", *intent).lineSequence().firstOrNull { it.startsWith("Error") }

    override fun touch(action: Int, x: Float, y: Float) {
        val id = vd?.display?.displayId ?: return
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val e = MotionEvent.obtain(downTime, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        try {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(e, id)
            val im = Class.forName(if (Build.VERSION.SDK_INT >= 34) "android.hardware.input.InputManagerGlobal" else "android.hardware.input.InputManager")
            im.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType).invoke(im.getMethod("getInstance").invoke(null), e, 0)
        } catch (t: ReflectiveOperationException) { Log.w(TAG, "không gửi được thao tác chạm", t) } finally { e.recycle() }
    }

    @Synchronized override fun close() {
        val d = vd ?: return
        vd = null; owner = null
        if (panelOff) { panel(true); panelOff = false }
        cover(false)
        runCatching { typer.close() }
        runCatching { d.release() }
        runCatching { wake?.release() }; wake = null
    }
}
