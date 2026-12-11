package com.novel.demo.github

import android.util.Base64
import com.novel.demo.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** 接口调用失败时抛出，消息直接展示给用户 */
class GitHubException(message: String) : Exception(message)

/**
 * GitHub 的固定配置。
 *
 * [CLIENT_ID] 是公开的 OAuth App 客户端 ID，会随 APK 一起分发，它不是密钥；
 * 设备码流程全程不需要客户端密钥，所以应用里不存在任何需要保密的 GitHub 凭据。
 */
object GitHubConfig {
  const val CLIENT_ID = "Ov23liWrX52DXawz6OQ6"

  /** 授权范围：读写仓库（建私有备份仓）+ 读取账号资料 */
  const val SCOPE = "repo read:user"

  /** 用户资料自动保存到的私有仓库名 */
  const val DATA_REPO = "auralore-data"

  const val API_BASE = "https://api.github.com"

  const val API_VERSION = "2022-11-28"

  /** 备份文件在仓库里的路径（gzip 压缩过的 JSON） */
  const val BACKUP_PATH = "projects.json.gz"

  /** 早期版本写过的未压缩备份路径；恢复时仍会尝试读取它 */
  const val LEGACY_BACKUP_PATH = "projects.json"

  /**
   * 现在的备份包路径：项目、插件、素材库、设置、背景图都在这一个文件里。
   *
   * 恢复时优先读它；找不到才退回上面两个旧文件。
   */
  const val BUNDLE_PATH = "auralore-backup.json.gz"

  /**
   * 备份索引：记着云端现在有什么、有哪些版本。
   *
   * 索引会被每次备份覆盖（它只是目录），真正的内容在各个版本文件里。
   */
  const val MANIFEST_PATH = "auralore/manifest.json.gz"

  /** 版本文件所在目录；一版一个文件，只写不删 */
  const val VERSION_DIR = "auralore/versions"

  /** 某一版备份的路径 */
  fun versionPath(versionId: String): String = "$VERSION_DIR/$versionId.json.gz"
}

@Serializable
data class GitHubUser(
  val login: String,
  val id: Long = 0,
  val name: String? = null,
  @SerialName("avatar_url") val avatarUrl: String? = null,
  @SerialName("html_url") val htmlUrl: String? = null,
)

/** 设备码流程的第一步结果：用户拿 [userCode] 去 [verificationUri] 输入 */
data class DeviceCode(
  val deviceCode: String,
  val userCode: String,
  val verificationUri: String,
  val expiresIn: Int,
  val interval: Int,
)

/** 一次成功授权拿到的令牌；[expiresAt] 为 0 表示永不过期 */
data class TokenGrant(
  val accessToken: String,
  val refreshToken: String? = null,
  val expiresAt: Long = 0,
  val scope: String = "",
)

/** 轮询授权结果 */
sealed interface PollResult {
  /** 用户还没在网页上点确认 */
  data object Pending : PollResult

  /** 轮询太频繁，调用方需要拉长间隔 */
  data object SlowDown : PollResult

  data class Granted(val grant: TokenGrant) : PollResult

  data class Failed(val error: String, val description: String?) : PollResult
}

/** 仓库里的一个文件 */
data class RepoFile(val sha: String, val bytes: ByteArray)

/**
 * GitHub 接口的薄封装：OAuth 设备码流程、账号资料、仓库与文件读写。
 *
 * 全部走 HTTPS，不带任何第三方 SDK；网络调用统一放在 IO 线程。
 */
class GitHubApi(private val client: OkHttpClient = defaultClient()) {

  /** 下载用的连接：安装包比较大，超时放宽 */
  private val downloadClient: OkHttpClient = newDownloadClient()

  companion object {
    private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(40, TimeUnit.SECONDS)
      .writeTimeout(40, TimeUnit.SECONDS)
      // 只用 HTTP/1.1：部分家用路由与运营商中间设备会让 HTTP/2 的响应头一直发不回来，
      // 表现为请求体已发出、连接也建立了，但迟迟读不到响应头直到超时。
      .protocols(listOf(Protocol.HTTP_1_1))
      .build()

    /**
     * 下载用的连接：安装包有几十兆，读取超时放宽一些，
     * 免得网络慢一点就被判成失败。
     */
    private fun newDownloadClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .writeTimeout(120, TimeUnit.SECONDS)
      .callTimeout(20, TimeUnit.MINUTES)
      .protocols(listOf(Protocol.HTTP_1_1))
      .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
  }

  // ---------- OAuth 设备码流程 ----------

