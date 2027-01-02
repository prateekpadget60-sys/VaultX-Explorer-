package com.vaultx.explorer.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vaultx.explorer.core.remote.computerName
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** [name] is null if the computer does not tell. */
data class FoundComputer(val address: String, val name: String?)

private const val KNOCK_MILLIS = 600

/** Knocks on every address of the Wi-Fi network. Nothing is sent to the ones that don't open [port]. */
@OptIn(ExperimentalCoroutinesApi::class)
fun findComputers(context: Context, port: Int): Flow<FoundComputer> {
    val own = ownAddress(context) ?: return emptyFlow()
    return neighbours(own).asFlow().flatMapMerge(concurrency = 48) { address ->
        flow { emit(if (answers(address, port)) FoundComputer(address.hostAddress.orEmpty(), computerName(address)) else null) }
    }.filterNotNull().flowOn(Dispatchers.IO)
}

private fun answers(address: InetAddress, port: Int) = try {
    Socket().use { it.connect(InetSocketAddress(address, port), KNOCK_MILLIS) }
    true
} catch (_: IOException) {
    false
}

private fun ownAddress(context: Context): Inet4Address? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    // Not the mobile network, whose neighbours are strangers.
    @Suppress("DEPRECATION")
    val network = manager.allNetworks.firstOrNull {
        val able = manager.getNetworkCapabilities(it) ?: return@firstOrNull false
        !able.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (able.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || able.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    } ?: return null
    return manager.getLinkProperties(network)?.linkAddresses?.firstNotNullOfOrNull { it.address as? Inet4Address }
}

/** The 253 others that share the first three numbers. Home networks are rarely larger, and offices would take too long. */
internal fun neighbours(own: Inet4Address): List<InetAddress> {
    val bytes = own.address
    return (1..254).filter { it != (bytes[3].toInt() and 0xFF) }
        .map { InetAddress.getByAddress(byteArrayOf(bytes[0], bytes[1], bytes[2], it.toByte())) }
}
