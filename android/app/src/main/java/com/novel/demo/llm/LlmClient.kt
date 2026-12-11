package com.novel.demo.llm

import com.novel.demo.data.ApiProtocol
import com.novel.demo.data.Usage
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 一次请求里的一轮对话；system 只在 Anthropic 协议下被合并进顶层 system 字段。
 *
 * 工具调用会多出两种角色：
 * - 助手这一轮带 [toolCalls]，正文放在 [content]；
 * - 工具结果用 role="tool"，靠 [toolCallId] 对应回那次调用。
 */
data class ChatTurn(
  val role: String,
  val content: String,
  /** 助手这一轮发起的工具调用 */
  val toolCalls: List<ToolCall> = emptyList(),
  /** 工具结果对应的调用 id（OpenAI 协议的 tool_call_id） */
  val toolCallId: String? = null,
)

data class LlmConfig(
  val baseUrl: String,
  val protocol: ApiProtocol,
  /** null 表示不使用密钥，请求不带鉴权头 */
  val apiKey: String?,
  val model: String,
)

data class ModelInfo(val id: String, val contextLimit: Int?)

data class StreamOptions(val maxTokens: Int? = null, val temperature: Double? = null)

enum class LlmErrorKind { HTTP, NETWORK, PROTOCOL, STREAM, CONTEXT }

/** kind=CONTEXT 时 contextLimit 为报错里解析出的上限 */
class LlmException(
  val kind: LlmErrorKind,
  message: String,
  val status: Int? = null,
  val contextLimit: Int? = null,
) : Exception(message)

/**
 * 这一轮出错是否值得原样重试。
 * 网络抖动、流中断、服务端 5xx / 429 / 408 重试一次多半就好了；
 * 鉴权、参数错误重试也没用，上下文超限由压缩逻辑处理，不在这里重试。
 */
fun LlmException.isRetryable(): Boolean = when (kind) {
  LlmErrorKind.NETWORK, LlmErrorKind.STREAM, LlmErrorKind.PROTOCOL -> true
  LlmErrorKind.HTTP -> status == null || status == 408 || status == 429 || status >= 500
  LlmErrorKind.CONTEXT -> false
}

private val json = Json { ignoreUnknownKeys = true }

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

private fun trimSlash(url: String) = url.trim().trimEnd('/')

/** 对话接口地址：地址已经写到具体端点时原样使用，否则按协议补全路径 */
fun resolveChatUrl(config: LlmConfig): String {
  val base = trimSlash(config.baseUrl)
  if (config.protocol == ApiProtocol.OPENAI) {
    return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
  }
  if (base.endsWith("/messages")) {
    return base
  }
  return if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages"
}

/** 模型列表的候选地址：有的服务把 /v1 写在地址里，有的把 /v1 省略 */
private fun modelUrlCandidates(config: LlmConfig): List<String> {
  val base = trimSlash(config.baseUrl)
    .removeSuffix("/chat/completions")
    .removeSuffix("/messages")
  if (base.endsWith("/v1")) {
    return listOf("$base/models")
  }
  return if (config.protocol == ApiProtocol.ANTHROPIC) {
    listOf("$base/v1/models", "$base/models")
  } else {
    listOf("$base/models", "$base/v1/models")
  }
}

private fun authHeaders(config: LlmConfig): Map<String, String> {
  val headers = mutableMapOf<String, String>()
  if (config.protocol == ApiProtocol.ANTHROPIC) {
    headers["anthropic-version"] = "2023-06-01"
    headers["anthropic-dangerous-direct-browser-access"] = "true"
  }
  val key = config.apiKey?.trim()
  if (!key.isNullOrEmpty()) {
    if (config.protocol == ApiProtocol.ANTHROPIC) {
      headers["x-api-key"] = key
    } else {
      headers["Authorization"] = "Bearer $key"
    }
  }
  return headers
}

private val CONTEXT_ERROR = Regex(
  "context (length|window)|maximum context|context_length_exceeded|prompt is too long|too many tokens|reduce the length|input is too long",
  RegexOption.IGNORE_CASE,
)

