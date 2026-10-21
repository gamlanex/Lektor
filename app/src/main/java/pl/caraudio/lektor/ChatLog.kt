package pl.caraudio.lektor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** One question/answer of the free chat; [audio] is the spoken answer, replayable in the car. */
data class ChatMessage(val id: String, val question: String, val answer: String, val audio: File?)

/** Recent free-chat exchanges, shared by the phone screen and the car's "Czat" tab (newest first). */
object ChatLog {
    private const val MAX = 20

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    fun add(message: ChatMessage) {
        val all = listOf(message) + _messages.value
        all.drop(MAX).forEach { it.audio?.delete() }
        _messages.value = all.take(MAX)
    }

    fun find(id: String): ChatMessage? = _messages.value.find { it.id == id }
}
