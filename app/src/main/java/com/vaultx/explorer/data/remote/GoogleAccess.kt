package com.vaultx.explorer.data.remote

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.vaultx.explorer.core.remote.RemoteException
import com.vaultx.explorer.core.remote.RemoteProblem
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

sealed interface GoogleAnswer {
    data class Token(val value: String) : GoogleAnswer
    /** The user has to choose an account or agree first. */
    data class Ask(val screen: PendingIntent) : GoogleAnswer
}

/**
 * Google sign-in through Google Play services, which keeps the sign-in and hands out short-lived tokens. Google recognises
 * the app by its package name and signing key, so there is no id or secret in here.
 */
class GoogleAccess(private val context: Context) {
    private val client by lazy { Identity.getAuthorizationClient(context) }
    private val lastTokens = mutableMapOf<String, String>()

    /** [account] is null to let the user choose one. Blocks. */
    fun authorize(account: String?): GoogleAnswer {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE)))
        if (account == null) request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT) else request.setAccount(Account(account, "com.google"))
        return answer(client.authorize(request.build()).await())
    }

    /** Reads what the screen of [GoogleAnswer.Ask] came back with. Null if the user turned back. */
    fun result(data: Intent?): GoogleAnswer? = try {
        answer(client.getAuthorizationResultFromIntent(data))
    } catch (e: ApiException) {
        if (e.statusCode == CommonStatusCodes.CANCELED && NOT_REGISTERED !in e.message.orEmpty()) null else throw e.asRemote()
    }

    private fun answer(result: AuthorizationResult): GoogleAnswer {
        val screen = result.pendingIntent
        if (result.hasResolution() && screen != null) return GoogleAnswer.Ask(screen)
        // Google lets the user take the tick off the only permission.
        if (DRIVE !in result.grantedScopes) throw RemoteException(RemoteProblem.NO_PERMISSION)
        return GoogleAnswer.Token(result.accessToken ?: throw RemoteException(RemoteProblem.SIGN_IN_AGAIN))
    }

    /** For work without the user. */
    @Synchronized
    fun token(account: String, renew: Boolean): String {
        if (renew) lastTokens[account]?.let { client.clearToken(ClearTokenRequest.builder().setToken(it).build()).await() }
        return when (val answer = authorize(account)) {
            is GoogleAnswer.Token -> answer.value.also { lastTokens[account] = it }
            is GoogleAnswer.Ask -> throw RemoteException(RemoteProblem.SIGN_IN_AGAIN)
        }
    }

    private fun <T> Task<T>.await(): T = try {
        Tasks.await(this, 30, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        throw (e.cause as? ApiException)?.asRemote() ?: RemoteException(RemoteProblem.OTHER, e)
    } catch (e: TimeoutException) {
        throw RemoteException(RemoteProblem.TIMEOUT, e)
    }

    private fun ApiException.asRemote() = RemoteException(
        when {
            statusCode == CommonStatusCodes.DEVELOPER_ERROR || NOT_REGISTERED in message.orEmpty() -> RemoteProblem.NOT_SET_UP
            statusCode == CommonStatusCodes.NETWORK_ERROR -> RemoteProblem.OFFLINE
            statusCode == CommonStatusCodes.TIMEOUT -> RemoteProblem.TIMEOUT
            statusCode == CommonStatusCodes.SIGN_IN_REQUIRED || statusCode == CommonStatusCodes.INVALID_ACCOUNT -> RemoteProblem.SIGN_IN_AGAIN
            else -> RemoteProblem.OTHER
        },
        this,
    )

    private companion object {
        const val DRIVE = "https://www.googleapis.com/auth/drive"
        /** Play services reports a missing registration with this number inside other errors. */
        const val NOT_REGISTERED = "28444"
    }
}
