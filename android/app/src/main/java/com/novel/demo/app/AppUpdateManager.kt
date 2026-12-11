package com.novel.demo.app

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.novel.demo.github.GitHubApi
import com.novel.demo.github.GitHubException
import com.novel.demo.github.UpdateManifest
import com.novel.demo.github.UpdatePolicy
import com.novel.demo.github.UpdateSource
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 更新流程现在走到哪一步了 */
sealed interface UpdateState {
  /** 还没查过 */
  data object Idle : UpdateState

  /** 正在问仓库要更新清单 */
  data object Checking : UpdateState

  /** 本机就是最新的 */
  data class UpToDate(val versionName: String) : UpdateState

  /** 有新版本可以装 */
  data class Available(val manifest: UpdateManifest) : UpdateState

  /** 正在下载 */
  data class Downloading(val downloaded: Long, val total: Long) : UpdateState

  /** 下好了，也验过了，等着装 */
  data class Ready(val file: File, val manifest: UpdateManifest) : UpdateState

  /** 出错了；界面上把原因显示出来，用户可以再试一次 */
  data class Failed(val message: String) : UpdateState
}

/**
 * 应用更新：从固定的那个公开仓里查新版本，下载下来交给系统装。
 *
 * 整个过程有四道关：
 * 1. 清单里的版本号要比本机大，否则没有更新；
 * 2. 下载的包要跟清单里写的 sha256 对得上；
 * 3. 包名得是本应用，版本号还得比本机新；
 * 4. 包里的版本号要跟清单里写的一致。
 *
 * 任何一关没过都不装：装错了的应用比不装更麻烦。
 */