/** 从报错文案里取出模型声明的上下文上限 */
internal fun parseContextLimit(message: String): Int? {
  // "…leaves no room to answer in the context (65536)"：括号里的数字才是上限
  val parenthesized = Regex("\\(([0-9]{4,})\\)")
    .findAll(message)
    .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
    .lastOrNull()
  if (parenthesized != null) {
    return parenthesized
  }
  val maximum = Regex("maximum context[^0-9]{0,24}([0-9]{4,})", RegexOption.IGNORE_CASE)
    .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
  if (maximum != null) {
    return maximum
  }
  val tokens = Regex("([0-9]{4,})\\s*(?:tokens?|上下文)")
    .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
  return tokens?.takeIf { it > 0 }
}

/** 报错文案说的是不是「上下文超限」 */
internal fun isContextError(message: String): Boolean = CONTEXT_ERROR.containsMatchIn(message)

private fun numberOrNull(value: kotlinx.serialization.json.JsonElement?): Int? {
  val primitive = value as? JsonPrimitive ?: return null
  val number = primitive.content.toDoubleOrNull() ?: return null
  return if (number.isFinite() && number > 0) number.toInt() else null
}

private fun readUsage(value: kotlinx.serialization.json.JsonElement?): Usage? {
  val obj = value as? JsonObject ?: return null
  // Anthropic 协议的 input_tokens 不含前缀缓存命中部分，服务端给了 total_input_tokens 时以它为准；
  // 若给出了 cache_read_input_tokens / cache_creation_input_tokens 则一并纳入总上下文输入
  val cacheRead = numberOrNull(obj["cache_read_input_tokens"])
    ?: numberOrNull(obj["prompt_cache_hit_tokens"])
    ?: numberOrNull((obj["prompt_tokens_details"] as? JsonObject)?.get("cached_tokens"))
  val cacheCreate = numberOrNull(obj["cache_creation_input_tokens"])
  val rawInput = numberOrNull(obj["input_tokens"])
  val anthropicTotal = if (rawInput != null && (cacheRead != null || cacheCreate != null)) {
    rawInput + (cacheRead ?: 0) + (cacheCreate ?: 0)
  } else {
    null
  }
  val input = numberOrNull(obj["total_input_tokens"])
    ?: numberOrNull(obj["prompt_tokens"])
    ?: anthropicTotal
    ?: rawInput
  val output = numberOrNull(obj["completion_tokens"]) ?: numberOrNull(obj["output_tokens"])
  val contextLimit = numberOrNull(obj["max_context_tokens"])
  return if (input == null && output == null && contextLimit == null && cacheRead == null) {
    null
  } else {
    Usage(
      inputTokens = input,
      outputTokens = output,
      contextLimit = contextLimit,
      cachedTokens = cacheRead,
    )
  }
}

/** 合并同一轮流式响应里分段到达的 usage（例如 Anthropic 的 message_start 给输入、message_delta 给输出） */
internal fun mergeUsage(previous: Usage?, incoming: Usage): Usage =
  if (previous == null) {
    incoming
  } else {
    Usage(
      inputTokens = incoming.inputTokens ?: previous.inputTokens,
      outputTokens = incoming.outputTokens ?: previous.outputTokens,
      contextLimit = incoming.contextLimit ?: previous.contextLimit,
      tokensPerSecond = if (incoming.tokensPerSecond > 0) incoming.tokensPerSecond else previous.tokensPerSecond,
      cachedTokens = incoming.cachedTokens ?: previous.cachedTokens,
    )
  }

/**
 * 流式剥离混在正文 content 里的 `<think>...</think>` 思考块。
 *
 * 许多本地或聚合 OpenAI 兼容服务（vLLM / Ollama / LM Studio 等）不单独发 reasoning_content，
 * 而是把思考放在 `<think>` 标签里拼在正文前面。这里实时把标签内的增量分流到 [onReasoning]，
 * 标签外的正文交给 [onText]，跨 chunk 切开的半截标签会暂存到拼齐或流结束。
 */
