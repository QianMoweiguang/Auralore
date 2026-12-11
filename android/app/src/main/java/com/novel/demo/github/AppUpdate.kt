package com.novel.demo.github

import com.novel.demo.data.AppJson
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * 应用更新的来源：固定的一个公开仓。
 *
 * 源码与发布件都放在这个仓里：
 * - `auralore/latest.json` 是更新清单：新版本号、更新说明、APK 的位置与校验值；
 * - `auralore/apk/auralore.apk` 是要装的那个安装包。
 *
 * 公开仓不用登录就能读，raw 地址直接取，没有接口的调用次数限制。
 * 哪天把它改成私有的，[AppUpdateManager] 会自动改走 GitHub 接口并带上用户自己的令牌。
 */
object UpdateSource {
  const val OWNER = "QianMoweiguang"

  const val REPO = "Auralore"

  const val BRANCH = "main"

  /** 更新清单在仓里的路径 */
  const val MANIFEST_PATH = "auralore/latest.json"

  /** 安装包在仓里的路径 */
  const val APK_PATH = "auralore/apk/auralore.apk"

  /** 公开仓的 raw 地址前缀 */
  fun rawBase(): String = "https://raw.githubusercontent.com/$OWNER/$REPO/$BRANCH"

  /** 更新清单的 raw 地址 */
  fun manifestUrl(): String = "${rawBase()}/$MANIFEST_PATH"

  /** 安装包的 raw 地址 */
  fun apkUrl(path: String): String = "${rawBase()}/${path.trimStart('/')}"

  /** 私有仓时走的接口地址 */
  fun apiUrl(path: String): String =
    "${GitHubConfig.API_BASE}/repos/$OWNER/$REPO/contents/${path.trimStart('/')}"

  /** 给用户看的仓库地址 */
  fun repoUrl(): String = "https://github.com/$OWNER/$REPO"
}

/**
 * 更新清单：仓里那一份 JSON。
 *
 * 字段都是可选的，只有 [versionCode] 与 [apkPath] 是必需的。
 * 清单里多出来的字段会被忽略（[AppJson] 容忍未知键），
 * 所以以后往清单里加东西不用改 app。
 */
@Serializable
data class UpdateManifest(
  /** 新版的 versionCode；比本机大才算有更新 */
  val versionCode: Int = 0,
  /** 新版的版本名，给用户看的 */
  val versionName: String = "",
  /** 更新说明 */
  val notes: String = "",
  /** 安装包在仓里的路径 */
  val apkPath: String = UpdateSource.APK_PATH,
  /** 安装包的 sha256；空着就只做包名与版本号的检查 */
  val sha256: String = "",
  /** 安装包的大小，界面上先给个大概 */
  val size: Long = 0,
  /** 发布时间 */
  val publishedAt: String = "",
)

/**
 * 更新流程里那些能单独拿出来验证的判断。
 *
 * 这里不碰安卓的类，JVM 单测可以直接跑。
 */
object UpdatePolicy {

  /** 远端比本机新才算有更新 */
  fun isNewer(remoteVersionCode: Int, localVersionCode: Long): Boolean =
    remoteVersionCode > 0 && remoteVersionCode.toLong() > localVersionCode

  /** 清单能不能用：版本号与安装包路径都得有 */
  fun isUsable(manifest: UpdateManifest?): Boolean =
    manifest != null && manifest.versionCode > 0 && manifest.apkPath.isNotBlank()

  /** 解析清单；格式不对就当作没有更新 */
  fun parseManifest(text: String): UpdateManifest? = runCatching {
    AppJson.decodeFromString(UpdateManifest.serializer(), text)
  }.getOrNull()

  /** 文件的 sha256（小写十六进制） */
  fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { stream -> updateDigest(stream, digest) }
    return hexOf(digest.digest())
  }

  /** 字节的 sha256（小写十六进制） */
  fun sha256Of(bytes: ByteArray): String =
    hexOf(MessageDigest.getInstance("SHA-256").digest(bytes))

  /**
   * 对不对得上：清单里没写校验值就跳过，不因为这个拦住更新；
   * 写了就必须一样，否则这个包是坏的或者被换过了。
   */
  fun matchesSha256(expected: String, actual: String): Boolean {
    val want = expected.trim().lowercase()
    if (want.isEmpty()) return true
    return want == actual.trim().lowercase()
  }

  /** 大小写成人看的样子 */
  fun formatSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
  }

  /** 下载进度百分比；总量未知时给 0 */
  fun percent(downloaded: Long, total: Long): Int = when {
    total <= 0L -> 0
    else -> ((downloaded.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
  }

  private fun updateDigest(stream: InputStream, digest: MessageDigest) {
    val buffer = ByteArray(16 * 1024)
    while (true) {
      val read = stream.read(buffer)
      if (read <= 0) break
      digest.update(buffer, 0, read)
    }
  }

  /** 字节转十六进制：负数要先转成无符号，否则会写成 ffffffff 这种 */
  private fun hexOf(bytes: ByteArray): String =
    bytes.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
}
