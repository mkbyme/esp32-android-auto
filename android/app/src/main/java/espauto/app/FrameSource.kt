package espauto.app

/** Nơi cấp hình bản đồ 240x240 ARGB mới nhất. */
interface FrameSource {
    fun copyLatest(dst: IntArray)
}
