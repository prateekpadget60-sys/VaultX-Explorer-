package com.vaultx.explorer.ui.remote

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vaultx.explorer.R
import com.vaultx.explorer.core.remote.RemoteKind
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.ui.Glyph

@get:DrawableRes
internal val RemoteKind.icon: Int
    get() = when (this) {
        RemoteKind.FTP -> R.drawable.ic_dns
        RemoteKind.SMB -> R.drawable.ic_computer
        // One icon for both, so FilePitara ships no other company's logo.
        RemoteKind.GOOGLE_DRIVE, RemoteKind.ONEDRIVE -> R.drawable.ic_cloud
    }

@get:StringRes
internal val RemoteKind.label: Int
    get() = when (this) {
        RemoteKind.FTP -> R.string.remote_ftp
        RemoteKind.SMB -> R.string.remote_smb
        RemoteKind.GOOGLE_DRIVE -> R.string.remote_google
        RemoteKind.ONEDRIVE -> R.string.remote_onedrive
    }

internal val RemoteKind.isCloud get() = this == RemoteKind.GOOGLE_DRIVE || this == RemoteKind.ONEDRIVE

@get:StringRes
val RemoteProblem.message: Int
    get() = when (this) {
        RemoteProblem.OFFLINE -> R.string.remote_offline
        RemoteProblem.UNKNOWN_HOST -> R.string.remote_unknown_host
        RemoteProblem.UNREACHABLE -> R.string.remote_unreachable
        RemoteProblem.TIMEOUT -> R.string.remote_timeout
        RemoteProblem.BAD_LOGIN -> R.string.remote_bad_login
        RemoteProblem.SIGN_IN_AGAIN -> R.string.remote_signed_out
        RemoteProblem.NOT_SET_UP -> R.string.remote_not_set_up
        RemoteProblem.NO_ENCRYPTION -> R.string.remote_no_encryption
        RemoteProblem.CERTIFICATE -> R.string.remote_certificate
        RemoteProblem.NO_PERMISSION -> R.string.remote_no_permission
        RemoteProblem.REFUSED -> R.string.remote_refused
        RemoteProblem.MISSING -> R.string.why_missing
        RemoteProblem.TAKEN -> R.string.remote_taken
        RemoteProblem.NO_SPACE -> R.string.remote_no_space
        RemoteProblem.TOO_MANY_REQUESTS -> R.string.remote_too_many
        RemoteProblem.OTHER -> R.string.remote_other
    }

@Composable
internal fun KindTile(kind: RemoteKind, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) { Glyph(kind.icon, Modifier.fillMaxSize(0.55f), MaterialTheme.colorScheme.onPrimaryContainer) }
}
