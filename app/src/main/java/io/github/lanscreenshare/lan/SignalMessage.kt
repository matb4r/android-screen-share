package io.github.lanscreenshare.lan

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

sealed interface SignalMessage {
    data class Join(
        val code: String? = null,
        val token: String? = null,
    ) : SignalMessage

    data class Offer(
        val sdp: String,
    ) : SignalMessage

    data class Answer(
        val sdp: String,
    ) : SignalMessage

    data class Ice(
        val candidate: String,
        val sdpMid: String,
        val sdpMLineIndex: Int,
    ) : SignalMessage

    data class PeerReady(
        val token: String,
    ) : SignalMessage

    data object PeerLeft : SignalMessage

    data class Error(
        val reason: String,
    ) : SignalMessage

    fun encode(): String =
        buildJsonObject {
            put("version", 1)
            when (val message = this@SignalMessage) {
                is Join -> {
                    put("kind", "join")
                    message.code?.let { put("code", it) }
                    message.token?.let { put("token", it) }
                }
                is Offer -> {
                    put("kind", "offer")
                    put("sdp", message.sdp)
                }
                is Answer -> {
                    put("kind", "answer")
                    put("sdp", message.sdp)
                }
                is Ice -> {
                    put("kind", "ice-candidate")
                    put("candidate", message.candidate)
                    put("sdpMid", message.sdpMid)
                    put("sdpMLineIndex", message.sdpMLineIndex)
                }
                is PeerReady -> {
                    put("kind", "peer-ready")
                    put("token", message.token)
                }
                PeerLeft -> put("kind", "peer-left")
                is Error -> {
                    put("kind", "error")
                    put("reason", message.reason)
                }
            }
        }.toString()

    companion object {
        const val MAX_MESSAGE_SIZE = 65_536

        fun decode(raw: String): SignalMessage? {
            if (raw.length > MAX_MESSAGE_SIZE) return null
            val obj =
                try {
                    Json.parseToJsonElement(raw) as? JsonObject ?: return null
                } catch (_: SerializationException) {
                    return null
                }
            if (obj.integer("version") != 1) return null
            return when (obj.string("kind")) {
                "join" -> {
                    val code = obj.string("code")
                    val token = obj.string("token")
                    if ("code" in obj && code == null || "token" in obj && token == null || code != null && token != null) return null
                    Join(code, token)
                }
                "offer" -> obj.string("sdp")?.takeIf(String::isNotBlank)?.let(::Offer)
                "answer" -> obj.string("sdp")?.takeIf(String::isNotBlank)?.let(::Answer)
                "ice-candidate" -> {
                    val candidate = obj.string("candidate")?.takeIf(String::isNotBlank) ?: return null
                    val mid = obj.string("sdpMid") ?: return null
                    val index = obj.integer("sdpMLineIndex")?.takeIf { it >= 0 } ?: return null
                    Ice(candidate, mid, index)
                }
                "peer-ready" -> obj.string("token")?.takeIf(String::isNotBlank)?.let(::PeerReady)
                "peer-left" -> PeerLeft
                "error" -> obj.string("reason")?.takeIf(String::isNotBlank)?.let(::Error)
                else -> null
            }
        }

        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonObject.integer(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    }
}
