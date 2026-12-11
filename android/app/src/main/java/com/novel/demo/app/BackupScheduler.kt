package com.novel.demo.app

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

/**
 * 后台定时备份的调度。
 *
 * 应用打开着的时候由界面在启动、回到前台、离开前台时各触发一次；
 * 应用关掉之后靠系统托管的定时任务兜底，网络不通时系统会自己顺延。
 */
object BackupScheduler {

  private const val JOB_ID = 0x4155

  /** 多久跑一次：改完东西关掉应用，最迟这么久之后会补上备份 */
  private const val INTERVAL_MS = 30 * 60 * 1000L

  fun schedule(context: Context) {
    val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
    val info = JobInfo.Builder(JOB_ID, ComponentName(context, BackupJobService::class.java))
      // 只要能联网就跑：备份包不大，不必等 Wi-Fi
      .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
      .setPeriodic(INTERVAL_MS)
      // 重启之后仍然有效；需要 RECEIVE_BOOT_COMPLETED 权限，没有权限时系统会拒绝，这里不当成错误
      .setPersisted(true)
      .build()
    runCatching {
      val result = scheduler.schedule(info)
      if (result != JobScheduler.RESULT_SUCCESS) {
        android.util.Log.w("AuraloreBackup", "定时备份没登记上（result=$result）")
      }
    }.onFailure { android.util.Log.w("AuraloreBackup", "无法登记定时备份", it) }
  }

  fun cancel(context: Context) {
    runCatching { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }
  }
}
