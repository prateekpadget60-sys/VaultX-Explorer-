package com.vaultx.explorer.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SocialFoldersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val whatsapp = SOCIAL_APPS.single { it.id == "whatsapp" }
    private fun file(path: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test fun `finds WhatsApp files in the new and the old place`() {
        file("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-1.jpg")
        file("WhatsApp/Media/WhatsApp Documents/bill.pdf")
        file("Download/other.jpg")
        assertEquals(setOf("IMG-1.jpg", "bill.pdf"), socialFiles(whatsapp, listOf(tmp.root)).map { it.name }.toSet())
    }

    @Test fun `includes what the user sent`() {
        file("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG-2.jpg")
        assertEquals(1, socialFiles(whatsapp, listOf(tmp.root)).size)
    }

    @Test fun `leaves out hidden folders and markers`() {
        file("Android/media/com.whatsapp/WhatsApp/Media/.Statuses/s.jpg")
        file("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/.nomedia")
        assertTrue(socialFiles(whatsapp, listOf(tmp.root)).isEmpty())
    }

    @Test fun `newest files come first`() {
        file("WhatsApp/Media/a.jpg").setLastModified(1_000_000); file("WhatsApp/Media/b.jpg").setLastModified(2_000_000)
        assertEquals(listOf("b.jpg", "a.jpg"), socialFiles(whatsapp, listOf(tmp.root)).map { it.name })
    }

    @Test fun `looks on every volume`() {
        file("phone/Pictures/Instagram/a.jpg"); file("card/Pictures/Instagram/b.jpg")
        val app = SOCIAL_APPS.single { it.id == "instagram" }
        assertEquals(2, socialFiles(app, listOf(File(tmp.root, "phone"), File(tmp.root, "card"))).size)
    }

    @Test fun `only installed apps are offered, in the usual order`() {
        val apps = installedSocialApps { it == "org.telegram.messenger.web" || it == "com.whatsapp" }
        assertEquals(listOf("whatsapp" to "com.whatsapp", "telegram" to "org.telegram.messenger.web"), apps.map { it.app.id to it.packageName })
    }
}
