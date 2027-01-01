package espauto.app

/** Nơi cấp hình bản đồ ARGB mới nhất, đúng cỡ màn ESP32. */
interface FrameSource {
    fun copyLatest(dst: IntArray)
}
