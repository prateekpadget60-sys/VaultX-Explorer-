package com.vaultx.explorer.ui.remote

import android.app.Application
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.vaultx.explorer.core.remote.TestBox
import com.vaultx.explorer.core.remote.ftpServer
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.ui.FileAccessGranted
import com.vaultx.explorer.ui.VaultXRoot
import java.io.File
import org.apache.ftpserver.FtpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.StorageVolumeBuilder

/** Adds a real FTP server through the screens and moves files both ways. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteScreensTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var phone: File
    private lateinit var home: File
    private lateinit var server: FtpServer
    private lateinit var container: AppContainer
    private var port = 0

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        home = tmp.newFolder("server")
        val context = RuntimeEnvironment.getApplication()
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        File(home, "Music").mkdirs()
        File(home, "Music/song.mp3").writeText("la la")
        File(phone, "notes.txt").writeText("remember")
        ftpServer(home).let { (started, at) -> server = started; port = at }
        container = AppContainer(context, TestBox())
        compose.setContent { VaultXRoot(container) }
    }

    @After fun tearDown() = server.stop()

    private fun waitFor(what: SemanticsMatcher) = compose.waitUntil(15_000) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(what: SemanticsMatcher) {
        waitFor(what)
        compose.onAllNodes(what).onLast().performClick()
    }

    private fun tap(text: String) = tap(hasText(text))

    private fun type(label: String, text: String) {
        val field = hasSetTextAction() and hasText(label)
        waitFor(field)
        compose.onAllNodes(field).onFirst().performScrollTo().performTextInput(text)
    }

    private fun addServer() {
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Network and cloud")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("Network and cloud")).onFirst().performScrollTo().performClick()
        tap("FTP server")
        type("Address", "127.0.0.1:$port")
        type("User name", "me")
        type("Password", "secret")
        type("Name in FilePitara (optional)", "Home server")
        val connect = hasText("Connect") and hasClickAction()
        compose.onNode(connect).performScrollTo().performClick()
        // Encryption is on until the user decides otherwise.
        waitFor(hasText("doesn’t offer a secure connection", substring = true))
        compose.onNode(hasText("Encrypt the connection (FTPS)")).performScrollTo().performClick()
        compose.onNode(connect).performScrollTo().performClick()
        waitFor(hasText("Music"))
    }

    @Test fun `a server is added and files go both ways`() {
        addServer()
        assertFalse("secret" in File(RuntimeEnvironment.getApplication().filesDir, "connections").readText())

        // From the server to the phone.
        tap("Music")
        waitFor(hasText("song.mp3"))
        compose.onNode(hasText("song.mp3")).performTouchInput { longClick() }
        tap("Copy to phone")
        waitFor(hasText("notes.txt"))
        tap("Copy here")
        compose.waitUntil(15_000) { File(phone, "song.mp3").exists() }

        // And the other way, as a move: the original waits in the trash bin.
        waitFor(hasText("1 item copied"))
        compose.onNode(hasText("notes.txt")).performTouchInput { longClick() }
        tap("Move")
        repeat(2) { tap(hasContentDescription("Back")) }
        waitFor(hasText("Home server"))
        tap("Move here")
        compose.waitUntil(15_000) { File(home, "notes.txt").exists() && !File(phone, "notes.txt").exists() }
        waitFor(hasText("notes.txt"))
        assertEquals("notes.txt", container.trash.entries().single().name)
    }

    @Test fun `deleting on a server says that it is for good`() {
        addServer()
        compose.onNode(hasText("Music")).performTouchInput { longClick() }
        tap("Delete")
        waitFor(hasText("You can’t undo this.", substring = true))
        tap(hasText("Delete") and hasClickAction())
        waitFor(hasText("This folder is empty"))
        assertTrue(home.list()!!.isEmpty())
    }
}
