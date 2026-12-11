package com.novel.demo.data

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 备份包里的供应商：故意不带密钥，密钥永远不进备份 */
@Serializable
data class ProviderSnapshot(
  val id: String,
  val name: String = "",
  val baseUrl: String = "",
  val protocol: String = "openai",
  val model: String = "",
)

/**
 * 备份包里的设置快照。
 *
 * 密钥（全局密钥与每家供应商的专属密钥）一律不写进来：备份落在 GitHub 仓库里，
 * 哪怕是私有仓库，也不该再多一份密钥的副本。恢复时沿用本机已有的密钥。
 */
@Serializable
data class SettingsSnapshot(
  val baseUrl: String = "",
  val protocol: String = "openai",
  val useApiKey: Boolean = true,
  val model: String = "",
  val modelContextLimit: Int? = null,
  val contextLimit: Int = DEFAULT_CONTEXT_LIMIT,
  val locale: String = "zh-CN",
  val theme: String = "system",
  val providers: List<ProviderSnapshot> = emptyList(),
  val activeProviderId: String = "",
  val toolsEnabled: Boolean = true,
  val temperature: Double? = null,
  /** 主页背景图的文件名；图片本身在 [BackupBundle.backgrounds] 里 */
  val homeBackground: String? = null,
)

/** 一张背景图：文件名 + 图片内容的 base64 */
@Serializable
data class BackgroundBlob(
  val name: String,
  val base64: String,
)

/** 备份包的格式标记，导入时靠它认出自己的文件 */
const val BUNDLE_FORMAT = "auralore-backup"

/** 备份包版本；以后加字段时往上加，恢复时仍然能读旧版本 */
const val BUNDLE_VERSION = 2

/**
 * 云端备份包：项目（连同项目里的插件、面板、日历、关系）、素材库、设置、背景图。
 *
 * 整个包写成一个文件，上传成功之后才谈得上「备份完成」；
 * 中途失败不会留下半份备份，恢复时也不用担心几个文件对不上。
 */
@Serializable
data class BackupBundle(
  val format: String = BUNDLE_FORMAT,
  val version: Int = BUNDLE_VERSION,
  val exportedAt: Long = 0,
  val projects: List<Project> = emptyList(),
  val library: List<LibraryItem> = emptyList(),
  val settings: SettingsSnapshot? = null,
  val backgrounds: List<BackgroundBlob> = emptyList(),
)

/** 导出备份包用带缩进的 JSON，方便人工查看 */
private val BundleJson: Json = Json(AppJson) { prettyPrint = true }

/**
 * 备份包的读写与核对。
 *
 * 解析时只接受自己的格式标记与不高于当前版本的文件；背景图文件名必须是纯文件名，
 * 恢复时不会往应用目录外面写任何东西。
 */
object BackupBundleCodec {

  /** 单张背景图最多这么大；超过就不备份，并如实报错，而不是悄悄丢掉 */
  const val MAX_BACKGROUND_BYTES = 8L * 1024 * 1024

  fun serialize(bundle: BackupBundle): String =
    BundleJson.encodeToString(BackupBundle.serializer(), bundle)

  /** 解析并校验备份包；格式不对时抛出带原因的 [BackupError] */
  fun parse(text: String): BackupBundle {
    val parsed = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
      ?: throw BackupError("文件不是合法的 JSON")
    val root = parsed as? JsonObject ?: throw BackupError("不是本应用的备份文件")
    if ((root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content != BUNDLE_FORMAT) {
      throw BackupError("不是本应用的备份文件")
    }
    val version = (root["version"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 1
    if (version > BUNDLE_VERSION) {
      throw BackupError("这份备份来自更新的版本（$version），请先升级应用")
    }
    return runCatching { AppJson.decodeFromJsonElement(BackupBundle.serializer(), root) }
      .getOrElse { throw BackupError("备份文件内容读不出来") }
  }

  /** 把一张图片编码成备份用的条目；图片太大或文件名不合法时抛出 [BackupError] */
  fun blobOf(name: String, bytes: ByteArray): BackgroundBlob {
    if (!isSafeName(name)) {
      throw BackupError("背景图文件名不合法：$name")
    }
    if (bytes.size > MAX_BACKGROUND_BYTES) {
      throw BackupError("背景图 $name 有 ${bytes.size / 1024 / 1024} MB，超过备份上限，备份未完成")
    }
    return BackgroundBlob(name = name, base64 = Base64.getEncoder().encodeToString(bytes))
  }

  /** 解出条目里的图片内容；内容不是合法 base64 时抛出 [BackupError] */
  fun bytesOf(blob: BackgroundBlob): ByteArray {
    if (!isSafeName(blob.name)) {
      throw BackupError("备份里的背景图文件名不合法：${blob.name}")
    }
    return runCatching { Base64.getDecoder().decode(blob.base64) }
      .getOrElse { throw BackupError("备份里的背景图 ${blob.name} 读不出来") }
  }

  /**
   * 备份内容的指纹：用来判断「内容有没有变」。
   *
   * 指纹只由内容决定，导出时间不参与，所以内容没变时两次算出来的指纹一样，
   * 自动备份可以据此不重复上传。
   */
  fun digestOf(bundle: BackupBundle): String {
    val md = MessageDigest.getInstance("SHA-256")
    fun feed(text: String) {
      md.update(text.toByteArray(Charsets.UTF_8))
      md.update(0)
    }
    feed(AppJson.encodeToString(ListSerializer(Project.serializer()), bundle.projects))
    feed(AppJson.encodeToString(ListSerializer(LibraryItem.serializer()), bundle.library))
    feed(bundle.settings?.let { AppJson.encodeToString(SettingsSnapshot.serializer(), it) }.orEmpty())
    bundle.backgrounds.sortedBy { it.name }.forEach { blob ->
      feed(blob.name)
      feed(blob.base64)
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  /**
   * 背景图文件名只能是纯文件名：字母、数字、点、下划线、连字符，
   * 不允许带路径分隔符，也不允许以点开头（挡住 `..` 与隐藏文件）。
   */
  fun isSafeName(name: String): Boolean =
    name.isNotEmpty() &&
      name.length <= 120 &&
      !name.startsWith(".") &&
      name.all { ch ->
        (ch.isLetterOrDigit() && ch.code < 128) || ch == '.' || ch == '_' || ch == '-'
      }
}
