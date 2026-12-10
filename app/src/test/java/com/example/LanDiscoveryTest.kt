package com.example

import com.example.data.BackendRoutes
import com.example.data.LanDiscoveryClient
import com.example.data.LanDiscoveryReply
import com.example.data.refreshPublicUrl
import com.example.data.rememberLanUrls
import com.example.data.model.ConnectionConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LanDiscoveryTest {
    private val home = "http://192.168.1.10:18783"
    private val work = "http://10.157.30.111:18783"
    private val moved = "http://10.157.30.112:18783"
    private val tunnel = "https://new.trycloudflare.com"

    @Test
    fun parsesOnlyMatchingDiscoveryReplies() {
        val packet = """{"magic":"QIQI_DISCOVER_ACK_V1","nonce":"abc","service":"qiqi-v3",
            "port":18783,"lan_url":"$work","tunnel_url":"$tunnel"}"""
        assertEquals(LanDiscoveryReply(work, tunnel),
            LanDiscoveryClient.parseReply(packet, "abc", "10.157.30.111"))
        assertNull(LanDiscoveryClient.parseReply(packet, "wrong", "10.157.30.111"))
        assertNull(LanDiscoveryClient.parseReply(packet, "abc", "10.157.30.20"))
        assertNull(LanDiscoveryClient.parseReply(packet.replace("ACK_V1", "OTHER"), "abc", "10.157.30.111"))
        assertEquals(LanDiscoveryReply(work, null),
            LanDiscoveryClient.parseReply(JSONObject(packet).put("tunnel_url", JSONObject.NULL).toString(),
                "abc", "10.157.30.111"))
    }

    @Test
    fun remembersFourUniqueLanAddressesInMostRecentOrder() {
        val extra = "http://192.168.2.10:18783"
        val remembered = rememberLanUrls(work, listOf(home, "$work/", moved, extra, "http://10.0.0.32"))
        assertEquals(listOf(work, home, moved, extra), remembered)
        assertEquals(listOf(home, work, moved, extra), rememberLanUrls(home, remembered))
    }

    @Test
    fun refreshesTemporaryTunnelButKeepsCustomDomain() {
        assertEquals(tunnel, refreshPublicUrl("", tunnel))
        assertEquals(tunnel, refreshPublicUrl("https://old.trycloudflare.com", tunnel))
        assertEquals("https://fixed.example", refreshPublicUrl("https://fixed.example", tunnel))
        assertEquals(tunnel, refreshPublicUrl(tunnel, "https://new.trycloudflare.com.example"))
        assertEquals(tunnel, refreshPublicUrl(tunnel, null))
    }

    @Test
    fun checksRememberedRoutesThenDiscoversThenFallsBackToPublic() = runBlocking {
        val config = ConnectionConfig(lanServerUrl = home, savedLanUrls = listOf(home, work),
            publicServerUrl = tunnel)
        val attempts = mutableListOf<String>()
        suspend fun select(wifi: Boolean, reachable: String?, found: String) =
            BackendRoutes.selectRoute(config, wifi, discover = {
                attempts.add("discover")
                found
            }) { address, _ ->
                attempts.add(address)
                address == reachable
            }

        assertEquals(work, select(true, work, moved))
        assertEquals(listOf(home, work), attempts.toList())
        attempts.clear()
        assertEquals(moved, select(true, null, moved))
        assertEquals(listOf(home, work, "discover"), attempts.toList())
        attempts.clear()
        assertEquals(tunnel, select(true, null, ""))
        assertEquals(listOf(home, work, "discover"), attempts.toList())
        attempts.clear()
        assertEquals(tunnel, select(false, home, moved))
        assertEquals(emptyList<String>(), attempts.toList())
    }
}
