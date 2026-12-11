package com.novel.demo.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novel.demo.data.AccountStore
import com.novel.demo.github.DeviceCode
import com.novel.demo.github.GitHubApi
import com.novel.demo.github.GitHubConfig
import com.novel.demo.github.PollResult
import com.novel.demo.github.TokenGrant
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 设备码登录的进度 */
sealed interface AuthStage {
  /** 没有在进行登录 */
  data object Idle : AuthStage

  /** 已经拿到用户码，等用户在网页上确认 */
  data class Waiting(
    val userCode: String,
    val verificationUri: String,
    val remainingSeconds: Int,
  ) : AuthStage

  /** 用户已确认，正在读取资料并准备备份仓库 */
  data object Finishing : AuthStage
}

/** 备份或恢复正在进行哪一种操作 */
enum class BusyKind { BACKUP, RESTORE }

/** 一次备份或恢复成功后的结果，界面持续展示直到下一次操作 */
sealed interface Outcome {
  data class BackupDone(val report: BackupReport) : Outcome

  data class Restored(val report: RestoreReport) : Outcome
}

/**
 * 账号与云端备份。
 *
 * 登录完全可选：不登录时应用的全部功能照常可用，登录只是多一份存在 GitHub 私有仓库里的备份。
 * 令牌存在 [AccountStore]，每次调用前自动续期。打包、上传、恢复的逻辑都在 [CloudBackup] 里，
 * 界面与后台定时任务共用同一套。
 */
class AccountViewModel(application: Application) : AndroidViewModel(application) {

  private val store = AccountStore(application)
  private val api = GitHubApi()
  private val cloud = CloudBackup(application, store, api)

  /**
   * 应用更新：从固定的那个公开仓里查新版本。
   *
   * 公开仓不用登录；哪天仓库改成私有的，就用用户自己的令牌兜底。
   */
  val updates: AppUpdateManager by lazy {
    AppUpdateManager(application, api, viewModelScope) { store.accessToken }
  }

  val user get() = store.user
  val loggedIn get() = store.loggedIn
  val lastBackupAt get() = store.lastBackupAt
  val autoBackupEnabled get() = store.autoBackupEnabled

  var authStage by mutableStateOf<AuthStage>(AuthStage.Idle)
    private set

  /** 正在进行的备份或恢复；null 表示空闲 */
  var busyKind by mutableStateOf<BusyKind?>(null)
    private set

  /** 备份或恢复正在进行（供按钮禁用用） */
  val busy: Boolean get() = busyKind != null

  /** 登录/备份/恢复失败的原因；界面持续展示，下一次操作时清空 */
  var error by mutableStateOf<String?>(null)
    private set

  /** 自动备份失败的原因；只在个人主页上显示，不打断正在写的东西 */
  var autoBackupError by mutableStateOf<String?>(null)
    private set

  /** 最近一次成功的备份或恢复结果；界面持续展示，下一次操作时清空 */
  var outcome by mutableStateOf<Outcome?>(null)
    private set

  /** 云端现在的样子（版本、条目、大小）；云端数据管理那一页用 */
  var cloudOverview by mutableStateOf<CloudOverview?>(null)
    private set

  /** 云端数据管理正在进行（读索引、删版本、删条目） */
  var cloudBusy by mutableStateOf(false)
    private set

  /** 云端数据管理的结果提示 */
  var cloudMessage by mutableStateOf<String?>(null)
    private set

  private var loginJob: Job? = null
  private var autoJob: Job? = null

  /** 正在读云端索引的任务：读的过程中再点刷新，就等它读完再读一次 */
  private var overviewJob: Job? = null

  /**
   * 备份前先把还在排队的落盘写完。
   *
   * 项目与素材库的保存是排队执行的，界面把这个钩子接到项目仓库上，
   * 备份包读到的才是最新的一版，而不是几秒前的那版。
   */
  var flushBeforeBackup: (suspend () -> Unit)? = null

  fun clearError() {
    error = null
  }

  // ---------- 登录 ----------

