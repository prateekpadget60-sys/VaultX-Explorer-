package com.vaultx.explorer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.vaultx.explorer.ui.VaultXRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Some phones hold apps they don't know at 60 frames a second unless they ask for more.
        display?.supportedModes?.maxOfOrNull { it.refreshRate }?.let { fastest ->
            window.attributes = window.attributes.apply { preferredRefreshRate = fastest }
        }
        setContent { VaultXRoot((application as VaultXApp).container) }
    }
}
