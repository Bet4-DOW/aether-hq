package com.aetherhq.companion

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class NovaIncomingReply(
    val replyText: String,
    val urgency: String,
    val shouldAutoReply: Boolean,
    val reason: String
)

object NovaBridgeClient {
    private const val BASE_URL = "https://ais-dev-4lsdpqgt4whj2d5cyjgg7y-389422631685.europe-west2.run.app"
    var bridgeSecret: String = ""

    fun requestReply(appName: String, senderName: String, messageText: String): NovaIncomingReply? {
        return try {
            val conn = (URL("$BASE_URL/api/automation/incoming").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                if (bridgeSecret.isNotBlank()) {
                    setRequestProperty("X-Aether-Bridge-Secret", bridgeSecret)
                }
                doOutput = true
                connectTimeout = 6000
                readTimeout = 12000
            }

            val payload = JSONObject().apply {
                put("appName", appName)
                put("senderName", senderName)
                put("messageText", messageText)
                put("language", "ar")
                put("dialect", "egyptian")
            }

            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null

            val body = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(body)
            NovaIncomingReply(
                replyText = json.optString("replyText", ""),
                urgency = json.optString("urgency", "medium"),
                shouldAutoReply = json.optBoolean("shouldAutoReply", false),
                reason = json.optString("reason", "")
            )
        } catch (_: Exception) {
            null
        }
    }
}
