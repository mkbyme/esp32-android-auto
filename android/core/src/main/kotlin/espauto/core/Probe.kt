package espauto.core

import java.io.File
import kotlin.concurrent.thread

/** Chạy thử trên máy tính: ghi hình bản đồ ra tệp H.264. Tham số: host cổng tệp giây */
fun main(a: Array<String>) {
    val out = File(a[2]).outputStream()
    val t0 = System.nanoTime()
    fun ts() = "%.2f".format((System.nanoTime() - t0) / 1e9)
    var frames = 0
    val s = AaSession(object : AaListener {
        override fun log(s: String) = println("${ts()} $s")
        override fun onMapVideo(data: ByteArray, offset: Int, config: Boolean) {
            out.write(data, offset, data.size - offset); if (!config) frames++
            if (frames == 1 && !config) println("${ts()} khung hình đầu tiên")
        }
        override fun onNav(nav: NavInfo) = println("${ts()} $nav")
    })
    thread(isDaemon = true) { Thread.sleep(a[3].toLong() * 1000); println("${ts()} hết giờ"); s.close() }
    try { s.run(a[0], a[1].toInt()) } catch (e: Exception) { println("${ts()} kết thúc: $e") }
    out.close(); println("so khung ban do: $frames")
}
