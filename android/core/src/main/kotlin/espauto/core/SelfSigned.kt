package espauto.core

import java.io.ByteArrayInputStream
import java.security.KeyPair
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Chứng chỉ X.509 tự ký cho khóa adb; Android không có sẵn API công khai để tạo. */
object SelfSigned {
    private fun tlv(tag: Int, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }; val n = body.size
        val len = when { n < 128 -> byteArrayOf(n.toByte()); n < 256 -> byteArrayOf(0x81.toByte(), n.toByte()); else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte()) }
        return byteArrayOf(tag.toByte()) + len + body
    }

    fun create(keys: KeyPair, name: String): X509Certificate {
        val oidSha256Rsa = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 1, 1, 0x0B)
        val alg = tlv(0x30, tlv(6, oidSha256Rsa), tlv(5))
        val dn = tlv(0x30, tlv(0x31, tlv(0x30, tlv(6, byteArrayOf(0x55, 4, 3)), tlv(0x0C, name.toByteArray()))))
        val valid = tlv(0x30, tlv(0x17, "200101000000Z".toByteArray()), tlv(0x17, "491231235959Z".toByteArray()))
        val tbs = tlv(0x30, tlv(0xA0, tlv(2, byteArrayOf(2))), tlv(2, byteArrayOf(1)), alg, dn, valid, dn, keys.public.encoded)
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(keys.private); update(tbs) }.sign()
        val der = tlv(0x30, tbs, alg, tlv(3, byteArrayOf(0), sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}