internal class ThinkTagSplitter(
  private val onText: (String) -> Unit,
  private val onReasoning: (String) -> Unit,
) {
  private val pending = StringBuilder()
  private var inThink = false
  private var emittedVisibleText = false
  private var trimAfterThink = false

  fun feed(delta: String) {
    if (delta.isEmpty()) return
    pending.append(delta)
    drain(finalFlush = false)
  }

  fun flush() {
    drain(finalFlush = true)
  }

  private fun emitVisible(chunk: String) {
    if (chunk.isEmpty()) return
    var out = chunk
    if (trimAfterThink && !emittedVisibleText) {
      out = out.trimStart('\r', '\n')
      if (out.isEmpty()) return
      trimAfterThink = false
    }
    if (out.isNotBlank()) {
      emittedVisibleText = true
    }
    onText(out)
  }

  private fun drain(finalFlush: Boolean) {
    while (pending.isNotEmpty()) {
      val current = pending.toString()
      if (!inThink) {
        val idx = current.indexOf(THINK_OPEN, ignoreCase = true)
        if (idx >= 0) {
          val before = current.substring(0, idx)
          if (emittedVisibleText || before.isNotBlank()) {
            emitVisible(before)
          }
          pending.delete(0, idx + THINK_OPEN.length)
          inThink = true
          continue
        }
        val hold = if (finalFlush) 0 else partialSuffixLength(current, THINK_OPEN)
        val emitLen = current.length - hold
        if (emitLen > 0) {
          emitVisible(current.substring(0, emitLen))
          pending.delete(0, emitLen)
        }
        if (!finalFlush) break
      } else {
        val idx = current.indexOf(THINK_CLOSE, ignoreCase = true)
        if (idx >= 0) {
          val thought = current.substring(0, idx)
          if (thought.isNotEmpty()) {
            onReasoning(thought)
          }
          pending.delete(0, idx + THINK_CLOSE.length)
          inThink = false
          trimAfterThink = true
          continue
        }
        val hold = if (finalFlush) 0 else partialSuffixLength(current, THINK_CLOSE)
        val emitLen = current.length - hold
        if (emitLen > 0) {
          onReasoning(current.substring(0, emitLen))
          pending.delete(0, emitLen)
        }
        if (!finalFlush) break
      }
    }
  }

  private fun partialSuffixLength(text: String, tag: String): Int {
    val maxCheck = minOf(text.length, tag.length - 1)
    for (len in maxCheck downTo 1) {
      if (text.regionMatches(text.length - len, tag, 0, len, ignoreCase = true)) {
        return len
      }
    }
    return 0
  }

  private companion object {
    const val THINK_OPEN = "<think>"
    const val THINK_CLOSE = "</think>"
  }
}

/** 顶层 context_window 对象里的上下文上限（部分服务与 usage 同步返回） */
private fun readContextWindow(payload: JsonObject): Int? =
  numberOrNull((payload["context_window"] as? JsonObject)?.get("max_context_tokens"))

/** 合并 usage 与顶层 context_window 里的上下文上限 */
private fun usageOf(payload: JsonObject): Usage? {
  val usage = readUsage(payload["usage"])
  val windowLimit = readContextWindow(payload)
  return when {
    usage != null && usage.contextLimit == null && windowLimit != null -> usage.copy(contextLimit = windowLimit)
    usage != null -> usage
    windowLimit != null -> Usage(contextLimit = windowLimit)
    else -> null
  }
}

private fun toError(response: Response): LlmException {
  val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
  var message = text.ifEmpty { response.message }
  runCatching {
    val body = json.parseToJsonElement(text) as? JsonObject
    if (body != null) {
      val error = body["error"]
      when {
        error is JsonPrimitive && error.isString -> message = error.content
        error is JsonObject && (error["message"] as? JsonPrimitive)?.isString == true ->
          message = (error["message"] as JsonPrimitive).content
        (body["message"] as? JsonPrimitive)?.isString == true -> message = (body["message"] as JsonPrimitive).content
      }
    }
  }
  if (isContextError(message)) {
    return LlmException(LlmErrorKind.CONTEXT, message, response.code, parseContextLimit(message))
  }
  return LlmException(LlmErrorKind.HTTP, message, response.code)
}

