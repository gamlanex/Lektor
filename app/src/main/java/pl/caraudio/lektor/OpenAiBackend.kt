package pl.caraudio.lektor

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * [Assistant.Backend] on the OpenAI API (plain HTTP): Chat Completions with function tools for the
 * search dialog, Responses with hosted web search for the chat and the recap.
 */
object OpenAiBackend : Assistant.Backend {
    private const val TAG = "Lektor"
    private const val URL = "https://api.openai.com/v1/chat/completions"
    private const val RESPONSES_URL = "https://api.openai.com/v1/responses"

    private val http = OkHttpClient.Builder()
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val history = JSONArray()

    /** Some models reject reasoning_effort; after the first such error it is no longer sent. */
    private var sendReasoningEffort = true

    /**
     * Newer models (gpt-6.1-*) refuse function tools with reasoning in Chat Completions unless
     * reasoning_effort is "none"; leaving the field out does not help (they reason by default).
     * Set after the first such error, then sent with every tool call.
     */
    private var effortWithTools: String? = null
    private var effortModel: String? = null

    private val tools: JSONArray = JSONArray().apply {
        Assistant.TOOLS.forEach { spec ->
            put(
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", spec.name)
                            .put("description", spec.description)
                            .put("strict", true)
                            .put(
                                "parameters",
                                JSONObject()
                                    .put("type", "object")
                                    .put("properties", JSONObject(spec.properties))
                                    .put("required", JSONArray(spec.properties.keys.toList()))
                                    .put("additionalProperties", false)
                            )
                    )
            )
        }
    }

    private val chatHistory = JSONArray()

    override fun reset() {
        while (history.length() > 0) history.remove(0)
    }

    fun resetChat() {
        while (chatHistory.length() > 0) chatHistory.remove(0)
    }

    override fun chat(question: String): String {
        chatHistory.put(JSONObject().put("role", "user").put("content", question))
        val answer = Assistant.forSpeech(respondWithWeb(Assistant.chatPrompt, chatHistory, effort = "low", model = Settings.chatModel))
        chatHistory.put(JSONObject().put("role", "assistant").put("content", answer))
        return answer
    }

    override fun oneShot(system: String, prompt: String, thorough: Boolean, web: Boolean): String {
        val conversation = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
        if (web) return Assistant.forSpeech(respondWithWeb(system, conversation, effort = if (thorough) "medium" else "low"))
        val message = complete(system, conversation, withTools = false, effort = if (thorough) "medium" else "minimal")
        return message.optString("content").takeUnless { message.isNull("content") }.orEmpty()
    }

    /**
     * Responses API with OpenAI's hosted web search (Chat Completions has no such tool for gpt-5 models).
     * The model decides itself whether to search; returns the final text.
     */
    private fun respondWithWeb(instructions: String, conversation: JSONArray, effort: String, model: String = Settings.openAiModel): String {
        val body = JSONObject()
            .put("model", model)
            .put("instructions", instructions)
            .put("input", conversation)
            .put(
                "tools",
                JSONArray().put(
                    JSONObject()
                        .put("type", "web_search")
                        .put(
                            "user_location",
                            JSONObject().put("type", "approximate").put("country", "PL").put("timezone", "Europe/Warsaw").apply {
                                Where.last?.city?.let { put("city", it) }
                                Where.last?.region?.let { put("region", it) }
                            }
                        )
                )
            )
        // Web search does not work with "minimal" reasoning, so the lowest here is "low".
        if (sendReasoningEffort) body.put("reasoning", JSONObject().put("effort", effort))

        val request = Request.Builder()
            .url(RESPONSES_URL)
            .header("Authorization", "Bearer ${Settings.openAiKey}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val start = System.currentTimeMillis()
        val (code, text) = try {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw Assistant.SpokenError("Brak połączenia z internetem.", e)
        }
        if (code != 200) {
            Log.w(TAG, "OpenAI responses HTTP $code: $text")
            val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
            if (code == 400 && sendReasoningEffort && error?.optString("param").orEmpty().startsWith("reasoning")) {
                sendReasoningEffort = false
                return respondWithWeb(instructions, conversation, effort, model)
            }
            throw spokenError(code, error, model)
        }

        // output: [web_search_call…, reasoning…, message{content:[output_text{text}]}]
        val output = JSONObject(text).getJSONArray("output")
        var searches = 0
        val answer = buildString {
            for (i in 0 until output.length()) {
                val item = output.getJSONObject(i)
                when (item.optString("type")) {
                    "web_search_call" -> searches++
                    "message" -> {
                        val content = item.optJSONArray("content") ?: continue
                        for (j in 0 until content.length()) {
                            val part = content.getJSONObject(j)
                            if (part.optString("type") == "output_text") append(part.optString("text"))
                        }
                    }
                }
            }
        }
        Log.i(TAG, "OpenAI $model web answer in ${System.currentTimeMillis() - start} ms, $searches search(es)")
        return answer.trim()
    }

    override fun turn(userText: String): String {
        history.put(JSONObject().put("role", "user").put("content", userText))

        repeat(Assistant.MAX_TOOL_ROUNDS) {
            val message = complete(Assistant.SYSTEM_PROMPT, history, withTools = true)
            history.put(message)

            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                return message.optString("content").takeUnless { message.isNull("content") }.orEmpty().trim()
            }

            for (i in 0 until toolCalls.length()) {
                val call = toolCalls.getJSONObject(i)
                val function = call.getJSONObject("function")
                val result = try {
                    @Suppress("UNCHECKED_CAST")
                    val args = toKotlin(JSONObject(function.getString("arguments"))) as Map<String, Any?>
                    Assistant.runTool(function.getString("name"), args)
                } catch (e: Exception) {
                    "Błąd: ${e.message}"
                }
                history.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", call.getString("id"))
                        .put("content", result)
                )
            }
            // List shown / playback started: done, no extra round trip just to narrate it.
            if (Assistant.acted) {
                history.put(JSONObject().put("role", "assistant").put("content", Assistant.ACTED_MARKER))
                return ""
            }
        }
        return "Nie udało mi się tego dokończyć, spróbuj inaczej."
    }

    /** One API call; returns the assistant message (content and/or tool_calls). */
    private fun complete(systemPrompt: String, conversation: JSONArray, withTools: Boolean, effort: String = "minimal"): JSONObject {
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
        for (i in 0 until conversation.length()) messages.put(conversation.get(i))

        val body = JSONObject()
            .put("model", Settings.openAiModel)
            .put("messages", messages)
        if (withTools) body.put("tools", tools)
        // Spoken dialog in a car: keep latency down.
        // Learned for one model; another model set in Settings starts fresh.
        if (effortModel != Settings.openAiModel) {
            effortModel = Settings.openAiModel
            effortWithTools = null
            sendReasoningEffort = true
        }
        val forced = effortWithTools.takeIf { withTools }
        if (forced != null) body.put("reasoning_effort", forced)
        else if (sendReasoningEffort) body.put("reasoning_effort", effort)

        val request = Request.Builder()
            .url(URL)
            .header("Authorization", "Bearer ${Settings.openAiKey}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val start = System.currentTimeMillis()
        val (code, text) = try {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw Assistant.SpokenError("Brak połączenia z internetem.", e)
        }
        Log.i(TAG, "OpenAI ${Settings.openAiModel} call: HTTP $code in ${System.currentTimeMillis() - start} ms")

        if (code == 200) return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")

        Log.w(TAG, "OpenAI HTTP $code: $text")
        val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        val errorParam = error?.optString("param").orEmpty()
        val errorMessage = error?.optString("message").orEmpty()

        // "Function tools with reasoning_effort are not supported … set reasoning_effort to 'none'".
        if (code == 400 && withTools && effortWithTools == null && errorMessage.contains("'none'")) {
            Log.i(TAG, "OpenAI ${Settings.openAiModel}: tools need reasoning_effort=none, retrying")
            effortWithTools = "none"
            return complete(systemPrompt, conversation, withTools, effort)
        }
        if (code == 400 && sendReasoningEffort &&
            (errorParam == "reasoning_effort" || errorMessage.contains("reasoning_effort"))
        ) {
            sendReasoningEffort = false
            return complete(systemPrompt, conversation, withTools, effort)
        }
        throw spokenError(code, error, Settings.openAiModel)
    }

    /** HTTP error → what to tell the driver. */
    private fun spokenError(code: Int, error: JSONObject?, model: String): Assistant.SpokenError {
        val errorCode = error?.optString("code").orEmpty()
        val errorType = error?.optString("type").orEmpty()
        return Assistant.SpokenError(
            when {
                code == 401 -> "Klucz API OpenAI jest nieprawidłowy. Sprawdź go w ustawieniach."
                // Out of credits comes as HTTP 429 too, e.g. type insufficient_quota / code credit_balance_exhausted.
                errorCode == "insufficient_quota" || errorType == "insufficient_quota" ||
                    errorCode.contains("credit") || errorCode.contains("billing") ->
                    "Brak środków na koncie OpenAI. Doładuj konto na platform.openai.com."
                code == 429 -> "Za dużo zapytań naraz. Spróbuj za chwilę."
                code == 404 || errorCode == "model_not_found" ->
                    "Model $model jest niedostępny. Zmień nazwę modelu w ustawieniach."
                else -> "Przepraszam, OpenAI zwróciło błąd. Spróbuj jeszcze raz."
            }
        )
    }

    /** org.json → plain Kotlin maps and lists. */
    private fun toKotlin(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { toKotlin(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { toKotlin(value.get(it)) }
        JSONObject.NULL -> null
        else -> value
    }
}
