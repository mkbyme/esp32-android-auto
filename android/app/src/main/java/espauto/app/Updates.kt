package espauto.app

import android.os.SystemClock
import espauto.core.Release
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Hỏi GitHub xem có bản phát hành mới không. Chỉ báo; người dùng tự tải trên trang GitHub. */
object Updates {
    const val PAGE = "https://github.com/mkbyme/esp32-android-auto/releases/latest"
    private const val AGAIN = 6 * 3600_000L
    private const val RETRY = 60_000L

    enum class State { IDLE, CHECKING, CURRENT, NEW, FAILED }
    @Volatile var state = State.IDLE; private set
    /** Phiên bản mới nhất trên GitHub, ví dụ 1.5.0; null là chưa biết. */
    @Volatile var latest: String? = null; private set
    @Volatile private var next = 0L

    /** Gọi mỗi lần mở app; tự giãn cách. */
    fun auto() { if (SystemClock.elapsedRealtime() >= next) check() }

    /** Gọi từ luồng chính. */
    fun check() {
        if (state == State.CHECKING) return
        state = State.CHECKING; next = SystemClock.elapsedRealtime() + RETRY
        thread {
            val v = runCatching { fetch() }.getOrNull()
            if (v != null) { latest = v; next = SystemClock.elapsedRealtime() + AGAIN }
            val known = latest // mất mạng thì vẫn giữ bản mới đã thấy
            state = if (known != null && Release.newer(known, BuildConfig.VERSION_NAME)) State.NEW else if (v == null) State.FAILED else State.CURRENT
        }
    }

    /** Đọc chuyển hướng thay vì gọi API, vì API giới hạn số lượt theo địa chỉ IP. */
    private fun fetch(): String? {
        val c = URL(PAGE).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "HEAD"; c.instanceFollowRedirects = false; c.connectTimeout = 10_000; c.readTimeout = 10_000
            return Release.version(c.getHeaderField("Location"))
        } finally { c.disconnect() }
    }
}