internal fun openAiBody(
  config: LlmConfig,
  turns: List<ChatTurn>,
  options: StreamOptions,
  tools: List<ToolSpec>?,
): JsonObject =
  buildJsonObject {
    put("model", config.model)
    put(
      "messages",
      buildJsonArray {
        turns.forEach { turn ->
          add(
            buildJsonObject {
              put("role", turn.role)
              when {
                turn.role == "tool" -> {
                  put("tool_call_id", turn.toolCallId ?: "")
                  put("content", turn.content)
                }
                turn.toolCalls.isNotEmpty() -> {
                  put("content", if (turn.content.isEmpty()) JsonNull else JsonPrimitive(turn.content))
                  put(
                    "tool_calls",
                    buildJsonArray {
                      turn.toolCalls.forEach { call ->
                        add(
                          buildJsonObject {
                            put("id", call.id)
                            put("type", "function")
                            put(
                              "function",
                              buildJsonObject {
                                put("name", call.name)
                                put("arguments", call.arguments.toString())
                              },
                            )
                          },
                        )
                      }
                    },
                  )
                }
                else -> put("content", turn.content)
              }
            }
          )
        }
      }
    )
    put("stream", true)
    // 让服务端在流末尾带上用量；不支持该参数的服务会忽略它
    put(
      "stream_options",
      buildJsonObject { put("include_usage", true) }
    )
    options.maxTokens?.let { put("max_tokens", it) }
    options.temperature?.let { put("temperature", it) }
    tools?.takeIf { it.isNotEmpty() }?.let { list ->
      put(
        "tools",
        buildJsonArray {
          list.forEach { spec ->
            add(
              buildJsonObject {
                put("type", "function")
                put(
                  "function",
                  buildJsonObject {
                    put("name", spec.name)
                    put("description", spec.description)
                    put("parameters", spec.parameters)
                  },
                )
              },
            )
          }
        },
      )
      put("tool_choice", "auto")
    }
  }

internal fun anthropicBody(
  config: LlmConfig,
  turns: List<ChatTurn>,
  options: StreamOptions,
  tools: List<ToolSpec>?,
): JsonObject =
  buildJsonObject {
    put("model", config.model)
    put("system", turns.filter { it.role == "system" }.joinToString("\n\n") { it.content })
    put(
      "messages",
      buildJsonArray {
        turns.filter { it.role != "system" }.forEach { turn ->
          add(
            buildJsonObject {
              // 工具结果在 Anthropic 协议里是 user 消息里的 tool_result 块
              put("role", if (turn.role == "tool") "user" else turn.role)
              put("content", anthropicContent(turn))
            }
          )
        }
      }
    )
    put("stream", true)
    put("max_tokens", options.maxTokens ?: 4096)
    options.temperature?.let { put("temperature", it) }
    tools?.takeIf { it.isNotEmpty() }?.let { list ->
      put(
        "tools",
        buildJsonArray {
          list.forEach { spec ->
            add(
              buildJsonObject {
                put("name", spec.name)
                put("description", spec.description)
                put("input_schema", spec.parameters)
              },
            )
          }
        },
      )
    }
  }

/** Anthropic 协议里带工具的消息要用内容块，不能是纯字符串 */
private fun anthropicContent(turn: ChatTurn): JsonElement = when {
  turn.role == "tool" -> buildJsonArray {
    add(
      buildJsonObject {
        put("type", "tool_result")
        put("tool_use_id", turn.toolCallId ?: "")
        put("content", turn.content)
      },
    )
  }
  turn.toolCalls.isNotEmpty() -> buildJsonArray {
    if (turn.content.isNotEmpty()) {
      add(buildJsonObject {
        put("type", "text")
        put("text", turn.content)
      })
    }
    turn.toolCalls.forEach { call ->
      add(
        buildJsonObject {
          put("type", "tool_use")
          put("id", call.id)
          put("name", call.name)
          put("input", call.arguments)
        },
      )
    }
  }
  else -> JsonPrimitive(turn.content)
}

/** SSE 事件；internal 供单元测试直接喂事件验证解析 */
internal data class SseEvent(val event: String, val data: String)

/**
 * 模型客户端：OpenAI 兼容与 Anthropic 兼容两种协议，可选鉴权，支持流式输出。
 * 取消协程即取消请求，已收到的正文由调用方保留。
 */
class LlmClient {

