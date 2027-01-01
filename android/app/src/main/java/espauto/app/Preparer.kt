package espauto.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlin.concurrent.thread

/**
 * Khởi động sẵn tiến trình màn hình ảo khi máy có Wi-Fi, để lúc ra xe không cần Wi-Fi nữa.
 * Chạy sau khi mở máy, cập nhật app hoặc ghép nối; hệ thống chờ tới khi có Wi-Fi mới gọi.
 */
class Preparer : JobService() {
    companion object {
        private const val JOB = 1
        /** Mạng lạ thì Android hỏi người dùng, nên không thử mãi. */
        private const val MAX_TRIES = 3

        fun schedule(c: Context) {
            if (!HudService.virtualScreen(c) || !AdbShell.paired(c)) return
            // Không đòi có internet: Gỡ lỗi qua Wi-Fi chỉ cần máy nối vào một mạng Wi-Fi.
            val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(JOB, ComponentName(c, Preparer::class.java))
                .setRequiredNetwork(wifi).setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_LINEAR).build())
        }
    }

    private val tries get() = getSharedPreferences("preparer", MODE_PRIVATE)

    override fun onStartJob(p: JobParameters): Boolean {
        if (!HudService.virtualScreen(this)) return false
        thread(name = "prepare") {
            val ok = try { AdbShell.ensureServer(this); true } catch (e: Exception) { Log.w("ESPHUD", "chưa chuẩn bị được màn hình ảo", e); false }
            val n = if (ok) 0 else tries.getInt("tries", 0) + 1
            tries.edit().putInt("tries", if (n >= MAX_TRIES) 0 else n).apply()
            jobFinished(p, n in 1 until MAX_TRIES)
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = true
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Preparer.schedule(c) }
}
