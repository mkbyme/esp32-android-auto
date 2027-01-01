package espauto.core

/** So phiên bản app với bản phát hành trên GitHub. */
object Release {
    private val TAG = Regex("""/releases/tag/v(\d{1,5}\.\d{1,5}\.\d{1,5})$""")

    /** Trang releases/latest chuyển hướng tới .../releases/tag/v1.2.3; lấy ra 1.2.3. */
    fun version(location: String?): String? = location?.let { TAG.find(it) }?.groupValues?.get(1)

    /** So theo từng số, để 1.10.0 mới hơn 1.9.0. */
    fun newer(latest: String, current: String): Boolean {
        val a = latest.split(".").map { it.toInt() }; val b = current.split(".").map { it.toInt() }
        return a.zip(b).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: false
    }
}
