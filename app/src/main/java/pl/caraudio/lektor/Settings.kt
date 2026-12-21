package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences

/** User settings; API keys are typed in by the user on the phone and stay on the device. */
object Settings {
    enum class Provider { OPENAI, ANTHROPIC }

    const val DEFAULT_OPENAI_MODEL = "gpt-6.1-terra"

    private lateinit var prefs: SharedPreferences

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    /**
     * Pitch of the reader of own books (1 = as the voice is; lower = deeper), set by the player for
     * books only, not podcasts or YouTube. A flow, so the player follows a change at once.
     */
    private val _bookPitch by lazy { kotlinx.coroutines.flow.MutableStateFlow(prefs.getFloat("book_pitch", 1f)) }
    val bookPitchFlow: kotlinx.coroutines.flow.StateFlow<Float> get() = _bookPitch
    var bookPitch: Float
        get() = _bookPitch.value
        set(value) {
            prefs.edit().putFloat("book_pitch", value).apply()
            _bookPitch.value = value
        }

    var provider: Provider
        get() = runCatching { Provider.valueOf(prefs.getString("provider", null)!!) }.getOrDefault(Provider.OPENAI)
        set(value) = prefs.edit().putString("provider", value.name).apply()

    // A key typed in the app wins; otherwise the one from local.properties baked into the build.
    var anthropicKey: String
        get() = prefs.getString("anthropic_api_key", "").orEmpty().ifBlank { BuildConfig.ANTHROPIC_API_KEY }
        set(value) = prefs.edit().putString("anthropic_api_key", value.trim()).apply()

    var openAiKey: String
        get() = prefs.getString("openai_api_key", "").orEmpty().ifBlank { BuildConfig.OPENAI_API_KEY }
        set(value) = prefs.edit().putString("openai_api_key", value.trim()).apply()

    var openAiModel: String
        get() = prefs.getString("openai_model", null)?.ifBlank { null } ?: DEFAULT_OPENAI_MODEL
        set(value) = prefs.edit().putString("openai_model", value.trim()).apply()

    /** The chat's "lepszy" (better, dearer) OpenAI model; the basic one is [openAiModel]. */
    const val DEFAULT_OPENAI_PREMIUM_MODEL = "gpt-6.2-sol"

    var openAiPremiumModel: String
        get() = prefs.getString("openai_premium_model", null)?.ifBlank { null } ?: DEFAULT_OPENAI_PREMIUM_MODEL
        set(value) = prefs.edit().putString("openai_premium_model", value.trim()).apply()

    /** Claude chat: basic and better model. */
    const val CLAUDE_BASIC_MODEL = "claude-sonnet-5-5"
    const val CLAUDE_PREMIUM_MODEL = "claude-opus-5-5"

    /** Chat on the better model ("zmień model na lepszy"), until "wróć do taniego". Same API key. */
    var chatPremium: Boolean
        get() = prefs.getBoolean("chat_premium", false)
        set(value) = prefs.edit().putBoolean("chat_premium", value).apply()

    /** Model the chat uses now, for the current provider. */
    val chatModel: String
        get() = when (provider) {
            Provider.OPENAI -> if (chatPremium) openAiPremiumModel else openAiModel
            Provider.ANTHROPIC -> if (chatPremium) CLAUDE_PREMIUM_MODEL else CLAUDE_BASIC_MODEL
        }

    /** "gpt-5-mini · podstawowy" for the Czat screens. */
    val chatModelLabel: String
        get() = "$chatModel · ${if (chatPremium) "lepszy" else "podstawowy"}"

    /** How far ahead the player downloads while streaming (tunnels, gaps in coverage). */
    val BUFFER_CHOICES = listOf(1, 5, 10, 20, 30)

    var bufferMinutes: Int
        get() = prefs.getInt("buffer_minutes", 10)
        set(value) = prefs.edit().putInt("buffer_minutes", value).apply()

    /** Automatic download ahead for books being listened to: 0 = off. */
    val AHEAD_CHOICES = listOf(0, 2, 5)

    var aheadHours: Int
        get() = prefs.getInt("ahead_hours", 2)
        set(value) = prefs.edit().putInt("ahead_hours", value).apply()

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", true)
        set(value) = prefs.edit().putBoolean("wifi_only", value).apply()

    /** Space for played/downloaded audio; oldest goes first above it. */
    val CACHE_CHOICES = listOf(1, 2, 5, 10)

    var cacheLimitGb: Int
        get() = prefs.getInt("cache_limit_gb", 2)
        set(value) = prefs.edit().putInt("cache_limit_gb", value).apply()

