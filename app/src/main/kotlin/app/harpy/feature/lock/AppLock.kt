package app.harpy.feature.lock

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * A PIN for opening Harpy, for a phone that other people pick up. It covers the screen. It doesn't
 * scramble the records, which Android already keeps from other apps, and the settings say so.
 *
 * It belongs to this phone, so it is kept where no backup or move to another phone copies it.
 */

/** [digits] is how long the PIN is, so that the last one opens Harpy without another button. */
@Serializable
class LockSettings(
    val salt: ByteArray,
    val iterations: Int,
    val hash: ByteArray,
    val digits: Int,
    val afterMinutes: Int = 1,
    val fingerprint: Boolean = false,
    val misses: Int = 0,
    /** No more tries until then, in milliseconds since 1970. */
    val waitUntil: Long = 0,
) {
    fun with(afterMinutes: Int = this.afterMinutes, fingerprint: Boolean = this.fingerprint, misses: Int = this.misses, waitUntil: Long = this.waitUntil) =
        LockSettings(salt, iterations, hash, digits, afterMinutes, fingerprint, misses, waitUntil)
}

sealed interface PinResult {
    data object Right : PinResult
    data object Wrong : PinResult
    data class Wait(val seconds: Long) : PinResult
}

val PIN_LENGTH = 4..8

/** Choices for how long Harpy may be left before it locks. */
val LOCK_AFTER = listOf(0, 1, 5, 15, 60)

class AppLock(
    context: Context,
    private val now: () -> Long = System::currentTimeMillis,
    /** Can't be moved by changing the phone's clock. */
    private val uptime: () -> Long = SystemClock::elapsedRealtime,
    private val iterations: Int = 200_000,
) {
    private val file = AtomicFile(File(File(context.noBackupFilesDir, "lock").apply { mkdirs() }, "lock.json"))
    private val current = MutableStateFlow(read())
    private val shut = MutableStateFlow(current.value != null)
    private var leftAt: Long? = null

    /** Null while there is no PIN. */
    val settings: StateFlow<LockSettings?> = current.asStateFlow()

    /** Whether Harpy is waiting for the PIN. */
    val locked: StateFlow<Boolean> = shut.asStateFlow()

    private fun read(): LockSettings? = try {
        if (file.baseFile.exists()) FORMAT.decodeFromString<LockSettings>(String(file.readFully())) else null
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    private fun save(settings: LockSettings?) {
        if (settings == null) file.delete() else {
            val out = file.startWrite()
            try {
                out.write(FORMAT.encodeToString(settings).toByteArray())
                file.finishWrite(out)
            } catch (e: IOException) {
                file.failWrite(out)
                throw e
            }
        }
        current.value = settings
    }

    /** Harpy has gone out of sight. */
    fun left() {
        if (leftAt == null) leftAt = uptime()
    }

    /** Harpy is showing again. */
    fun returned() {
        val away = leftAt?.let { uptime() - it }
        leftAt = null
        val settings = current.value ?: return
        if (away != null && away >= settings.afterMinutes * 60_000L) shut.value = true
    }

    suspend fun setPin(pin: String) = withContext(Dispatchers.Default) {
        require(isUsable(pin))
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val old = current.value
        save(LockSettings(salt, iterations, hash(pin, salt, iterations), pin.length, old?.afterMinutes ?: 1, old?.fingerprint ?: false))
    }

    /** Checks the PIN and opens Harpy if it is right. After five wrong ones, each further miss means a longer wait. */
    suspend fun enter(pin: String): PinResult = withContext(Dispatchers.Default) {
        val settings = current.value ?: return@withContext PinResult.Right.also { shut.value = false }
        // A clock that was put back must not make the wait longer than it ever was.
        val left = minOf(settings.waitUntil - now(), WAITS.last() * 1000)
        if (left > 0) return@withContext PinResult.Wait((left + 999) / 1000)
        if (MessageDigest.isEqual(hash(pin, settings.salt, settings.iterations), settings.hash)) {
            opened()
            return@withContext PinResult.Right
        }
        val misses = settings.misses + 1
        val wait = if (misses < FREE_TRIES) 0 else WAITS[minOf(misses - FREE_TRIES, WAITS.lastIndex)]
        save(settings.with(misses = misses, waitUntil = if (wait == 0L) 0 else now() + wait * 1000))
        if (wait == 0L) PinResult.Wrong else PinResult.Wait(wait)
    }

    /** The phone has recognised its owner, by fingerprint or face. */
    fun opened() {
        current.value?.let { if (it.misses > 0) save(it.with(misses = 0, waitUntil = 0)) }
        shut.value = false
    }

    fun setAfterMinutes(minutes: Int) = change { it.with(afterMinutes = minutes) }
    fun setFingerprint(on: Boolean) = change { it.with(fingerprint = on) }
    private fun change(edit: (LockSettings) -> LockSettings) {
        current.value?.let { save(edit(it)) }
    }

    /** Takes the PIN off. */
    fun remove() {
        save(null)
        shut.value = false
    }

    companion object {
        private val FORMAT = Json { ignoreUnknownKeys = true }
        private const val FREE_TRIES = 5
        private val WAITS = listOf(30L, 60, 300, 900, 3600)

        fun isUsable(pin: String): Boolean = pin.length in PIN_LENGTH && pin.all { it in '0'..'9' }

        /** 0000, 1234 and the like are the first that anyone tries. */
        fun isEasyToGuess(pin: String): Boolean = pin.toSet().size == 1 || pin.zipWithNext().all { (a, b) -> b - a == 1 } || pin.zipWithNext().all { (a, b) -> a - b == 1 }

        private fun hash(pin: String, salt: ByteArray, iterations: Int): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, iterations, 256)).encoded
    }
}
