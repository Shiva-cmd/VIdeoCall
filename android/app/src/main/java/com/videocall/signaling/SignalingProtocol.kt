package com.videocall.signaling

import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

enum class SignalingType(val wireName: String) {
    JOIN_ROOM("JOIN_ROOM"),
    JOIN_ACK("JOIN_ACK"),
    ROOM_ERROR("ROOM_ERROR"),
    CALL_REQUEST("CALL_REQUEST"),
    CALL_ACCEPT("CALL_ACCEPT"),
    CALL_REJECT("CALL_REJECT"),
    CALL_CANCEL("CALL_CANCEL"),
    CALL_END("CALL_END"),
    SDP_OFFER("SDP_OFFER"),
    SDP_ANSWER("SDP_ANSWER"),
    ICE_CANDIDATE("ICE_CANDIDATE"),
    MEDIA_STATE("MEDIA_STATE"),
    PING("PING"),
    PONG("PONG");

    companion object {
        fun fromWireName(name: String): SignalingType? =
            entries.firstOrNull { it.wireName == name }
    }
}

data class SignalingMessage(
    val type: SignalingType,
    val payload: JSONObject = JSONObject(),
    val timestamp: Long = System.currentTimeMillis(),
) {
    fun toJsonString(): String {
        return JSONObject().apply {
            put("type", type.wireName)
            put("payload", payload)
            put("timestamp", timestamp)
        }.toString()
    }

    companion object {
        fun fromJsonString(raw: String): SignalingMessage? {
            return try {
                val root = JSONObject(raw)
                val typeStr = root.optString("type", "")
                val type = SignalingType.fromWireName(typeStr) ?: return null
                val payload = root.optJSONObject("payload") ?: JSONObject()
                val ts = root.optLong("timestamp", System.currentTimeMillis())
                SignalingMessage(type = type, payload = payload, timestamp = ts)
            } catch (_: Exception) {
                null
            }
        }
    }
}

object NetworkUtils {
    private const val ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun generateRoomId(length: Int = 6): String {
        return buildString(length) {
            repeat(length) {
                append(ROOM_ALPHABET[random.nextInt(ROOM_ALPHABET.length)])
            }
        }
    }

    /**
     * Returns active non-loopback IPv4 addresses sorted with Wi-Fi / Hotspot interfaces first.
     */
    fun getLocalIpAddresses(): List<String> {
        val prioritized = mutableListOf<Pair<Int, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback || intf.isVirtual) continue
                val name = intf.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 0
                    name.startsWith("ap") || name.startsWith("swlan") -> 1
                    name.startsWith("eth") -> 2
                    name.startsWith("rmnet") || name.startsWith("ccmni") -> 4
                    else -> 3
                }
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val hostAddr = addr.hostAddress
                        if (!hostAddr.isNullOrBlank()) {
                            prioritized.add(priority to hostAddr)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Ignore interface enumeration errors and return what was collected
        }
        return prioritized
            .sortedBy { it.first }
            .map { it.second }
            .distinct()
    }
}
