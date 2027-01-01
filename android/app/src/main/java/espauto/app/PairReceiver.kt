package espauto.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.util.Log
import kotlin.concurrent.thread

/** Nhận mã ghép nối nhập trong thông báo. */
class PairReceiver : BroadcastReceiver() {
    companion object {
        const val HINT = "Bấm Nhập mã, gõ 6 số đang hiện trong Cài đặt"

        fun show(c: Context, text: String, ask: Boolean = true) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("pair", "Ghép nối", NotificationManager.IMPORTANCE_HIGH))
            val b = Notification.Builder(c, "pair").setSmallIcon(R.drawable.ic_hud).setContentTitle("ESP HUD: ghép nối gỡ lỗi Wi-Fi").setContentText(text)
            if (ask) {
                // Hệ thống điền mã vào intent nên phải MUTABLE; intent chỉ đích danh receiver này.
                val p = PendingIntent.getBroadcast(c, 2, Intent(c, PairReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_hud), "Nhập mã", p).addRemoteInput(RemoteInput.Builder("code").setLabel("Mã 6 số").build()).build())
            }
            nm.notify(2, b.build())
        }
    }

    override fun onReceive(c: Context, i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.filter { it.isDigit() }?.toString() ?: return
        val app = c.applicationContext; val done = goAsync()
        show(app, "Đang ghép nối…", ask = false)
        thread {
            try { AdbShell.pair(app, code); Preparer.schedule(app); show(app, "Đã ghép nối. Giữ Wi-Fi tới khi ESP HUD báo sẵn sàng", ask = false) }
            catch (e: Exception) { Log.w("ESPHUD", "ghép nối lỗi", e); show(app, "Chưa được (${e.message}). Giữ hộp mã mở rồi nhập lại") }
            finally { done.finish() }
        }
    }
}
