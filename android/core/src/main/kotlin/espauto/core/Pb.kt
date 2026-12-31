package espauto.core

import java.io.ByteArrayOutputStream

/** Bộ mã hóa protobuf tối giản, đủ cho các thông điệp Android Auto mà app dùng. */
class PbWriter {
    private val out = ByteArrayOutputStream()
    private fun varint(v: Long) {
        var x = v
        while (x and 0x7fL.inv() != 0L) { out.write((x.toInt() and 0x7f) or 0x80); x = x ushr 7 }
        out.write(x.toInt())
    }
    fun int(field: Int, v: Long) = apply { varint((field.toLong() shl 3)); varint(v) }
    fun int(field: Int, v: Int) = int(field, v.toLong())
    fun bool(field: Int, v: Boolean) = int(field, if (v) 1 else 0)
    fun bytes(field: Int, b: ByteArray) = apply {
        varint((field.toLong() shl 3) or 2); varint(b.size.toLong()); out.write(b)
    }
    fun str(field: Int, s: String) = bytes(field, s.toByteArray())
    fun msg(field: Int, build: PbWriter.() -> Unit) = bytes(field, PbWriter().apply(build).toByteArray())
    fun toByteArray(): ByteArray = out.toByteArray()
}

fun pb(build: PbWriter.() -> Unit): ByteArray = PbWriter().apply(build).toByteArray()

/** Đọc protobuf thành các trường; dữ liệu hỏng ném IllegalArgumentException. */
class PbReader(private val b: ByteArray) {
    private val fields = ArrayList<Pair<Int, Any>>()
    private var p = 0

    init {
        while (p < b.size) {
            val tag = varint()
            val f = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> fields.add(f to varint())
                1 -> skip(8)
                2 -> { val n = varint(); val s = p; require(n in 0..(b.size - p).toLong()); skip(n.toInt()); fields.add(f to b.copyOfRange(s, p)) }
                5 -> skip(4)
                else -> throw IllegalArgumentException("wire type")
            }
        }
    }

    private fun skip(n: Int) { require(n >= 0 && p + n <= b.size) { "truncated" }; p += n }
    private fun varint(): Long {
        var r = 0L; var s = 0
        while (true) {
            require(p < b.size && s < 64) { "varint" }
            val x = b[p++].toInt()
            r = r or ((x and 0x7f).toLong() shl s)
            if (x and 0x80 == 0) return r
            s += 7
        }
    }

    fun long(f: Int): Long? = fields.lastOrNull { it.first == f && it.second is Long }?.second as Long?
    fun int(f: Int): Int? = long(f)?.toInt()
    fun bytes(f: Int): ByteArray? = fields.lastOrNull { it.first == f && it.second is ByteArray }?.second as ByteArray?
    fun str(f: Int): String? = bytes(f)?.toString(Charsets.UTF_8)
    fun msg(f: Int): PbReader? = bytes(f)?.let { PbReader(it) }
}
