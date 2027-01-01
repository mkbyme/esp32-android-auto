package espauto.app

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import espauto.core.NavInfo
import espauto.core.ScreenSize
import espauto.core.distanceText
import java.io.ByteArrayOutputStream
import espauto.core.Link

/** Ghép bản đồ và chỉ dẫn thành ảnh cho màn ESP32. Vẽ theo đơn vị mà cạnh ngắn của màn luôn là 240. */
class HudRenderer(private val size: ScreenSize) {
    private companion object { const val SPEED = 0xFFFDD663.toInt() }
    val bitmap: Bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    private val scale = size.short / 240f
    private val w = size.width / scale; private val h = size.height / scale; private val cx = w / 2
    private val canvas = Canvas(bitmap).apply { scale(scale, scale) }
    private val band = Paint().apply { color = 0xFF101820.toInt() }
    private val huge = text(40f, true); private val roadBig = text(18f, true)
    private val speedBig = text(36f, true).apply { color = SPEED }; private val speedHuge = text(84f, true).apply { color = SPEED }
    private val unit = text(16f, false).apply { color = SPEED }
    private val top = text(16f, true).apply { color = 0xFFB8C0CC.toInt() }
    private val big = text(29f, true); private val road = text(16f, true); private val small = text(15f, false)
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5BB974.toInt(); style = Paint.Style.STROKE; strokeWidth = 7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5BB974.toInt() }

    private fun text(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = size; textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** Bề ngang cho một dòng chữ: màn tròn bị cắt góc nên hẹp hơn, tùy dòng đó ở đâu. */
    private fun line(round: Float) = if (size.round) round else w - 16f

    /** Vẽ khối cao 240 ở giữa màn theo chiều dọc. */
    private inline fun middle(body: () -> Unit) { canvas.save(); canvas.translate(0f, (h - 240f) / 2); body(); canvas.restore() }

    private fun clock() = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date())

    fun map(px: IntArray, nav: NavInfo) {
        bitmap.setPixels(px, 0, size.width, 0, 0, size.width, size.height)
        if (!nav.active) return
        val dist = distanceText(nav.stepText, nav.stepUnit)
        if (dist != null || nav.road != null || nav.maneuver != null) {
            canvas.drawRect(0f, 0f, w, 88f, band)
            canvas.drawText(clock(), cx, 18f, top)
            val hasArrow = nav.maneuver != null && nav.maneuver != 0
            // Canh giữa cả cụm mũi tên + khoảng cách để không chồng lên nhau.
            val dw = dist?.let { big.measureText(it) } ?: 0f
            val x = cx - (if (hasArrow && dist != null) 54f + dw else dw) / 2
            if (hasArrow) drawManeuver(nav.maneuver!!, if (dist != null) x + 24f else cx, 43f)
            dist?.let { canvas.drawText(it, if (hasArrow) x + 54f + dw / 2 else cx, 53f, big) }
            nav.road?.let { canvas.drawText(TextUtils.ellipsize(it, road, line(196f), TextUtils.TruncateAt.END).toString(), cx, 79f, road) }
        }
        val foot = listOfNotNull(nav.eta, distanceText(nav.remainText, nav.remainUnit)).joinToString("  ")
        if (foot.isNotBlank()) {
            canvas.drawRect(0f, h - 36f, w, h, band)
            canvas.drawText(TextUtils.ellipsize(foot, small, line(138f), TextUtils.TruncateAt.END).toString(), cx, h - 18f, small)
        }
    }

    /** Không bản đồ: mũi tên, khoảng cách và tốc độ chiếm cả màn. speed null = chưa có GPS. */
    fun arrowOnly(nav: NavInfo, speed: Int?) {
        canvas.drawColor(Color.BLACK)
        middle { drawArrowOnly(nav, speed) }
    }

    private fun drawArrowOnly(nav: NavInfo, speed: Int?) {
        canvas.drawText(clock(), cx, 20f, top)
        if (!nav.active) {
            canvas.drawText(speed?.toString() ?: "--", cx, 128f, speedHuge)
            canvas.drawText("km/h", cx, 152f, unit)
            canvas.drawText("Chưa bật dẫn đường", cx, 188f, small)
            return
        }
        nav.maneuver?.takeIf { it != 0 }?.let {
            canvas.save(); canvas.translate(cx, 64f); canvas.scale(1.65f, 1.65f); drawManeuver(it, 0f, 0f); canvas.restore()
        }
        distanceText(nav.stepText, nav.stepUnit)?.let { canvas.drawText(it, cx, 137f, huge) }
        nav.road?.let { canvas.drawText(TextUtils.ellipsize(it, roadBig, line(212f), TextUtils.TruncateAt.END).toString(), cx, 158f, roadBig) }
        val v = speed?.toString() ?: "--"
        val sw = speedBig.measureText(v); val x = cx - (sw + 5f + unit.measureText("km/h")) / 2
        canvas.drawText(v, x + sw / 2, 195f, speedBig)
        canvas.drawText("km/h", x + sw + 5f + unit.measureText("km/h") / 2, 195f, unit)
        val foot = listOfNotNull(nav.eta, distanceText(nav.remainText, nav.remainUnit)).joinToString("  ")
        canvas.drawText(TextUtils.ellipsize(foot, small, line(134f), TextUtils.TruncateAt.END).toString(), cx, 217f, small)
    }

    fun status(title: String, detail: String) {
        canvas.drawColor(Color.BLACK)
        middle { drawStatus(title, detail) }
    }

    private fun drawStatus(title: String, detail: String) {
        canvas.drawText(clock(), cx, 48f, text(28f, true))
        canvas.drawText(title, cx, 92f, text(21f, true))
        val layout = android.text.StaticLayout.Builder.obtain(detail, 0, detail.length, text(15f, false).apply { textAlign = Paint.Align.LEFT; color = 0xFFB8C0CC.toInt() }, 184)
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setMaxLines(4).build()
        canvas.save(); canvas.translate(cx - 92f, 106f); layout.draw(canvas); canvas.restore()
    }

    /** Nén JPEG, tự hạ chất lượng nếu ảnh vượt giới hạn gói tin; null là vẫn vượt. */
    fun jpeg(quality: Int): ByteArray? {
        var q = quality
        while (true) {
            val o = ByteArrayOutputStream(Link.MAX_PAYLOAD)
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, o)
            if (o.size() <= Link.MAX_PAYLOAD) return o.toByteArray()
            if (q <= 5) return null
            q = maxOf(5, q - 10)
        }
    }

    /** Mũi tên theo NavigationManeuver.NavigationType của Android Auto. */
    private fun drawManeuver(t: Int, cx: Float, cy: Float) {
        val angle = when (t) {
            3, 5, 13, 21, 25, 27 -> -45f
            4, 6, 14, 22, 26, 28 -> 45f
            7, 15, 23, 41 -> -90f
            8, 16, 24, 42 -> 90f
            9, 17 -> -135f
            10, 18 -> 135f
            11, 19 -> -180f
            12, 20 -> 180f
            else -> 0f
        }
        if (t in 30..35) { // vòng xuyến
            canvas.drawCircle(cx, cy + 1, 13f, arrow); tip(cx, cy - 20, 0f); return
        }
        if (t == 39 || t == 40) { canvas.drawCircle(cx, cy, 13f, head); canvas.drawCircle(cx, cy, 5f, band); return }
        val p = Path().apply { moveTo(cx, cy + 20) }
        if (angle == 0f) { p.lineTo(cx, cy - 8); canvas.drawPath(p, arrow); tip(cx, cy - 20, 0f); return }
        val s = if (angle < 0) -1 else 1
        if (kotlin.math.abs(angle) == 180f) {
            p.reset(); p.moveTo(cx - s * 9, cy + 20); p.lineTo(cx - s * 9, cy - 6); p.arcTo(RectF(cx - 9, cy - 15, cx + 9, cy + 3), if (s > 0) 180f else 0f, 180f * s)
            p.lineTo(cx + s * 9, cy + 6); canvas.drawPath(p, arrow); tip(cx + s * 9, cy + 18, 180f); return
        }
        val r = Math.toRadians(angle.toDouble()); val len = 13f
        val ex = cx + (Math.sin(r) * len).toFloat(); val ey = cy - 2 - (Math.cos(r) * len).toFloat()
        p.lineTo(cx, cy - 2); p.lineTo(ex, ey); canvas.drawPath(p, arrow)
        tip(ex + (Math.sin(r) * 11).toFloat(), ey - (Math.cos(r) * 11).toFloat(), angle)
    }

    private fun tip(x: Float, y: Float, angle: Float) {
        canvas.save(); canvas.translate(x, y); canvas.rotate(angle)
        canvas.drawPath(Path().apply { moveTo(0f, 0f); lineTo(-11f, 14f); lineTo(11f, 14f); close() }, head)
        canvas.restore()
    }
}
