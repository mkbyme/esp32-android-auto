package espauto.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import espauto.core.ScreenSize
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** Google Maps trên màn hình ảo do [VirtualScreenServer] tạo. */
class VirtualDisplaySource(private val c: Context, private val remote: IVirtualScreen, private val size: ScreenSize, private val onFrame: () -> Unit) : FrameSource, Closeable {
    private val screen = size.virtualArea

    /** Ô vẽ bản đồ trong ảnh gửi đi. Màn tròn ở khung "vừa" thì thu nhỏ để bảng chỉ dẫn ở góc không bị cắt. */
    private fun area(): Rect {
        val m = if (size.round && !HudService.fullFrame(c)) size.width / 12 else 0
        return Rect(m, m, size.width - m, size.height - m)
    }

    /** Điểm trên ảnh gửi đi (0..1 theo mỗi cạnh) thành tọa độ trên màn hình ảo; có thể nằm ngoài màn hình ảo. */
    fun toScreen(fx: Float, fy: Float): PointF { val r = area(); return PointF((fx * size.width - r.left) * screen.width / r.width(), (fy * size.height - r.top) * screen.height / r.height()) }
    fun contains(p: PointF) = p.x >= 0 && p.y >= 0 && p.x <= screen.width - 1 && p.y <= screen.height - 1

    private val token = Binder()
    private val images = HandlerThread("vd-image").apply { start() }
    private val reader = ImageReader.newInstance(screen.width, screen.height, PixelFormat.RGBA_8888, 3)
    private val lock = Any()
    private var last: Image? = null
    private var closed = false
    @Volatile private var display: Display? = null
    private val ended = CountDownLatch(1)
    private var raw: Bitmap? = null
    private val out = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(out)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    /** Google Maps không còn trên màn hình ảo (hình một màu). */
    @Volatile var blank = false; private set

    /** Mở màn hình ảo và Google Maps, rồi chờ tới khi phiên kết thúc. */
    fun run(onOpen: () -> Unit) {
        reader.setOnImageAvailableListener({ r ->
            synchronized(lock) { if (!closed) r.acquireLatestImage()?.let { last?.close(); last = it } }
            onFrame()
        }, Handler(images.looper))
        remote.asBinder().linkToDeath({ ended.countDown() }, 0)
        display = c.getSystemService(DisplayManager::class.java).getDisplay(remote.open(reader.surface, screen.width, screen.height, screen.dpi, token))
        remote.launchMaps()?.let { throw IOException("Không mở được Google Maps: $it") }
        onOpen()
        ended.await()
    }

    /** Màn hình ảo ngủ theo điện thoại; khi đó ảnh cuối là ảnh cũ. */
    val asleep get() = display?.state.let { it != null && it != Display.STATE_ON }
    fun launchMaps() { runCatching { remote.launchMaps() } }
    /** Trả về lỗi, null là được. */
    fun search(query: String, mode: String?): String? = try { remote.search(query, mode) } catch (e: Exception) { e.message ?: "màn hình ảo đã đóng" }
    fun typeText(text: String, enter: Boolean): String? = try { remote.typeText(text, enter) } catch (e: Exception) { e.message ?: "màn hình ảo đã đóng" }
    fun touch(action: Int, p: PointF) { runCatching { remote.touch(action, p.x.coerceIn(0f, screen.width - 1f), p.y.coerceIn(0f, screen.height - 1f)) } }

    override fun copyLatest(dst: IntArray) {
        synchronized(lock) {
            val im = last
            if (im != null && !closed) {
                val p = im.planes[0]; val w = p.rowStride / p.pixelStride
                val b = raw?.takeIf { it.width == w } ?: Bitmap.createBitmap(w, screen.height, Bitmap.Config.ARGB_8888).also { raw = it }
                p.buffer.rewind(); b.copyPixelsFromBuffer(p.buffer)
                blank = uniform(b)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(b, Rect(0, 0, screen.width, screen.height), area(), smooth)
            }
        }
        out.getPixels(dst, 0, size.width, 0, 0, size.width, size.height)
    }

    private fun uniform(b: Bitmap): Boolean {
        val first = b.getPixel(4, 4)
        for (y in 4 until screen.height step 14) for (x in 4 until screen.width step 14) if (b.getPixel(x, y) != first) return false
        return true
    }

    override fun close() {
        synchronized(lock) { if (closed) return; closed = true; last?.close(); last = null }
        runCatching { remote.close() }
        ended.countDown()
        reader.close(); images.quitSafely()
    }
}
