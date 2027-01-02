package com.vaultx.explorer.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.SharedPhone
import com.vaultx.explorer.core.SharedVolume
import com.vaultx.explorer.data.ShareState
import com.vaultx.explorer.data.WifiShare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

/** Turns sharing on and off the way a user would, with a browser at the other end. SDK 31 asks for no notifications. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class, qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareScreenTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(Dispatchers.Default)
    @Volatile private var address: InetAddress? = InetAddress.getByName("127.0.0.1")
    private val phone = object : SharedPhone {
        override val name = "Phone"
        override fun volumes() = emptyList<SharedVolume>()
        override fun media() = emptyList<FileItem>()
        override fun page(name: String) = name.toByteArray()
        override fun thumbnail(file: File) = null
        override fun preview(file: File) = null
    }
    private val share = WifiShare(scope, phone, {}, { address })

    @After fun tearDown() {
        share.stop()
        compose.waitUntil(5_000) { share.state.value is ShareState.Off }
        scope.cancel()
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `the address and code show, a guest can be sent away, and stop ends it`() {
        compose.setContent { VaultXTheme { ShareScreen(share) {} } }
        compose.onNodeWithText("Start sharing").performScrollTo().performClick()
        waitFor("Nobody connected yet")
        val on = share.state.value as ShareState.On
        compose.onNodeWithText(on.url!!).assertIsDisplayed()
        compose.onNodeWithContentDescription("Code ${on.code.toList().joinToString(" ")}").assertIsDisplayed()

        val login = URI("${on.url}/login").toURL().openConnection() as HttpURLConnection
        login.setRequestProperty("User-Agent", "Mozilla/5.0 (SMART-TV; Linux; Tizen 7.0)")
        login.doOutput = true
        login.outputStream.write("code=${on.code}".toByteArray())
        assertTrue(login.responseCode == 200)
        waitFor("Samsung TV")
        compose.onNodeWithContentDescription("Disconnect Samsung TV").performScrollTo().performClick()
        waitFor("Nobody connected yet")

        compose.onNodeWithText("Stop sharing").performClick()
        waitFor("Start sharing")
    }

    @Test fun `without Wi-Fi the screen says what to do`() {
        address = null
        compose.setContent { VaultXTheme { ShareScreen(share) {} } }
        compose.onNodeWithText("Start sharing").performScrollTo().performClick()
        waitFor("Connect to Wi-Fi first")
        address = InetAddress.getByName("127.0.0.1")
        compose.onNodeWithText("Try again").performClick()
        waitFor("Stop sharing")
    }
}
