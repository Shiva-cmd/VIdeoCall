package com.videocall.signaling

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalingProtocolTest {

    @Test
    fun `round trip serialization preserves signaling type and payload`() {
        val payload = JSONObject().apply {
            put("roomId", "A7K9M2")
            put("deviceName", "Pixel 8")
        }
        val original = SignalingMessage(SignalingType.JOIN_ROOM, payload, 123456789L)
        val decoded = SignalingMessage.fromJsonString(original.toJsonString())

        assertNotNull(decoded)
        assertEquals(SignalingType.JOIN_ROOM, decoded!!.type)
        assertEquals("A7K9M2", decoded.payload.getString("roomId"))
        assertEquals("Pixel 8", decoded.payload.getString("deviceName"))
        assertEquals(123456789L, decoded.timestamp)
    }

    @Test
    fun `invalid or unknown signaling message returns null`() {
        assertNull(SignalingMessage.fromJsonString("not-json"))
        assertNull(SignalingMessage.fromJsonString("""{"type":"UNKNOWN_TYPE"}"""))
    }

    @Test
    fun `generateRoomId produces unambiguous uppercase codes`() {
        val roomId = NetworkUtils.generateRoomId(6)
        assertEquals(6, roomId.length)
        assertTrue(roomId.all { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" })
    }
}
