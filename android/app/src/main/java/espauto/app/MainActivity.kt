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
import android.widget.*

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var image: ImageView
    private lateinit var toggle: Button
    private lateinit var battery: Button
    private lateinit var mode: Button
    private lateinit var rate: Button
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
        mode = button("") { HudService.setArrowMode(this, !HudService.arrowMode(this)); refresh() }
        rate = button("") { chooseInterval() }
        button("1. Ghép nối \"${BtLink.DEVICE_NAME}\" (cài đặt Bluetooth)") { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        button("2. Mở Android Auto để bật Headunit Server") { openAndroidAuto() }
        battery = button("3. Cho phép chạy nền không giới hạn pin") { askBattery() }
        applyMode(intent)
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(box) })
        if (intent.getBooleanExtra("start", false)) begin()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; applyMode(i); if (i.getBooleanExtra("start", false)) begin() }

    private fun applyMode(i: Intent) { if (i.hasExtra("arrow")) HudService.setArrowMode(this, i.getBooleanExtra("arrow", false)) }

    private fun missing(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION) // tốc độ
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private fun begin() { val m = missing(); if (m.isNotEmpty()) requestPermissions(m, 1) else HudService.start(this, intent.getBooleanExtra("demo", false)) }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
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
        image.setImageBitmap(HudService.preview)
        battery.isEnabled = !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
