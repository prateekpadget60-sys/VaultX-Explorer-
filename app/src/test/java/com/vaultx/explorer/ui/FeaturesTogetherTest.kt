package com.vaultx.explorer.ui

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Environment
import android.os.Looper
import android.os.UserHandle
import android.os.storage.StorageManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.vaultx.explorer.core.Archive
import com.vaultx.explorer.core.ArchivePlan
import com.vaultx.explorer.core.DAY_MILLIS
import com.vaultx.explorer.core.FileShare
import com.vaultx.explorer.core.OLD_TRASH_FOLDER
import com.vaultx.explorer.core.TRASH_FOLDER
import com.vaultx.explorer.core.WebBody
import com.vaultx.explorer.core.WebRequest
import com.vaultx.explorer.core.blockReading
import com.vaultx.explorer.core.filesUnder
import com.vaultx.explorer.data.AndroidPhone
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
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File

/** Each feature is tested on its own elsewhere. Here they meet: what one hides, the others must not show. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [FileAccessGranted::class], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeaturesTogetherTest {
    @get:Rule(order = 0) val tmp = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var phone: File
    private lateinit var container: AppContainer

    @Before fun setUp() {
        phone = tmp.newFolder("phone")
        val volume = StorageVolumeBuilder("phone", phone, "Phone", UserHandle.getUserHandleForUid(0), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).build()
        shadowOf(context.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        container = AppContainer(context)
    }

    private fun old(path: String) = File(phone, path).apply {
        parentFile!!.mkdirs()
        writeText("the same words again and again. ".repeat(2_000))
        setLastModified(System.currentTimeMillis() - 400 * DAY_MILLIS)
    }

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun await(started: Boolean) {
        assertTrue(started)
        waitUntil { container.runner.running.value == null }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun openFromHome(title: String, shows: String) {
        waitUntil { count(title) > 0 }
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed().performClick()
        waitUntil { count(shows) > 0 }
        picture(title)
        compose.onNodeWithContentDescription("Back").performClick()
        waitUntil { count("Phone storage") > 0 }
    }

    /** Saves the screen if VAULTX_PICTURES names a folder, for looking at it. */
    private fun picture(name: String) {
        val folder = System.getenv("VAULTX_PICTURES") ?: return
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(folder, "${name.lowercase().replace(' ', '-')}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun FileShare.ask(path: String, query: Map<String, List<String>>, cookie: String): String {
        val answer = answer(WebRequest("GET", path, query, mapOf("cookie" to cookie), ByteArray(0), "127.0.0.1"))
        return "${answer.status} " + (answer.body as WebBody.Bytes).bytes.decodeToString()
    }

    @Test fun `Home opens while the trash bin is still being counted`() {
        val deleted = old("Movies/holiday.mp4")
        await(container.runner.delete(listOf(deleted)))
        val record = File(phone, "$TRASH_FOLDER/info/${container.trash.entries().single().id}")
        val text = record.readText()
        blockReading(record)
        compose.setContent { VaultXRoot(container) }
        try {
            waitUntil { count("Phone storage") > 0 }
            compose.onNodeWithText("Trash bin").performScrollTo().assertIsDisplayed()
        } finally {
            // Also lets go of the thread that waits for the record.
            record.writeText(text)
        }
    }

    @Test fun `the trash of the time before the new name moves over when the trash is first used`() {
        await(container.runner.delete(listOf(old("Movies/holiday.mp4"))))
        val (before, after) = File(phone, OLD_TRASH_FOLDER) to File(phone, TRASH_FOLDER)
        after.renameTo(before)
        val updated = AppContainer(context)
        assertTrue(updated.hasFileAccess())
        // That check runs while the app opens, and moving a large folder takes long.
        assertTrue(before.exists())
        assertEquals("holiday.mp4", updated.trash.entries().single().name)
        assertFalse(before.exists())
    }

    @Test fun `what is in the vault or the trash stays out of search, sharing and the archive`() {
        val private = old("Documents/secret-private.txt")
        val deleted = old("Documents/secret-deleted.txt")
        old("Documents/.secret-hidden.txt")
        val open = old("Documents/secret-open.txt")
        await(container.runner.addToVault(listOf(private)))
        await(container.runner.delete(listOf(deleted)))
        val vaulted = container.vault.entries().single().stored
        val trashed = container.trash.entries().single().stored

        // Even when the user has chosen to see hidden files.
        val found = filesUnder(phone, showHidden = true).map { it.name }.filter { "secret" in it }.toSet()
        assertEquals(setOf(".secret-hidden.txt", "secret-open.txt"), found)

        val share = FileShare(AndroidPhone(context, container.volumes, container.mediaIndex))
        val login = share.answer(WebRequest("POST", "/login", emptyMap(), emptyMap(), "code=${share.code}".toByteArray(), "127.0.0.1"))
        val cookie = login.headers.getValue("Set-Cookie").substringBefore(';')
        val listed = share.ask("/api/files", mapOf("path" to listOf("phone"), "q" to listOf("TXT secret")), cookie)
        assertTrue(listed, listed.startsWith("200") && "secret-open.txt" in listed)
        for (name in listOf("private", "deleted", "hidden")) assertFalse(name, name in listed)
        for (file in listOf(vaulted, trashed)) for (id in listOf(file.path, "phone/" + file.relativeTo(phone).path)) {
            assertTrue(id, share.ask("/file", mapOf("id" to listOf(id)), cookie).startsWith("404"))
        }

        val archive = Archive({ listOf(phone) }, arrivedAt = { 0 })
        assertFalse(archive.canArchive(vaulted.parentFile!!)); assertFalse(archive.canArchive(trashed.parentFile!!))
        val plan = ArchivePlan(folders = setOf(open.parentFile!!), days = 180)
        await(container.runner.archive(archive, plan, emptySet(), quiet = false) {})
        assertEquals(listOf(open), archive.entries().map { it.original })
        assertTrue(vaulted.exists() && trashed.exists())
    }

    @Test fun `search finds an archived file and opens it as the file it was`() {
        val stored = container.archive.files.store(old("Documents/yearly report.txt"), ArchivePlan())
        assertTrue(stored.name.endsWith(".filepitara.zip"))
        compose.setContent { VaultXRoot(container) }
        waitUntil { count("Search all files") > 0 }
        compose.onNodeWithText("Search all files", substring = true).performClick()
        waitUntil { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("REPORT yearly")
        waitUntil { count(stored.name) > 0 }
        picture("search")
        compose.onNodeWithText(stored.name).performClick()
        var opened: Intent? = null
        waitUntil { opened = opened ?: shadowOf(context).nextStartedActivity; opened != null }
        assertEquals(Intent.ACTION_VIEW, opened!!.action)
        assertEquals("yearly report.txt", opened!!.data!!.lastPathSegment)
        assertEquals("text/plain", opened!!.type)
    }

    @Test fun `every feature can be reached from Home and leads back to it`() {
        old("Documents/a.txt")
        compose.setContent { VaultXRoot(container) }
        waitUntil { count("Phone storage") > 0 }
        picture("home-top")
        compose.onNodeWithText("Trash bin").performScrollTo()
        picture("home-bottom")
        openFromHome("View on PC or TV", "Start sharing")
        openFromHome("Network and cloud", "FTP server")
        openFromHome("Private vault", "Unlock")
        openFromHome("Auto-archive", "Archived files")
        openFromHome("Duplicate files", "uplicate")
        openFromHome("Trash bin", "empty")
    }

    @Test fun `settings lead to the privacy policy and every licence`() {
        compose.setContent { VaultXRoot(container) }
        waitUntil { count("Phone storage") > 0 }
        picture("home")
        compose.onNodeWithContentDescription("Settings").performClick()
        waitUntil { count("Show hidden files") > 0 }
        picture("settings")
        compose.onNodeWithText("Show hidden files").performClick()
        waitUntil { container.settings.browse.value.showHidden }
        compose.onNodeWithText("Privacy policy").performClick()
        waitUntil { count("In short") > 0 }
        picture("privacy")
        compose.onNodeWithContentDescription("Back").performClick()
        waitUntil { count("Open-source licences") > 0 }
        compose.onNodeWithText("Open-source licences").performClick()
        waitUntil { count("Bouncy Castle") > 0 }
        picture("licences")
        for (it in LICENSED) assertTrue(it.name, context.assets.open("licenses/${it.file}.txt").use { text -> text.read() } >= 0)
        compose.onNodeWithText("dcerpc").performClick()
        waitUntil { count("Rapid7") > 0 }
    }
}
