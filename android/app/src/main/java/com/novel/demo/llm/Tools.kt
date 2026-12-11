package com.novel.demo.llm

import kotlinx.serialization.json.JsonObject

/**
 * 可调用工具的描述。
 *
 * [parameters] 是 JSON Schema 对象，OpenAI 兼容协议放在 tools[].function.parameters，
 * Anthropic 兼容协议放在 tools[].input_schema。
 */
data class ToolSpec(
  val name: String,
  val description: String,
  val parameters: JsonObject,
)

/** 模型发起的一次工具调用；参数已经解析成 JSON 对象 */
data class ToolCall(
  val id: String,
  val name: String,
  val arguments: JsonObject = JsonObject(emptyMap()),
)
