package espauto.app

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import espauto.core.BoxScale
import espauto.core.ScreenSize
import kotlin.concurrent.thread

/** Giải mã H.264 không cần màn hình, cắt vùng bản đồ ở giữa và thu về đúng cỡ màn ESP32, ARGB. */
class MapDecoder(private val size: ScreenSize, private val onFrame: () -> Unit) : FrameSource {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    @Volatile private var running = true
    /** false ở chế độ mũi tên: vẫn giải mã để giữ mạch hình, nhưng không chuyển ảnh. */
    @Volatile var wantFrames = true
    private val lock = Any()
    private var latest = IntArray(size.width * size.height)
    private var work = IntArray(size.width * size.height)
    private val area = size.autoArea
    private val cols = BoxScale(area.width, size.width); private val rows = BoxScale(area.height, size.height)
    /** Tổng có trọng số của các hàng điểm sáng góp vào một hàng đích. */
    private val sum = IntArray(area.width)
    private var yRow = ByteArray(0); private var uRow = ByteArray(0); private var vRow = ByteArray(0)

    init {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ScreenSize.VIDEO_W, ScreenSize.VIDEO_H)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        codec.configure(f, null, null, 0)
        codec.start()
        thread(name = "map-decode") { drain() }
    }

    fun feed(d: ByteArray, off: Int, config: Boolean) {
        if (!running) return
        val i = codec.dequeueInputBuffer(500_000)
        if (i < 0) { Log.w("ESPHUD", "bộ giải mã đầy, bỏ khung"); return }
        val b = codec.getInputBuffer(i)!!
        b.clear(); b.put(d, off, d.size - off)
        codec.queueInputBuffer(i, 0, d.size - off, System.nanoTime() / 1000, if (config) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0)
    }

    override fun copyLatest(dst: IntArray) = synchronized(lock) { latest.copyInto(dst); Unit }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val i = codec.dequeueOutputBuffer(info, 100_000)
                if (i < 0) continue
                val got = wantFrames && info.size > 0 && codec.getOutputImage(i)?.use { convert(it); true } == true
                codec.releaseOutputBuffer(i, false)
                if (got) { synchronized(lock) { val t = latest; latest = work; work = t }; onFrame() }
            }
        } catch (e: IllegalStateException) { if (running) Log.e("ESPHUD", "giải mã lỗi", e) }
        runCatching { codec.stop() }; codec.release()
    }

    private fun convert(im: Image) {
        val (py, pu, pv) = im.planes
        val x0 = im.cropRect.left + (ScreenSize.VIDEO_W - area.width) / 2; val y0 = im.cropRect.top + (ScreenSize.VIDEO_H - area.height) / 2
        val cs = pu.pixelStride
        if (yRow.size < py.rowStride) yRow = ByteArray(py.rowStride)
        if (uRow.size < pu.rowStride) { uRow = ByteArray(pu.rowStride); vRow = ByteArray(pu.rowStride) }
        val w = size.width; val h = size.height; val cl = (area.width / 2 - 1) * cs + 1
        var o = 0
        for (r in 0 until h) {
            sum.fill(0)
            val rw = rows.weights[r]
            for (j in rw.indices) {
                py.buffer.apply { position((y0 + rows.start[r] + j) * py.rowStride + x0); get(yRow, 0, area.width) }
                val k = rw[j]
                for (x in sum.indices) sum[x] += k * (yRow[x].toInt() and 255)
            }
            val cr = y0 / 2 + (2 * r + 1) * area.height / (4 * h)
            pu.buffer.apply { position(cr * pu.rowStride + x0 / 2 * cs); get(uRow, 0, cl) }
            pv.buffer.apply { position(cr * pv.rowStride + x0 / 2 * cs); get(vRow, 0, cl) }
            for (c in 0 until w) {
                val cw = cols.weights[c]; val first = cols.start[c]
                var y = 32768
                for (j in cw.indices) y += cw[j] * sum[first + j]
                y = y shr 16
                val cc = (2 * c + 1) * area.width / (4 * w) * cs
                val u = (uRow[cc].toInt() and 255) - 128; val v = (vRow[cc].toInt() and 255) - 128
                val l = 1192 * (y - 16).coerceAtLeast(0)
                val red = ((l + 1634 * v) shr 10).coerceIn(0, 255)
                val grn = ((l - 833 * v - 400 * u) shr 10).coerceIn(0, 255)
                val blu = ((l + 2066 * u) shr 10).coerceIn(0, 255)
                work[o++] = (255 shl 24) or (red shl 16) or (grn shl 8) or blu
            }
        }
    }

    fun close() { running = false }
}
