package espauto.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var image: ImageView
    private lateinit var toggle: Button
    private lateinit var battery: Button
    private lateinit var mode: Button
    private lateinit var rate: Button
    private lateinit var source: Button
    private lateinit var frame: Button
    private lateinit var maps: Button
    private lateinit var dark: Button
    private lateinit var pairing: Button
    private lateinit var auto: Button
    private val touches = Executors.newSingleThreadExecutor()
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 500) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(pad, pad * 3, pad, pad); setBackgroundColor(Color.BLACK) }
        fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f() }; box.addView(this, LinearLayout.LayoutParams(-1, -2)) }
        image = ImageView(this).also { box.addView(it, LinearLayout.LayoutParams(pad * 12, pad * 12)) }
        status = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, pad, 0, pad) }.also { box.addView(it) }
        toggle = button("") { if (HudService.running) HudService.stop(this) else begin() }
        source = button("") { HudService.setVirtualScreen(this, !HudService.virtualScreen(this)); refresh() }
        mode = button("") { HudService.setArrowMode(this, !HudService.arrowMode(this)); refresh() }
        rate = button("") { chooseInterval() }
        frame = button("") { HudService.setFullFrame(this, !HudService.fullFrame(this)); refresh() }
        maps = button("Đưa Google Maps lên màn tròn") { HudService.screen?.let { s -> thread { s.launchMaps() } } }
        dark = button("Làm tối màn hình (chạm đúp để sáng lại)") { startActivity(Intent(this, DarkActivity::class.java)) }
        button("1. Ghép nối \"${BtLink.DEVICE_NAME}\" (cài đặt Bluetooth)") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        pairing = button("2. Ghép nối gỡ lỗi Wi-Fi (một lần)") { pair() }
        auto = button("2. Mở Android Auto để bật Headunit Server") { openAndroidAuto() }
        battery = button("3. Cho phép chạy nền không giới hạn pin") { askBattery() }
        image.setOnTouchListener { v, e -> touchMaps(v, e) }
        applyMode(intent)
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(box) })
        if (intent.getBooleanExtra("start", false)) begin()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; applyMode(i); if (i.getBooleanExtra("start", false)) begin() }

    private fun applyMode(i: Intent) {
        if (i.hasExtra("virtual") && !HudService.running) HudService.setVirtualScreen(this, i.getBooleanExtra("virtual", false))
        if (i.hasExtra("arrow")) HudService.setArrowMode(this, i.getBooleanExtra("arrow", false))
    }

    private fun missing(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION) // tốc độ
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private fun begin() {
        val m = missing(); if (m.isNotEmpty()) requestPermissions(m, 1) else HudService.start(this, intent.getBooleanExtra("demo", false))
    }

    /** Mã ghép nối mất hiệu lực khi rời màn hình Cài đặt, nên nhập mã ngay trong thông báo. */
    private fun pair() {
        if (Build.VERSION.SDK_INT < 30) { Toast.makeText(this, "Cần Android 11 trở lên", Toast.LENGTH_LONG).show(); return }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2); return }
        PairReceiver.show(this, PairReceiver.HINT)
        Toast.makeText(this, "Gỡ lỗi qua Wi-Fi → Ghép nối thiết bị bằng mã, rồi kéo thông báo ESP HUD xuống để nhập mã", Toast.LENGTH_LONG).show()
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
    }

    /** Chạm lên ảnh xem trước thành chạm trên màn hình ảo. */
    @SuppressLint("ClickableViewAccessibility")
    private fun touchMaps(v: View, e: MotionEvent): Boolean {
        val s = HudService.screen ?: return false
        val a = e.actionMasked
        if (a !in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) return true
        val r = VirtualDisplaySource.area(HudService.fullFrame(this)); val k = VirtualDisplaySource.SCREEN / r.width().toFloat()
        val x = (e.x / v.width * MapDecoder.SIZE - r.left) * k; val y = (e.y / v.height * MapDecoder.SIZE - r.top) * k
        val range = 0f..VirtualDisplaySource.SCREEN - 1f
        if (a == MotionEvent.ACTION_DOWN) { if (x !in range || y !in range) return false; v.parent.requestDisallowInterceptTouchEvent(true) }
        touches.execute { s.touch(a, x.coerceIn(range), y.coerceIn(range)) }
        return true
    }

    override fun onDestroy() { touches.shutdown(); super.onDestroy() }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (c == 2) { if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) pair(); return }
        if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
            HudService.start(this, intent.getBooleanExtra("demo", false))
        else Toast.makeText(this, "Cần quyền Thiết bị ở gần để nối ESP32", Toast.LENGTH_LONG).show()
    }

    private fun label(ms: Int) = (if (ms % 1000 == 0) "${ms / 1000}" else "0,5") + " giây"

    private fun chooseInterval() {
        val v = HudService.INTERVALS
        android.app.AlertDialog.Builder(this).setTitle("Cập nhật mũi tên mỗi")
            .setSingleChoiceItems(v.map { label(it) }.toTypedArray(), v.indexOf(HudService.interval(this))) { d, i -> HudService.setInterval(this, v[i]); d.dismiss(); refresh() }
            .show()
    }

    private fun openAndroidAuto() {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.google.android.projection.gearhead"))
        runCatching { startActivity(i) }
        Toast.makeText(this, "Cài đặt bổ sung trong ứng dụng → ⋮ → Start head unit server", Toast.LENGTH_LONG).show()
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() = startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private fun refresh() {
        toggle.text = if (HudService.running) "Dừng" else "Bắt đầu"
        status.text = listOf(HudService.status, HudService.stats).filter { it.isNotEmpty() }.joinToString("\n")
        mode.text = if (HudService.arrowMode(this)) "Chế độ: Mũi tên lớn (xe máy)" else "Chế độ: Bản đồ (ô tô)"
        rate.text = "Cập nhật mũi tên: ${label(HudService.interval(this))}"
        val vd = HudService.virtualScreen(this); val on = HudService.screen != null
        fun show(v: View, yes: Boolean) { v.visibility = if (yes) View.VISIBLE else View.GONE }
        source.text = if (vd) "Nguồn hình: Google Maps trên màn hình ảo" else "Nguồn hình: Android Auto"
        source.isEnabled = !HudService.running
        frame.text = if (HudService.fullFrame(this)) "Khung: Tràn màn tròn" else "Khung: Vừa màn tròn"
        for (b in listOf(mode, rate, auto)) show(b, !vd)
        for (b in listOf(frame, pairing)) show(b, vd)
        show(maps, vd && on); show(dark, vd && on)
        image.setImageBitmap(HudService.preview)
        battery.isEnabled = !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