    /** Experiment: in a chat, talking over the AI's answer cuts it off and starts listening. */
    var bargeIn: Boolean
        get() = prefs.getBoolean("barge_in", true)
        set(value) = prefs.edit().putBoolean("barge_in", value).apply()

    /** Piper voice for own books ("Książki"), see VoiceStore.VOICES. */
    var bookVoice: String
        get() = prefs.getString("book_voice", null) ?: "pl_PL-bass-high"
        set(value) = prefs.edit().putString("book_voice", value).apply()

    /** Free libraries the search in "Dodaj książkę" looks in (names of BookSource); all at first. */
    var bookSources: Set<String>
        get() = prefs.getStringSet("book_sources", null) ?: BookSource.entries.map { it.name }.toSet()
        set(value) = prefs.edit().putStringSet("book_sources", value).apply()

    /** Voice of the phone's TTS engine for the "Systemowy" reader (null: the engine's default). */
    var systemVoiceName: String?
        get() = prefs.getString("system_voice_name", null)
        set(value) = prefs.edit().putString("system_voice_name", value).apply()

    /** Speaking rate of the "Systemowy" reader (1.0 = the engine's normal pace). */
    /** Pace of the Piper voices (1 = as trained; below 1 = slower). */
    var piperRate: Float
        get() = prefs.getFloat("piper_rate", 1.0f)
        set(value) = prefs.edit().putFloat("piper_rate", value).apply()

    var systemVoiceRate: Float
        get() = prefs.getFloat("system_voice_rate", 1.0f)
        set(value) = prefs.edit().putFloat("system_voice_rate", value).apply()

    /** API key of the user's private Google Cloud project "Lektor" (Text-to-Speech only). */
    var googleTtsKey: String
        get() = prefs.getString("google_tts_key", "") ?: ""
        set(value) = prefs.edit().putString("google_tts_key", value.trim()).apply()

    /** Chirp 3 HD voice of the "Google" reader, e.g. "Charon". */
    var googleVoice: String
        get() = prefs.getString("google_voice", null) ?: "Charon"
        set(value) = prefs.edit().putString("google_voice", value).apply()

    var googleRate: Float
        get() = prefs.getFloat("google_rate", 1.0f)
        set(value) = prefs.edit().putFloat("google_rate", value).apply()

    /** Letter size in the book reader (sp). */
    var readerFontSp: Int
        get() = prefs.getInt("reader_font_sp", 20)
        set(value) = prefs.edit().putInt("reader_font_sp", value).apply()

    /** Reader look: alignment (0 left, 1 justified), word spacing step, line spacing step, font, colours. */
    var readerJustify: Boolean
        get() = prefs.getBoolean("reader_justify", false)
        set(value) = prefs.edit().putBoolean("reader_justify", value).apply()

    var readerGuide: Boolean
        get() = prefs.getBoolean("reader_guide", true)
        set(value) = prefs.edit().putBoolean("reader_guide", value).apply()

    var readerIndent: Boolean
        get() = prefs.getBoolean("reader_indent", true)
        set(value) = prefs.edit().putBoolean("reader_indent", value).apply()

    var readerWordSpacing: Int
        get() = prefs.getInt("reader_word_spacing", 0)
        set(value) = prefs.edit().putInt("reader_word_spacing", value).apply()

    var readerLineSpacing: Int
        get() = prefs.getInt("reader_line_spacing", 1)
        set(value) = prefs.edit().putInt("reader_line_spacing", value).apply()

    var readerFont: Int
        get() = prefs.getInt("reader_font", 0)
        set(value) = prefs.edit().putInt("reader_font", value).apply()

    var readerColors: Int
        get() = prefs.getInt("reader_colors", 0)
        set(value) = prefs.edit().putInt("reader_colors", value).apply()

    /** Characters sent to Google this month, as "yyyy-MM:count" (guards the free monthly allowance). */
    var googleCharsMonth: String
        get() = prefs.getString("google_chars_month", "") ?: ""
        set(value) = prefs.edit().putString("google_chars_month", value).apply()

    var lightTheme: Boolean
        get() = prefs.getBoolean("light_theme", false)
        set(value) = prefs.edit().putBoolean("light_theme", value).apply()

    /** Key of the currently selected provider. */
    val apiKey: String
        get() = if (provider == Provider.OPENAI) openAiKey else anthropicKey

    val hasApiKey: Boolean get() = apiKey.isNotBlank()
}
