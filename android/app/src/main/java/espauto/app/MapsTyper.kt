package espauto.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Đặt chữ vào ô tìm kiếm của Google Maps trên màn hình ảo, chạy trong tiến trình shell.
 * Giả lập phím không gõ được chữ có dấu, còn dán thì ghi đè bộ nhớ tạm của người dùng.
 */
@SuppressLint("PrivateApi")
class MapsTyper {
    companion object {
        private const val MAPS = "com.google.android.apps.maps"
        const val NO_BOX = "Chạm kính lúp trên ảnh để mở ô tìm kiếm, rồi gõ tiếp"
    }
    private var auto: UiAutomation? = null
    private var thread: HandlerThread? = null
    private var idle: Handler? = null
    private var box: AccessibilityNodeInfo? = null

    private fun connect(): UiAutomation {
        auto?.let { return it }
        val t = HandlerThread("vd-typer").apply { start() }
        val type = Class.forName("android.app.IUiAutomationConnection")
        val conn = Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val a = UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, type).apply { isAccessible = true }.newInstance(t.looper, conn)
        // Không tắt các dịch vụ trợ năng người dùng đang bật.
        UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType).invoke(a, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        a.serviceInfo = a.serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOWS_CHANGED // không nghe sự kiện của các app khác, tránh làm chậm bàn phím
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        auto = a; thread = t; idle = Handler(t.looper)
        return a
    }

    private fun find(n: AccessibilityNodeInfo?, ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (ok(n)) return n
        for (i in 0 until n.childCount) find(n.getChild(i), ok)?.let { return it }
        return null
    }

    private fun onDisplay(a: UiAutomation, display: Int, ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < 30) return null
        for (w in a.windowsOnAllDisplays[display].orEmpty()) find(w.root) { it.packageName == MAPS && it.isVisibleToUser && ok(it) }?.let { return it }
        return null
    }

    /** Trả về lỗi, null là được. */
    @Synchronized fun type(display: Int, text: String): String? {
        val a = connect()
        // Android chỉ cho một kết nối kiểu này mỗi lúc, nên không giữ khi đã ngừng gõ.
        idle?.run { removeCallbacksAndMessages(null); postDelayed({ close() }, 30_000) }
        return type(a, display, text)
    }

    private fun byId(a: UiAutomation, display: Int, id: String): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < 30) return null
        for (w in a.windowsOnAllDisplays[display].orEmpty())
            w.root?.findAccessibilityNodeInfosByViewId("$MAPS:id/$id")?.firstOrNull { it.isVisibleToUser }?.let { return it }
        return null
    }

    private fun put(n: AccessibilityNodeInfo, text: String) = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })

    private fun type(a: UiAutomation, display: Int, text: String): String? {
        // Lần gõ sau dùng lại ô đã tìm thấy, không dò lại giao diện.
        box?.let { if (it.refresh() && it.isVisibleToUser && put(it, text)) return null }
        box = null
        val end = SystemClock.uptimeMillis() + 2500; var opened = false
        while (SystemClock.uptimeMillis() < end) {
            val n = byId(a, display, "search_omnibox_edit_text") ?: onDisplay(a, display) { it.isEditable }
            if (n != null) { if (put(n, text)) { box = n; return null } }
            else if (!opened) { // chưa ở trang tìm kiếm: bấm thanh tìm kiếm
                val bar = onDisplay(a, display) { it.isClickable && it.viewIdResourceName?.contains("search_omnibox") == true }
                if (bar != null) opened = bar.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            Thread.sleep(150)
        }
        return NO_BOX
    }

    @Synchronized fun close() {
        val a = auto ?: return
        auto = null; box = null
        runCatching { UiAutomation::class.java.getMethod("disconnect").invoke(a) }.onFailure { Log.w("ESPHUD", "không ngắt được trợ năng", it) }
        thread?.quitSafely(); thread = null; idle = null
    }
}
