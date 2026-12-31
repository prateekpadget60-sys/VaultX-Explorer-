package com.vaultx.explorer.ui

import android.app.Application
import android.app.KeyguardManager
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.vaultx.explorer.data.AppContainer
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File

@Implements(Environment::class)
class FileAccessGranted : ShadowEnvironment() {
    companion object {
        @JvmStatic @Implementation
        fun isExternalStorageManager() = true
    }
}

/** Walks through the vault and duplicate screens the way a user would, on real files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PremiumScreensTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var phone: File

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        val context = RuntimeEnvironment.getApplication()
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        file("Download/a.txt", "same"); file("Documents/b.txt", "same"); file("Documents/c.txt", "same"); file("notes.txt", "other")
        compose.setContent { VaultXRoot(AppContainer(context)) }
    }

    private fun file(path: String, text: String) = File(phone, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    /** The tools are at the end of Home. Scrolling all the way keeps the row clear of a message at the bottom. */
    private fun openTool(name: String) {
        waitFor(name)
        compose.onNodeWithText("Trash bin").performScrollTo()
        compose.onNodeWithText(name).performClick()
    }

    private fun select(name: String) {
        waitFor(name)
        compose.onNodeWithText(name).performTouchInput { longClick() }
        tap("More")
    }

    @Test fun `extra copies are selected and deleted, and one stays`() {
        openTool("Duplicate files"); tap("Select extras")
        waitFor("2 selected")
        compose.onNodeWithText("Delete 2 files", substring = true).assertIsDisplayed().performClick()
        tap("Move to trash"); waitFor("No duplicate files")
        assertEquals(1, listOf("Download/a.txt", "Documents/b.txt", "Documents/c.txt").count { File(phone, it).exists() })
    }

    @Test fun `a file moves to the vault, which opens locked`() {
        tap("Phone storage"); select("notes.txt"); tap("Move to vault")
        waitFor("Your gallery"); tap("Move to vault"); waitFor("1 file moved to the vault")
        assertFalse(File(phone, "notes.txt").exists())
        compose.onNodeWithContentDescription("Back").performClick()
        openTool("Private vault"); waitFor("The vault is locked")
        assertTrue(compose.onAllNodes(hasText("notes.txt")).fetchSemanticsNodes().isEmpty())
    }
}
