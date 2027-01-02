package com.vaultx.explorer.ui

import android.app.Application
import android.app.job.JobScheduler
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import android.system.Os
import android.system.StructStat
import android.system.StructTimespec
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.vaultx.explorer.core.ARCHIVE_FOLDER
import com.vaultx.explorer.core.DAY_MILLIS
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
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File

/** Test files are new, so their real arrival time would keep all of them out of the archive. */
@Implements(Os::class)
class ArrivedLongAgo {
    companion object {
        @JvmStatic @Implementation
        fun stat(path: String): StructStat {
            val time = StructTimespec(0, 0)
            return StructStat(0, 0, 0, 0, 0, 0, 0, File(path).length(), time, time, time, 0, 0)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class, ArrivedLongAgo::class], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveScreensTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var phone: File
    private lateinit var container: AppContainer
    private val context get() = RuntimeEnvironment.getApplication()
    private val jobs get() = context.getSystemService(JobScheduler::class.java).allPendingJobs.size

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        file("Download/report.txt", 400, "line\n".repeat(20_000)); file("Download/ticket.pdf", 200); file("Download/new.pdf", 2)
        file("Work/plan.pdf", 800); file("DCIM/Camera/trip.jpg", 900)
        container = AppContainer(context)
        compose.setContent { VaultXRoot(container) }
    }

    private fun file(path: String, days: Int, text: String = path) = File(phone, path).apply {
        parentFile!!.mkdirs(); writeText(text); setLastModified(System.currentTimeMillis() - days * DAY_MILLIS)
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun shot(name: String) {
        val folder = System.getenv("VAULTX_SHOTS") ?: return
        compose.waitForIdle()
        File(folder, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun openArchive() {
        waitFor("Auto-archive")
        compose.onNodeWithText("Auto-archive").performScrollTo().performClick()
        waitFor("No folders chosen")
    }

    @Test fun `it is off, and turning it on needs a folder and a yes`() {
        openArchive(); shot("start")
        tap("Archive automatically"); waitFor("Choose at least one folder first.")
        tap("Download"); waitFor("in 2 files older than 6 months")
        tap("Archive automatically"); waitFor("FilePitara archives 2 files"); shot("confirm")
        assertEquals(0, jobs); assertTrue(File(phone, "Download/ticket.pdf").exists())
        tap("Turn on"); waitFor("2 files archived"); shot("on")
        assertEquals(1, jobs)
        assertEquals(listOf("new.pdf"), File(phone, "Download").list()!!.toList())
        tap("Archive automatically"); waitFor("Off. Files only move")
        assertEquals(0, jobs)
    }

    @Test fun `archived files keep their names, can be restored, and are then left alone`() {
        openArchive(); tap("Download"); waitFor("in 2 files"); tap("Archive now"); waitFor("2 files archived")
        tap("Archived files"); waitFor("report.txt"); shot("files")
        compose.onNodeWithText("report.txt").performTouchInput { longClick() }
        tap("Restore"); waitFor("1 item restored")
        assertEquals(100_000L, File(phone, "Download/report.txt").length())
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Nothing to archive")
        compose.onNodeWithText("Archive now").assertIsNotEnabled()
    }

    @Test fun `undo puts everything back`() {
        openArchive(); tap("Download"); waitFor("in 2 files"); tap("Archive now"); waitFor("2 files archived")
        tap("Undo"); waitFor("2 items restored")
        assertEquals(3, File(phone, "Download").list()!!.size)
        assertFalse(File(phone, ARCHIVE_FOLDER).exists())
    }

    @Test fun `another folder can be picked, but not the whole phone`() {
        openArchive()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Choose another folder"))
        tap("Choose another folder"); waitFor("Work"); shot("picker")
        compose.onNodeWithText("Use this folder").assertIsNotEnabled()
        tap("Work"); waitFor("No folders in here"); tap("Use this folder")
        waitFor("in 1 file older than 6 months")
    }

    @Test fun `a shorter time finds more`() {
        openArchive(); tap("Download"); waitFor("in 2 files older than 6 months")
        tap("1 year"); waitFor("in 1 file older than 1 year")
    }

    @Test @Config(fontScale = 2f, qualifiers = "w320dp-h640dp-night-xhdpi")
    fun `the rules can be reached with the largest text`() {
        openArchive()
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Download")); tap("Download"); shot("large")
        list.performScrollToNode(hasText("Compress to save space")); shot("large-end")
    }
}