class AppUpdateManager(
  private val context: Context,
  private val api: GitHubApi = GitHubApi(),
  private val scope: CoroutineScope,
  /** 私有仓才用得上；公开仓直接就能读 */
  private val tokenProvider: suspend () -> String? = { null },
) {

  var state by mutableStateOf<UpdateState>(UpdateState.Idle)
    private set

  private var job: Job? = null

  /** 本机现在的版本名与版本号 */
  @Suppress("DEPRECATION")
  fun localVersion(): Pair<String, Long> {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return info.versionName.orEmpty() to PackageInfoCompat.getLongVersionCode(info)
  }

  /** 问一下仓库有没有新版本 */
  fun check() {
    if (job?.isActive == true) return
    job = scope.launch {
      state = UpdateState.Checking
      try {
        val manifest = fetchManifest()
        if (manifest == null || !UpdatePolicy.isUsable(manifest)) {
          state = UpdateState.Failed("更新清单写得不完整，发布的人再看一下")
          return@launch
        }
        val (localName, localCode) = localVersion()
        if (!UpdatePolicy.isNewer(manifest.versionCode, localCode)) {
          state = UpdateState.UpToDate(localName)
          return@launch
        }
        state = UpdateState.Available(manifest)
      } catch (failure: Exception) {
        state = UpdateState.Failed(failure.message ?: "检查更新失败")
      }
    }
  }

  /** 把新版本下载下来并验一遍 */
  fun download() {
    val manifest = (state as? UpdateState.Available)?.manifest ?: return
    if (job?.isActive == true) return
    job = scope.launch {
      state = UpdateState.Downloading(0, manifest.size)
      try {
        val target = File(updateDir(), "auralore-${manifest.versionCode}.apk")
        val token = tokenProvider()
        val file = try {
          api.downloadToFile(UpdateSource.apkUrl(manifest.apkPath), target, token) { done, total ->
            reportProgress(done, if (total > 0) total else manifest.size)
          }
        } catch (failure: Exception) {
          // 公开地址读不到，多半是仓库改成了私有的：带着令牌改走接口再试一次
          if (token.isNullOrEmpty()) throw failure
          api.downloadRepoFile(
            token = token,
            owner = UpdateSource.OWNER,
            repo = UpdateSource.REPO,
            path = manifest.apkPath,
            target = target,
          ) { done, total ->
            reportProgress(done, if (total > 0) total else manifest.size)
          }
        }
        verify(file, manifest)
        state = UpdateState.Ready(file, manifest)
      } catch (failure: Exception) {
        state = UpdateState.Failed(failure.message ?: "下载新版本失败")
      }
    }
  }

  /** 放弃这次更新 */
  fun cancel() {
    job?.cancel()
    job = null
    if (state is UpdateState.Downloading || state is UpdateState.Checking) {
      state = UpdateState.Idle
    }
  }

  /** 回到空闲状态（界面上的提示自己清掉） */
  fun reset() {
    if (state !is UpdateState.Ready) {
      state = UpdateState.Idle
    }
  }

  private suspend fun reportProgress(downloaded: Long, total: Long) {
    withContext(Dispatchers.Main) {
      state = UpdateState.Downloading(downloaded, total)
    }
  }

  /** 读更新清单；公开仓读不到就改走接口（仓库是私有的情况） */
  private suspend fun fetchManifest(): UpdateManifest? {
    val text = try {
      // 带一个时间戳：raw 地址会缓存，刚发布完就查时免得吃到旧的那份
      api.readText(UpdateSource.manifestUrl() + "?t=" + System.currentTimeMillis())
    } catch (failure: Exception) {
      val token = tokenProvider()
      if (token.isNullOrEmpty()) {
        throw GitHubException("读不到更新清单（${UpdateSource.MANIFEST_PATH}）：${failure.message}")
      }
      val file = api.readFile(token, UpdateSource.OWNER, UpdateSource.REPO, UpdateSource.MANIFEST_PATH)
        ?: throw GitHubException("仓库里没有更新清单（${UpdateSource.MANIFEST_PATH}）")
      String(file.bytes, Charsets.UTF_8)
    }
    return UpdatePolicy.parseManifest(text)
      ?: throw GitHubException("更新清单格式不对，发布的人再看一下")
  }

  /** 四道关都在这里过：校验值、包名、版本号、清单与包对不对得上 */
  private suspend fun verify(file: File, manifest: UpdateManifest) {
    val actual = withContext(Dispatchers.IO) { UpdatePolicy.sha256Of(file) }
    if (!UpdatePolicy.matchesSha256(manifest.sha256, actual)) {
      file.delete()
      throw GitHubException("安装包校验不通过，下载到的不是发布的那一份")
    }
    @Suppress("DEPRECATION")
    val info = withContext(Dispatchers.IO) {
      context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
    }
    if (info == null) {
      file.delete()
      throw GitHubException("这个安装包读不出来，可能没有下完整")
    }
    if (info.packageName != context.packageName) {
      file.delete()
      throw GitHubException("这个安装包不是本应用（${info.packageName}），不能装")
    }
    val code = PackageInfoCompat.getLongVersionCode(info)
    val (_, localCode) = localVersion()
    if (code <= localCode) {
      file.delete()
      throw GitHubException("这个安装包不比现在的新（包里 $code，本机 $localCode）")
    }
    if (code != manifest.versionCode.toLong()) {
      file.delete()
      throw GitHubException("安装包与更新清单对不上（包里 $code，清单写的是 ${manifest.versionCode}）")
    }
  }

  private fun updateDir(): File = File(context.filesDir, "updates").apply { mkdirs() }
}

/**
 * 把下载好的安装包交给系统安装器。
 *
 * 返回 false 表示系统还没允许本应用安装未知应用——那种情况下要先把用户送去设置页。
 */
fun installApk(context: Context, file: File): Boolean {
  if (!context.packageManager.canRequestPackageInstalls()) {
    return false
  }
  val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
  val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
    setDataAndType(uri, "application/vnd.android.package-archive")
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(intent)
  return true
}

/** 打开"允许安装未知应用"的设置页 */
fun openInstallPermissionSettings(context: Context) {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
  val intent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
    data = android.net.Uri.parse("package:${context.packageName}")
  }
  context.startActivity(intent)
}
