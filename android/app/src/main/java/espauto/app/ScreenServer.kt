package espauto.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import java.net.InetSocketAddress
import java.net.Socket

/** Phía app của [VirtualScreenServer]. */
object ScreenServer {
    private val lock = Object()
    private var remote: IVirtualScreen? = null

    /** Tiến trình đang sống, dùng được không cần Wi-Fi. */
    val ready get() = synchronized(lock) { remote }?.asBinder()?.pingBinder() == true

    fun port(c: Context) = 20000 + (c.packageName.hashCode() and 0x3fff)

    /** Binder của tiến trình màn hình ảo; null nếu nó chưa chạy. */
    fun get(c: Context): IVirtualScreen? {
        synchronized(lock) { remote?.takeIf { it.asBinder().pingBinder() }?.let { return it }; remote = null }
        for (i in 0 until 6) {
            val up = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port(c)), 500) } }.isSuccess
            synchronized(lock) { if (up && remote == null) lock.wait(1500); remote?.let { return it } }
            if (!up && i >= 2) return null
            Thread.sleep(300)
        }
        return null
    }

    internal fun accept(b: android.os.IBinder) = synchronized(lock) { remote = IVirtualScreen.Stub.asInterface(b); lock.notifyAll() }
}

class ScreenProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (Binder.getCallingUid() != android.os.Process.SHELL_UID) throw SecurityException("chỉ nhận từ shell")
        if (method == "binder") extras?.getBinder("binder")?.let { ScreenServer.accept(it) }
        return null
    }
    override fun onCreate() = true
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
