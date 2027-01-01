package espauto.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Cỡ màn hình gắn với ESP32, pixel. Ảnh gửi đi có đúng cỡ này. */
data class ScreenSize(val width: Int, val height: Int, val round: Boolean = false) {
    init { require(width in SIDE && height in SIDE) { "cỡ màn ngoài giới hạn" }; require(!round || width == height) { "màn tròn cần hai cạnh bằng nhau" } }

    val short get() = min(width, height)
    val square get() = width == height
    val turned get() = copy(width = height, height = width)

    /** Vùng vẽ: [width] x [height] pixel, mật độ [dpi]. */
    data class Area(val width: Int, val height: Int, val dpi: Int)

    /**
     * Phần bản đồ trong video Android Auto: hình lớn nhất cùng tỉ lệ. Cạnh là bội của 4 để lề mỗi bên là số chẵn,
     * khớp mẫu màu YUV 4:2:0. Mật độ giữ cạnh ngắn rộng như nhau tính theo dp, để bố cục của Maps không đổi.
     */
    val autoArea: Area get() {
        val k = min(VIDEO_W / width.toDouble(), VIDEO_H / height.toDouble())
        fun side(v: Int, max: Int) = ((v * k / 4).roundToInt() * 4).coerceIn(4, max)
        val w = side(width, VIDEO_W); val h = side(height, VIDEO_H)
        return Area(w, h, 200 * min(w, h) / VIDEO_H)
    }

    /** Màn hình ảo: cạnh ngắn luôn 400 dp để Maps giữ bố cục điện thoại; không phóng to, không thu nhỏ quá 2 lần. */
    val virtualArea: Area get() {
        val f = max(short / 400.0, min(1.0, short / 200.0)); val k = 400 * f / short
        return Area((width * k).roundToInt(), (height * k).roundToInt(), (160 * f).roundToInt())
    }

    /** Dạng lưu trong cài đặt: "240x240r" là tròn, "320x240" là chữ nhật. */
    override fun toString() = "${width}x$height${if (round) "r" else ""}"

    companion object {
        val SIDE = 80..480
        const val VIDEO_W = 800
        const val VIDEO_H = 480
        val DEFAULT = ScreenSize(240, 240, true)

        /** Các màn thường gặp của ESP32, để dọc. */
        val PRESETS = listOf(
            DEFAULT to "1.28\" tròn, GC9A01",
            ScreenSize(240, 240) to "1.3\" / 1.54\", ST7789",
            ScreenSize(128, 128) to "1.44\", ST7735",
            ScreenSize(128, 160) to "1.8\", ST7735",
            ScreenSize(135, 240) to "1.14\", ST7789",
            ScreenSize(170, 320) to "1.9\", ST7789",
            ScreenSize(240, 280) to "1.69\", ST7789",
            ScreenSize(240, 320) to "2.0\" - 2.8\", ST7789 / ILI9341",
            ScreenSize(320, 480) to "3.5\", ST7796 / ILI9488",
        )

        /** null nếu sai dạng hoặc ngoài giới hạn. */
        fun parse(s: String?): ScreenSize? {
            val m = Regex("(\\d{1,4})x(\\d{1,4})(r?)").matchEntire(s ?: return null) ?: return null
            val (w, h, r) = m.destructured
            return runCatching { ScreenSize(w.toInt(), h.toInt(), r.isNotEmpty()) }.getOrNull()
        }
    }
}

/** Thu [src] điểm thành [dst] điểm bằng trung bình theo diện tích. Trọng số của mỗi điểm đích cộng lại đúng 256. */
class BoxScale(src: Int, dst: Int) {
    val start = IntArray(dst)
    val weights: Array<IntArray>

    init {
        val step = src.toDouble() / dst
        weights = Array(dst) { i ->
            val a = i * step; val b = min((i + 1) * step, src.toDouble())
            val first = min((a + 1e-9).toInt(), src - 1); start[i] = first
            val end = Math.ceil(b - 1e-9).toInt().coerceIn(first + 1, src)
            // Làm tròn cộng dồn để tổng luôn là 256.
            var done = 0
            IntArray(end - first) { j ->
                val upTo = if (first + j + 1 == end) 256 else ((first + j + 1 - a) / (b - a) * 256).roundToInt()
                (upTo - done).also { done = upTo }
            }
        }
    }
}
