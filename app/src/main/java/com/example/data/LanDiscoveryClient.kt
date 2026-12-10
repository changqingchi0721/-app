package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class LanDiscoveryReply(val lanUrl: String, val tunnelUrl: String?)

internal class LanDiscoveryClient {
    suspend fun discover(accept: suspend (LanDiscoveryReply) -> Boolean): LanDiscoveryReply? =
        withContext(Dispatchers.IO) {
            try {
                val nonce = UUID.randomUUID().toString()
                val payload = JSONObject().put("magic", "QIQI_DISCOVER_V1").put("nonce", nonce)
                    .toString().toByteArray(Charsets.UTF_8)
                val targets = broadcastAddresses()
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 100
                    coroutineScope {
                        val sender = launch {
                            repeat(2) { round ->
                                if (round != 0) delay(350)
                                for (target in targets) {
                                    try {
                                        socket.send(DatagramPacket(payload, payload.size, target, 18785))
                                    } catch (_: IOException) {
                                        // Another interface may still be able to broadcast.
                                    }
                                }
                            }
                        }
                        try {
                            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
                            val seen = mutableSetOf<String>()
                            val bytes = ByteArray(2048)
                            while (isActive && System.nanoTime() < deadline) {
                                val packet = DatagramPacket(bytes, bytes.size)
                                try {
                                    socket.receive(packet)
                                } catch (_: SocketTimeoutException) {
                                    continue
                                }
                                if (packet.length == bytes.size || packet.port != 18785) continue
                                val reply = parseReply(String(bytes, 0, packet.length, Charsets.UTF_8),
                                    nonce, packet.address.hostAddress.orEmpty()) ?: continue
                                if (seen.add(reply.lanUrl) && accept(reply)) return@coroutineScope reply
                            }
                            null
                        } finally {
                            sender.cancel()
                        }
                    }
                }
            } catch (_: IOException) {
                null
            }
        }

    private fun broadcastAddresses(): Set<InetAddress> = buildSet {
        add(InetAddress.getByName("255.255.255.255"))
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@buildSet
        for (network in interfaces) {
            if (network.isUp && !network.isLoopback) {
                network.interfaceAddresses.mapNotNullTo(this) { it.broadcast as? Inet4Address }
            }
        }
    }

    companion object {
        fun parseReply(payload: String, nonce: String, sender: String): LanDiscoveryReply? = runCatching {
            val json = JSONObject(payload)
            if (json.optString("magic") != "QIQI_DISCOVER_ACK_V1" || json.optString("nonce") != nonce ||
                json.optString("service") != "qiqi-v3") return null
            val url = json.getString("lan_url").toHttpUrlOrNull() ?: return null
            if (url.scheme != "http" || url.host != sender || !BackendRoutes.isLanAddress(url.toString()) ||
                url.port != json.optInt("port") || url.encodedPath != "/" || url.query != null ||
                url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            LanDiscoveryReply(url.toString().removeSuffix("/"),
                json.optString("tunnel_url").takeIf(::isQuickTunnelUrl))
        }.getOrNull()
    }
}
