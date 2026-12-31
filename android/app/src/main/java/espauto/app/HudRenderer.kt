package espauto.app

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import espauto.core.NavInfo
import espauto.core.distanceText
import java.io.ByteArrayOutputStream
import espauto.core.Link

/** Ghép bản đồ và chỉ dẫn thành ảnh 240x240 cho màn tròn. */
class HudRenderer {
    private companion object { const val SPEED = 0xFFFDD663.toInt() }
    val bitmap: Bitmap = Bitmap.createBitmap(MapDecoder.SIZE, MapDecoder.SIZE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val band = Paint().apply { color = 0xFF101820.toInt() }
    private val huge = text(40f, true); private val roadBig = text(18f, true)
    private val speedBig = text(36f, true).apply { color = SPEED }; private val speedHuge = text(84f, true).apply { color = SPEED }
    private val unit = text(16f, false).apply { color = SPEED }
    private val top = text(16f, true).apply { color = 0xFFB8C0CC.toInt() }
    private val big = text(29f, true); private val road = text(16f, true); private val small = text(15f, false)
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5BB974.toInt(); style = Paint.Style.STROKE; strokeWidth = 7f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5BB974.toInt() }
    private var quality = 72

    private fun text(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = size; textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun clock() = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date())

    fun map(px: IntArray, nav: NavInfo) {
        bitmap.setPixels(px, 0, MapDecoder.SIZE, 0, 0, MapDecoder.SIZE, MapDecoder.SIZE)
        if (!nav.active) return
        val dist = distanceText(nav.stepText, nav.stepUnit)
        if (dist != null || nav.road != null || nav.maneuver != null) {
            canvas.drawRect(0f, 0f, 240f, 88f, band)
            canvas.drawText(clock(), 120f, 18f, top)
            val hasArrow = nav.maneuver != null && nav.maneuver != 0
            // Canh giữa cả cụm mũi tên + khoảng cách để không chồng lên nhau.
            val w = dist?.let { big.measureText(it) } ?: 0f
            val x = 120f - (if (hasArrow && dist != null) 54f + w else w) / 2
            if (hasArrow) drawManeuver(nav.maneuver!!, if (dist != null) x + 24f else 120f, 43f)
            dist?.let { canvas.drawText(it, if (hasArrow) x + 54f + w / 2 else 120f, 53f, big) }
            nav.road?.let { canvas.drawText(TextUtils.ellipsize(it, road, 196f, TextUtils.TruncateAt.END).toString(), 120f, 79f, road) }
        }
        val foot = listOfNotNull(nav.eta, distanceText(nav.remainText, nav.remainUnit)).joinToString("  ")
        if (foot.isNotBlank()) {
            canvas.drawRect(0f, 204f, 240f, 240f, band)
            canvas.drawText(TextUtils.ellipsize(foot, small, 138f, TextUtils.TruncateAt.END).toString(), 120f, 222f, small)
        }
    }

    /** Không bản đồ: mũi tên, khoảng cách và tốc độ chiếm cả màn tròn. speed null = chưa có GPS. */
    fun arrowOnly(nav: NavInfo, speed: Int?) {
        canvas.drawColor(Color.BLACK)
        canvas.drawText(clock(), 120f, 20f, top)
        if (!nav.active) {
            canvas.drawText(speed?.toString() ?: "--", 120f, 128f, speedHuge)
            canvas.drawText("km/h", 120f, 152f, unit)
            canvas.drawText("Chưa bật dẫn đường", 120f, 188f, small)
            return
        }
        nav.maneuver?.takeIf { it != 0 }?.let {
            canvas.save(); canvas.translate(120f, 64f); canvas.scale(1.65f, 1.65f); drawManeuver(it, 0f, 0f); canvas.restore()
        }
        distanceText(nav.stepText, nav.stepUnit)?.let { canvas.drawText(it, 120f, 137f, huge) }
        nav.road?.let { canvas.drawText(TextUtils.ellipsize(it, roadBig, 212f, TextUtils.TruncateAt.END).toString(), 120f, 158f, roadBig) }
        val v = speed?.toString() ?: "--"
        val w = speedBig.measureText(v); val x = 120f - (w + 5f + unit.measureText("km/h")) / 2
        canvas.drawText(v, x + w / 2, 195f, speedBig)
        canvas.drawText("km/h", x + w + 5f + unit.measureText("km/h") / 2, 195f, unit)
        val foot = listOfNotNull(nav.eta, distanceText(nav.remainText, nav.remainUnit)).joinToString("  ")
        canvas.drawText(TextUtils.ellipsize(foot, small, 134f, TextUtils.TruncateAt.END).toString(), 120f, 217f, small)
    }

    fun status(title: String, detail: String) {
        canvas.drawColor(Color.BLACK)
        canvas.drawText(clock(), 120f, 48f, text(28f, true))
        canvas.drawText(title, 120f, 92f, text(21f, true))
        val layout = android.text.StaticLayout.Builder.obtain(detail, 0, detail.length, text(15f, false).apply { textAlign = Paint.Align.LEFT; color = 0xFFB8C0CC.toInt() }, 184)
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setMaxLines(4).build()
        canvas.save(); canvas.translate(28f, 106f); layout.draw(canvas); canvas.restore()
    }

    /** Nén JPEG, tự hạ chất lượng nếu ảnh quá phức tạp. */
    fun jpeg(): ByteArray {
        var q = quality
        while (true) {
            val o = ByteArrayOutputStream(12000)
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, o)
            if (o.size() <= Link.MAX_PAYLOAD || q <= 20) return o.toByteArray()
            q -= 15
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
