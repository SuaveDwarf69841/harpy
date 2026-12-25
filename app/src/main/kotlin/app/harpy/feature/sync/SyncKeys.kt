package app.harpy.feature.sync

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/*
 * The sync code and what is made from it. The code never leaves the devices: the server only gets
 * an account number and a password that are worked out from it, and can't be turned back into it.
 * web/site/js/crypt.js does the same in the browser, and both are tested with web/test/vectors.json.
 */

/** No 0, O, 1 or I, because they are easily mixed up. 24 of these are 120 random bits. */
private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private const val CODE_LENGTH = 24

internal fun showCode(code: String): String = code.chunked(4).joinToString("-")

/** Reads a code however it was typed, or a whole link with one in it. Null if it isn't one. */
internal fun readCode(typed: String): String? =
    typed.substringAfterLast('#').removePrefix("/").removePrefix("join/").uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        .takeIf { code -> code.length == CODE_LENGTH && code.all { it in LETTERS } }

/** Reads a website's address however it was typed. Null if it can't be one. */
internal fun readAddress(typed: String): String? =
    typed.trim().substringAfter("://").substringBefore('#').substringBefore('/').lowercase()
        .takeIf { it.matches(Regex("([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z0-9-]*[a-z0-9]|localhost(:\\d{1,5})?")) }

private val random = SecureRandom()
private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

private object LastId { var number = 0L }

/** A name for a new record that no other device will ever choose. It starts with the time, so records made later sort later. */
internal fun newId(): String {
    val number = synchronized(LastId) { maxOf(LastId.number + 1, System.currentTimeMillis() * 16).also { LastId.number = it } }
    return number.toString(16).padStart(13, '0') + ByteArray(10).also(random::nextBytes).hex().drop(1)
}

/** Something from the website that this code can't open. */
internal class Unreadable(cause: Exception? = null) : Exception(cause)

internal class SyncKeys(code: String) {
    private val base = mac("harpy-sync-1".toByteArray()).doFinal(code.toByteArray())
    private fun part(name: String, length: Int) = mac(base).run { update(name.toByteArray()); doFinal(byteArrayOf(1)) }.copyOf(length)
    private val records = SecretKeySpec(part("records", 32), "AES")
    private val files = SecretKeySpec(part("files", 32), "AES")
    private val names = part("names", 32)

    val business = part("business", 16).hex()
    val token = part("token", 32).hex()

    /** The id for something that every device has to name the same way, such as a tax year or a file. */
    fun idFor(name: String): String = mac(names).doFinal(name.toByteArray()).copyOf(16).hex()

    fun sealRecord(id: String, record: Record): String = Base64.getEncoder().encodeToString(seal(records, "record|$id", record.toJson().toString().toByteArray()))

    /** Throws [Unreadable]. */
    fun openRecord(id: String, sealed: String): Record = try {
        Record.from(Json.parseToJsonElement(String(open(records, "record|$id", Base64.getDecoder().decode(sealed)))).jsonObject)
    } catch (e: RuntimeException) {
        throw Unreadable(e)
    }

    fun sealPart(id: String, part: Int, of: Int, data: ByteArray): ByteArray = seal(files, "file|$id|$part|$of", data)

    /** Throws [Unreadable]. */
    fun openPart(id: String, part: Int, of: Int, data: ByteArray): ByteArray = open(files, "file|$id|$part|$of", data)

    private fun seal(key: SecretKeySpec, about: String, data: ByteArray): ByteArray {
        val iv = ByteArray(IV).also(random::nextBytes)
        return iv + cipher(Cipher.ENCRYPT_MODE, key, iv, about).doFinal(data)
    }

    private fun open(key: SecretKeySpec, about: String, all: ByteArray): ByteArray = try {
        if (all.size < IV) throw Unreadable()
        cipher(Cipher.DECRYPT_MODE, key, all.copyOf(IV), about).doFinal(all, IV, all.size - IV)
    } catch (e: GeneralSecurityException) {
        throw Unreadable(e)
    }

    private fun cipher(mode: Int, key: SecretKeySpec, iv: ByteArray, about: String) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, iv)); updateAAD(about.toByteArray()) }

    private fun mac(key: ByteArray): Mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }

    companion object {
        private const val IV = 12
        /** How much longer something is once it is sealed. */
        const val ADDED = IV + 16
    }
}
