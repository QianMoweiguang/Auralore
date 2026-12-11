package com.novel.demo.plugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 插件的导入导出与「模型写回来的插件」解析。
 *
 * 外部导入的文件和模型写回来的东西是同一种形状：一个 JSON 对象，
 * 里面是名字、说明、语言、能碰的面板、约束与脚本。区别只在来源——
 * 外部导入的插件被模型改写时要用户点头，模型自己新建的不用。
 */
object PluginCodec {

  /** 外部导入文件可以带的格式标记；带上就必须是它 */
  const val FORMAT = "auralore-plugin"

  private val json = Json { ignoreUnknownKeys = true }

  /** 一份还没落库的插件草稿 */
  data class Draft(
    val name: String,
    val description: String = "",
    val language: String = PluginLanguage.JS,
    val script: String,
    val targets: List<String> = emptyList(),
    val constraints: PluginConstraints = PluginConstraints(),
    /** 插件自己写的创作提示，启用后追加到系统提示词里 */
    val hints: List<String> = emptyList(),
    /** 插件管哪些人 */
    val bindings: List<PluginBinding> = emptyList(),
    /** 插件自己声明的面板 */
    val panels: List<PluginPanel> = emptyList(),
    /** 插件向模型提的问题 */
    val asks: List<PluginAsk> = emptyList(),
    /** 插件之间的通信通道 */
    val channels: PluginChannels = PluginChannels(),
    /** 给用户看的一句话改动说明（模型改写时用） */
    val note: String = "",
  )

  /** 读不出插件草稿的原因；界面上要说得具体，不能一律「不是插件文件」 */
  enum class DraftFailure {
    /** 文件是空的 */
    EMPTY,

    /** 里面根本没有 JSON 对象 */
    NOT_JSON,

    /** 是 JSON，但 format 写的是别的东西 */
    WRONG_FORMAT,

    /** 是 JSON 对象，却没有 name 或 script */
    MISSING_FIELDS,
  }

  /** 读文件的结果：要么拿到草稿，要么知道是为什么没读出来 */
  sealed interface DraftResult {
    data class Ok(val draft: Draft) : DraftResult

    data class Failed(val reason: DraftFailure, val detail: String = "") : DraftResult
  }

  /** 提示最多这么多条、每条最多这么长：它们会进系统提示词，不能让插件拿它当喇叭 */
  private const val MAX_HINTS = 8
  private const val MAX_HINT_LENGTH = 200