  private val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    // 流式响应不能有读超时
    .readTimeout(0, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

  /**
   * 流式请求模型，逐个回调正文增量、用量与工具调用。
   * 服务端返回普通 JSON（忽略 stream）时整体读出。
   *
   * [tools] 非空时把工具清单发给模型；模型发起调用时，[onToolCalls] 会在流结束时
   * 收到完整的调用列表（参数此时才拼齐）。
   */
  suspend fun stream(
    config: LlmConfig,
    turns: List<ChatTurn>,
    options: StreamOptions = StreamOptions(),
    onText: (String) -> Unit,
    onUsage: (Usage) -> Unit,
    /** 模型的思考增量（OpenAI 的 reasoning_content、Anthropic 的 thinking_delta）；不计入正文 */
    onReasoning: (String) -> Unit = {},
    tools: List<ToolSpec>? = null,
    onToolCalls: (List<ToolCall>) -> Unit = {},
  ) {
    val body = if (config.protocol == ApiProtocol.ANTHROPIC) {
      anthropicBody(config, turns, options, tools)
    } else {
      openAiBody(config, turns, options, tools)
    }
    val builder = Request.Builder()
      .url(resolveChatUrl(config))
      .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
      .header("Accept", "text/event-stream")
    authHeaders(config).forEach { (name, value) -> builder.header(name, value) }

    val call = http.newCall(builder.build())
    val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
    try {
      withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        try {
          call.execute().use { response ->
            if (!response.isSuccessful) {
              throw toError(response)
            }
            val responseBody = response.body ?: throw LlmException(LlmErrorKind.PROTOCOL, "响应没有内容")
            val contentType = response.header("Content-Type").orEmpty()
            var mergedUsage: Usage? = null
            val emitUsage: (Usage) -> Unit = { incoming ->
              val next = mergeUsage(mergedUsage, incoming)
              mergedUsage = next
              onUsage(next)
            }
            val thinkSplitter = ThinkTagSplitter(onText = onText, onReasoning = onReasoning)
            if (!contentType.contains("text/event-stream")) {
              val text = responseBody.string()
              val payload = runCatching { json.parseToJsonElement(text) }.getOrNull()
                ?: throw LlmException(
                  LlmErrorKind.PROTOCOL,
                  text.take(200).ifEmpty { "响应不是 SSE 也不是 JSON" }
                )
              readWholeResponse(payload).forEach { event ->
                when (event) {
                  is StreamEvent.Text -> thinkSplitter.feed(event.delta)
                  is StreamEvent.Reasoning -> onReasoning(event.delta)
                  is StreamEvent.UsageEvent -> emitUsage(event.usage)
                  is StreamEvent.ToolCalls -> onToolCalls(event.calls)
                }
              }
              thinkSplitter.flush()
              return@use
            }
            val source = responseBody.source()
            val collector = ToolCallCollector()
            var eventName = ""
            val data = StringBuilder()
            var hasData = false
            while (true) {
              val line = source.readUtf8Line() ?: break
              if (line.isEmpty()) {
                if (hasData) {
                  dispatch(
                    config,
                    SseEvent(eventName.ifEmpty { "message" }, data.toString()),
                    { delta -> thinkSplitter.feed(delta) },
                    emitUsage,
                    onReasoning,
                    collector,
                  )
                }
                eventName = ""
                data.setLength(0)
                hasData = false
                continue
              }
              if (line.startsWith(":")) {
                continue
              }
              val colon = line.indexOf(':')
              val field = if (colon == -1) line else line.substring(0, colon)
              var value = if (colon == -1) "" else line.substring(colon + 1)
              if (value.startsWith(" ")) {
                value = value.substring(1)
              }
              when (field) {
                "data" -> {
                  if (hasData) data.append('\n')
                  data.append(value)
                  hasData = true
                }
                "event" -> eventName = value
                else -> Unit
              }
            }
            // 部分服务在最后一个 SSE 事件末尾省略空行就断开流：把残余事件也派发出去
            if (hasData) {
              dispatch(
                config,
                SseEvent(eventName.ifEmpty { "message" }, data.toString()),
                { delta -> thinkSplitter.feed(delta) },
                emitUsage,
                onReasoning,
                collector,
              )
            }
            thinkSplitter.flush()
            // 流结束时工具参数才拼齐，这时才把调用交给上层
            val calls = collector.build()
            if (calls.isNotEmpty()) {
              onToolCalls(calls)
            }
          }
        } catch (error: IOException) {
          if (job?.isCancelled == true) {
            throw CancellationException("请求已取消")
          }
          throw LlmException(LlmErrorKind.NETWORK, error.message ?: "网络请求失败")
        }
      }
    } finally {
      cancellation?.dispose()
    }
  }

