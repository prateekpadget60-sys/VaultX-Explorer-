package com.vaultx.explorer.data.remote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.vaultx.explorer.MainActivity
import com.vaultx.explorer.R
import com.vaultx.explorer.VaultXApp

/** Takes the answer of the sign-in page and brings FilePitara back to the front. It shows nothing itself. */
class SignInActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val answer = intent.data
        if (answer != null && answer.isHierarchical) {
            (application as VaultXApp).container.remote.finishMicrosoft(
                state = answer.getQueryParameter("state"),
                code = answer.getQueryParameter("code"),
                name = getString(R.string.remote_onedrive),
            )
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
