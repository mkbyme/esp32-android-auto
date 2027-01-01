package espauto.app

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import espauto.core.AaSession
import kotlin.concurrent.thread

/** Giải mã H.264 không cần màn hình, cắt ô bản đồ ở giữa và thu nửa thành 240x240 ARGB. */
class MapDecoder(private val onFrame: () -> Unit) : FrameSource {
    companion object { const val SIZE = 240 }

    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    @Volatile private var running = true
    /** false ở chế độ mũi tên: vẫn giải mã để giữ mạch hình, nhưng không chuyển ảnh. */
    @Volatile var wantFrames = true
    private val lock = Any()
    private var latest = IntArray(SIZE * SIZE)
    private var work = IntArray(SIZE * SIZE)
    private var yRow = ByteArray(0); private var yRow2 = ByteArray(0); private var uRow = ByteArray(0); private var vRow = ByteArray(0)

    init {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, AaSession.MAP_WIDTH, AaSession.MAP_HEIGHT)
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
        val x0 = im.cropRect.left + AaSession.MAP_MARGIN_W / 2; val y0 = im.cropRect.top
        val cs = pu.pixelStride
        if (yRow.size < py.rowStride) { yRow = ByteArray(py.rowStride); yRow2 = ByteArray(py.rowStride) }
        if (uRow.size < pu.rowStride) { uRow = ByteArray(pu.rowStride); vRow = ByteArray(pu.rowStride) }
        val ys = SIZE * 2; val cl = (SIZE - 1) * cs + 1
        for (r in 0 until SIZE) {
            py.buffer.apply { position((y0 + 2 * r) * py.rowStride + x0); get(yRow, 0, ys); position((y0 + 2 * r + 1) * py.rowStride + x0); get(yRow2, 0, ys) }
            pu.buffer.apply { position((y0 / 2 + r) * pu.rowStride + x0 / 2 * cs); get(uRow, 0, cl) }
            pv.buffer.apply { position((y0 / 2 + r) * pv.rowStride + x0 / 2 * cs); get(vRow, 0, cl) }
            var o = r * SIZE
            for (c in 0 until SIZE) {
                val y = ((yRow[2 * c].toInt() and 255) + (yRow[2 * c + 1].toInt() and 255) + (yRow2[2 * c].toInt() and 255) + (yRow2[2 * c + 1].toInt() and 255) + 2) shr 2
                val u = (uRow[c * cs].toInt() and 255) - 128; val v = (vRow[c * cs].toInt() and 255) - 128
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
