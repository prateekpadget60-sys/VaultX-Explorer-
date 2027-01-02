package com.vaultx.explorer.core.remote

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.common.SMBRuntimeException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException

/** Runs [action] and turns whatever a network library throws into a [RemoteException]. */
internal inline fun <T> remote(action: () -> T): T = try {
    action()
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    throw e.asRemote()
} catch (e: SMBRuntimeException) {
    throw e.asRemote()
}

internal fun Throwable.asRemote(): RemoteException {
    val causes = generateSequence(this) { it.cause }.take(10).toList()
    causes.firstNotNullOfOrNull { it as? RemoteException }?.let { return it }
    val problem = causes.firstNotNullOfOrNull { cause ->
        when (cause) {
            is SMBApiException -> smbProblem(cause.status)
            is UnknownHostException -> RemoteProblem.UNKNOWN_HOST
            is SocketTimeoutException, is TimeoutException -> RemoteProblem.TIMEOUT
            is NoRouteToHostException, is ConnectException -> RemoteProblem.UNREACHABLE
            is SocketException -> RemoteProblem.UNREACHABLE
            else -> null
        }
    }
    return RemoteException(problem ?: RemoteProblem.OTHER, this)
}

private fun smbProblem(status: NtStatus): RemoteProblem = when (status) {
    NtStatus.STATUS_LOGON_FAILURE,
    NtStatus.STATUS_PASSWORD_EXPIRED,
    NtStatus.STATUS_ACCOUNT_DISABLED,
    NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> RemoteProblem.BAD_LOGIN
    NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_CANNOT_DELETE -> RemoteProblem.NO_PERMISSION
    NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
    NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
    NtStatus.STATUS_NO_SUCH_FILE,
    NtStatus.STATUS_BAD_NETWORK_NAME -> RemoteProblem.MISSING
    NtStatus.STATUS_OBJECT_NAME_COLLISION -> RemoteProblem.TAKEN
    NtStatus.STATUS_DISK_FULL -> RemoteProblem.NO_SPACE
    NtStatus.STATUS_IO_TIMEOUT -> RemoteProblem.TIMEOUT
    else -> RemoteProblem.OTHER
}
