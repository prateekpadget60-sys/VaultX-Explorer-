package com.vaultx.explorer.ui

import android.app.Application
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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

/** Searches the way a user would, on real files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var phone: File

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        val context = RuntimeEnvironment.getApplication()
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        file("Download/Bills/electricity bill.pdf"); file("Pictures/bill.jpg"); file("Documents/Goa plan.txt", daysOld = 500)
        compose.setContent { VaultXRoot(AppContainer(context)) }
    }

    private fun file(path: String, daysOld: Long = 0) = File(phone, path).apply {
        parentFile!!.mkdirs()
        writeText("x")
        setLastModified(System.currentTimeMillis() - daysOld * 86_400_000)
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun waitFor(text: String) = waitUntil { count(text) > 0 }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun openSearch() {
        tap("Search all files")
        waitUntil { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)

    @Test fun `Home searches the whole phone while typing, best names first`() {
        openSearch(); type("bill"); waitFor("3 results")
        val top = { name: String -> compose.onNodeWithText(name).getBoundsInRoot().top }
        assertTrue(top("bill.jpg") < top("electricity bill.pdf"))
        type(" elec"); waitFor("1 result")
        assertEquals(0, count("bill.jpg"))
    }

    @Test fun `filters narrow a search, and can be cleared when nothing is left`() {
        openSearch(); type("bill"); waitFor("3 results")
        tap("Type"); tap("Photos"); waitFor("1 result")
        tap("Date"); tap("Over a year ago"); waitFor("Nothing called “bill”")
        compose.onAllNodes(hasText("Clear filters")).fetchSemanticsNodes().let { assertEquals(2, it.size) }
        compose.onAllNodes(hasText("Clear filters"))[1].performClick()
        waitFor("3 results")
    }

    @Test fun `files can be found without typing`() {
        openSearch(); tap("Changed in the last 7 days"); waitFor("bill.jpg")
        assertEquals(0, count("Goa plan.txt"))
    }

    @Test fun `a finished search is offered again and can be removed`() {
        openSearch(); type("goa"); waitFor("1 result")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNode(hasSetTextAction()).performTextClearance()
        waitFor("Recent searches"); tap("goa"); waitFor("1 result")
        compose.onNodeWithContentDescription("Clear").performClick()
        waitFor("Recent searches")
        compose.onNodeWithContentDescription("Remove “goa” from recent searches").performClick()
        waitUntil { count("Recent searches") == 0 }
    }

    @Test fun `a search in one folder can be widened to all files`() {
        tap("Phone storage"); tap("Pictures"); waitFor("bill.jpg")
        compose.onNodeWithContentDescription("Search").performClick()
        waitFor("Only in Pictures"); type("goa"); waitFor("Nothing called “goa”")
        tap("Search all files"); waitFor("Goa plan.txt")
        tap("Only in Pictures"); waitFor("Nothing called “goa”")
    }

    @Test fun `a result leads to its folder`() {
        openSearch(); type("electricity"); waitFor("1 result")
        compose.onNodeWithContentDescription("Show electricity bill.pdf in its folder").performClick()
        waitFor("Phone storage")
        waitUntil { count("Bills") > 0 }
    }

    @Test @Config(fontScale = 2f, qualifiers = "w320dp-h640dp-xhdpi")
    fun `every filter can be reached with the largest text`() {
        openSearch(); waitFor("Size")
        compose.onNodeWithText("Size").performScrollTo().assertIsDisplayed()
    }
}
