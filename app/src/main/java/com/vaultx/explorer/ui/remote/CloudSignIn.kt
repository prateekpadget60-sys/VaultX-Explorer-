package com.vaultx.explorer.ui.remote

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.vaultx.explorer.R
import com.vaultx.explorer.core.remote.RemoteException
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.remote.GoogleAnswer
import com.vaultx.explorer.ui.FileActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Starts a sign-in. [busy] is true while FilePitara itself is working on it. */
internal class CloudSignIn(val busy: Boolean, val start: (kind: RemoteKind, connectionId: String?) -> Unit)

/** [onDone] gets the id of the connection that was added or renewed. */
@Composable
internal fun rememberCloudSignIn(container: AppContainer, actions: FileActions, onDone: (String) -> Unit): CloudSignIn {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val remote = container.remote
    val googleName = stringResource(R.string.remote_google)
    var busy by remember { mutableStateOf(false) }
    val done by rememberUpdatedState(onDone)

    /** Runs [work] away from the screen, and says what went wrong. */
    fun <T> attempt(work: () -> T, next: (T) -> Unit) {
        scope.launch {
            busy = true
            try {
                next(withContext(Dispatchers.IO) { work() })
            } catch (e: RemoteException) {
                actions.say(e.problem.message)
            } finally {
                busy = false
            }
        }
    }

    fun addGoogle(token: String) = attempt({ remote.addGoogle(token, googleName) }) { done(it) }

    val screen = rememberLauncherForActivityResult(StartIntentSenderForResult()) { result ->
        attempt({ if (result.resultCode == Activity.RESULT_OK || result.data != null) remote.google.result(result.data) else null }) { answer ->
            if (answer is GoogleAnswer.Token) addGoogle(answer.value)
        }
    }

    LaunchedEffect(Unit) {
        remote.signedIn.collect { result ->
            if (result == null) return@collect
            remote.signedIn.value = null
            result.onSuccess { done(it) }
                .onFailure { actions.say(((it as? RemoteException)?.problem ?: RemoteProblem.OTHER).let { p -> if (p == RemoteProblem.BAD_LOGIN) R.string.remote_not_finished else p.message }) }
        }
    }

    return CloudSignIn(busy) { kind, id ->
        if (busy) return@CloudSignIn
        if (kind == RemoteKind.GOOGLE_DRIVE) {
            attempt({ remote.google.authorize(id?.let(remote.store::get)?.user) }) { answer ->
                when (answer) {
                    is GoogleAnswer.Token -> addGoogle(answer.value)
                    is GoogleAnswer.Ask -> screen.launch(IntentSenderRequest.Builder(answer.screen.intentSender).build())
                }
            }
        } else {
            attempt({ remote.beginMicrosoft(id) }) { address ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
                } catch (_: ActivityNotFoundException) {
                    actions.say(R.string.open_none)
                }
            }
        }
    }
}
