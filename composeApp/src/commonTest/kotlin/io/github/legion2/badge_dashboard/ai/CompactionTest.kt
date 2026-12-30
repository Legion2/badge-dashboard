package io.github.legion2.badge_dashboard.ai

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Shortening a long conversation so that the next request still fits. */
class CompactionTest {
    private val written = """{"source":"(module (func (export "frame") (param ${'$'}t i32)))"}""" + " ".repeat(300)

    private fun asked(text: String) = Message.User(listOf(MessagePart.Text(text)), RequestMetaInfo.Empty)

    private fun wrote(thought: String? = null) =
        Message.Assistant(
            listOfNotNull(thought?.let { MessagePart.Reasoning(content = listOf(it)) }) +
                MessagePart.Tool.Call(id = "call-1", tool = "write_program", args = written),
            ResponseMetaInfo.Empty,
        )

    private fun answered() =
        Message.User(
            listOf(MessagePart.Tool.Result(id = "call-1", tool = "write_program", parts = listOf(MessagePart.Text("OK: ran for 10 s without failing")))),
            RequestMetaInfo.Empty,
        )

    private fun conversation(thought: String? = null): MutableList<Message> =
        mutableListOf(
            asked("a moving dot"),
            wrote(thought),
            answered(),
            Message.Assistant(listOf(MessagePart.Text("A moving dot.")), ResponseMetaInfo.Empty),
            asked("now make it blink"),
            Message.Assistant(listOf(MessagePart.Text("Done.")), ResponseMetaInfo.Empty),
        )

    private fun argsOf(message: Message) = (message.parts.last() as MessagePart.Tool.Call).args

    @Test
    fun aLongThoughtCountsTowardsTheSizeOfTheConversation() {
        // Short without the thoughts: the program the model wrote stays whole
        val short = conversation()
        compact(short)
        assertEquals(written, argsOf(short[1]))

        // The same conversation, but the model thought a long time before that call
        val long = conversation("Let me think about the dot. ".repeat(1300))
        compact(long)
        assertEquals("""{"source":"(an earlier version, left out to save space)"}""", argsOf(long[1]))
        // The thought itself is not shortened
        assertTrue(long[1].parts.first() is MessagePart.Reasoning)
    }

    @Test
    fun aShortThoughtDoesNotShortenAnything() {
        val messages = conversation("A dot needs one call.")
        compact(messages)
        assertEquals(written, argsOf(messages[1]))
    }
}
