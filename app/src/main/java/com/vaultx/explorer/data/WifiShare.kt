package com.vaultx.explorer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ThumbnailUtils
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.FileShare
import com.vaultx.explorer.core.Guest
import com.vaultx.explorer.core.SharedPhone
import com.vaultx.explorer.core.SharedVolume
import com.vaultx.explorer.core.WebServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

/** Why sharing is off, if it was not the user who turned it off. */
enum class ShareEnd { NO_WIFI, LEFT_WIFI, UNUSED, FAILED }

sealed interface ShareState {
    data class Off(val reason: ShareEnd? = null) : ShareState
    /** [url] is null while the Wi-Fi is gone for a moment. */
    data class On(val url: String?, val code: String, val guests: List<Guest>) : ShareState
}

/**
 * Shows the phone's files to browsers on the same Wi-Fi. Off until the user turns it on, and off again when they
 * turn it off, leave the Wi-Fi or don't use it for half an hour. It never turns itself on.
 */
class WifiShare(
    private val scope: CoroutineScope,
    private val phone: SharedPhone,
    /** Called when sharing turns on, to keep the app running. */
    private val onStart: () -> Unit,
    private val findAddress: () -> InetAddress? = ::wifiAddress,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val checkMillis: Long = 2_000,
) {
    private class Active(val files: FileShare, val server: WebServer, val watch: Job)

    private val lock = Any()
    private var active: Active? = null

    private val _state = MutableStateFlow<ShareState>(ShareState.Off())
    val state: StateFlow<ShareState> = _state

    fun start() {
        scope.launch(Dispatchers.IO) {
            if (open()) onStart()
        }
    }

    private fun open(): Boolean = synchronized(lock) {
        if (active != null) return false
        val address = findAddress() ?: return end(ShareEnd.NO_WIFI)
        lateinit var files: FileShare
        files = FileShare(phone, now) { show { it.copy(code = files.code, guests = files.guests) } }
        val server = WebServer(files::touch, files::answer)
        val port = try {
            server.listen(address, PORTS)
        } catch (_: IOException) {
            server.close()
            return end(ShareEnd.FAILED)
        }
        _state.value = ShareState.On(url(address, port), files.code, emptyList())
        active = Active(files, server, scope.launch(Dispatchers.IO) { watch(files, server, address, port) })
        true
    }

    fun stop() {
        scope.launch(Dispatchers.IO) { synchronized(lock) { end(null) } }
    }

    fun disconnect(guest: Guest) {
        scope.launch(Dispatchers.IO) { synchronized(lock) { active }?.files?.disconnect(guest) }
    }

    private fun end(reason: ShareEnd?): Boolean {
        active?.run {
            watch.cancel()
            server.close()
        }
        active = null
        _state.value = ShareState.Off(reason)
        return false
    }

    private fun show(change: (ShareState.On) -> ShareState.On) = synchronized(lock) {
        (_state.value as? ShareState.On)?.let { _state.value = change(it) }
    }

    private suspend fun watch(files: FileShare, server: WebServer, address: InetAddress, port: Int) {
        var lostAt: Long? = null
        while (true) {
            delay(checkMillis)
            val here = findAddress()
            val reason = when {
                now() - files.lastUsedAt > UNUSED_MILLIS -> ShareEnd.UNUSED
                here != null && here != address -> ShareEnd.LEFT_WIFI
                here == null && lostAt != null && now() - lostAt > LOST_MILLIS -> ShareEnd.LEFT_WIFI
                else -> null
            }
            synchronized(lock) {
                // Turned off in the meantime.
                if (active?.server !== server) return
                if (reason != null) {
                    end(reason)
                    return
                }
                if (here == null) {
                    if (lostAt == null) {
                        lostAt = now()
                        server.pause()
                        show { it.copy(url = null) }
                    }
                } else {
                    // The Wi-Fi blinked. The address and the code stay the same, so nobody has to type them again.
                    lostAt = null
                    if (!server.isListening) {
                        try {
                            server.listen(address, listOf(port))
                        } catch (_: IOException) {
                            // Tried again the next time round, and given up when nobody uses it.
                            return@synchronized
                        }
                    }
                    show { it.copy(url = url(address, port)) }
                }
            }
        }
    }

    private fun url(address: InetAddress, port: Int) = "http://${address.hostAddress}:$port"

    companion object {
        /** The first is easy to remember. The others are for when another app has taken it. 0 is any free port. */
        private val PORTS = listOf(8080, 8081, 8888, 0)
        const val LOST_MILLIS = 30_000L
        const val UNUSED_MILLIS = 30 * 60_000L
    }
}

private val HOME_NETWORK = Regex("(wlan|swlan|ap|softap|eth|usb|rndis)[_a-z]*\\d*")

/** The phone's own address on the Wi-Fi, on its hotspot or on a cable. Never the one on the mobile network. */
private fun wifiAddress(): InetAddress? = try {
    NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
        .filter { it.isUp && !it.isLoopback && HOME_NETWORK.matches(it.name) }
        .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
        .flatMap { it.inetAddresses.asSequence() }
        .firstOrNull { it is Inet4Address && !it.isLinkLocalAddress }
} catch (_: SocketException) {
    null
}

/** Answers the questions of the web page with what Android knows. */
class AndroidPhone(private val context: Context, private val volumes: Volumes, private val index: MediaIndex) : SharedPhone {
    private val pictures = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    override val name: String
        get() = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    override fun volumes() = volumes.list().map { SharedVolume(it.root, it.label, it.totalBytes, it.freeBytes) }

    override fun media(): List<FileItem> = index.files()

    override fun page(name: String): ByteArray? = when (name) {
        // The app's own font, so that it is in the APK only once.
        "figtree-400.ttf" -> font(R.font.figtree_regular)
        "figtree-600.ttf" -> font(R.font.figtree_semibold)
        "figtree-700.ttf" -> font(R.font.figtree_bold)
        else -> try {
            context.assets.open("web/$name").use { it.readBytes() }
        } catch (_: IOException) {
            null
        }
    }

    private fun font(id: Int) = context.resources.openRawResource(id).use { it.readBytes() }

    override fun thumbnail(file: File): ByteArray? {
        val key = "${file.path}:${file.lastModified()}"
        pictures[key]?.let { return it }
        val size = Size(THUMBNAIL, THUMBNAIL)
        val bitmap = try {
            when (FileCategory.of(file.name)) {
                FileCategory.PHOTO -> ThumbnailUtils.createImageThumbnail(file, size, null)
                FileCategory.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, size, null)
                FileCategory.AUDIO -> ThumbnailUtils.createAudioThumbnail(file, size, null)
                else -> null
            }
        } catch (_: IOException) {
            // Most songs have no cover, and some files are damaged.
            null
        }
        return bitmap?.jpeg(80)?.also { pictures.put(key, it) }
    }

    override fun preview(file: File): ByteArray? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > PREVIEW) {
                val scale = PREVIEW.toFloat() / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }.jpeg(88)
    } catch (_: IOException) {
        null
    }

    private fun Bitmap.jpeg(quality: Int): ByteArray {
        val bytes = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        recycle()
        return bytes
    }

    private companion object {
        const val THUMBNAIL = 360
        /** Sharp on a 1440p screen, and quick to load over Wi-Fi. */
        const val PREVIEW = 2560
    }
}
