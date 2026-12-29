package io.github.jqssun.airplay.audio

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

data class Endpoint(val host: String, val port: Int)

// devices on the home network; a VPN on the TV would carry our packets away from them
class Lan(ctx: Context) {
    private val connectivity = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Suppress("DEPRECATION")
    private fun _physical(): Network? = connectivity.allNetworks.firstOrNull { n ->
        connectivity.getNetworkCapabilities(n)?.let {
            !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } == true
    }

    // our own address there
    fun address(): String? = _physical()?.let { connectivity.getLinkProperties(it) }?.linkAddresses
        ?.firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress

    // The network to bind to, or null where a VPN forbids going around it (EPERM). Those VPNs
    // usually leave the home network's own addresses alone, so an unbound socket gets there.
    fun network(): Network? = _physical()?.takeIf { n ->
        try { DatagramSocket().use(n::bindSocket); true } catch (_: IOException) { false }
    }

    // one-shot mDNS query (RFC 6762 6.7) from an ephemeral port: the owner of name answers by unicast
    @Throws(IOException::class)
    fun find(name: String): Endpoint? = MulticastSocket(0).use { sock ->
        // a VPN takes multicast even when it leaves the rest alone, unless the interface is named
        val via = _physical()?.let { connectivity.getLinkProperties(it)?.interfaceName }?.let(NetworkInterface::getByName)
        if (via != null) try { sock.networkInterface = via } catch (e: IOException) { Log.w(TAG, "multicast interface: ${e.message}") }
        network()?.let { try { it.bindSocket(sock) } catch (_: IOException) {} }
        val q = MdnsSrv.query(name)
        val buf = ByteArray(9000)
        repeat(QUERY_TRIES) {
            sock.send(DatagramPacket(q, q.size, InetAddress.getByName("224.0.0.251"), 5353))
            sock.soTimeout = QUERY_WAIT_MS
            try {
                while (true) {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    val port = MdnsSrv.port(buf, pkt.length, name) ?: continue
                    return Endpoint(pkt.address.hostAddress ?: return null, port)
                }
            } catch (_: SocketTimeoutException) {}
        }
        null
    }

    private companion object {
        const val TAG = "Lan"
        const val QUERY_TRIES = 2
        const val QUERY_WAIT_MS = 1_000
    }
}
