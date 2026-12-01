package com.androidwatch.launcher.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.helpers.MessageAccumulator
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import com.anthropic.models.messages.WebSearchTool20260209
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/**
 * Jarvis's brain: a spoken conversation with Claude (Opus 5.5) via the official
 * Anthropic SDK, with Anthropic-hosted web search and a draft_email tool that
 * opens Gmail with the draft filled in. Replies stream in so speech can start early.
 */
class JarvisBrain(private val context: Context, apiKey: String, private val listener: Listener) {

    interface Listener {
        /** A piece of Claude's spoken reply (streamed). */
        fun onText(delta: String)
        /** What Jarvis is doing: "Searching the web…", "Opening Gmail…". */
        fun onStatus(status: String)
        /** The reply is complete. */
        fun onDone()
        fun onError(message: String)
    }

    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(apiKey).build()
    private val worker = Executors.newSingleThreadExecutor()
    private var conversation: MessageCreateParams? = null
    @Volatile private var cancelled = false

    /** Forget the conversation (the "New" button). */
    fun reset() {
        conversation = null
    }

    fun cancel() {
        cancelled = true
    }

    fun shutdown() {
        cancelled = true
        worker.shutdownNow()
        client.close()
    }

    fun ask(text: String) {
        cancelled = false
        worker.execute {
            try {
                run(text)
            } catch (e: UnauthorizedException) {
                listener.onError("Your API key was rejected. Check it in Jarvis settings.")
            } catch (e: RateLimitException) {
                listener.onError("Too many requests right now. Try again in a moment.")
            } catch (e: AnthropicServiceException) {
                listener.onError("Claude had a problem (${e.statusCode()}). Try again.")
            } catch (e: Exception) {
                listener.onError("No connection to Claude. Check the watch's internet.")
            }
        }
    }

