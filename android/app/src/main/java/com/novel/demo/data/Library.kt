package com.novel.demo.data

import android.content.Context
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginSource
import com.novel.demo.plugin.PluginSpec
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 素材库里的四类内容。
 *
 * 「背景」是世界观设定那一类；壁纸在界面上叫「背景图」，两者不是一回事。
 */
@Serializable
enum class LibraryKind { CHARACTER, BACKGROUND, ENVIRONMENT, PLUGIN }

/**
 * 素材库里的一条内容。
 *
 * 四类各带自己的原始数据。复用时一律复制副本：把一条内容加进项目，得到的是一份独立副本，
 * 之后改项目里的那份不会影响素材库，反之亦然。
 */
@Serializable
data class LibraryItem(
  val id: String,
  val kind: LibraryKind,
  val name: String,
  val summary: String = "",
  /** 来源项目标题，只作展示 */
  val origin: String = "",
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
  val character: Character? = null,
  val background: WorldviewEntry? = null,
  val environment: Environment? = null,
  val plugin: PluginSpec? = null,
)

/** 导出文件的格式标记，导入时靠它认出自己的文件 */
const val LIBRARY_FORMAT = "auralore-library"

@Serializable
private data class LibraryFile(
  val format: String = LIBRARY_FORMAT,
  val version: Int = 1,
  val exportedAt: Long = 0,
  val items: List<LibraryItem> = emptyList(),
)

/** 导出素材库用带缩进的 JSON，方便人工查看 */
private val LibraryJson: Json = Json(AppJson) { prettyPrint = true }

/**
 * 素材库存储：整个库一个 JSON 文件，与项目数据分开存放。
 *
 * 读盘失败一律当成空库，绝不因为一个坏文件让整个应用起不来。
 */
class LibraryRepository(private val file: File) {

  constructor(context: Context) : this(File(context.filesDir, "library.json"))

  @Synchronized
  fun load(): List<LibraryItem> {
    if (!file.exists()) {
      return emptyList()
    }
    return runCatching {
      AppJson.decodeFromString(LibraryFile.serializer(), file.readText(Charsets.UTF_8)).items
    }.getOrDefault(emptyList())
  }

  @Synchronized
  fun save(items: List<LibraryItem>) {
    file.parentFile?.mkdirs()
    writeAtomically(file, AppJson.encodeToString(LibraryFile.serializer(), LibraryFile(items = items)))
  }

  fun exportText(items: List<LibraryItem>, now: Long): String =
    LibraryJson.encodeToString(LibraryFile.serializer(), LibraryFile(exportedAt = now, items = items))

  /** 解析导入文件；格式不对时抛出带原因的 [BackupError] */
  fun parse(text: String): List<LibraryItem> {
    val parsed = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
      ?: throw BackupError("文件不是合法的 JSON")
    val root = parsed as? JsonObject ?: throw BackupError("不是本应用导出的素材库文件")
    if ((root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content != LIBRARY_FORMAT) {
      throw BackupError("不是本应用导出的素材库文件（插件文件可以在素材库里导入，项目数据请用设置里的「导入项目」）")
    }
    return runCatching { AppJson.decodeFromJsonElement(LibraryFile.serializer(), root).items }
      .getOrElse { throw BackupError("素材库文件内容读不出来") }
  }
}

// ---------- 从项目数据收进素材库 ----------

fun libraryItemOf(character: Character, origin: String, now: Long) = LibraryItem(
  id = createId(),
  kind = LibraryKind.CHARACTER,
  name = character.name,
  summary = character.summary,
  origin = origin,
  createdAt = now,
  updatedAt = now,
  character = character,
)

fun libraryItemOf(entry: WorldviewEntry, origin: String, now: Long) = LibraryItem(
  id = createId(),
  kind = LibraryKind.BACKGROUND,
  name = entry.name,
  summary = entry.content,
  origin = origin,
  createdAt = now,
  updatedAt = now,
  background = entry,
)

fun libraryItemOf(environment: Environment, origin: String, now: Long) = LibraryItem(
  id = createId(),
  kind = LibraryKind.ENVIRONMENT,
  name = environment.name,
  summary = environment.description,
  origin = origin,
  createdAt = now,
  updatedAt = now,
  environment = environment,
)

fun libraryItemOf(plugin: PluginSpec, origin: String, now: Long) = LibraryItem(
  id = createId(),
  kind = LibraryKind.PLUGIN,
  name = plugin.name,
  summary = plugin.description,
  origin = origin,
  createdAt = now,
  updatedAt = now,
  plugin = plugin,
)

/**
 * 把外部插件文件读出来的草稿变成一个插件。
 *
 * 默认不启用，等用户自己打开；从外部导入的插件记成 [PluginSource.IMPORTED]，
 * 以后模型想改写它时要先经过用户点头。
 */
fun pluginSpecOf(
  draft: PluginCodec.Draft,
  now: Long,
  source: String = PluginSource.IMPORTED,
): PluginSpec = PluginSpec(
  id = createId(),
  name = draft.name,
  version = 1,
  description = draft.description,
  language = draft.language,
  script = draft.script,
  targets = draft.targets,
  constraints = draft.constraints,
  hints = draft.hints,
  bindings = draft.bindings,
  panels = draft.panels,
  asks = draft.asks,
  channels = draft.channels,
  source = source,
  enabled = false,
  createdAt = now,
  updatedAt = now,
)

// ---------- 从素材库复制进项目 ----------

/**
 * 把素材库里的一条内容复制进项目。
 *
 * 永远复制副本、换新 id：项目里的那份和素材库里的那份从此互不相干。
 * 插件副本默认不启用，由用户在这个项目里自己打开。
 */
fun Project.withLibraryItem(item: LibraryItem, now: Long): Project = when (item.kind) {
  LibraryKind.CHARACTER -> item.character?.let { source ->
    copy(characters = characters + source.copy(id = createId()), updatedAt = now)
  } ?: this
  LibraryKind.BACKGROUND -> item.background?.let { source ->
    copy(worldview = worldview + source.copy(id = createId(), updatedAt = now), updatedAt = now)
  } ?: this
  LibraryKind.ENVIRONMENT -> item.environment?.let { source ->
    copy(environments = environments + source.copy(id = createId()), updatedAt = now)
  } ?: this
  LibraryKind.PLUGIN -> item.plugin?.let { source ->
    val copy = source.copy(
      id = createId(),
      enabled = false,
      pendingRevision = null,
      createdAt = now,
      updatedAt = now,
    )
    copy(plugins = plugins + copy, updatedAt = now)
  } ?: this
}

/**
 * 这一条能不能复制进项目。
 *
 * 只剩名字、没有正文的那条复制不了（复制过去也是空的）：
 * 调用方要先拿它筛一遍，别把复制不成的算进「已复制 N 条」。
 */
fun LibraryItem.copyable(): Boolean = when (kind) {
  LibraryKind.CHARACTER -> character != null
  LibraryKind.BACKGROUND -> background != null
  LibraryKind.ENVIRONMENT -> environment != null
  LibraryKind.PLUGIN -> plugin != null
}