  /** 一次性请求并拼出完整文本；用于压缩摘要等不需要流式展示的调用 */
  suspend fun complete(
    config: LlmConfig,
    turns: List<ChatTurn>,
    options: StreamOptions = StreamOptions(),
  ): Pair<String, Usage?> {
    val builder = StringBuilder()
    var usage: Usage? = null
    stream(
      config = config,
      turns = turns,
      options = options,
      onText = { builder.append(it) },
      onUsage = { usage = it },
    )
    return builder.toString() to usage
  }

  /** 读取模型列表；模型条目里声明了上下文上限时一并带出 */
  suspend fun listModels(config: LlmConfig): List<ModelInfo> {
    val candidates = modelUrlCandidates(config)
    var payload: kotlinx.serialization.json.JsonElement? = null
    var lastError: Exception? = null
    for ((index, url) in candidates.withIndex()) {
      val builder = Request.Builder().url(url).get().header("Accept", "application/json")
      authHeaders(config).forEach { (name, value) -> builder.header(name, value) }
      try {
        payload = withContext(Dispatchers.IO) {
          http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
              throw toError(response)
            }
            val text = response.body?.string().orEmpty()
            runCatching { json.parseToJsonElement(text) }.getOrNull()
              ?: throw LlmException(LlmErrorKind.PROTOCOL, "模型列表不是合法的 JSON")
          }
        }
        break
      } catch (error: LlmException) {
        lastError = error
        // 地址里省略 /v1 的服务：主地址 404 时再试带 /v1 的地址
        if (error.status != 404 || index == candidates.lastIndex) {
          throw error
        }
      }
    }
    if (payload == null) {
      throw lastError ?: LlmException(LlmErrorKind.PROTOCOL, "模型列表为空")
    }
    val list: List<kotlinx.serialization.json.JsonElement> = when (payload) {
      is JsonObject -> (payload["data"] as? JsonArray) ?: (payload["models"] as? JsonArray) ?: emptyList()
      is JsonArray -> payload
      else -> emptyList()
    }
    return list.mapNotNull { element ->
      val entry = element as? JsonObject ?: return@mapNotNull null
      val id = (entry["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: (entry["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return@mapNotNull null
      ModelInfo(id, pickContextLimit(entry))
    }
  }
}

internal sealed interface StreamEvent {
  data class Text(val delta: String) : StreamEvent
  data class Reasoning(val delta: String) : StreamEvent
  data class UsageEvent(val usage: Usage) : StreamEvent
  /** 非流式响应里一次性给出的工具调用 */
  data class ToolCalls(val calls: List<ToolCall>) : StreamEvent
}

/**
 * 累积流式返回的工具调用片段。
 *
 * OpenAI 协议把工具名和参数拆成多段 delta（按 index 归属）；
 * Anthropic 协议用 content_block_start 开头、input_json_delta 续参数。
 * 两种协议最后都汇总成同样的 [ToolCall]。
 */
internal class ToolCallCollector {
  private val order = mutableListOf<Int>()
  private val ids = mutableMapOf<Int, String>()
  private val names = mutableMapOf<Int, String>()
  private val arguments = mutableMapOf<Int, StringBuilder>()

  private fun track(index: Int) {
    if (!order.contains(index)) {
      order += index
    }
  }