  /** 第一步：申请设备码 */
  suspend fun requestDeviceCode(): DeviceCode = withContext(Dispatchers.IO) {
    val body = FormBody.Builder()
      .add("client_id", GitHubConfig.CLIENT_ID)
      .add("scope", GitHubConfig.SCOPE)
      .build()
    val json = postForm("https://github.com/login/device/code", body)
    val deviceCode = json.str("device_code") ?: throw GitHubException("GitHub 没有返回设备码")
    val userCode = json.str("user_code") ?: throw GitHubException("GitHub 没有返回用户码")
    val uri = json.str("verification_uri") ?: "https://github.com/login/device"
    DeviceCode(
      deviceCode = deviceCode,
      userCode = userCode,
      verificationUri = uri,
      expiresIn = json.int("expires_in") ?: 900,
      interval = (json.int("interval") ?: 5).coerceAtLeast(5),
    )
  }

  /** 第二步：轮询用户是否已经确认授权 */
  suspend fun pollAccessToken(deviceCode: String): PollResult = withContext(Dispatchers.IO) {
    val body = FormBody.Builder()
      .add("client_id", GitHubConfig.CLIENT_ID)
      .add("device_code", deviceCode)
      .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
      .build()
    val json = try {
      postForm("https://github.com/login/oauth/access_token", body)
    } catch (error: GitHubException) {
      return@withContext PollResult.Failed("network", error.message)
    }
    val failure = json.str("error")
    if (failure != null) {
      return@withContext when (failure) {
        "authorization_pending" -> PollResult.Pending
        "slow_down" -> PollResult.SlowDown
        else -> PollResult.Failed(failure, json.str("error_description"))
      }
    }
    val access = json.str("access_token") ?: throw GitHubException("GitHub 没有返回访问令牌")
    PollResult.Granted(grantOf(json))
  }

  /** 用刷新令牌换一个新的访问令牌 */
  suspend fun refreshToken(refreshToken: String): TokenGrant = withContext(Dispatchers.IO) {
    val body = FormBody.Builder()
      .add("client_id", GitHubConfig.CLIENT_ID)
      .add("grant_type", "refresh_token")
      .add("refresh_token", refreshToken)
      .build()
    val json = postForm("https://github.com/login/oauth/access_token", body)
    json.str("error")?.let { error ->
      throw GitHubException(json.str("error_description") ?: "登录状态已失效，请重新登录（$error）")
    }
    val access = json.str("access_token") ?: throw GitHubException("GitHub 没有返回新的访问令牌")
    grantOf(json).let { grant ->
      // 刷新时 GitHub 可能不返回新的刷新令牌，此时沿用旧的
      if (grant.refreshToken.isNullOrEmpty()) grant.copy(refreshToken = refreshToken) else grant
    }
  }

  private fun grantOf(json: JsonObject): TokenGrant {
    val expiresIn = json.int("expires_in") ?: 0
    return TokenGrant(
      accessToken = json.str("access_token").orEmpty(),
      refreshToken = json.str("refresh_token"),
      expiresAt = if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000L else 0,
      scope = json.str("scope").orEmpty(),
    )
  }

  // ---------- 账号与仓库 ----------

  suspend fun currentUser(token: String): GitHubUser = withContext(Dispatchers.IO) {
    val json = call("GET", "${GitHubConfig.API_BASE}/user", token, null)
    AppJson.decodeFromJsonElement(GitHubUser.serializer(), json)
  }

