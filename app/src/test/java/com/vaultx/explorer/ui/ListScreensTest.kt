package com.vaultx.explorer.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.vaultx.explorer.data.AppContainer
import org.junit.Assert.assertEquals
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
import java.io.File

/** Selecting, sorting and searching in the file lists, and messages that must not cover buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListScreensTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var phone: File

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        val context = RuntimeEnvironment.getApplication()
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = "com.whatsapp"
                applicationInfo = ApplicationInfo().apply { packageName = "com.whatsapp"; enabled = true }
            },
        )
        val sent = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents"
        file("$sent/bill.pdf", size = 10, modified = 1_000_000)
        file("$sent/letter.pdf", size = 5, modified = 9_000_000)
        file("bill copy.pdf"); file("one.txt"); file("two.txt")
        compose.setContent { VaultXRoot(AppContainer(context)) }
    }

    private fun file(path: String, size: Int = 1, modified: Long = 1_000_000) = File(phone, path).apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(size))
        setLastModified(modified)
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun tap(text: String) {
        waitUntil { count(text) > 0 }
        compose.onNodeWithText(text).performClick()
    }

    private fun tapButton(label: String) = compose.onNodeWithContentDescription(label).performClick()

    private fun top(text: String) = compose.onNodeWithText(text).getBoundsInRoot().top

    @Test fun `selecting can start from the menu`() {
        tap("Phone storage"); waitUntil { count("one.txt") > 0 }
        tapButton("More options"); tap("Select"); waitUntil { count("Select items") > 0 }
        assertEquals(0, count("Delete"))
        tap("one.txt"); waitUntil { count("1 selected") > 0 }
        compose.onNodeWithText("Delete").assertIsDisplayed()
        tap("one.txt"); waitUntil { count("Phone storage") > 0 }
    }

    @Test fun `an app's files start with the newest and can be sorted by size`() {
        tap("WhatsApp"); waitUntil { count("bill.pdf") > 0 }
        assertTrue(top("letter.pdf") < top("bill.pdf"))
        tapButton("Sort"); tap("Size"); waitUntil { top("bill.pdf") < top("letter.pdf") }
    }

    @Test fun `search from an app's files stays inside them`() {
        tap("WhatsApp"); waitUntil { count("bill.pdf") > 0 }
        tapButton("Search"); waitUntil { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("bill")
        waitUntil { count("1 result") > 0 }
        assertEquals(0, count("bill copy.pdf"))
    }

    @Test fun `an app's files start with how much they take up`() {
        tap("WhatsApp"); waitUntil { count("saved by WhatsApp") > 0 }
        assertEquals(2, count("15 B"))
        assertTrue(top("saved by WhatsApp") < top("letter.pdf"))
    }

    @Test fun `tapping Back twice in a hurry goes back once`() {
        file("Trips/Goa/ticket.pdf")
        tap("Phone storage"); tap("Trips"); tap("Goa"); waitUntil { count("ticket.pdf") > 0 }
        val back = compose.onNodeWithContentDescription("Back").getBoundsInRoot()
        val press = { compose.onRoot().performTouchInput { click(Offset(((back.left + back.right) / 2).toPx(), ((back.top + back.bottom) / 2).toPx())) } }
        compose.mainClock.autoAdvance = false
        press()
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        press()
        compose.mainClock.autoAdvance = true
        waitUntil { count("ticket.pdf") == 0 }
        compose.onNodeWithText("Goa").assertIsDisplayed()
    }

    @Test fun `Home is out of reach while another screen covers it`() {
        tap("WhatsApp"); waitUntil { count("bill.pdf") > 0 }
        assertEquals(0, count("Trash bin"))
        tapButton("Back"); waitUntil { count("bill.pdf") == 0 }
        compose.onNodeWithText("Trash bin").performScrollTo().assertIsDisplayed()
        // The trash bin is at the end of Home, so WhatsApp is under the top bar now.
        compose.onRoot().performTouchInput { swipe(center, bottomCenter) }
        tap("WhatsApp"); waitUntil { count("bill.pdf") > 0 }
    }

    @Test fun `a message does not cover the move buttons`() {
        tap("Phone storage"); waitUntil { count("one.txt") > 0 }
        compose.onNodeWithText("one.txt").performTouchInput { longClick() }
        tap("Move"); waitUntil { count("Move here") > 0 }
        compose.onNodeWithText("two.txt").performTouchInput { longClick() }
        tap("Delete"); tap("Move to trash"); waitUntil { count("Undo") > 0 && count("Move here") > 0 }
        val undo = compose.onNodeWithText("Undo").getBoundsInRoot()
        assertTrue("$undo", undo.bottom <= top("Move 1 item here?"))
    }

    @Test @Config(fontScale = 2f, qualifiers = "w320dp-h640dp-xhdpi")
    fun `every action can be reached with the largest text`() {
        tap("Phone storage"); waitUntil { count("one.txt") > 0 }
        compose.onNodeWithText("one.txt").performTouchInput { longClick() }
        waitUntil { count("Share") > 0 }
        compose.onNodeWithText("More").performScrollTo().assertIsDisplayed()
    }
}
