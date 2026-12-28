package hu.zseton.assistant.ai

import hu.zseton.assistant.data.InternalAiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class LlmResponse(
    val content: String,
    val toolCalls: List<LlmToolCall>,
    val finishReason: String?
)

class AssistantAiClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val retryableCodes = setOf(404, 429, 500, 502, 503, 504)

    suspend fun chatCompletion(
        messages: JSONArray,
        tools: JSONArray? = null,
        temperature: Double = 0.25,
        maxTokens: Int? = 1400
    ): LlmResponse = withContext(Dispatchers.IO) {
        val url = "${InternalAiConfig.BASE_URL.trimEnd('/')}/chat/completions"

        val bodyJson = JSONObject().apply {
            put("model", InternalAiConfig.MODEL)
            put("messages", messages)
            put("temperature", temperature)
            if (maxTokens != null && maxTokens > 0) {
                put("max_tokens", maxTokens)
            }
            if (tools != null && tools.length() > 0) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }

        val payloadStr = bodyJson.toString()
        var lastError: Exception? = null

        for (attempt in 1..3) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer ${InternalAiConfig.API_KEY}")
                    .addHeader("Content-Type", "application/json")
                    .post(payloadStr.toRequestBody(jsonMediaType))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string() ?: ""
                    if (!response.isSuccessful) {
                        val err = IOException("Kapcsolati hiba (HTTP ${response.code}). Próbáld újra később.")
                        if (response.code in retryableCodes && attempt < 3) {
                            lastError = err
                        } else {
                            throw err
                        }
                    } else {
                        val root = JSONObject(rawBody)
                        val choices = root.optJSONArray("choices")
                        if (choices == null || choices.length() == 0) {
                            throw IOException("Üres válasz érkezett a szervertől.")
                        }

                        val first = choices.getJSONObject(0)
                        val message = first.getJSONObject("message")
                        val content = if (message.isNull("content")) "" else message.optString("content", "")

                        val toolCallsList = mutableListOf<LlmToolCall>()
                        val rawCalls = message.optJSONArray("tool_calls")
                        if (rawCalls != null) {
                            for (i in 0 until rawCalls.length()) {
                                val callObj = rawCalls.getJSONObject(i)
                                val fnObj = callObj.getJSONObject("function")
                                toolCallsList.add(
                                    LlmToolCall(
                                        id = callObj.optString("id", "call_$i"),
                                        name = fnObj.getString("name"),
                                        argumentsJson = fnObj.optString("arguments", "{}")
                                    )
                                )
                            }
                        }

                        return@withContext LlmResponse(
                            content = content,
                            toolCalls = toolCallsList,
                            finishReason = first.optString("finish_reason", "stop")
                        )
                    }
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt >= 3) throw e
            }

            if (attempt < 3) {
                delay(attempt * 1200L)
            }
        }

        throw lastError ?: IOException("Kapcsolati hiba. Próbáld újra később.")
    }
}
