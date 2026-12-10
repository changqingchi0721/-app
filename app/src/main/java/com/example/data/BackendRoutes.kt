package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.LinkProperties
import android.net.NetworkCapabilities
import com.example.data.model.ConnectionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Proxy
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal class BackendRoutes(context: Context) {
    private val settings = SettingsRepository(context.applicationContext)
    private val discovery = LanDiscoveryClient()
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    data class NetworkRoute(
        val network: Network?,
        val preferLan: Boolean,
        val wifi: Boolean,
        val links: LinkProperties?
    )

    fun current(): NetworkRoute {
        val network = manager.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        val wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val ethernet = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        return NetworkRoute(network, wifi || ethernet, wifi, network?.let(manager::getLinkProperties))
    }

    fun changes() = callbackFlow<NetworkRoute> {
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(current()) }
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { trySend(current()) }
            override fun onLost(network: Network) { trySend(current()) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(current()) }
        }
        manager.registerDefaultNetworkCallback(listener)
        trySend(current())
        awaitClose { manager.unregisterNetworkCallback(listener) }
    }.distinctUntilChanged()

    suspend fun select(config: ConnectionConfig): String {
        val network = current()
        return selectRoute(config, network.preferLan, discover = {
            if (network.wifi) discoverAndSave(config.token).orEmpty() else ""
        }) { address, token ->
            val verified = probeLan(address, token)
            verified != null && current() == network &&
                settings.rememberVerifiedLan(token, address, verified.tunnelUrl)
        }
    }

    suspend fun discoverAndSave(token: String): String? {
        if (!pairedToken.matches(token)) return null
        val network = current()
        if (!network.preferLan) return null
        return discovery.discover { reply ->
            val verified = probeLan(reply.lanUrl, token)
            verified != null && current() == network &&
                settings.rememberVerifiedLan(token, reply.lanUrl, verified.tunnelUrl)
        }?.lanUrl
    }

    suspend fun verifyLan(base: String, token: String): Boolean = probeLan(base, token) != null

    private data class VerifiedLan(val tunnelUrl: String?)

    private suspend fun probeLan(base: String, token: String): VerifiedLan? = withContext(Dispatchers.IO) {
        runCatching {
            if (!pairedToken.matches(token) || !isLanAddress(base)) return@runCatching null
            val nonce = UUID.randomUUID().toString().replace("-", "")
            val url = (base.trimEnd('/') + "/api/mobile/ping").toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("lan_nonce", nonce)?.build() ?: return@runCatching null
            val request = Request.Builder().url(url).build()
            probe.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val source = response.body?.source() ?: return@use null
                if (source.request(1025)) return@use null
                val data = JSONObject(source.readUtf8()).optJSONObject("data") ?: return@use null
                val mac = Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(token.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
                }
                fun matches(message: String, proof: String): Boolean {
                    val expected = mac.doFinal(message.toByteArray(Charsets.US_ASCII))
                        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    return MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), proof.toByteArray(Charsets.US_ASCII))
                }
                if (!matches("qiqi-lan:$nonce", data.optString("proof"))) return@use null
                val tunnel = data.optString("tunnel_url").takeIf {
                    isQuickTunnelUrl(it) && matches("qiqi-tunnel:$nonce:$it", data.optString("tunnel_proof"))
                }
                VerifiedLan(tunnel)
            }
        }.getOrNull()
    }

    companion object {
        private val pairedToken = Regex("[0-9a-f]{64}")
        private val probe = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .followRedirects(false).callTimeout(750, TimeUnit.MILLISECONDS).build()

        fun isLanAddress(raw: String): Boolean {
            val host = raw.toHttpUrlOrNull()?.host ?: return false
            if (host == "localhost" || host.endsWith(".local")) return true
            val octets = host.split('.').mapNotNull { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it !in 0..255 }) return false
            return octets[0] in listOf(10, 127) || (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168)
        }

        suspend fun selectRoute(
            config: ConnectionConfig,
            preferLan: Boolean,
            discover: suspend () -> String = { "" },
            verify: suspend (String, String) -> Boolean
        ): String {
            if (preferLan) {
                for (local in rememberLanUrls(config.lanServerUrl, config.savedLanUrls)) {
                    if (verify(local, config.token)) return local
                }
                val discovered = discover()
                if (discovered.isNotBlank()) return discovered
            }
            return config.publicServerUrl
        }
    }
}
