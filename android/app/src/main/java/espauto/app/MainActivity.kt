package espauto.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.shape.ShapeAppearanceModel
import espauto.app.databinding.ActivityMainBinding
import espauto.app.databinding.ItemSetupBinding
import espauto.app.databinding.SheetSettingsBinding
import espauto.core.ScreenSize
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private var sheet: SheetSettingsBinding? = null
    private var dialog: BottomSheetDialog? = null
    private var shown: Bitmap? = null
    /** Trạng thái đang vẽ trên nút Bắt đầu/Dừng; null là chưa vẽ. */
    private var drawnRunning: Boolean? = null
    /** Cỡ màn đang dùng cho khung xem trước. */
    private var drawnSize: ScreenSize? = null
    /** Bảng cài đặt đang ở mục Tùy chỉnh. */
    private var custom = false
    private val touches = Executors.newSingleThreadExecutor()
    private val typer = Executors.newSingleThreadExecutor()
    private val checker = Executors.newSingleThreadExecutor()
    @Volatile private var checking = false
    @Volatile private var nextCheck = 0L
    private val typing = Any()
    /** Chữ mới nhất trong ô địa điểm. */
    @Volatile private var latest = ""
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 500) } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        super.onCreate(b)
        ui = ActivityMainBinding.inflate(layoutInflater); setContentView(ui.root)
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { v, w ->
            val i = w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            ui.toggle.isVisible = !w.isVisible(WindowInsetsCompat.Type.ime()) // nhường chỗ khi đang gõ
            WindowInsetsCompat.CONSUMED
        }
        applyMode(intent)
        ui.bar.setOnMenuItemClickListener { openSettings(); true }
        ui.setup.setOnClickListener { openSettings() }
        ui.update.setOnClickListener { openDownload() }
        ui.toggle.setOnClickListener { if (HudService.running) HudService.stop(this) else begin() }
        ui.source.onPick { HudService.setVirtualScreen(this, it == R.id.sourceVirtual); nextCheck = 0 }
        ui.mode.onPick { HudService.setArrowMode(this, it == R.id.modeArrow) }
        ui.maps.setOnClickListener { HudService.screen?.let { s -> thread { s.launchMaps() } } }
        ui.dark.setOnClickListener { startActivity(Intent(this, DarkActivity::class.java)) }
        ui.image.setOnTouchListener { v, e -> touchMaps(v, e) }
        setupSearch()
        // Chữ lớn thì không đủ chỗ cho biểu tượng nằm cạnh chữ.
        if (resources.configuration.fontScale > 1.15f) for (q in listOf(ui.go, ui.goBike, ui.goCar, ui.maps, ui.dark)) (q as MaterialButton).icon = null
        if (intent.getBooleanExtra("start", false)) begin()
    }

    /** Chỉ báo khi người dùng chọn nút khác; refresh() gọi [pick] nên không được ghi ngược lại cài đặt. */
    private fun MaterialButtonToggleGroup.onPick(f: (Int) -> Unit) = children.forEach { b -> b.setOnClickListener { f(b.id); refresh() } }
    private fun MaterialButtonToggleGroup.pick(id: Int) { if (checkedButtonId != id) check(id) }
    private fun TextView.show(s: String) { if (text.toString() != s) text = s }

    private fun openSettings() {
        if (dialog != null) return
        val s = SheetSettingsBinding.inflate(layoutInflater)
        fun ItemSetupBinding.fill(i: Int, t: Int, n: Int, f: () -> Unit) { icon.setImageResource(i); title.setText(t); note.setText(n); root.setOnClickListener { f() } }
        s.bluetooth.fill(R.drawable.ic_bluetooth, R.string.bt_title, R.string.bt_note) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        s.wifi.fill(R.drawable.ic_wifi, R.string.wifi_title, R.string.wifi_note) { pair() }
        s.usb.fill(R.drawable.ic_usb, R.string.usb_title, R.string.usb_note) { runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } }
        s.auto.fill(R.drawable.ic_car, R.string.aa_title, R.string.aa_note) { openAndroidAuto() }
        s.battery.fill(R.drawable.ic_battery, R.string.battery_title, R.string.battery_note) { askBattery() }
        s.version.icon.setImageResource(R.drawable.ic_update); s.version.title.text = getString(R.string.version, BuildConfig.VERSION_NAME)
        s.version.root.setOnClickListener { if (Updates.state == Updates.State.NEW) openDownload() else { Updates.check(); refresh() } }
        s.interval.onPick { id -> HudService.setInterval(this, INTERVAL_IDS.first { it.first == id }.second) }
        s.frame.onPick { HudService.setFullFrame(this, it == R.id.frameFull) }
        s.quality.value = HudService.quality(this).toFloat(); s.qualityValue.text = "${HudService.quality(this)}"
        s.quality.addOnChangeListener { _, v, user -> if (user) { HudService.setQuality(this, v.toInt()); s.qualityValue.text = "${v.toInt()}" } }
        setupScreen(s)
        sheet = s
        dialog = BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.skipCollapsed = true; behavior.state = BottomSheetBehavior.STATE_EXPANDED
            setOnDismissListener { sheet = null; dialog = null }
        }
        refresh(); dialog?.show()
    }

    private fun label(z: ScreenSize, note: String) = "${z.width} x ${z.height} ($note)"

    /** Chọn cỡ màn ESP32: cỡ có sẵn kèm hướng, hoặc tự nhập. Chỉ lưu khi hợp lệ. */
    private fun setupScreen(s: SheetSettingsBinding) {
        val now = HudService.screenSize(this); val presets = ScreenSize.PRESETS
        fun find(z: ScreenSize) = presets.firstOrNull { it.first == z || it.first.turned == z }
        fun fields(z: ScreenSize) { s.width.setText("${z.width}"); s.height.setText("${z.height}"); s.shape.check(if (z.round) R.id.shapeRound else R.id.shapeRect) }
        fun saveCustom() {
            if (!custom || HudService.running) return
            val w = s.width.text.toString().toIntOrNull() ?: 0; val h = s.height.text.toString().toIntOrNull() ?: 0; val round = s.shape.checkedButtonId == R.id.shapeRound
            val range = getString(R.string.screen_range, ScreenSize.SIDE.first, ScreenSize.SIDE.last)
            s.widthBox.error = if (w in ScreenSize.SIDE) null else range
            s.heightBox.error = if (h !in ScreenSize.SIDE) range else if (round && w != h) getString(R.string.screen_unequal) else null
            if (s.widthBox.error == null && s.heightBox.error == null) HudService.setScreenSize(this, ScreenSize(w, h, round))
        }
        val names = presets.map { label(it.first, it.second) } + getString(R.string.screen_custom)
        custom = find(now) == null
        fields(now)
        s.screen.setSimpleItems(names.toTypedArray())
        /** Tên cỡ theo hướng đang chọn, ví dụ 320 x 240 khi xoay ngang. */
        fun showName() { val z = HudService.screenSize(this); s.screen.setText((if (custom) null else find(z))?.let { label(z, it.second) } ?: names.last(), false) }
        showName()
        s.screen.setOnItemClickListener { _, _, i, _ ->
            custom = i == presets.size
            if (custom) { fields(HudService.screenSize(this)); saveCustom() } else if (!HudService.running) {
                val z = presets[i].first; val old = HudService.screenSize(this)
                HudService.setScreenSize(this, if (old.width > old.height) z.turned else z) // giữ hướng đang chọn
            }
            showName()
            refresh()
        }
        s.turn.onPick { id ->
            val z = HudService.screenSize(this)
            if (!HudService.running && (z.width > z.height) != (id == R.id.turnLandscape)) {
                HudService.setScreenSize(this, z.turned)
                if (custom) fields(z.turned) else showName()
            }
        }
        s.width.doAfterTextChanged { saveCustom() }; s.height.doAfterTextChanged { saveCustom() }; s.shape.onPick { saveCustom() }
    }

    /** Khung xem trước theo tỉ lệ và hình dạng của màn ESP32. */
    private fun shapePreview(z: ScreenSize) {
        if (z == drawnSize) return
        drawnSize = z
        val k = if (z.square) 240f / z.width else minOf(280f / z.width, 320f / z.height); val dp = resources.displayMetrics.density
        ui.previewBox.updateLayoutParams { width = (z.width * k * dp).toInt(); height = (z.height * k * dp).toInt() }
        ui.previewBox.setBackgroundResource(if (z.round) R.drawable.preview_bg else R.drawable.preview_rect)
        ui.previewBox.foreground = getDrawable(if (z.round) R.drawable.ring else R.drawable.ring_rect)
        ui.image.shapeAppearanceModel = (if (z.round) ShapeAppearanceModel.builder(this, R.style.Circle, 0) else ShapeAppearanceModel.builder()).build()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; applyMode(i); if (i.getBooleanExtra("start", false)) begin() }

    private fun applyMode(i: Intent) {
        if (i.hasExtra("virtual") && !HudService.running) HudService.setVirtualScreen(this, i.getBooleanExtra("virtual", false))
        if (!HudService.running) ScreenSize.parse(i.getStringExtra("screen"))?.let { HudService.setScreenSize(this, it) }
        if (i.hasExtra("arrow")) HudService.setArrowMode(this, i.getBooleanExtra("arrow", false))
    }

    private fun missing(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION) // tốc độ
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private fun begin() {
        AdbShell.retryNow()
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

    /** Bàn phím không hiện được cho ô nhập nằm trên màn hình ảo, nên gõ địa điểm ở đây rồi gửi sang Google Maps. */
    private fun setupSearch() {
        val text = ui.query
        fun go(mode: String?) {
            val q = text.text.toString().trim(); val s = HudService.screen
            if (q.isEmpty() || s == null) return
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(text.windowToken, 0); text.clearFocus()
            h.removeCallbacksAndMessages(typing)
            latest = q
            typer.execute {
                // Không có ô tìm kiếm (ví dụ đang dẫn đường) thì mở tìm kiếm bằng đường dẫn.
                val e = if (mode == null && s.typeText(q, true) == null) null else s.search(q, mode)
                if (e != null) runOnUiThread { Toast.makeText(this, "Không tìm được: $e", Toast.LENGTH_LONG).show() }
            }
        }
        // Gõ tới đâu gửi tới đó; chờ một nhịp để không gửi từng phím.
        text.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(t: Editable) {
                h.removeCallbacksAndMessages(typing)
                val q = t.toString(); latest = q
                if (q.isNotBlank()) h.postAtTime({ HudService.screen?.let { s -> if (!typer.isShutdown) typer.execute {
                    if (q != latest) return@execute // đã gõ tiếp, bỏ chữ cũ
                    val e = s.typeText(q, false); runOnUiThread { ui.queryBox.helperText = e }
                } } }, typing, SystemClock.uptimeMillis() + 500)
            }
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        text.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEARCH) { go(null); true } else false }
        ui.go.setOnClickListener { go(null) }; ui.goBike.setOnClickListener { go("l") }; ui.goCar.setOnClickListener { go("d") }
    }

    /** Chạm lên ảnh xem trước thành chạm trên màn hình ảo. */
    @SuppressLint("ClickableViewAccessibility")
    private fun touchMaps(v: View, e: MotionEvent): Boolean {
        val s = HudService.screen ?: return false
        val a = e.actionMasked
        if (a !in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) return true
        val p = s.toScreen(e.x / v.width, e.y / v.height)
        if (a == MotionEvent.ACTION_DOWN) { if (!s.contains(p)) return false; v.parent.requestDisallowInterceptTouchEvent(true) }
        touches.execute { s.touch(a, p) }
        return true
    }

    override fun onDestroy() { dialog?.dismiss(); touches.shutdown(); typer.shutdown(); checker.shutdown(); super.onDestroy() }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (c == 2) { if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) pair(); return }
        if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
            HudService.start(this, intent.getBooleanExtra("demo", false))
        else Toast.makeText(this, "Cần quyền Thiết bị ở gần để nối ESP32", Toast.LENGTH_LONG).show()
    }

    private fun openAndroidAuto() {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.google.android.projection.gearhead"))
        runCatching { startActivity(i) }
        Toast.makeText(this, "Cài đặt bổ sung trong ứng dụng → ⋮ → Start head unit server", Toast.LENGTH_LONG).show()
    }

    private fun openDownload() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.PAGE))) }.onFailure { Toast.makeText(this, R.string.no_browser, Toast.LENGTH_LONG).show() }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() = startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private fun refresh() {
        val run = HudService.running; val vd = HudService.virtualScreen(this); val on = vd && HudService.screen != null
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName); val paired = AdbShell.paired(this); val usb = AdbShell.usbDebug(this)
        if (run != drawnRunning) {
            drawnRunning = run
            fun color(id: Int) = ColorStateList.valueOf(getColor(id))
            ui.toggle.setText(if (run) R.string.stop else R.string.start); ui.toggle.setIconResource(if (run) R.drawable.ic_stop else R.drawable.ic_play)
            ui.toggle.backgroundTintList = color(if (run) R.color.error_container else R.color.primary)
            color(if (run) R.color.on_error_container else R.color.on_primary).let { ui.toggle.setTextColor(it); ui.toggle.iconTint = it }
        }
        val size = HudService.screenSize(this); shapePreview(size)
        ui.status.show(HudService.status)
        ui.dot.setColorFilter(getColor(if (!run) R.color.state_idle else if (HudService.linked) R.color.state_ok else R.color.state_busy))
        ui.stats.show(HudService.stats.replace(", ", " · ")); ui.stats.isVisible = HudService.stats.isNotEmpty()
        HudService.preview.let { if (it !== shown) { shown = it; ui.image.setImageBitmap(it) } }

        ui.source.pick(if (vd) R.id.sourceVirtual else R.id.sourceAa); ui.source.children.forEach { it.isEnabled = !run }
        ui.mode.pick(if (HudService.arrowMode(this)) R.id.modeArrow else R.id.modeMap); ui.modeBox.isVisible = !vd
        ui.finder.isVisible = on
        ui.ready.isVisible = vd && paired
        if (vd && paired) checkReady(usb)
        val todo = listOfNotNull(if (vd && !paired) R.string.wifi_title else null, if (vd && !usb) R.string.usb_title else null, if (!battery) R.string.battery_title else null)
        ui.setup.isVisible = todo.isNotEmpty(); ui.setupNote.show(todo.joinToString("\n") { getString(it) })
        val update = Updates.state; val latest = Updates.latest
        ui.update.isVisible = update == Updates.State.NEW; if (update == Updates.State.NEW) ui.updateTitle.show(getString(R.string.update_title, latest))

        val s = sheet ?: return
        s.version.note.show(when (update) {
            Updates.State.IDLE -> getString(R.string.update_idle)
            Updates.State.CHECKING -> getString(R.string.update_checking)
            Updates.State.CURRENT -> getString(R.string.update_current)
            Updates.State.NEW -> getString(R.string.update_row_new, latest)
            Updates.State.FAILED -> getString(R.string.update_failed)
        })
        s.interval.pick(INTERVAL_IDS.firstOrNull { it.second == HudService.interval(this) }?.first ?: R.id.i1000); s.intervalBox.isVisible = !vd
        s.frame.pick(if (HudService.fullFrame(this)) R.id.frameFull else R.id.frameFit); s.frameBox.isVisible = vd && size.round
        s.turn.pick(if (size.width > size.height) R.id.turnLandscape else R.id.turnPortrait); s.turn.isVisible = !size.square; s.customBox.isVisible = custom
        s.screenBox.helperText = if (run) getString(R.string.screen_locked) else null
        for (v in listOf(s.screenBox, s.screen, s.widthBox, s.heightBox) + s.turn.children + s.shape.children) v.isEnabled = !run
        s.wifi.root.isVisible = vd; s.usb.root.isVisible = vd; s.auto.root.isVisible = !vd
        s.wifi.done(paired); s.usb.done(usb); s.battery.done(battery); s.battery.root.isEnabled = !battery
    }

    /** Mở app lúc có Wi-Fi là chuẩn bị luôn, không cần bấm Bắt đầu. Có thể mất vài giây nên chạy ngoài luồng chính. */
    private fun checkReady(usb: Boolean) {
        val ready = ScreenServer.ready; val why = AdbShell.problem
        ui.ready.show(if (ready) getString(if (usb) R.string.ready else R.string.ready_wifi_only) else if (why == null) getString(R.string.preparing) else getString(R.string.not_ready, why))
        ui.ready.setTextColor(getColor(if (ready && usb) R.color.state_ok else R.color.state_busy))
        val now = SystemClock.elapsedRealtime()
        if (ready || checking || HudService.running || now < nextCheck) return
        checking = true; nextCheck = now + 10_000; val app = applicationContext
        checker.execute { runCatching { AdbShell.ensureServer(app) }; checking = false; nextCheck = SystemClock.elapsedRealtime() + 10_000 }
    }

    private fun ItemSetupBinding.done(yes: Boolean) {
        if (end.tag == yes) return
        end.tag = yes; end.setImageResource(if (yes) R.drawable.ic_check else R.drawable.ic_chevron)
        end.imageTintList = ColorStateList.valueOf(getColor(if (yes) R.color.state_ok else R.color.on_surface_variant))
        end.contentDescription = if (yes) getString(R.string.done) else null
    }

    override fun onResume() { super.onResume(); if (!BuildConfig.DEBUG) Updates.auto(); tick.run() }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick); if (!ScreenServer.ready) Preparer.schedule(this) }

    private companion object {
        val INTERVAL_IDS = listOf(R.id.i500, R.id.i1000, R.id.i2000, R.id.i5000).zip(HudService.INTERVALS.toList())
    }
}
