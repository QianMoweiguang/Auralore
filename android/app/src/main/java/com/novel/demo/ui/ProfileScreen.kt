package com.novel.demo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.novel.demo.app.AccountViewModel
import com.novel.demo.app.AuthStage
import com.novel.demo.app.BackupReport
import com.novel.demo.app.BusyKind
import com.novel.demo.app.CloudOverview
import com.novel.demo.app.NovelViewModel
import com.novel.demo.app.Outcome
import com.novel.demo.app.RestoreReport
import com.novel.demo.app.UpdateState
import com.novel.demo.app.installApk
import com.novel.demo.app.openInstallPermissionSettings
import com.novel.demo.github.GitHubConfig
import com.novel.demo.github.UpdatePolicy
import com.novel.demo.github.UpdateSource

/**
 * 个人主页：GitHub 登录状态、账号资料、备份与恢复。
 *
 * 登录是可选的——不登录时应用照常可用，登录只是多一份存在 GitHub 私有仓库里的备份。
 */
@Composable
fun ProfileScreen(
  vm: NovelViewModel,
  account: AccountViewModel,
  onRestored: () -> Unit,
  onOpenLibrary: () -> Unit = {},
  onOpenAuthPage: () -> Unit = {},
  onOpenCloudManage: () -> Unit = {},
) {
  val s = LocalStrings.current
  val context = LocalContext.current
  val user = account.user
  val stage = account.authStage

  // 云端索引读一遍，个人主页上的「云端数据」卡片才能显示版本数
  LaunchedEffect(user?.login) {
    if (user != null) {
      account.loadCloudOverview()
    }
  }

  // 备份或恢复之后重新读一遍：卡片上的版本数要跟着变
  LaunchedEffect(account.outcome) {
    if (account.outcome != null && user != null) {
      account.loadCloudOverview()
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(52.dp)
        .padding(start = 16.dp, end = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = s["profile.title"],
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (user == null) {
        SignedOutCard(
          waiting = stage as? AuthStage.Waiting,
          finishing = stage is AuthStage.Finishing,
          error = account.error,
          onLogin = account::startLogin,
          onCancel = account::cancelLogin,
          onCopy = { code ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Auralore", code))
            vm.showNotice(s["profile.copied"])
          },
          onOpen = { uri -> openInBrowser(context, uri) },
          onOpenInApp = onOpenAuthPage,
        )
      } else {
        SignedInCard(
          login = user.login,
          name = user.name.orEmpty(),
          avatarUrl = user.avatarUrl,
          profileUrl = user.htmlUrl,
          lastBackupAt = account.lastBackupAt,
          busyKind = account.busyKind,
          outcome = account.outcome,
          error = account.error,
          autoBackupEnabled = account.autoBackupEnabled,
          autoBackupError = account.autoBackupError,
          onAutoBackupChange = { enabled -> account.setAutoBackupEnabled(enabled) },
          onBackup = { account.backupNow() },
          onRestore = { account.restoreFromCloud { onRestored() } },
          onLogout = { account.logout() },
          onOpen = { uri -> openInBrowser(context, uri) },
        )
      }

      LibraryEntryCard(count = vm.library.size, onOpen = onOpenLibrary)

      if (user != null) {
        CloudEntryCard(
          overview = account.cloudOverview,
          onOpen = onOpenCloudManage,
        )
      }

      StatsCard(vm)

      UpdateCard(account = account, vm = vm)

      Spacer(Modifier.height(24.dp))
    }
  }
}

@Composable
private fun SignedOutCard(
  waiting: AuthStage.Waiting?,
  finishing: Boolean,
  error: String?,
  onLogin: () -> Unit,
  onCancel: () -> Unit,
  onCopy: (String) -> Unit,
  onOpen: (String) -> Unit,
  onOpenInApp: () -> Unit = {},
) {
  val s = LocalStrings.current
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.AccountCircle,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
          text = s["profile.signedOut"],
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Text(
        text = s["profile.subtitle"],
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      when {
        waiting != null -> {
          Spacer(Modifier.height(4.dp))
          Text(
            text = s["profile.code.hint"],
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text = waiting.userCode,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 4.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(MaterialTheme.colorScheme.surface)
              .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
              .padding(vertical = 16.dp),
          )
          Text(
            text = s["profile.code.remain"].replace("%d", waiting.remainingSeconds.toString()),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
              onClick = onOpenInApp,
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(s["profile.openInApp"], maxLines = 1)
            }
            OutlinedButton(onClick = { onCopy(waiting.userCode) }, modifier = Modifier.weight(1f)) {
              Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(s["profile.copy"], maxLines = 1)
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(onClick = { onOpen(waiting.verificationUri) }) { Text(s["profile.openBrowser"]) }
            TextButton(onClick = onCancel) { Text(s["profile.cancel"]) }
          }
        }

        finishing -> {
          Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(s["profile.finishing"], style = MaterialTheme.typography.bodyMedium)
          }
        }

        else -> {
          Button(onClick = onLogin, modifier = Modifier.fillMaxWidth()) {
            Text(s["profile.login"])
          }
        }
      }

      error?.let { message ->
        Text(
          text = message,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}

@Composable
private fun SignedInCard(
  login: String,
  name: String,
  avatarUrl: String?,
  profileUrl: String?,
  lastBackupAt: Long,
  busyKind: BusyKind?,
  outcome: Outcome?,
  error: String?,
  autoBackupEnabled: Boolean,
  autoBackupError: String?,
  onAutoBackupChange: (Boolean) -> Unit,
  onBackup: () -> Unit,
  onRestore: () -> Unit,
  onLogout: () -> Unit,
  onOpen: (String) -> Unit,
) {
  val s = LocalStrings.current
  val busy = busyKind != null
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(
          model = avatarUrl,
          contentDescription = null,
          modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = name.ifEmpty { login },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "@$login",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (!profileUrl.isNullOrEmpty()) {
          IconButton(onClick = { onOpen(profileUrl) }) {
            Icon(Icons.Default.OpenInNew, contentDescription = s["profile.openProfile"])
          }
        }
      }

      Text(
        text = s["profile.repo"].replace("%s", "${login}/${GitHubConfig.DATA_REPO}"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = if (lastBackupAt > 0) {
          s["profile.lastBackup"].replace("%s", formatTime(lastBackupAt))
        } else {
          s["profile.neverBackup"]
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (busyKind != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(10.dp))
          Text(
            text = if (busyKind == BusyKind.BACKUP) s["profile.busy.backup"] else s["profile.busy.restore"],
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }

      // 结果与错误持续显示，直到下一次操作开始
      outcome?.let { value ->
        Text(
          text = when (value) {
            is Outcome.BackupDone -> describeBackup(s, value.report)
            is Outcome.Restored -> describeRestore(s, value.report)
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      error?.let { message ->
        Text(
          text = message,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }

      // 自动备份开关：关掉之后不再上传，后台定时任务也一并撤掉
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(s["profile.autoBackup"], style = MaterialTheme.typography.bodyLarge)
          Text(
            text = s["profile.autoBackup.hint"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
          checked = autoBackupEnabled,
          onCheckedChange = onAutoBackupChange,
          enabled = !busy,
        )
      }
      autoBackupError?.let { message ->
        Text(
          text = s["profile.autoBackup.failed"].replace("%s", message),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }

      Button(
        onClick = onBackup,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(s["profile.backup"])
      }
      OutlinedButton(
        onClick = onRestore,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(s["profile.restore"])
      }
      TextButton(onClick = onLogout, enabled = !busy, modifier = Modifier.align(Alignment.End)) {
        Icon(Icons.Outlined.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(s["profile.logout"])
      }
    }
  }
}

/**
 * 应用更新：去固定的公开仓里查新版本，下载下来交给系统安装器。
 *
 * 登录不是必须的：更新源是公开仓，谁都能下。
 */
@Composable
private fun UpdateCard(
  account: AccountViewModel,
  vm: NovelViewModel,
) {
  val s = LocalStrings.current
  val context = LocalContext.current
  val state = account.updateState
  val (versionName, versionCode) = account.updates.localVersion()
  val busy = state is UpdateState.Checking || state is UpdateState.Downloading

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.SystemUpdateAlt,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
          text = s["update.title"],
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.weight(1f))
        Text(
          text = s["update.current"]
            .replace("%1\$s", versionName.ifBlank { "-" })
            .replace("%2\$d", versionCode.toString()),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Text(
        text = s["update.source"].replace("%s", UpdateSource.repoUrl()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      when (state) {
        is UpdateState.Idle -> Unit

        is UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(8.dp))
          Text(s["update.checking"], style = MaterialTheme.typography.bodyMedium)
        }

        is UpdateState.UpToDate -> Text(
          text = s["update.latest"].replace("%s", state.versionName.ifBlank { "-" }),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.primary,
        )

        is UpdateState.Available -> {
          val size = UpdatePolicy.formatSize(state.manifest.size).ifBlank { s["update.unknownSize"] }
          Text(
            text = s["update.available"]
              .replace("%1\$s", state.manifest.versionName.ifBlank { state.manifest.versionCode.toString() })
              .replace("%2\$s", size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          val notes = state.manifest.notes.trim()
          if (notes.isNotEmpty()) {
            Text(
              text = s["update.notes"] + "\n" + notes,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        is UpdateState.Downloading -> {
          if (state.total > 0) {
            LinearProgressIndicator(
              progress = { UpdatePolicy.percent(state.downloaded, state.total) / 100f },
              modifier = Modifier.fillMaxWidth(),
            )
          } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
          Text(
            text = s["update.downloading"]
              .replace("%1\$s", UpdatePolicy.formatSize(state.downloaded).ifBlank { "0 B" })
              .replace("%2\$s", UpdatePolicy.formatSize(state.total).ifBlank { s["update.unknownSize"] }),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        is UpdateState.Ready -> Text(
          text = s["update.ready"],
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.primary,
        )

        is UpdateState.Failed -> Text(
          text = s["update.failed"] + "：" + state.message,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = { account.checkForUpdate() },
          enabled = !busy,
        ) {
          Text(s["update.check"])
        }

        when (state) {
          is UpdateState.Available -> Button(onClick = { account.downloadUpdate() }) {
            Text(s["update.download"])
          }

          is UpdateState.Ready -> Button(
            onClick = {
              // 系统还没允许本应用装未知应用：先把用户送去设置页，回来再点一次
              if (!installApk(context, state.file)) {
                openInstallPermissionSettings(context)
                vm.showNotice(s["update.needPermission"])
              }
            },
          ) {
            Text(s["update.install"])
          }

          is UpdateState.Downloading -> TextButton(onClick = { account.cancelUpdate() }) {
            Text(s["update.cancel"])
          }

          else -> Unit
        }
      }
    }
  }
}

@Composable
private fun StatsCard(vm: NovelViewModel) {
  val s = LocalStrings.current
  val projects = vm.projects
  val words = projects.sumOf { it.words }
  val tokens = projects.sumOf { it.tokens }
  val rounds = projects.sumOf { it.rounds }
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(
        text = s["profile.stats"],
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(modifier = Modifier.fillMaxWidth()) {
        StatCell(s["profile.stat.projects"], projects.size.toString(), Modifier.weight(1f))
        StatCell(s["profile.stat.rounds"], rounds.toString(), Modifier.weight(1f))
        StatCell(s["profile.stat.words"], formatCount(words), Modifier.weight(1f))
        StatCell(s["profile.stat.tokens"], formatCount(tokens), Modifier.weight(1f))
      }
    }
  }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = value,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
    )
  }
}

/** 大数字压缩成 1.2k / 3.4M 这种短写法 */
internal fun formatCount(value: Int): String = when {
  value >= 1_000_000 -> String.format(java.util.Locale.getDefault(), "%.1fM", value / 1_000_000.0)
  value >= 10_000 -> String.format(java.util.Locale.getDefault(), "%.1fk", value / 1_000.0)
  else -> value.toString()
}

/** 个人中心里的素材库入口 */
@Composable
private fun LibraryEntryCard(count: Int, onOpen: () -> Unit) {
  val s = LocalStrings.current
  PanelCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = if (count > 0) "${s["library.entry.title"]} · $count" else s["library.entry.title"],
          style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = s["library.entry.body"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.width(8.dp))
      TextButton(onClick = onOpen) { Text(s["library.entry.open"]) }
    }
  }
}

/** 个人主页里的云端数据入口：版本数、条目数都在这儿 */
@Composable
private fun CloudEntryCard(overview: CloudOverview?, onOpen: () -> Unit) {
  val s = LocalStrings.current
  PanelCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Text(text = s["cloud.entry"], style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
          text = if (overview == null || overview.empty) {
            s["cloud.empty"]
          } else {
            // 占位符统一在 cloudSummaryOf 里换：两处各写一份容易漏，
            // 漏了就直接把 %5$d 露在界面上
            cloudSummaryOf(s["cloud.summary"], overview)
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.width(8.dp))
      TextButton(onClick = onOpen) { Text(s["cloud.entry"]) }
    }
  }
}

/** 字节数说成人话 */
internal fun formatBytes(value: Long): String = when {
  value >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.getDefault(), "%.1f GB", value / 1024.0 / 1024 / 1024)
  value >= 1024L * 1024 -> String.format(java.util.Locale.getDefault(), "%.1f MB", value / 1024.0 / 1024)
  value >= 1024L -> String.format(java.util.Locale.getDefault(), "%.0f KB", value / 1024.0)
  else -> "$value B"
}

/** 一次备份都带走了什么 */
private fun describeBackup(s: Strings, report: BackupReport): String {
  // 内容没变：这次没有新版本，云端还停在那儿
  if (!report.uploaded && report.versions > 0) {
    return s["profile.backup.same"].replace("%1\$d", report.versions.toString())
  }
  val base = s["profile.backup.done"]
    .replace("%1\$d", report.projects.toString())
    .replace("%2\$d", report.libraryItems.toString())
    .replace("%3\$d", report.backgrounds.toString())
  if (report.versions <= 0) {
    return base
  }
  return base + " · " + s["profile.backup.version"]
    .replace("%1\$d", report.versions.toString())
    .replace("%2\$d", report.changed.toString())
}

/** 一次恢复都动了什么：一行一类，本机原有的内容一条都没删 */
private fun describeRestore(s: Strings, report: RestoreReport): String {
  if (report.fromLegacy) {
    return s["profile.restore.legacy"]
  }
  val lines = mutableListOf(
    s["profile.restore.done"],
    s["profile.restore.projects"]
      .replace("%1\$d", report.added.toString())
      .replace("%2\$d", report.updated.toString())
      .replace("%3\$d", report.skipped.toString()),
    s["profile.restore.library"]
      .replace("%1\$d", report.libraryAdded.toString())
      .replace("%2\$d", report.libraryUpdated.toString())
      .replace("%3\$d", report.librarySkipped.toString()),
    s["profile.restore.backgrounds"]
      .replace("%1\$d", report.backgrounds.toString())
      .replace("%2\$d", report.backgroundsKept.toString()),
    if (report.settingsApplied) s["profile.restore.settings"] else s["profile.restore.settings.none"],
  )
  return lines.joinToString("\n")
}

private fun openInBrowser(context: Context, url: String) {
  runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
  }
}

/** 供 [ProfileScreen] 之外复用的空内边距常量 */
internal val ProfileContentPadding = PaddingValues(20.dp)
