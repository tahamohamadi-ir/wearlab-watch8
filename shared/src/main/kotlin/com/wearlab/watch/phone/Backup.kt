package com.wearlab.watch.phone

import com.wearlab.common.daily.DailyFormat
import java.io.*
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup = zip of all everyday segments, encrypted with a password: PBKDF2-HMAC-SHA256 (600 000 rounds) and AES-256-GCM in 1 MB blocks.
 * Block number and "last block" are authenticated, so a changed, reordered or cut-off file is refused instead of half restored.
 */
object Backup {
    private const val MAGIC = "WLBK1"
    private const val BLOCK = 1 shl 20
    const val ROUNDS = 600_000

    class WrongPassword : IOException("wrong password or damaged file")

    private fun key(pw: CharArray, salt: ByteArray, rounds: Int) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw, salt, rounds, 256)).encoded, "AES")

    private fun cipher(mode: Int, k: SecretKeySpec, prefix: ByteArray, n: Int, last: Boolean) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, k, GCMParameterSpec(128, prefix + byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())))
        updateAAD(byteArrayOf(if (last) 1 else 0))
    }

    private class Encrypting(private val out: DataOutputStream, private val k: SecretKeySpec, private val prefix: ByteArray) : OutputStream() {
        private val buf = ByteArray(BLOCK); private var n = 0; private var block = 0; private var closed = false
        private fun put(last: Boolean) { val c = cipher(Cipher.ENCRYPT_MODE, k, prefix, block++, last).doFinal(buf, 0, n); out.writeBoolean(last); out.writeInt(c.size); out.write(c); n = 0 }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) { var o = off; var l = len; while (l > 0) { if (n == BLOCK) put(false); val k = minOf(l, BLOCK - n); System.arraycopy(b, o, buf, n, k); n += k; o += k; l -= k } }
        override fun close() { if (!closed) { closed = true; put(true); out.close() } }
    }

    fun write(root: File, out: OutputStream, pw: CharArray, rounds: Int = ROUNDS): Int {
        val r = SecureRandom(); val salt = ByteArray(16).also(r::nextBytes); val prefix = ByteArray(8).also(r::nextBytes)
        val d = DataOutputStream(out.buffered()); d.writeUTF(MAGIC); d.writeInt(rounds); d.write(salt); d.write(prefix)
        var n = 0
        ZipOutputStream(Encrypting(d, key(pw, salt, rounds), prefix)).use { z ->
            for (dir in root.listFiles { f -> f.isDirectory && f.name.startsWith(DailyFormat.PREFIX) }.orEmpty().sortedBy { it.name })
                for (f in dir.listFiles { f -> f.name.startsWith("seg_") && f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }) { z.putNextEntry(ZipEntry("${dir.name}/${f.name}")); f.inputStream().use { it.copyTo(z) }; n++ }
        }
        return n
    }

    /** Decrypts and authenticates the whole file; nothing of [out] may be used unless this returns. */
    private fun decrypt(input: InputStream, pw: CharArray, out: OutputStream) = DataInputStream(input.buffered()).use { d ->
        if (runCatching { d.readUTF() }.getOrNull() != MAGIC) throw IOException("not a WearLab backup")
        val rounds = d.readInt(); if (rounds !in 1..5_000_000) throw IOException("not a WearLab backup")
        val salt = ByteArray(16).also(d::readFully); val prefix = ByteArray(8).also(d::readFully); val k = key(pw, salt, rounds)
        var i = 0
        while (true) {
            val last = d.readBoolean(); val len = d.readInt(); if (len !in 16..BLOCK + 16) throw WrongPassword()
            out.write(cipher(Cipher.DECRYPT_MODE, k, prefix, i++, last).doFinal(ByteArray(len).also(d::readFully)))
            if (last) break
        }
    }

    private inline fun <T> checked(f: () -> T): T = try { f() } catch (e: GeneralSecurityException) { throw WrongPassword() } catch (e: EOFException) { throw WrongPassword() }

    private inline fun entries(zip: InputStream, each: (String, InputStream) -> Unit) = ZipInputStream(zip).use { z ->
        while (true) { val e = z.nextEntry ?: break; if (!NAME.matches(e.name)) throw IOException("unexpected entry ${e.name}"); each(e.name, z) }
    }

    private val NAME = Regex("${DailyFormat.PREFIX}\\w+/seg_\\w+\\.csv")

    /** For viewing: the decrypted data stay in memory and are never written to the disk. */
    fun read(input: InputStream, pw: CharArray, each: (String, ByteArray) -> Unit) = checked {
        val o = ByteArrayOutputStream(); decrypt(input, pw, o); entries(ByteArrayInputStream(o.toByteArray())) { n, z -> each(n, z.readBytes()) }
    }

    /** Decrypts and checks the whole file into [tmp] first; existing segments are never overwritten. Returns the number of new ones. */
    fun restore(input: InputStream, root: File, tmp: File, pw: CharArray): Int = checked {
        try {
            tmp.outputStream().buffered().use { decrypt(input, pw, it) }
            var n = 0
            entries(tmp.inputStream().buffered()) { name, z ->
                val f = File(root, name)
                if (!f.exists()) { f.parentFile!!.mkdirs(); val part = File(f.path + ".tmp"); part.outputStream().use { z.copyTo(it) }; part.renameTo(f); n++ }
            }
            n
        } finally { tmp.delete() }
    }
}