  private fun text(obj: JsonObject, key: String): String? =
    (obj[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }

  private fun strings(obj: JsonObject, key: String): List<String> =
    (obj[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { value -> value.isNotEmpty() } }
      ?: emptyList()

  private fun constraintsOf(obj: JsonObject): PluginConstraints {
    val raw = obj["constraints"] as? JsonObject ?: return PluginConstraints()
    val maxChanges = (raw["maxChangesPerRound"] as? JsonPrimitive)?.content?.toIntOrNull()
    val allowCreate = (raw["allowCreate"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
    val allowDelete = (raw["allowDelete"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
    return PluginConstraints(
      maxChangesPerRound = (maxChanges ?: 20).coerceIn(1, 500),
      allowCreate = allowCreate ?: true,
      allowDelete = allowDelete ?: false,
      editableFields = strings(raw, "editableFields"),
    )
  }

  /**
   * 读绑定声明。
   *
   * 两种写法都认：写成一个字符串就是「按这个标签绑定」，
   * 写成对象可以挑 tag / character / all。
   */
  private fun bindingsOf(obj: JsonObject): List<PluginBinding> {
    val raw = obj["bindings"] as? JsonArray ?: return emptyList()
    return raw.mapNotNull { item ->
      when (item) {
        is JsonPrimitive -> {
          val value = item.content.trim()
          if (value.isEmpty()) null else PluginBinding(type = PluginBindingTypes.TAG, value = value)
        }
        is JsonObject -> {
          val type = text(item, "type")?.lowercase()?.takeIf { it in PluginBindingTypes.ALL_VALUES }
            ?: return@mapNotNull null
          PluginBinding(type = type, value = text(item, "value").orEmpty())
        }
        else -> null
      }
    }
  }

  /** 读插件自己声明的面板 */
  private fun panelsOf(obj: JsonObject): List<PluginPanel> {
    val raw = obj["panels"] as? JsonArray ?: return emptyList()
    return raw.mapNotNull { item ->
      val panel = item as? JsonObject ?: return@mapNotNull null
      val id = text(panel, "id") ?: return@mapNotNull null
      PluginPanel(
        id = id,
        title = text(panel, "title").orEmpty(),
        description = text(panel, "description").orEmpty(),
        fields = strings(panel, "fields"),
        items = strings(panel, "items"),
      )
    }
  }

  /**
   * 读插件向模型提的问题。
   *
   * 没有 key 或没有 question 的条目直接丢掉：脚本要按 key 取答案，
   * 缺了这两样的问题问了也白问。
   */
  private fun asksOf(obj: JsonObject): List<PluginAsk> {
    val raw = obj["asks"] as? JsonArray ?: return emptyList()
    return raw.mapNotNull { item ->
      val ask = item as? JsonObject ?: return@mapNotNull null
      val key = text(ask, "key") ?: return@mapNotNull null
      val question = text(ask, "question") ?: return@mapNotNull null
      val scope = text(ask, "scope")?.lowercase()?.takeIf { it in PluginAskScopes.ALL }
        ?: PluginAskScopes.BOUND
      val maxTokens = (text(ask, "maxTokens"))?.toIntOrNull()?.coerceIn(16, 4096) ?: 200
      PluginAsk(
        key = key,
        question = question,
        scope = scope,
        choices = strings(ask, "choices"),
        maxTokens = maxTokens,
      )
    }
  }

  /** 读插件之间的通信通道 */
  private fun channelsOf(obj: JsonObject): PluginChannels {
    val raw = obj["channels"] as? JsonObject ?: return PluginChannels()
    return PluginChannels(
      publish = strings(raw, "publish").filter { it.isNotBlank() },
      subscribe = strings(raw, "subscribe").filter { it.isNotBlank() },
    )
  }

  /**
   * 从一段文本里读出插件草稿；读不出来时返回 null。
   *
   * 想知道「为什么没读出来」用 [readDraft]。
   */
  fun parseDraft(raw: String): Draft? = (readDraft(raw) as? DraftResult.Ok)?.draft

  /**
   * 从一段文本里读出插件草稿，读不出来时说清楚是哪一类问题。
   *
   * 文本可以是纯 JSON、代码块围栏里的 JSON，或者前后带解释的 JSON：
   * 都取从第一个 `{` 到最后一个 `}` 之间的那一段来试。
   */
  fun readDraft(raw: String): DraftResult {
    // 有些编辑器与聊天软件会在文件开头留一个 BOM；不去掉的话整段 JSON 解析会失败
    val text = raw.removePrefix("\uFEFF").trim()
    if (text.isEmpty()) {
      return DraftResult.Failed(DraftFailure.EMPTY)
    }
    val candidates = buildList {
      add(text)
      val start = text.indexOf('{')
      val end = text.lastIndexOf('}')
      if (start >= 0 && end > start) {
        add(text.substring(start, end + 1))
      }
    }
    var sawObject = false
    candidates.forEach { candidate ->
      val obj = runCatching { json.parseToJsonElement(candidate) as? JsonObject }.getOrNull() ?: return@forEach
      sawObject = true
      val format = text(obj, "format")
      if (format != null && format != FORMAT) {
        return DraftResult.Failed(DraftFailure.WRONG_FORMAT, format)
      }
      val name = text(obj, "name") ?: return@forEach
      val script = text(obj, "script") ?: return@forEach
      val language = text(obj, "language")?.lowercase()?.takeIf { it in PluginLanguage.ALL }
        ?: PluginLanguage.JS
      val targets = strings(obj, "targets").filter { it in PluginPanels.ALL }
      return DraftResult.Ok(
        Draft(
          name = name,
          description = text(obj, "description").orEmpty(),
          language = language,
          script = script,
          targets = targets,
          constraints = constraintsOf(obj),
          hints = strings(obj, "hints").map { it.take(MAX_HINT_LENGTH) }.take(MAX_HINTS),
          bindings = bindingsOf(obj),
          panels = panelsOf(obj),
          asks = asksOf(obj),
          channels = channelsOf(obj),
          note = text(obj, "note").orEmpty(),
        ),
      )
    }
    return DraftResult.Failed(if (sawObject) DraftFailure.MISSING_FIELDS else DraftFailure.NOT_JSON)
  }

  /**
   * 把文件内容解成文本；明显不是文本（图片、压缩包、安装包）时返回 null。
   *
   * 选文件时常常会把别的文件挑进来，先在这里挡一下，界面上才能说「这不是文本文件」，
   * 而不是含糊的一句「不是插件文件」。
   */
  fun decodeText(bytes: ByteArray): String? {
    if (bytes.isEmpty()) {
      return ""
    }
    val text = String(bytes, Charsets.UTF_8)
    // 二进制内容解成 UTF-8 之后会出现控制字符与替换字符；真正的 JSON 文本里不会有
    val broken = text.take(4096).count { it == '\u0000' || it == '\uFFFD' }
    if (broken > 0) {
      return null
    }
    return text.removePrefix("\uFEFF")
  }

  /** 把一个插件写成可以存成文件的文本 */
  fun toText(spec: PluginSpec): String = buildJsonObject {
    put("format", FORMAT)
    put("name", spec.name)
    put("description", spec.description)
    put("language", spec.language)
    put("targets", buildJsonArray { spec.targets.forEach { add(JsonPrimitive(it)) } })
    put(
      "constraints",
      buildJsonObject {
        put("maxChangesPerRound", spec.constraints.maxChangesPerRound)
        put("allowCreate", spec.constraints.allowCreate)
        put("allowDelete", spec.constraints.allowDelete)
        put("editableFields", buildJsonArray { spec.constraints.editableFields.forEach { add(JsonPrimitive(it)) } })
      },
    )
    put("script", spec.script)
    if (spec.hints.isNotEmpty()) {
      put("hints", buildJsonArray { spec.hints.forEach { add(JsonPrimitive(it)) } })
    }
    if (spec.bindings.isNotEmpty()) {
      put(
        "bindings",
        buildJsonArray {
          spec.bindings.forEach { binding ->
            add(
              buildJsonObject {
                put("type", binding.type)
                put("value", binding.value)
              },
            )
          }
        },
      )
    }
    if (spec.panels.isNotEmpty()) {
      put(
        "panels",
        buildJsonArray {
          spec.panels.forEach { panel ->
            add(
              buildJsonObject {
                put("id", panel.id)
                put("title", panel.title)
                if (panel.description.isNotBlank()) put("description", panel.description)
                if (panel.fields.isNotEmpty()) {
                  put("fields", buildJsonArray { panel.fields.forEach { add(JsonPrimitive(it)) } })
                }
                if (panel.items.isNotEmpty()) {
                  put("items", buildJsonArray { panel.items.forEach { add(JsonPrimitive(it)) } })
                }
              },
            )
          }
        },
      )
    }
    if (spec.asks.isNotEmpty()) {
      put(
        "asks",
        buildJsonArray {
          spec.asks.forEach { ask ->
            add(
              buildJsonObject {
                put("key", ask.key)
                put("question", ask.question)
                put("scope", ask.scope)
                if (ask.choices.isNotEmpty()) {
                  put("choices", buildJsonArray { ask.choices.forEach { add(JsonPrimitive(it)) } })
                }
                put("maxTokens", ask.maxTokens)
              },
            )
          }
        },
      )
    }
    if (spec.channels.publish.isNotEmpty() || spec.channels.subscribe.isNotEmpty()) {
      put(
        "channels",
        buildJsonObject {
          if (spec.channels.publish.isNotEmpty()) {
            put("publish", buildJsonArray { spec.channels.publish.forEach { add(JsonPrimitive(it)) } })
          }
          if (spec.channels.subscribe.isNotEmpty()) {
            put("subscribe", buildJsonArray { spec.channels.subscribe.forEach { add(JsonPrimitive(it)) } })
          }
        },
      )
    }
  }.toString()
}
