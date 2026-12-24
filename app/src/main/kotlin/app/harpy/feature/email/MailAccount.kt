package app.harpy.feature.email

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** When to say that new email has come. Anything but [NEVER] also checks for it while Harpy is closed. */
enum class MailAlerts(val label: String) { NEVER("Never"), CLIENTS("Emails from clients"), ALL("All new email") }

/**
 * A server and the port to reach it on. Nearly every port is encrypted from the first word. These two
 * start plain, and must switch to an encrypted connection before the password is sent.
 */
@Serializable
data class MailHost(val host: String, val port: Int, val upgrades: Boolean = port == 587 || port == 143)

/** Everything needed to read and send as the harpist, except the password. */
@Serializable
data class MailAccount(
    val address: String,
    val provider: MailProvider,
    val incoming: MailHost,
    val outgoing: MailHost,
    val username: String = address,
    /** What people see beside the address. */
    val name: String = "",
    val alerts: MailAlerts = MailAlerts.NEVER,
)

/** For Microsoft, [password] is the long key that its sign-in page gave Harpy, and never the harpist's own password. */
@Serializable
data class MailLogin(val account: MailAccount, val password: String) {
    // Never let a password reach a log or an error report.
    override fun toString() = "MailLogin(${account.incoming.host})"
}

/** Locks and unlocks a few bytes with a key that can't leave this phone. */
interface MailLock {
    fun lock(plain: ByteArray): ByteArray
    fun unlock(locked: ByteArray): ByteArray
}

/** The key is made inside the Android Keystore, so a copy of the file is useless anywhere else. */
class KeystoreLock : MailLock {
    override fun lock(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(plain)
    }

    override fun unlock(locked: ByteArray): ByteArray {
        val iv = locked.copyOfRange(1, 1 + locked[0])
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return cipher.doFinal(locked, 1 + iv.size, locked.size - 1 - iv.size)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "harpy-email"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}

/** A secret in one encrypted file, outside everything that a backup or a move to another phone copies. */
class LockedFile<T : Any>(context: Context, name: String, private val kind: KSerializer<T>, private val lock: MailLock) {
    private val file = AtomicFile(File(mailFolder(context), name))

    /** Null when there is nothing in it, or when this phone can no longer open it. */
    @Synchronized
    fun read(): T? = try {
        if (file.baseFile.exists()) Json.decodeFromString(kind, String(lock.unlock(file.readFully()))) else null
    } catch (_: IOException) {
        null
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** Throws only [IOException]. */
    @Synchronized
    fun write(secret: T) {
        val locked = try {
            lock.lock(Json.encodeToString(kind, secret).toByteArray())
        } catch (e: GeneralSecurityException) {
            throw IOException(e)
        } catch (e: ProviderException) {
            throw IOException(e)
        }
        val out = file.startWrite()
        try {
            out.write(locked)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun delete() = file.delete()
}

/** Downloaded email, unsent email and the sign-in. Never backed up: the provider still has the email. */
internal fun mailFolder(context: Context): File = File(context.noBackupFilesDir, "mail").apply { mkdirs() }
