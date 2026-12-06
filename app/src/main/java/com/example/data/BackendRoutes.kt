package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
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
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    data class NetworkRoute(val network: Network?, val preferLan: Boolean)

    fun current(): NetworkRoute {
        val network = manager.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        return NetworkRoute(network, capabilities?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } == true)
    }

    fun changes() = callbackFlow<NetworkRoute> {
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(current()) }
            override fun onLost(network: Network) { trySend(current()) }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(current()) }
        }
        manager.registerDefaultNetworkCallback(listener)
        trySend(current())
        awaitClose { manager.unregisterNetworkCallback(listener) }
    }.distinctUntilChanged()

    suspend fun select(config: ConnectionConfig): String = selectRoute(config, current().preferLan, ::verifyLan)

    suspend fun verifyLan(base: String, token: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!Regex("[0-9a-f]{64}").matches(token)) return@runCatching false
            val nonce = UUID.randomUUID().toString().replace("-", "")
            val url = (base + "/api/mobile/ping").toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("lan_nonce", nonce)?.build() ?: return@runCatching false
            val request = Request.Builder().url(url).build()
            probe.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val source = response.body?.source() ?: return@use false
                if (source.request(1025)) return@use false
                val proof = JSONObject(source.readUtf8()).optJSONObject("data")?.optString("proof")
                    ?: return@use false
                val mac = Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(token.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
                }
                val expected = mac.doFinal("qiqi-lan:$nonce".toByteArray(Charsets.US_ASCII))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), proof.toByteArray(Charsets.US_ASCII))
            }
        }.getOrDefault(false)
    }

    companion object {
        private val probe = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .followRedirects(false).callTimeout(1600, TimeUnit.MILLISECONDS).build()

        fun isLanAddress(raw: String): Boolean {
            val host = raw.toHttpUrlOrNull()?.host ?: return false
            if (host == "localhost" || host.endsWith(".local")) return true
            val octets = host.split('.').mapNotNull { it.toIntOrNull() }
            if (octets.size != 4 || octets.any { it !in 0..255 }) return false
            return octets[0] in listOf(10, 127) || (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168)
        }

        suspend fun selectRoute(
            config: ConnectionConfig, preferLan: Boolean, verify: suspend (String, String) -> Boolean
        ): String {
            val local = config.lanServerUrl
            if (preferLan && local.isNotBlank() && verify(local, config.token)) return local
            return config.publicServerUrl
        }
    }
}