    private fun base(): MessageCreateParams.Builder = MessageCreateParams.builder()
        .model(MODEL)
        .maxTokens(16000L)
        // Short spoken answers: low effort keeps the wait before Jarvis starts talking short.
        .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
        .systemOfTextBlockParams(
            listOf(
                TextBlockParam.builder().text(SYSTEM_PROMPT).build(),
                TextBlockParam.builder().text(nowLine()).build(),
            ),
        )
        .addTool(WebSearchTool20260209.builder().maxUses(3L).build())
        .addTool(EMAIL_TOOL)
        // If a safety check declines a request, let the API retry it on a suitable model.
        .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
        .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))

    private fun run(text: String) {
        var params = (conversation?.toBuilder() ?: base()).addUserMessage(text).build()
        repeat(MAX_STEPS) {
            if (cancelled) return
            val acc = MessageAccumulator.create()
            client.messages().createStreaming(params).use { stream ->
                stream.stream().forEach { event ->
                    if (cancelled) return@forEach
                    acc.accumulate(event)
                    event.contentBlockStart().ifPresent { start ->
                        if (start.contentBlock().isServerToolUse()) listener.onStatus("Searching the web…")
                    }
                    event.contentBlockDelta().ifPresent { d -> d.delta().text().ifPresent { listener.onText(it.text()) } }
                }
            }
            if (cancelled) return
            val message = acc.message()
            params = params.toBuilder().addMessage(message).build()
            conversation = params

            when (message.stopReason().orElse(null)) {
                StopReason.TOOL_USE -> {
                    val results = message.content().mapNotNull { block ->
                        block.toolUse().orElse(null)?.let { use ->
                            ContentBlockParam.ofToolResult(runTool(use.name(), use._input(), use.id()))
                        }
                    }
                    params = params.toBuilder().addMessage(MessageParam.ofUserOfContentBlockParams(results)).build()
                    conversation = params
                }
                StopReason.PAUSE_TURN -> Unit // a long web search paused; send the conversation back to continue
                StopReason.REFUSAL -> {
                    listener.onText(" Sorry, I can't help with that one.")
                    listener.onDone()
                    return
                }
                else -> {
                    listener.onDone()
                    return
                }
            }
        }
        listener.onDone()
    }

    private fun runTool(name: String, input: JsonValue, id: String): ToolResultBlockParam {
        if (name != EMAIL_TOOL_NAME) {
            return ToolResultBlockParam.builder().toolUseId(id).content("Unknown tool").isError(true).build()
        }
        // Inputs stream in eagerly, so check them before acting.
        val map = runCatching { input.convert(Map::class.java) }.getOrNull()
        val to = map?.get("to") as? String
        val subject = map?.get("subject") as? String
        val body = map?.get("body") as? String
        if (to == null || subject == null || body == null) {
            return ToolResultBlockParam.builder().toolUseId(id)
                .content("INVALID_JSON: to, subject and body must all be strings. Call draft_email again.")
                .isError(true).build()
        }
        listener.onStatus("Opening Gmail…")
        val opened = openEmailDraft(to, subject, body)
        return ToolResultBlockParam.builder().toolUseId(id).content(
            if (opened) "The draft is open in the email app for the user to review and send. It has NOT been sent."
            else "No email app could open the draft. Tell the user, and offer to read the draft aloud instead.",
        ).build()
    }

    /** Opens Gmail (or another email app) with the draft filled in. The user sends it. */
    private fun openEmailDraft(to: String, subject: String, body: String): Boolean {
        val uri = Uri.parse(
            "mailto:" + Uri.encode(to) + "?subject=" + Uri.encode(subject) + "&body=" + Uri.encode(body),
        )
        val intent = Intent(Intent.ACTION_SENDTO, uri)
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val gmail = runCatching { context.packageManager.getPackageInfo(GMAIL, 0); true }.getOrDefault(false)
        if (gmail) intent.setPackage(GMAIL)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    private fun nowLine(): String =
        "Current local date and time: " +
            DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(Date()) + "."

    companion object {
        const val MODEL = "claude-opus-5-5"
        private const val MAX_STEPS = 6
        private const val GMAIL = "com.google.android.gm"
        private const val EMAIL_TOOL_NAME = "draft_email"

        private val SYSTEM_PROMPT = """
            You are Jarvis, a voice assistant on the user's smartwatch. The user speaks to you; your reply is read aloud by text-to-speech and shown on a small round screen.

            How to answer:
            - Speak naturally in one to three short sentences, unless the user asks for more detail. Plain sentences only: no markdown, bullet points, tables, URLs, emoji or code.
            - Use web search for anything current, local, or factual you aren't sure of. Name the source briefly when it helps ("according to the Met Office").
            - If a request is ambiguous, ask one short question instead of guessing.
            - When the user wants an email written, call draft_email with a complete, ready-to-send draft. It opens in their email app for them to review and send; never say an email was sent. Leave "to" empty if you don't know the address.
        """.trimIndent()

        private val EMAIL_TOOL: Tool = Tool.builder()
            .name(EMAIL_TOOL_NAME)
            .description(
                "Write an email draft and open it in the user's email app (Gmail) for them to review and send. " +
                    "Use when the user asks to write, draft, reply to or send an email.",
            )
            .strict(true)
            .eagerInputStreaming(true)
            .inputSchema(
                Tool.InputSchema.builder()
                    .properties(
                        Tool.InputSchema.Properties.builder()
                            .putAdditionalProperty("to", JsonValue.from(mapOf("type" to "string", "description" to "Recipient email address, or empty if unknown")))
                            .putAdditionalProperty("subject", JsonValue.from(mapOf("type" to "string")))
                            .putAdditionalProperty("body", JsonValue.from(mapOf("type" to "string", "description" to "Full email text, ready to send")))
                            .build(),
                    )
                    .required(listOf("to", "subject", "body"))
                    .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                    .build(),
            )
            .build()
    }
}
