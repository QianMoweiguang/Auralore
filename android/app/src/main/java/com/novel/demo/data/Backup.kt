package com.novel.demo.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** 读写项目数据用的 JSON 配置：容忍 Web 端新增的字段，序列化时省略值为 null 的可选字段。 */
val AppJson: Json = Json {
  ignoreUnknownKeys = true
  encodeDefaults = true
  explicitNulls = false
}

/** 导出文件用带缩进的 JSON，方便人工查看与跨端核对。 */
private val PrettyJson: Json = Json(AppJson) { prettyPrint = true }

/** 导入校验失败时抛出，消息直接展示给用户 */
class BackupError(message: String) : Exception(message)

/**
 * 导入导出编解码，格式与 Web 端 src/services/project/backup.ts 一致：
 * `{ format: 'novel-demo-projects', version: 1, exportedAt, projects: [...] }`。
 */
object BackupCodec {

  fun serialize(projects: List<Project>, now: Long): String =
    PrettyJson.encodeToString(BackupFile.serializer(), BackupFile(exportedAt = now, projects = projects))

  /**
   * 解析并校验导入文件；格式不对时抛出带原因的 [BackupError]。
   * 校验口径与 Web 端 parseBackup 对齐：format 必须匹配，每个项目必须有 id 和 messages 数组。
   */
  fun parse(text: String): List<Project> {
    val parsed = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
      ?: throw BackupError("文件不是合法的 JSON")
    val root = parsed as? JsonObject ?: throw BackupError("不是本应用导出的项目数据文件")
    if ((root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content != BACKUP_FORMAT) {
      throw BackupError("不是本应用导出的项目数据文件")
    }
    val projectsElement = root["projects"] as? JsonArray ?: throw BackupError("文件里没有项目列表")
    val projects = projectsElement.mapNotNull { element -> sanitizeProject(element as? JsonObject) }
    if (projects.isEmpty()) {
      throw BackupError("文件里没有可导入的项目")
    }
    return projects
  }

  /** 补齐缺失字段、丢掉不合格的消息；结构不对的项目返回 null */
  private fun sanitizeProject(value: JsonObject?): Project? {
    if (value == null) {
      return null
    }
    val id = stringOf(value["id"])?.takeIf { it.isNotEmpty() } ?: return null
    val messages = value["messages"] as? JsonArray ?: return null
    val cleanMessages = JsonArray(
      messages.mapNotNull { element ->
        val message = element as? JsonObject ?: return@mapNotNull null
        val messageId = stringOf(message["id"])?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val role = when (stringOf(message["role"])) {
          "assistant" -> "assistant"
          "user" -> "user"
          else -> return@mapNotNull null
        }
        buildJsonObject {
          for ((key, entry) in message) {
            put(key, entry)
          }
          put("id", JsonPrimitive(messageId))
          put("role", JsonPrimitive(role))
        }
      }
    )
    val normalized = buildJsonObject {
      for ((key, entry) in value) {
        put(key, entry)
      }
      put("id", JsonPrimitive(id))
      put("messages", cleanMessages)
    }
    return runCatching {
      AppJson.decodeFromJsonElement(Project.serializer(), normalized)
    }.getOrNull()
  }

  private fun stringOf(element: kotlinx.serialization.json.JsonElement?): String? =
    (element as? JsonPrimitive)?.takeIf { it.isString }?.content
}
