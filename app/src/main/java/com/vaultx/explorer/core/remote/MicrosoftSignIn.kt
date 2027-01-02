package com.vaultx.explorer.core.remote

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

data class MicrosoftTokens(val access: String, val refresh: String, val validSeconds: Long)

/** What has to be remembered while the user is in the browser. */
@Serializable
data class PendingSignIn(val state: String, val verifier: String, /** Signs in again to this connection, or adds a new one. */ val connectionId: String? = null)

/**
 * Sign-in in the phone's browser, so FilePitara never sees the password. The app has no secret of its own: the verifier
 * (PKCE) proves that the app that started the sign-in is the one that finishes it.
 */
class MicrosoftSignIn(private val clientId: String, private val server: String = "https://login.microsoftonline.com/common/oauth2/v2.0") {
    private val http = CloudHttp { "" }

    fun begin(connectionId: String? = null) = PendingSignIn(random(), random(), connectionId)

    fun address(pending: PendingSignIn): HttpUrl = "$server/authorize".toHttpUrl().newBuilder()
        .addQueryParameter("client_id", clientId)
        .addQueryParameter("response_type", "code")
        .addQueryParameter("redirect_uri", REDIRECT)
        .addQueryParameter("scope", SCOPES)
        .addQueryParameter("state", pending.state)
        .addQueryParameter("code_challenge", encode(MessageDigest.getInstance("SHA-256").digest(pending.verifier.toByteArray())))
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("prompt", "select_account")
        .build()

    /** [state] and [code] come from the address that the browser opened. Any app could have opened it. */
    fun finish(pending: PendingSignIn, state: String?, code: String): MicrosoftTokens {
        if (state != pending.state) throw RemoteException(RemoteProblem.BAD_LOGIN)
        return ask("grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT, "code_verifier" to pending.verifier)
    }

    fun renew(refreshToken: String): MicrosoftTokens = ask("grant_type" to "refresh_token", "refresh_token" to refreshToken, "scope" to SCOPES)

    private fun ask(vararg fields: Pair<String, String>): MicrosoftTokens {
        val form = FormBody.Builder().add("client_id", clientId).apply { fields.forEach { (key, value) -> add(key, value) } }.build()
        val answer = try {
            http.send("$server/token".toHttpUrl(), "POST", form, signed = false) { it.json() }
        } catch (e: RemoteException) {
            // Microsoft answers 400 when a sign-in has run out or was withdrawn.
            throw if (e.problem == RemoteProblem.OTHER && e.cause == null) RemoteException(RemoteProblem.SIGN_IN_AGAIN, e) else e
        }
        return MicrosoftTokens(
            answer.text("access_token") ?: throw RemoteException(RemoteProblem.SIGN_IN_AGAIN),
            answer.text("refresh_token").orEmpty(),
            answer.text("expires_in")?.toLongOrNull() ?: 0,
        )
    }

    private fun random() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    companion object {
        /** Also in AndroidManifest.xml, and in the app registration at Microsoft. */
        const val REDIRECT = "com.filepitara.app://onedrive"
        private const val SCOPES = "User.Read Files.ReadWrite offline_access"
    }
}
