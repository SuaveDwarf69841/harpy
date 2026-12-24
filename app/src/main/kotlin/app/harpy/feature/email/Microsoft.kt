package app.harpy.feature.email

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import app.harpy.HarpyApp
import app.harpy.MainActivity
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.util.Base64
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Harpy's registration with Microsoft, made by hand. The README has the settings. Nothing here is a secret. */
object MicrosoftApp {
    /** The "Application (client) ID". A copy of Harpy without one says that Outlook isn't ready. */
    const val ID = "93cf7d6a-6623-4a91-8618-e872a249c6b3"

    /** Where the sign-in page sends the harpist back to. The last part comes from the key that signs releases. */
    const val RETURN = "msauth://app.harpy.business/UgGkEQtStXdIwP6vCf7PAGbnPAI%3D"
}

/** A sign-in that is open in the browser. Kept encrypted, because Android may close Harpy meanwhile. */
@Serializable
data class SignInRequest(
    /** Comes back with the answer, so that an answer to some other question is noticed. */
    val state: String,
    /** Proves that whoever collects the keys is whoever asked for them. */
    val proof: String,
    val address: String,
    val name: String,
) {
    override fun toString() = "SignInRequest"

    companion object {
        fun to(address: String, name: String) = SignInRequest(random(), random(), address, name)
        private fun random(): String = unpadded(ByteArray(32).also(SecureRandom()::nextBytes))
    }
}

/** [short] opens the mailbox for about an hour, until [until]. [long] is for getting the next short one. */
class MicrosoftKeys(val short: String, val long: String, val until: Long)

/**
 * Microsoft takes no passwords from other apps. The harpist signs in on Microsoft's own page, in the
 * browser, and Microsoft gives Harpy keys to the mailbox. They can be taken back at account.microsoft.com.
 */
class Microsoft(
    private val id: String = MicrosoftApp.ID,
    private val web: Web = Web(),
    private val door: String = "https://login.microsoftonline.com/common/oauth2/v2.0",
    private val home: String = "https://graph.microsoft.com/v1.0",
) {
    val registered: Boolean get() = id.isNotEmpty()

    /** The page to sign in on. */
    fun page(request: SignInRequest): String = "$door/authorize?" + form(
        "client_id" to id, "response_type" to "code", "redirect_uri" to MicrosoftApp.RETURN, "response_mode" to "query", "scope" to SCOPES,
        "state" to request.state, "login_hint" to request.address,
        "code_challenge_method" to "S256", "code_challenge" to unpadded(MessageDigest.getInstance("SHA-256").digest(request.proof.toByteArray())),
    )

    /** Swaps the [code] that came back from the page for keys. */
    fun keys(code: String, request: SignInRequest): MicrosoftKeys =
        ask("grant_type" to "authorization_code", "code" to code, "redirect_uri" to MicrosoftApp.RETURN, "code_verifier" to request.proof)

    fun renew(long: String): MicrosoftKeys = ask("grant_type" to "refresh_token", "refresh_token" to long)

    fun link(account: MailAccount, key: (fresh: Boolean) -> String): GraphLink = GraphLink(account, web, home, key)

    private fun ask(vararg fields: Pair<String, String>): MicrosoftKeys {
        val asked = System.currentTimeMillis()
        val reply = try {
            web.ask("POST", "$door/token", mapOf("Content-Type" to "application/x-www-form-urlencoded"), form("client_id" to id, "scope" to SCOPES, *fields).toByteArray())
        } catch (e: IOException) {
            throw webTrouble(e)
        }
        val answer = try { JSON.decodeFromString<Answer>(reply.text) } catch (_: SerializationException) { Answer() }
        if (reply.good && answer.short.isNotEmpty()) {
            // Microsoft usually gives a new long key each time. If it doesn't, the old one goes on working.
            return MicrosoftKeys(answer.short, answer.long.ifEmpty { fields.toMap()["refresh_token"].orEmpty() }, asked + answer.seconds * 1000)
        }
        throw MailTrouble(if (answer.error in SIGN_IN_AGAIN) MailProblem.SIGNED_OUT else MailProblem.BUSY, microsoftWords(answer.explained))
    }

    @Serializable
    private class Answer(
        @SerialName("access_token") val short: String = "", @SerialName("refresh_token") val long: String = "", @SerialName("expires_in") val seconds: Long = 0,
        val error: String = "", @SerialName("error_description") val explained: String = "",
    )

    private companion object {
        /** Read and mark email, send it, know whose mailbox it is, and stay signed in. */
        const val SCOPES = "https://graph.microsoft.com/Mail.ReadWrite https://graph.microsoft.com/Mail.Send https://graph.microsoft.com/User.Read offline_access"
        val SIGN_IN_AGAIN = setOf("invalid_grant", "interaction_required", "login_required", "consent_required")
        val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}

/** What Microsoft says about a failed sign-in, up to where it turns into numbers for its own staff. */
internal fun microsoftWords(said: String): String = said.lineSequence().firstOrNull().orEmpty().substringBefore("Trace ID:").trim().take(300)

/** Only a server that can't prove its name is unsafe. Other failures are what a poor signal looks like. */
internal fun webTrouble(e: IOException): MailTrouble {
    val unproven = e is SSLPeerUnverifiedException || generateSequence(e as Throwable?) { it.cause }.take(10).any { it is CertificateException }
    return MailTrouble(if (unproven) MailProblem.NOT_SAFE else MailProblem.OFFLINE, cause = e)
}

internal fun form(vararg fields: Pair<String, String>): String = fields.joinToString("&") { (name, value) -> name + "=" + escaped(value) }

internal fun escaped(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

private fun unpadded(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/** Opens Microsoft's page over Harpy, in the harpist's own browser, where they may be signed in already. */
fun Context.openSignInPage(page: String) {
    // The empty session is what asks a browser for a tab that belongs to this app. Others open the page as usual.
    val tab = Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) }
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).putExtras(tab))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "Signing in needs a web browser, and this phone doesn't have one", Toast.LENGTH_LONG).show()
    }
}

/** Where Microsoft's page leads back to. It shows nothing itself. Any app can open it, so [Mailbox.returned] checks what it is given. */
class MicrosoftReturn : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.data?.let { (application as HarpyApp).mail.returned(it) }
        // Closes the browser's tab, and shows Harpy as it was left.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