  /** 发起设备码登录：拿到用户码后开始轮询，直到用户确认、取消或超时 */
  fun startLogin() {
    if (loginJob?.isActive == true) {
      return
    }
    error = null
    loginJob = viewModelScope.launch {
      val device = try {
        api.requestDeviceCode()
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "申请设备码失败", failure)
        error = failure.message ?: "无法连接 GitHub"
        authStage = AuthStage.Idle
        return@launch
      }
      pollUntilGranted(device)
    }
  }

  private suspend fun pollUntilGranted(device: DeviceCode) {
    var interval = device.interval.coerceAtLeast(5)
    var waited = 0
    while (waited < device.expiresIn) {
      authStage = AuthStage.Waiting(device.userCode, device.verificationUri, device.expiresIn - waited)
      delay(interval * 1000L)
      waited += interval
      when (val result = runCatching { api.pollAccessToken(device.deviceCode) }.getOrNull()) {
        null -> Unit // 网络抖动，下一轮再试
        is PollResult.Pending -> Unit
        is PollResult.SlowDown -> interval += 5
        is PollResult.Failed -> {
          error = describePollFailure(result.error, result.description)
          authStage = AuthStage.Idle
          return
        }
        is PollResult.Granted -> {
          authStage = AuthStage.Finishing
          if (!finishLogin(result.grant)) {
            authStage = AuthStage.Idle
          }
          return
        }
      }
    }
    error = "登录超时，请重新发起登录"
    authStage = AuthStage.Idle
  }

  private suspend fun finishLogin(grant: TokenGrant): Boolean = try {
    // 先把令牌落盘：后面建仓库失败时也不必让用户重新授权
    store.saveGrant(grant)
    val profile = api.currentUser(grant.accessToken)
    store.saveUser(profile)
    api.ensureRepo(grant.accessToken, profile.login, GitHubConfig.DATA_REPO)
    store.markRepoReady()
    // 登录成功就把后台定时备份排上；用户之后可以在个人主页上关掉
    if (store.autoBackupEnabled) {
      BackupScheduler.schedule(getApplication())
    }
    authStage = AuthStage.Idle
    true
  } catch (failure: Exception) {
    error = failure.message ?: "读取账号资料失败"
    false
  }

  private fun describePollFailure(code: String, description: String?): String = when (code) {
    "access_denied" -> "你取消了授权"
    "expired_token" -> "登录码已过期，请重新发起登录"
    "incorrect_device_code" -> "登录码无效，请重新发起登录"
    else -> description ?: "登录失败（$code）"
  }

  /** 取消正在进行的登录 */
  fun cancelLogin() {
    loginJob?.cancel()
    loginJob = null
    authStage = AuthStage.Idle
  }

  fun logout() {
    cancelLogin()
    store.clear()
    error = null
    outcome = null
    autoBackupError = null
    BackupScheduler.cancel(getApplication())
  }

  // ---------- 备份与恢复 ----------

  /** 立刻把本机的全部内容备份一次（项目、插件、素材库、设置、背景图） */
  fun backupNow(onDone: (BackupReport) -> Unit = {}) {
    if (busy) return
    busyKind = BusyKind.BACKUP
    error = null
    outcome = null
    viewModelScope.launch {
      try {
        flushBeforeBackup?.invoke()
        val report = cloud.backup(force = true)
        outcome = Outcome.BackupDone(report)
        autoBackupError = null
        onDone(report)
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "备份失败", failure)
        error = failure.message ?: "备份失败"
      } finally {
        busyKind = null
      }
    }
  }

  /**
   * 自动备份：内容没变就不上传，失败也不打断用户，只把原因留在个人主页上。
   *
   * 应用启动、回到前台、离开前台与后台定时任务都会叫它一次。
   */
  fun autoBackupNow() {
    if (busy || autoJob?.isActive == true || !store.loggedIn || !store.autoBackupEnabled) {
      return
    }
    autoJob = viewModelScope.launch {
      try {
        flushBeforeBackup?.invoke()
        val report = cloud.autoBackup() ?: return@launch
        autoBackupError = null
        if (report.uploaded) {
          android.util.Log.i(TAG, "自动备份完成：${report.projects} 个项目 / ${report.bytes} 字节")
        }
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "自动备份失败", failure)
        // 排队期间用户可能已经退出登录或关掉了开关：那就不要把旧错误再摆到界面上
        if (store.loggedIn && store.autoBackupEnabled) {
          autoBackupError = failure.message ?: "自动备份失败"
        }
      }
    }
  }

  /** 打开或关闭自动备份；关掉时顺手撤掉后台定时任务 */
  fun setAutoBackupEnabled(value: Boolean) {
    store.updateAutoBackupEnabled(value)
    if (value) {
      BackupScheduler.schedule(getApplication())
      autoBackupNow()
    } else {
      BackupScheduler.cancel(getApplication())
      autoBackupError = null
    }
  }

  /**
   * 从云端把备份合并回本机。
   *
   * 合并规则：云端有、本机没有的加进来；两边都有的取更新时间较新的那份；
   * 本机比云端新的保持不动。任何情况下都不会删掉本机已有的内容。
   */
  fun restoreFromCloud(onDone: (RestoreReport) -> Unit) {
    if (busy) return
    busyKind = BusyKind.RESTORE
    error = null
    outcome = null
    viewModelScope.launch {
      try {
        // 本机还有没落盘的改动时先写完：恢复要把云端内容合并进本机，
        // 拿到的必须是最新的一版，否则刚写的改动会被「较旧的云端版本」盖掉
        flushBeforeBackup?.invoke()
        val report = cloud.restore()
        outcome = Outcome.Restored(report)
        onDone(report)
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "恢复失败", failure)
        error = failure.message ?: "恢复失败"
      } finally {
        busyKind = null
      }
    }
  }

  // ---------- 云端数据管理 ----------

  /** 读一遍云端索引：现在有什么、有哪些版本 */
  fun loadCloudOverview() {
    val previous = overviewJob
    if (previous != null && previous.isActive) {
      // 已经在读了：等它读完再读一次，界面上看到的永远是最新的一份
      overviewJob = viewModelScope.launch {
        previous.join()
        readOverview()
      }
      return
    }
    overviewJob = viewModelScope.launch { readOverview() }
  }

  private suspend fun readOverview() {
    android.util.Log.d(TAG, "读云端索引：开始")
    cloudBusy = true
    cloudMessage = null
    try {
      val result = cloud.loadOverview()
      android.util.Log.d(TAG, "读云端索引：拿到 ${result.versions.size} 版")
      cloudOverview = result
    } catch (failure: Exception) {
      android.util.Log.w(TAG, "读取云端数据失败", failure)
      cloudMessage = failure.message ?: "读取云端数据失败"
    } finally {
      cloudBusy = false
    }
  }

  /** 恢复到云端的某一版 */
  fun restoreCloudVersion(versionId: String) {
    if (busy || cloudBusy) return
    cloudBusy = true
    error = null
    viewModelScope.launch {
      try {
        val report = cloud.restoreVersion(versionId)
        outcome = Outcome.Restored(report)
        cloudMessage = "已恢复到这一版"
        cloudOverview = cloud.loadOverview()
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "恢复某一版失败", failure)
        cloudMessage = failure.message ?: "恢复失败"
      } finally {
        cloudBusy = false
      }
    }
  }

  /** 删掉云端的某一版备份 */
  fun deleteCloudVersion(versionId: String) {
    if (cloudBusy) return
    cloudBusy = true
    cloudMessage = null
    viewModelScope.launch {
      try {
        cloudOverview = cloud.deleteVersion(versionId)
        cloudMessage = "这一版备份已从云端删掉"
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "删除版本失败", failure)
        cloudMessage = failure.message ?: "删除失败"
      } finally {
        cloudBusy = false
      }
    }
  }

  /** 从云端删掉某一条内容（项目 / 素材 / 背景图） */
  fun deleteCloudItem(kind: String, id: String) {
    if (cloudBusy) return
    cloudBusy = true
    cloudMessage = null
    viewModelScope.launch {
      try {
        cloudOverview = cloud.deleteItem(kind, id)
        cloudMessage = "已从云端删掉"
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "删除云端条目失败", failure)
        cloudMessage = failure.message ?: "删除失败"
      } finally {
        cloudBusy = false
      }
    }
  }

  /** 从云端删掉某个插件（按名字）：它在各项目里，也在素材库里 */
  fun deleteCloudPlugin(name: String) {
    if (cloudBusy) return
    cloudBusy = true
    cloudMessage = null
    viewModelScope.launch {
      try {
        cloudOverview = cloud.deletePlugin(name)
        cloudMessage = "已从云端删掉"
      } catch (failure: Exception) {
        android.util.Log.w(TAG, "删除云端插件失败", failure)
        cloudMessage = failure.message ?: "删除失败"
      } finally {
        cloudBusy = false
      }
    }
  }

  // ---------- 应用更新 ----------

  /** 更新流程现在到哪一步了 */
  val updateState: UpdateState get() = updates.state

  /** 问一下仓库有没有新版本 */
  fun checkForUpdate() = updates.check()

  /** 下载新版本 */
  fun downloadUpdate() = updates.download()

  /** 放弃这次更新 */
  fun cancelUpdate() = updates.cancel()

  private companion object {
    const val TAG = "AuraloreAccount"
  }
}
