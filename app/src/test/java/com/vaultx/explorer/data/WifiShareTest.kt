package com.vaultx.explorer.data

import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.SharedPhone
import com.vaultx.explorer.core.SharedVolume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.net.URI

class WifiShareTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    @Volatile private var address: InetAddress? = InetAddress.getByName("127.0.0.1")
    @Volatile private var now = 0L
    private var started = 0

    private val phone = object : SharedPhone {
        override val name = "Phone"
        override fun volumes() = emptyList<SharedVolume>()
        override fun media() = emptyList<FileItem>()
        override fun page(name: String) = name.toByteArray()
        override fun thumbnail(file: File) = null
        override fun preview(file: File) = null
    }
    private val share = WifiShare(scope, phone, { started++ }, { address }, { now }, checkMillis = 20)

    @After fun tearDown() {
        share.stop(); await { it is ShareState.Off }
        scope.cancel()
    }

    private fun await(wanted: (ShareState) -> Boolean) = runBlocking { withTimeout(5_000) { share.state.first(wanted) } }
    private fun turnOn(): ShareState.On { share.start(); return await { it is ShareState.On } as ShareState.On }
    private fun answers(url: String) = runCatching { URI(url).run { Socket(host, port).close() } }.isSuccess

    /** The system can take a moment to close the port. Whoever gets in during it is hung up on. */
    private fun stopsAnswering(url: String): Boolean = (1..100).any { !answers(url) || Thread.sleep(20).let { false } }

    @Test fun `sharing is off until it is turned on, and off again after stop`() {
        assertEquals(ShareState.Off(), share.state.value)
        val on = turnOn()
        assertTrue(answers(on.url!!)); assertTrue(on.guests.isEmpty())
        share.stop(); await { it == ShareState.Off() }
        assertTrue(stopsAnswering(on.url)); assertEquals(1, started)
    }

    @Test fun `without Wi-Fi it says so and starts nothing`() {
        address = null; share.start()
        await { it == ShareState.Off(ShareEnd.NO_WIFI) }
        assertEquals(0, started)
    }

    @Test fun `a short gap in the Wi-Fi keeps address and code`() {
        val on = turnOn()
        address = null; await { it is ShareState.On && it.url == null }
        assertTrue(stopsAnswering(on.url!!))
        address = InetAddress.getByName("127.0.0.1")
        assertEquals(on, await { it is ShareState.On && it.url != null }); assertTrue(answers(on.url))
    }

    @Test fun `it stops when the Wi-Fi stays away`() {
        turnOn(); address = null; await { it is ShareState.On && it.url == null }
        now += WifiShare.LOST_MILLIS + 1
        await { it == ShareState.Off(ShareEnd.LEFT_WIFI) }
    }

    @Test fun `it stops on another Wi-Fi`() {
        turnOn(); address = InetAddress.getByName("127.0.0.2")
        await { it == ShareState.Off(ShareEnd.LEFT_WIFI) }
    }

    @Test fun `it stops when nobody uses it`() {
        turnOn(); now += WifiShare.UNUSED_MILLIS + 1
        await { it == ShareState.Off(ShareEnd.UNUSED) }
    }
}
