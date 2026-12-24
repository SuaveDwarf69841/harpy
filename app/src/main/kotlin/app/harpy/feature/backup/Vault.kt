package app.harpy.feature.backup

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable

/*
 * Password protection for a backup. The file is
 *
 *   "HARPYBAK", version (1 byte), iterations (4), salt (16), file salt (32), password check (32)
 *   then pieces: length (4, with the top bit set on the last piece), sealed bytes
 *
 * Each piece is AES-256-GCM with the header as extra authenticated data. The piece's number and
 * whether it is the last are its nonce, so pieces can't be dropped, swapped or cut off unnoticed.
 * Every file gets its own key, made from the password's key and the file salt, so nonces never repeat.
 * Bytes after the last piece are ignored, because some storage apps leave the tail of a longer old file.
 */

/**
 * A password turned into a key. It is kept on the phone so the nightly backup doesn't have to ask.
 * The password itself is never kept.
 */
@Serializable
class BackupKey(val salt: ByteArray, val iterations: Int, val secret: ByteArray) {
    companion object {
        const val SHORTEST_PASSWORD = 8

        /** OWASP's advice for PBKDF2-HMAC-SHA256, checked in December 2026. */
        private const val ITERATIONS = 600_000

        /** Takes about a second on a phone, which is what makes guessing slow. */
        fun from(password: String, salt: ByteArray = random(SALT), iterations: Int = ITERATIONS): BackupKey {
            // Keyboards differ in how they build accented letters, and like to add a space at the end.
            val typed = Normalizer.normalize(password.trim(), Normalizer.Form.NFKC).toCharArray()
            val secret = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(typed, salt, iterations, 256)).encoded
            return BackupKey(salt, iterations, secret)
        }
    }
}

private val MAGIC = "HARPYBAK".toByteArray()
private const val VERSION: Byte = 1
private const val SALT = 16
private const val FILE_SALT = 32
private const val CHECK = 32
private const val HEADER = 8 + 1 + 4 + SALT + FILE_SALT + CHECK
private const val PIECE = 64 * 1024
private const val TAG = 16
private const val LAST = 1 shl 31

private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

private fun BackupKey.derive(purpose: String, fileSalt: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(secret, "HmacSHA256")); update(purpose.toByteArray()); doFinal(fileSalt) }

/** Seals and opens pieces in order. */
private class Pieces(private val mode: Int, private val key: SecretKeySpec, private val header: ByteArray) {
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var number = 0L

    fun next(bytes: ByteArray, size: Int, last: Boolean): ByteArray {
        val nonce = ByteBuffer.allocate(12).putInt(if (last) 1 else 0).putLong(number++).array()
        cipher.init(mode, key, GCMParameterSpec(TAG * 8, nonce))
        cipher.updateAAD(header)
        return cipher.doFinal(bytes, 0, size)
    }
}

/** Protects everything written to it. Must be closed to finish the file. */
internal class SealedOutput(private val out: OutputStream, key: BackupKey) : OutputStream() {
    private val pieces: Pieces
    private val waiting = ByteArray(PIECE)
    private var size = 0
    private var closed = false

    init {
        val fileSalt = random(FILE_SALT)
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).put(VERSION).putInt(key.iterations).put(key.salt).put(fileSalt).put(key.derive("check", fileSalt)).array()
        out.write(header)
        pieces = Pieces(Cipher.ENCRYPT_MODE, SecretKeySpec(key.derive("file", fileSalt), "AES"), header)
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var from = off
        while (from < off + len) {
            if (size == PIECE) seal(last = false)
            val count = minOf(PIECE - size, off + len - from)
            b.copyInto(waiting, size, from, from + count)
            size += count
            from += count
        }
    }

    private fun seal(last: Boolean) {
        val sealed = pieces.next(waiting, size, last)
        out.write(ByteBuffer.allocate(4).putInt(if (last) sealed.size or LAST else sealed.size).array())
        out.write(sealed)
        size = 0
    }

    override fun close() {
        if (closed) return
        closed = true
        seal(last = true)
        out.close()
    }
}

/** What the start of a protected backup says about it. */
internal class SealedHeader(private val bytes: ByteArray) {
    private val iterations: Int
    private val salt = ByteArray(SALT)
    private val fileSalt = ByteArray(FILE_SALT)
    private val check = ByteArray(CHECK)

    init {
        val from = ByteBuffer.wrap(bytes, MAGIC.size, bytes.size - MAGIC.size)
        if (from.get() != VERSION) throw UnreadableBackup(ReadProblem.TOO_NEW)
        iterations = from.int
        from.get(salt).get(fileSalt).get(check)
        // A damaged number here could otherwise keep the phone busy for hours.
        if (iterations !in 1..10_000_000) throw UnreadableBackup(ReadProblem.DAMAGED)
    }

    /** Null if the password is wrong. */
    fun unlock(password: String): BackupKey? = BackupKey.from(password, salt, iterations).takeIf(::fits)

    fun fits(key: BackupKey) = MessageDigest.isEqual(key.derive("check", fileSalt), check)

    fun open(rest: InputStream, key: BackupKey): InputStream =
        SealedInput(DataInputStream(rest), Pieces(Cipher.DECRYPT_MODE, SecretKeySpec(key.derive("file", fileSalt), "AES"), bytes))

    companion object {
        /** Reads the header from [input], or puts the stream back to its start and gives null if there is no password on it. */
        fun read(input: InputStream): SealedHeader? {
            input.mark(HEADER)
            val bytes = ByteArray(HEADER)
            var size = 0
            while (size < HEADER) { val read = input.read(bytes, size, HEADER - size); if (read < 0) break; size += read }
            if (size >= MAGIC.size && bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) {
                return if (size == HEADER) SealedHeader(bytes) else throw UnreadableBackup(ReadProblem.DAMAGED)
            }
            input.reset()
            return null
        }
    }
}

private class SealedInput(private val input: DataInputStream, private val pieces: Pieces) : InputStream() {
    private var piece = ByteArray(0)
    private var at = 0
    private var finished = false

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (at == piece.size) if (!nextPiece()) return -1
        val count = minOf(len, piece.size - at)
        piece.copyInto(b, off, at, at + count)
        at += count
        return count
    }

    private fun nextPiece(): Boolean {
        if (finished) return false
        try {
            val length = input.readInt()
            finished = length < 0
            val size = length and Int.MAX_VALUE
            if (size !in TAG..PIECE + TAG) throw UnreadableBackup(ReadProblem.DAMAGED)
            val sealed = ByteArray(size).also { input.readFully(it) }
            piece = pieces.next(sealed, size, last = finished)
            at = 0
            return true
        } catch (_: EOFException) {
            throw UnreadableBackup(ReadProblem.DAMAGED)
        } catch (_: GeneralSecurityException) {
            throw UnreadableBackup(ReadProblem.DAMAGED)
        }
    }

    override fun close() = input.close()
}
