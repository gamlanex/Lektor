package pl.caraudio.lektor

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import com.anthropic.models.messages.ToolUnion
import com.anthropic.models.messages.UserLocation
import com.anthropic.models.messages.WebSearchTool20260209

/** [Assistant.Backend] on the Claude Messages API (official Java SDK). */
object ClaudeBackend : Assistant.Backend {
    private const val MODEL = "claude-opus-5-5"

    private val history = mutableListOf<MessageParam>()
    private var client: AnthropicClient? = null
    private var clientKey = ""

    private val tools: List<Tool> = Assistant.TOOLS.map { spec ->
        Tool.builder()
            .name(spec.name)
            .description(spec.description)
            .strict(true)
            .inputSchema(
                Tool.InputSchema.builder()
                    .properties(
                        Tool.InputSchema.Properties.builder().apply {
                            spec.properties.forEach { (key, schema) -> putAdditionalProperty(key, JsonValue.from(schema)) }
                        }.build()
                    )
                    .required(spec.properties.keys.toList())
                    .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                    .build()
            )
            .build()
    }

    private val chatHistory = mutableListOf<MessageParam>()

    private const val MAX_PAUSE_CONTINUATIONS = 2

    /** Anthropic-hosted web search for the chat and the recap; a few searches are plenty for a spoken answer. */
    private val webSearch: WebSearchTool20260209
        get() = WebSearchTool20260209.builder()
            .maxUses(3L)
            .userLocation(
                UserLocation.builder().country("PL").timezone("Europe/Warsaw").apply {
                    Where.last?.city?.let { city(it) }
                    Where.last?.region?.let { region(it) }
                }.build()
            )
            .build()

    override fun reset() {
        history.clear()
    }

    fun resetChat() {
        chatHistory.clear()
    }

    override fun chat(question: String): String {
        chatHistory += MessageParam.builder().role(MessageParam.Role.USER).content(question).build()
        return Assistant.forSpeech(sendWithWeb(Assistant.chatPrompt, chatHistory, OutputConfig.Effort.LOW, Settings.chatModel))
    }

    override fun oneShot(system: String, prompt: String, thorough: Boolean, web: Boolean): String {
        val messages = mutableListOf(MessageParam.builder().role(MessageParam.Role.USER).content(prompt).build())
        val effort = if (thorough) OutputConfig.Effort.MEDIUM else OutputConfig.Effort.LOW
        if (web) return Assistant.forSpeech(sendWithWeb(system, messages, effort))
        val response = send(request(system, messages, withTools = false, effort = effort))
        return response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString(" ")
    }

    /**
     * Request with the server-side web search; [messages] gets the assistant turns appended.
     * A long search can stop with pause_turn: then the turn is sent back as is to let it continue.
     */
    private fun sendWithWeb(system: String, messages: MutableList<MessageParam>, effort: OutputConfig.Effort, model: String = MODEL): String {
        val text = StringBuilder()
        repeat(MAX_PAUSE_CONTINUATIONS + 1) {
            val response = send(request(system, messages, withTools = false, effort = effort, web = true, model = model))
            messages += response.toParam()
            response.content().mapNotNull { it.text().orElse(null)?.text() }.forEach { text.append(it) }
            if (response.stopReason().orElse(null) != StopReason.PAUSE_TURN) return text.toString().trim()
        }
        return text.toString().trim()
    }

    private fun send(params: MessageCreateParams) = try {
        val start = System.currentTimeMillis()
        client().messages().create(params).also {
            android.util.Log.i("Lektor", "Claude call in ${System.currentTimeMillis() - start} ms")
        }
    } catch (e: UnauthorizedException) {
        throw Assistant.SpokenError("Klucz API Anthropic jest nieprawidłowy. Sprawdź go w ustawieniach.", e)
    } catch (e: RateLimitException) {
        throw Assistant.SpokenError("Za dużo zapytań naraz. Spróbuj za chwilę.", e)
    } catch (e: AnthropicIoException) {
        throw Assistant.SpokenError("Brak połączenia z internetem.", e)
    }

    override fun turn(userText: String): String {
        history += MessageParam.builder().role(MessageParam.Role.USER).content(userText).build()

        repeat(Assistant.MAX_TOOL_ROUNDS) {
            val response = send(request(Assistant.SYSTEM_PROMPT, history, withTools = true))
            history += response.toParam()

            val toolUses = response.content().mapNotNull { it.toolUse().orElse(null) }
            if (response.stopReason().map { it.toString() }.orElse("") == "refusal" || toolUses.isEmpty()) {
                return response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString(" ").trim()
            }

            // All results of one round go back in a single user message.
            val results = toolUses.map { use ->
                val (content, error) = try {
                    @Suppress("UNCHECKED_CAST")
                    val args = use._input().convert(Map::class.java) as Map<String, Any?>
                    Assistant.runTool(use.name(), args) to false
                } catch (e: Exception) {
                    "Błąd: ${e.message}" to true
                }
                ContentBlockParam.ofToolResult(
                    ToolResultBlockParam.builder().toolUseId(use.id()).content(content).isError(error).build()
                )
            }
            history += MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(results).build()
            // List shown / playback started: done, no extra round trip just to narrate it.
            if (Assistant.acted) {
                history += MessageParam.builder().role(MessageParam.Role.ASSISTANT).content(Assistant.ACTED_MARKER).build()
                return ""
            }
        }
        return "Nie udało mi się tego dokończyć, spróbuj inaczej."
    }

    private fun client(): AnthropicClient {
        val key = Settings.anthropicKey
        if (client == null || key != clientKey) {
            client = AnthropicOkHttpClient.builder().apiKey(key).build()
            clientKey = key
        }
        return client!!
    }

    private fun request(
        system: String,
        messages: List<MessageParam>,
        withTools: Boolean,
        // Spoken dialog in a car: keep latency down unless asked to think longer.
        effort: OutputConfig.Effort = OutputConfig.Effort.LOW,
        web: Boolean = false,
        model: String = MODEL,
    ): MessageCreateParams =
        MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .outputConfig(OutputConfig.builder().effort(effort).build())
            .system(system)
            .apply { if (withTools) tools(tools.map { ToolUnion.ofTool(it) }) }
            .apply { if (web) tools(listOf(ToolUnion.ofWebSearchTool20260209(webSearch))) }
            .messages(messages)
            .cacheControl(CacheControlEphemeral.builder().build())
            // Server-side fallback if a safety classifier declines the request.
            .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            .build()
}
