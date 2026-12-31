package espauto.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import espauto.core.Link
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Kết nối Bluetooth SPP tới ESP32. Tối đa 2 ảnh chưa được ESP32 xác nhận. */
@SuppressLint("MissingPermission")
class BtLink private constructor(private val socket: BluetoothSocket) : Closeable {
    companion object {
        const val DEVICE_NAME = "ESP HUD"
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        fun findDevice(c: Context): BluetoothDevice? {
            val a = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
            if (!a.isEnabled) throw IOException("Bluetooth đang tắt")
            return a.bondedDevices.firstOrNull { it.name == DEVICE_NAME }
        }

        fun connect(d: BluetoothDevice): BtLink {
            val s = d.createRfcommSocketToServiceRecord(SPP)
            try { s.connect() } catch (e: IOException) { runCatching { s.close() }; throw e }
            return BtLink(s)
        }
    }

    private val credits = Semaphore(2)
    private val out = socket.outputStream
    private var seq = 0
    @Volatile var alive = true; private set
    @Volatile var acked = 0; private set
    @Volatile var rejected = 0; private set
    @Volatile var sentBytes = 0L; private set

    init {
        thread(name = "bt-ack", isDaemon = true) {
            try {
                val i = socket.inputStream
                while (alive) {
                    val b = i.read()
                    if (b < 0) break
                    if (b != 'K'.code) continue
                    i.read(); val st = i.read(); i.read()
                    if (st == 0) acked++ else rejected++
                    credits.release()
                }
            } catch (_: IOException) {}
            alive = false
        }
    }

    /** Chờ lượt gửi; false nếu ESP32 chưa vẽ kịp trong thời gian cho phép. */
    fun awaitCredit(ms: Long) = credits.tryAcquire(ms, TimeUnit.MILLISECONDS)
    fun returnCredit() = credits.release()

    @Synchronized fun sendJpeg(jpeg: ByteArray) = write(Link.packet(Link.JPEG, seq++ and 0xff, jpeg))
    @Synchronized fun keepAlive() = write(Link.packet(Link.KEEPALIVE, 0))

    @Synchronized fun sendTime() = write(Link.packet(Link.TIME, 0, Link.timePayload(System.currentTimeMillis(), java.util.TimeZone.getDefault())))

    private fun write(p: ByteArray) {
        if (!alive) throw IOException("Mất Bluetooth")
        out.write(p); sentBytes += p.size
    }

    override fun close() { alive = false; runCatching { socket.close() } }
}
