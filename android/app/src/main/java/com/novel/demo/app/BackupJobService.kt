package com.novel.demo.app

import android.app.job.JobParameters
import android.app.job.JobService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 后台定时备份：应用没打开时由系统叫起来跑一次。
 *
 * 逻辑与界面上的自动备份完全一样（同一个 [CloudBackup]）：没登录、开关关着就什么都不做，
 * 内容没变也不会重复上传。失败时让系统稍后重试。
 */
class BackupJobService : JobService() {

  private var scope: CoroutineScope? = null
  private var job: Job? = null

  override fun onStartJob(params: JobParameters?): Boolean {
    val runner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scope = runner
    job = runner.launch {
      val failed = runCatching { CloudBackup(applicationContext).autoBackup() }
        .onFailure { android.util.Log.w(TAG, "后台自动备份失败", it) }
        .isFailure
      // 失败时让系统按退避策略再排一次
      jobFinished(params, failed)
      runner.cancel()
    }
    return true
  }

  override fun onStopJob(params: JobParameters?): Boolean {
    job?.cancel()
    scope?.cancel()
    scope = null
    job = null
    // 还没跑完就被系统收回：请求重排
    return true
  }

  private companion object {
    const val TAG = "AuraloreBackup"
  }
}
