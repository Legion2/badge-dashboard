package io.github.legion2.badge_dashboard.ai

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.clients.LLMClientAPI
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.toStreamFrames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * A model that answers what the test tells it to, and remembers what it was asked.
 *
 * @param streams whether it hands its answers out piece by piece, as OpenRouter does
 */
class ScriptedModel(
    private val inputTokens: Int? = 100,
    private val outputTokens: Int? = 20,
    private val streams: Boolean = true,
    private val answer: suspend ScriptedModel.(turn: Int) -> Message.Assistant,
) : LLMClientAPI {
    val prompts = ArrayList<Prompt>()
    val toolNames = ArrayList<List<String>>()

    /** The text of what the model was told last: a tool result or a message of the user. */
    val told: String
        get() =
            prompts.last().messages.last().parts.joinToString("\n") {
                when (it) {
                    is MessagePart.Tool.Result -> it.output
                    is MessagePart.Text -> it.text
                    else -> ""
                }
            }

    val lastWasError: Boolean
        get() = prompts.last().messages.last().parts.any { it is MessagePart.Tool.Result && it.isError }

    private fun reply(
        parts: List<MessagePart.ResponsePart>,
        finishReason: String? = null,
    ) = Message.Assistant(parts, ResponseMetaInfo.Empty.copy(inputTokensCount = inputTokens, outputTokensCount = outputTokens), finishReason)

    /** [answer] after thinking [thought] first. */
    fun thinking(
        thought: String,
        answer: Message.Assistant,
    ) = answer.copy(parts = listOf(MessagePart.Reasoning(content = listOf(thought))) + answer.parts)

    /** A call whose arguments end where the answer ran into its length limit. */
    fun cutOff(
        tool: String,
        arguments: String,
    ) = reply(listOf(MessagePart.Tool.Call(id = "call-${prompts.size}", tool = tool, args = arguments)), finishReason = "length")

    fun say(text: String) = reply(listOf(MessagePart.Text(text)))

    fun call(
        tool: String,
        arguments: String,
    ) = reply(listOf(MessagePart.Tool.Call(id = "call-${prompts.size}", tool = tool, args = arguments)))

    fun write(source: String) = call("write_program", buildJsonObject { put("source", JsonPrimitive(source)) }.toString())

    fun edit(
        old: String,
        new: String,
    ) = call(
        "edit_program",
        buildJsonObject {
            put("old_text", JsonPrimitive(old))
            put("new_text", JsonPrimitive(new))
        }.toString(),
    )

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        prompts += prompt
        toolNames += tools.map { it.name }
        return answer(prompts.size)
    }

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> {
        if (!streams) error("Not implemented for this client")
        return flow {
            prompts += prompt
            toolNames += tools.map { it.name }
            answer(prompts.size).toStreamFrames().forEach { emit(it) }
        }
    }

    override suspend fun moderate(
        prompt: Prompt,
        model: LLModel,
    ): ModerationResult = throw UnsupportedOperationException()

    override fun llmProvider(): LLMProvider = LLMProvider.OpenRouter

    override fun close() = Unit
}
