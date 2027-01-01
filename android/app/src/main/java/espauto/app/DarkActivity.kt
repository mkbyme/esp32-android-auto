package espauto.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Phủ đen toàn màn hình mà không khóa máy. Google Maps nằm trên màn hình ảo nên vẫn vẽ bình thường.
 * Nuốt mọi thao tác chạm; chạm đúp để thoát.
 */
class DarkActivity : Activity() {
    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.attributes = window.attributes.apply {
            screenBrightness = 0f
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val hint = TextView(this).apply { text = "Chạm đúp để sáng lại"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.GRAY); setBackgroundColor(Color.BLACK) }
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { finish(); return true }
        })
        hint.setOnTouchListener { _, e -> taps.onTouchEvent(e); true }
        setContentView(hint)
        hint.postDelayed({ hint.text = "" }, 2500)
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(has: Boolean) {
        if (has) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    @Deprecated("API cũ") override fun onBackPressed() {}
}
