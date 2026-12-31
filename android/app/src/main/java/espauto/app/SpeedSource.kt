package espauto.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import kotlin.math.roundToInt

/** Tốc độ hiện tại từ GPS của điện thoại. */
class SpeedSource(private val c: Context, private val onChange: () -> Unit) : LocationListener {
    companion object {
        private const val STALE_MS = 4000L
        fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private val lm = c.getSystemService(LocationManager::class.java)
    @Volatile private var last: Location? = null
    private var started = false

    /** km/h; null khi chưa có hoặc đã cũ, để không hiện số sai. */
    fun kmh(): Int? {
        val l = last ?: return null
        if (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos > STALE_MS * 1_000_000 || !l.hasSpeed()) return null
        val v = l.speed * 3.6f
        return if (v < 1.5f) 0 else v.roundToInt() // GPS đứng yên vẫn nhiễu nhẹ
    }

    @SuppressLint("MissingPermission")
    @Synchronized fun set(on: Boolean) {
        if (on == started) return
        if (on) {
            if (!allowed(c) || !lm.allProviders.contains(LocationManager.GPS_PROVIDER)) return
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this, Looper.getMainLooper())
        } else { lm.removeUpdates(this); last = null }
        started = on
    }

    override fun onLocationChanged(l: Location) { last = l; onChange() }
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) { last = null; onChange() }
    @Deprecated("API cũ") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
}