  /** OpenAI：delta.tool_calls 的一小段 */
  fun addOpenAi(call: JsonObject) {
    val index = (call["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    track(index)
    (call["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { ids[index] = it }
    val function = call["function"] as? JsonObject
    (function?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { names[index] = it }
    val chunk = (function?.get("arguments") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!chunk.isNullOrEmpty()) {
      arguments.getOrPut(index) { StringBuilder() }.append(chunk)
    }
  }

  /** Anthropic：content_block_start 里给出工具名与 id */
  fun startAnthropic(index: Int, id: String, name: String) {
    track(index)
    ids[index] = id
    names[index] = name
  }

  /** Anthropic：input_json_delta 续上参数的一段 */
  fun appendAnthropic(index: Int, partial: String) {
    track(index)
    arguments.getOrPut(index) { StringBuilder() }.append(partial)
  }

  fun build(): List<ToolCall> = order.mapNotNull { index ->
    val name = names[index] ?: return@mapNotNull null
    ToolCall(
      id = ids[index] ?: "call_$index",
      name = name,
      arguments = parseToolArguments(arguments[index]?.toString().orEmpty()),
    )
  }
}

/** 工具参数一般是 JSON 文本；解析不出来就当成空参数，别把整轮带崩 */
internal fun parseToolArguments(raw: String): JsonObject {
  val text = raw.trim()
  if (text.isEmpty()) {
    return JsonObject(emptyMap())
  }
  val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull()
  return parsed as? JsonObject ?: JsonObject(emptyMap())
}
/** 非流式响应（部分服务忽略 stream 参数）：整体读出正文、工具调用与用量 */
internal fun readWholeResponse(payload: kotlinx.serialization.json.JsonElement): List<StreamEvent> {
  val body = payload as? JsonObject ?: throw LlmException(LlmErrorKind.PROTOCOL, "响应不是有效的 JSON")
  val error = body["error"]
  if (error is JsonObject) {
    val message = (error["message"] as? JsonPrimitive)?.content ?: "unknown error"
    throw LlmException(LlmErrorKind.STREAM, message)
  }
  val events = mutableListOf<StreamEvent>()
  val choices = body["choices"] as? JsonArray
  if (choices != null) {
    val first = choices.firstOrNull() as? JsonObject
    val message = first?.get("message") as? JsonObject
    val content = (message?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!content.isNullOrEmpty()) {
      events += StreamEvent.Text(content)
    }
    reasoningOf(message)?.let { events += StreamEvent.Reasoning(it) }
    val calls = openAiToolCalls(message)
    if (calls.isNotEmpty()) {
      events += StreamEvent.ToolCalls(calls)
    }
  } else {
    val blocks = body["content"] as? JsonArray
    blocks?.forEach { block ->
      val obj = block as? JsonObject ?: return@forEach
      val type = (obj["type"] as? JsonPrimitive)?.content
      val text = (obj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
      if (type == "text" && text != null) {
        events += StreamEvent.Text(text)
      }
      if (type == "thinking") {
        val thinking = (obj["thinking"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (!thinking.isNullOrEmpty()) {
          events += StreamEvent.Reasoning(thinking)
        }
      }
      if (type == "tool_use") {
        val id = (obj["id"] as? JsonPrimitive)?.content ?: ""
        val name = (obj["name"] as? JsonPrimitive)?.content ?: ""
        val input = obj["input"] as? JsonObject ?: JsonObject(emptyMap())
        if (name.isNotEmpty()) {
          events += StreamEvent.ToolCalls(listOf(ToolCall(id, name, input)))
        }
      }
    }
  }
  usageOf(body)?.let { events += StreamEvent.UsageEvent(it) }
  return events
}

/** OpenAI 非流式响应里的工具调用：message.tool_calls */
private fun openAiToolCalls(message: JsonObject?): List<ToolCall> {
  val list = message?.get("tool_calls") as? JsonArray ?: return emptyList()
  return list.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val id = (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    val function = obj["function"] as? JsonObject ?: return@mapNotNull null
    val name = (function["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
    val raw = (function["arguments"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    ToolCall(id, name, parseToolArguments(raw))
  }
}

private fun dispatch(
  config: LlmConfig,
  event: SseEvent,
  onText: (String) -> Unit,
  onUsage: (Usage) -> Unit,
  onReasoning: (String) -> Unit,
  collector: ToolCallCollector? = null,
) {
  if (config.protocol == ApiProtocol.ANTHROPIC) {
    readAnthropicEvent(event, onText, onUsage, onReasoning, collector)
  } else {
    readOpenAiEvent(event, onText, onUsage, onReasoning, collector)
  }
}

/** 思考文本在各家服务里的字段名：OpenAI 兼容用 reasoning_content，部分服务用 reasoning */
private fun reasoningOf(delta: JsonObject?): String? {
  if (delta == null) return null
  listOf("reasoning_content", "reasoning").forEach { field ->
    val value = (delta[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!value.isNullOrEmpty()) {
      return value
    }
  }
  return null
}

internal fun readOpenAiEvent(
  event: SseEvent,
  onText: (String) -> Unit,
  onUsage: (Usage) -> Unit,
  onReasoning: (String) -> Unit,
  collector: ToolCallCollector? = null,
) {
  if (event.data == "[DONE]") {
    return
  }
  val payload = runCatching { json.parseToJsonElement(event.data) }.getOrNull() as? JsonObject ?: return
  val error = payload["error"]
  if (error is JsonObject) {
    throw LlmException(LlmErrorKind.STREAM, (error["message"] as? JsonPrimitive)?.content ?: "unknown error")
  }
  val choices = payload["choices"] as? JsonArray ?: emptyList()
  choices.forEach { choice ->
    val obj = choice as? JsonObject ?: return@forEach
    val delta = obj["delta"] as? JsonObject ?: return@forEach
    val content = (delta["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!content.isNullOrEmpty()) {
      onText(content)
    }
    reasoningOf(delta)?.let(onReasoning)
    // 工具调用：名字与参数分片送来，按 index 归拢
    (delta["tool_calls"] as? JsonArray)?.forEach { element ->
      val call = element as? JsonObject ?: return@forEach
      collector?.addOpenAi(call)
    }
  }
  usageOf(payload)?.let(onUsage)
}

internal fun readAnthropicEvent(
  event: SseEvent,
  onText: (String) -> Unit,
  onUsage: (Usage) -> Unit,
  onReasoning: (String) -> Unit,
  collector: ToolCallCollector? = null,
) {
  val payload = runCatching { json.parseToJsonElement(event.data) }.getOrNull() as? JsonObject ?: return
  val type = (payload["type"] as? JsonPrimitive)?.content
  if (event.event == "error" || type == "error") {
    val error = payload["error"] as? JsonObject
    throw LlmException(LlmErrorKind.STREAM, (error?.get("message") as? JsonPrimitive)?.content ?: event.data)
  }
  when (type) {
    "message_start" -> {
      val message = payload["message"] as? JsonObject
      (message?.let { usageOf(it) } ?: usageOf(payload))?.let(onUsage)
    }
    "content_block_start" -> {
      // 工具调用块：先给出工具名与 id，参数随后分片送来
      val block = payload["content_block"] as? JsonObject ?: return
      if ((block["type"] as? JsonPrimitive)?.content == "tool_use") {
        val index = (payload["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val id = (block["id"] as? JsonPrimitive)?.content ?: ""
        val name = (block["name"] as? JsonPrimitive)?.content ?: ""
        if (name.isNotEmpty()) {
          collector?.startAnthropic(index, id, name)
        }
      }
    }
    "content_block_delta" -> {
      val delta = payload["delta"] as? JsonObject ?: return
      val deltaType = (delta["type"] as? JsonPrimitive)?.content
      val text = (delta["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
      if (deltaType == "text_delta" && text != null) {
        onText(text)
      }
      val thinking = (delta["thinking"] as? JsonPrimitive)?.takeIf { it.isString }?.content
      if (deltaType == "thinking_delta" && !thinking.isNullOrEmpty()) {
        onReasoning(thinking)
      }
      val partial = (delta["partial_json"] as? JsonPrimitive)?.takeIf { it.isString }?.content
      if (deltaType == "input_json_delta" && !partial.isNullOrEmpty()) {
        val index = (payload["index"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        collector?.appendAnthropic(index, partial)
      }
    }
    "message_delta" -> usageOf(payload)?.let(onUsage)
    else -> Unit
  }
}

private val CONTEXT_FIELDS = listOf(
  "context_length",
  "context_window",
  "max_context_tokens",
  "max_model_len",
  "max_input_tokens",
  "max_sequence_length",
)

private fun pickContextLimit(model: JsonObject): Int? {
  CONTEXT_FIELDS.forEach { field ->
    numberOrNull(model[field])?.let { return it }
  }
  (model["top_provider"] as? JsonObject)?.let { provider ->
    numberOrNull(provider["context_length"])?.let { return it }
  }
  // llama.cpp 风格的服务把上限放在 meta.n_ctx 里
  (model["meta"] as? JsonObject)?.let { meta ->
    listOf("n_ctx", "max_model_len", "context_length").forEach { field ->
      numberOrNull(meta[field])?.let { return it }
    }
  }
  return null
}
