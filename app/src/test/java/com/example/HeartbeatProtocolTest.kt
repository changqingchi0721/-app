package com.example

import com.example.data.BackendApiClient
import com.example.data.model.HeartbeatConfig
import com.example.data.model.HeartbeatItem
import com.example.data.model.SseEvent
import com.example.data.model.StageScene
import com.example.heartbeat.HeartbeatDelivery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeartbeatProtocolTest {
    private val base = "https://example.invalid"
    private val token = "mock-token"

    private fun item(seq: Long = 7, pending: Boolean = false): JSONObject = JSONObject("""
        {"seq":$seq,"id":"wake-$seq","turn_id":"wake-$seq","kind":"test","title":"奇奇莫拉","body":"想你。",
        "reply_text":"想你。","reply_segments":[{"kind":"speech","text":"想你。"}],
        "mood":"happy","avatar_url":"/api/mobile/avatar/happy","stage_scene":"bedroom",
        "action":"wave","audio_url":"/api/mobile/audio/wake.ogg","audio_pending":$pending}
    """.trimIndent())

    @Test
    fun parsesConfigAndAcknowledgement() {
        val config = HeartbeatConfig.parse(JSONObject("""{"config":{"enabled":true,
            "quiet_start":"23:30","quiet_end":"08:00","spontaneous_daily_min":2,"spontaneous_daily_max":3}}"""))
        assertTrue(config.enabled)
        assertEquals("23:30", config.quietStart)
        assertEquals("08:00", config.quietEnd)
        assertEquals(2, config.dailyMin)
        assertEquals(3, config.dailyMax)
        assertEquals(0, BackendApiClient.parseHeartbeatAck(JSONObject("""{"unread_count":0}""")))
    }

    @Test
    fun inboxTestAndRealtimeShareTheSameItem() {
        val raw = item()
        val inbox = BackendApiClient.parseHeartbeatInbox(
            JSONObject().put("cursor", 7).put("unread_count", 1).put("items", JSONArray().put(raw)), base, token
        )
        val test = parse(raw)
        val event = BackendApiClient.parseSseEvent("heartbeat_reply", raw.toString(), base, token) as SseEvent.HeartbeatReply
        assertEquals(7L, inbox.cursor)
        assertEquals(1, inbox.unreadCount)
        assertEquals(test, inbox.items.single())
        assertEquals(test, event.item)
        assertEquals("wake-7", test.message.turnId)
        assertEquals("想你。", test.message.segments.single().text)
        assertEquals(StageScene.BEDROOM, test.scene)
        assertEquals(listOf("wave"), test.message.actionSequence)
        assertTrue(test.message.audioUrl!!.startsWith(base))
        assertFalse(test.audioPending)
        assertNull(BackendApiClient.parseSseEvent("heartbeat_reply", "{}", base, token))
    }

    @Test
    fun repeatedDeliverySkipsNotifiedSequencesAndWaitsForPendingAudio() {
        val old = parse(item(4))
        val first = parse(item(5))
        val pending = parse(item(6, pending = true))
        val latest = parse(item(7))
        assertEquals(listOf(first), HeartbeatDelivery.nextItems(listOf(latest, pending, first, old, first), 4))
        assertEquals(emptyList<HeartbeatItem>(), HeartbeatDelivery.nextItems(listOf(first, old), 5))
        assertEquals(listOf(latest), HeartbeatDelivery.nextItems(listOf(old, first, latest), 6))
    }

    private fun parse(raw: JSONObject): HeartbeatItem = BackendApiClient.parseHeartbeatItem(raw, base, token)
}