  /**
   * 仓库不存在时创建（私有、带初始提交）；已存在时确认它确实是私有的。
   *
   * 同名的公开仓库一律拒绝写入：备份里有用户的全部项目与素材，
   * 宁可备份失败，也不能把数据写进一个别人能看到的仓库。
   */
  suspend fun ensureRepo(token: String, owner: String, name: String) = withContext(Dispatchers.IO) {
    val existing = rawCall("GET", "${GitHubConfig.API_BASE}/repos/$owner/$name", token, null)
    if (existing.code == 200) {
      val info = parse(existing.body) as? JsonObject
      val isPrivate = (info?.get("private") as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
      if (isPrivate == false) {
        throw GitHubException("仓库 $owner/$name 是公开的，为了数据安全不会往里面写备份；请把它改成私有")
      }
      return@withContext
    }
    if (existing.code != 404) {
      throw GitHubException("检查备份仓库失败：${describe(existing)}")
    }
    val payload = """{"name":"$name","private":true,"auto_init":true,"description":"Auralore 备份数据（自动创建，请勿手动修改）"}"""
    val created = rawCall("POST", "${GitHubConfig.API_BASE}/user/repos", token, payload)
    if (created.code !in 200..299) {
      throw GitHubException("创建备份仓库失败：${describe(created)}")
    }
  }

  /**
   * 读仓库里的文件；文件不存在时返回 null。
   *
   * 超过 1MB 的文件 contents 接口不会内联内容（`encoding: none`），这时改走下载地址。
   */
  suspend fun readFile(token: String, owner: String, repo: String, path: String): RepoFile? =
    withContext(Dispatchers.IO) {
      retryIo {
        val response = rawCall("GET", "${GitHubConfig.API_BASE}/repos/$owner/$repo/contents/$path", token, null)
        if (response.code == 404) {
          return@retryIo null
        }
        if (response.code !in 200..299) {
          throw GitHubException("读取云端文件失败：${describe(response)}")
        }
        val json = parse(response.body) as? JsonObject ?: throw GitHubException("云端文件响应格式不对")
        val sha = json.str("sha") ?: throw GitHubException("云端文件缺少版本号")
        val inline = json.str("content").orEmpty()
        val bytes = if (inline.isNotEmpty()) {
          Base64.decode(inline.replace("\n", ""), Base64.DEFAULT)
        } else {
          val url = json.str("download_url") ?: throw GitHubException("云端文件过大且没有下载地址")
          downloadRaw(url)
        }
        RepoFile(sha = sha, bytes = bytes)
      }
    }

  /** 写仓库里的文件；[sha] 为空表示新建，已存在时必须带上当前版本号 */
  suspend fun writeFile(
    token: String,
    owner: String,
    repo: String,
    path: String,
    bytes: ByteArray,
    message: String,
    sha: String?,
  ) = withContext(Dispatchers.IO) {
    retryIo {
      val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
      val shaPart = if (sha == null) "" else ""","sha":"$sha""""
      val payload = """{"message":${quote(message)},"content":"$encoded"$shaPart}"""
      val response = rawCall("PUT", "${GitHubConfig.API_BASE}/repos/$owner/$repo/contents/$path", token, payload)
      if (response.code !in 200..299) {
        throw GitHubException("写入云端文件失败：${describe(response)}")
      }
      Unit
    }
  }

  /** 删掉仓库里的一个文件；文件已经不存在时什么也不做 */
  suspend fun deleteFile(
    token: String,
    owner: String,
    repo: String,
    path: String,
    sha: String,
    message: String,
  ) = withContext(Dispatchers.IO) {
    val payload = """{"message":${quote(message)},"sha":"$sha"}"""
    val response = rawCall("DELETE", "${GitHubConfig.API_BASE}/repos/$owner/$repo/contents/$path", token, payload)
    if (response.code !in 200..299 && response.code != 404) {
      throw GitHubException("删除云端旧文件失败：${describe(response)}")
    }
    Unit
  }

  private fun downloadRaw(url: String): ByteArray {
    val request = Request.Builder().url(url).header("User-Agent", "Auralore").get().build()
    client.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw GitHubException("下载云端文件失败：HTTP ${response.code}")
      }
      return response.body?.bytes() ?: ByteArray(0)
    }
  }

  // ---------- 下载（新版本安装包用） ----------

  /** 读一个直链的文本；带上令牌时私有仓的内容也读得到 */
  suspend fun readText(url: String, token: String? = null): String = withContext(Dispatchers.IO) {
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", "Auralore")
      .apply { if (!token.isNullOrEmpty()) header("Authorization", "Bearer $token") }
      .get()
      .build()
    client.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw GitHubException("读取失败：HTTP ${response.code}")
      }
      response.body?.string() ?: throw GitHubException("读取失败：没有内容")
    }
  }

  /**
   * 下载直链到本地文件，边下边报进度。
   *
   * 先写 .part 临时文件：中途断网留下的半截文件不会被当成安装包。
   */
  suspend fun downloadToFile(
    url: String,
    target: File,
    token: String? = null,
    onProgress: suspend (downloaded: Long, total: Long) -> Unit = { _, _ -> },
  ): File = withContext(Dispatchers.IO) {
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", "Auralore")
      .apply { if (!token.isNullOrEmpty()) header("Authorization", "Bearer $token") }
      .get()
      .build()
    downloadClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw GitHubException("下载失败：HTTP ${response.code}")
      }
      streamToFile(response, target, onProgress)
    }
  }

  /**
   * 从仓库里下载一个文件（私有仓也行）：接口的 raw 媒体类型直接给原始内容。
   *
   * 公开仓用直链就够了，这个是仓库改成私有时的兜底。
   */
  suspend fun downloadRepoFile(
    token: String,
    owner: String,
    repo: String,
    path: String,
    target: File,
    onProgress: suspend (downloaded: Long, total: Long) -> Unit = { _, _ -> },
  ): File = withContext(Dispatchers.IO) {
    val request = Request.Builder()
      .url("${GitHubConfig.API_BASE}/repos/$owner/$repo/contents/${path.trimStart('/')}")
      .header("Accept", "application/vnd.github.raw")
      .header("X-GitHub-Api-Version", GitHubConfig.API_VERSION)
      .header("User-Agent", "Auralore")
      .header("Authorization", "Bearer $token")
      .get()
      .build()
    downloadClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw GitHubException("下载失败：HTTP ${response.code}")
      }
      streamToFile(response, target, onProgress)
    }
  }

  /** 把响应体写进文件；写完之前一直落在 .part 上 */
  private suspend fun streamToFile(
    response: okhttp3.Response,
    target: File,
    onProgress: suspend (downloaded: Long, total: Long) -> Unit,
  ): File {
    val body = response.body ?: throw GitHubException("下载失败：没有内容")
    val total = body.contentLength()
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile ?: return target, "${target.name}.part")
    var downloaded = 0L
    body.byteStream().use { input ->
      temp.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
          val read = input.read(buffer)
          if (read <= 0) break
          output.write(buffer, 0, read)
          downloaded += read
          onProgress(downloaded, total)
        }
        output.flush()
      }
    }
    if (total > 0L && downloaded != total) {
      temp.delete()
      throw GitHubException("下载没完成：只下了 $downloaded / $total 字节")
    }
    if (target.exists()) {
      target.delete()
    }
    if (!temp.renameTo(target)) {
      temp.delete()
      throw GitHubException("保存下载的文件失败")
    }
    return target
  }

  // ---------- 底层请求 ----------

  private data class RawResponse(val code: Int, val body: String)

  private fun postForm(url: String, body: FormBody): JsonObject {
    val request = Request.Builder()
      .url(url)
      .header("Accept", "application/json")
      .header("User-Agent", "Auralore")
      .post(body)
      .build()
    client.newCall(request).execute().use { response ->
      val text = response.body?.string().orEmpty()
      if (!response.isSuccessful) {
        throw GitHubException("GitHub 返回 ${response.code}")
      }
      return parse(text) as? JsonObject ?: throw GitHubException("GitHub 响应格式不对")
    }
  }

  private fun call(method: String, url: String, token: String, payload: String?): JsonObject {
    val response = rawCall(method, url, token, payload)
    if (response.code !in 200..299) {
      throw GitHubException(describe(response))
    }
    return parse(response.body) as? JsonObject ?: throw GitHubException("GitHub 响应格式不对")
  }

  private fun rawCall(method: String, url: String, token: String, payload: String?): RawResponse {
    val builder = Request.Builder()
      .url(url)
      .header("Accept", "application/vnd.github+json")
      .header("X-GitHub-Api-Version", GitHubConfig.API_VERSION)
      .header("User-Agent", "Auralore")
      .header("Authorization", "Bearer $token")
    when (method) {
      "GET" -> builder.get()
      "POST" -> builder.post(payload.orEmpty().toRequestBody(JSON_MEDIA))
      "PUT" -> builder.put(payload.orEmpty().toRequestBody(JSON_MEDIA))
      "DELETE" -> builder.delete(payload.orEmpty().toRequestBody(JSON_MEDIA))
      else -> throw IllegalArgumentException("不支持的请求方法 $method")
    }
    client.newCall(builder.build()).execute().use { response ->
      return RawResponse(response.code, response.body?.string().orEmpty())
    }
  }

  private fun parse(text: String) =
    runCatching { AppJson.parseToJsonElement(text) }.getOrNull()

  private fun describe(response: RawResponse): String {
    val json = parse(response.body) as? JsonObject
    val message = json?.str("message")
    return if (message.isNullOrBlank()) "HTTP ${response.code}" else "HTTP ${response.code}：$message"
  }
}

private fun JsonObject.str(key: String): String? =
  (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? =
  (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

/**
 * 读写云端文件时的重试。
 *
 * 移动网络与家用路由经常在传输大响应体中途断开（`unexpected end of stream`），
 * 读写都是幂等的，重试几次通常就能成功。HTTP 层的业务错误（[GitHubException]）不重试。
 */
private suspend fun <T> retryIo(attempts: Int = 3, block: suspend () -> T): T {
  var last: java.io.IOException? = null
  repeat(attempts) { index ->
    try {
      return block()
    } catch (failure: java.io.IOException) {
      last = failure
      if (index < attempts - 1) {
        kotlinx.coroutines.delay(1200L * (index + 1))
      }
    }
  }
  throw last ?: java.io.IOException("网络请求失败")
}

private fun quote(value: String): String = buildString {
  append('"')
  for (ch in value) {
    when (ch) {
      '"' -> append("\\\"")
      '\\' -> append("\\\\")
      '\n' -> append("\\n")
      '\r' -> append("\\r")
      '\t' -> append("\\t")
      else -> append(ch)
    }
  }
  append('"')
}
