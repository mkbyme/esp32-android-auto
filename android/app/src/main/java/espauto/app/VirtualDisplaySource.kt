package espauto.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** Google Maps trên màn hình ảo vuông do [VirtualScreenServer] tạo. */
class VirtualDisplaySource(private val c: Context, private val remote: IVirtualScreen, private val onFrame: () -> Unit) : FrameSource, Closeable {
    companion object {
        /** Cạnh màn hình ảo, pixel. 160 dpi nên cũng là số dp: đủ rộng để Maps giữ bố cục điện thoại. */
        const val SCREEN = 400
        private const val DPI = 160
        /** Khung "vừa": thu nhỏ để bảng chỉ dẫn ở góc không bị màn tròn cắt. */
        private const val FIT = 200

        /** Ô vẽ bản đồ trong ảnh 240x240. */
        fun area(full: Boolean): Rect { val m = if (full) 0 else (MapDecoder.SIZE - FIT) / 2; return Rect(m, m, MapDecoder.SIZE - m, MapDecoder.SIZE - m) }
    }

    private val token = Binder()
    private val images = HandlerThread("vd-image").apply { start() }
    private val reader = ImageReader.newInstance(SCREEN, SCREEN, PixelFormat.RGBA_8888, 3)
    private val lock = Any()
    private var last: Image? = null
    private var closed = false
    @Volatile private var display: Display? = null
    private val ended = CountDownLatch(1)
    private var raw: Bitmap? = null
    private val out = Bitmap.createBitmap(MapDecoder.SIZE, MapDecoder.SIZE, Bitmap.Config.ARGB_8888)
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
        display = c.getSystemService(DisplayManager::class.java).getDisplay(remote.open(reader.surface, SCREEN, DPI, token))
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
    fun touch(action: Int, x: Float, y: Float) { runCatching { remote.touch(action, x, y) } }

    override fun copyLatest(dst: IntArray) {
        synchronized(lock) {
            val im = last
            if (im != null && !closed) {
                val p = im.planes[0]; val w = p.rowStride / p.pixelStride
                val b = raw?.takeIf { it.width == w } ?: Bitmap.createBitmap(w, SCREEN, Bitmap.Config.ARGB_8888).also { raw = it }
                p.buffer.rewind(); b.copyPixelsFromBuffer(p.buffer)
                blank = uniform(b)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(b, Rect(0, 0, SCREEN, SCREEN), area(HudService.fullFrame(c)), smooth)
            }
        }
        out.getPixels(dst, 0, MapDecoder.SIZE, 0, 0, MapDecoder.SIZE, MapDecoder.SIZE)
    }

    private fun uniform(b: Bitmap): Boolean {
        val first = b.getPixel(4, 4)
        for (y in 4 until SCREEN step 14) for (x in 4 until SCREEN step 14) if (b.getPixel(x, y) != first) return false
        return true
    }

    override fun close() {
        synchronized(lock) { if (closed) return; closed = true; last?.close(); last = null }
        runCatching { remote.close() }
        ended.countDown()
        reader.close(); images.quitSafely()
    }
}
