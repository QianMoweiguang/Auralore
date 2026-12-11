package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.AccountViewModel
import com.novel.demo.app.CloudOverview
import com.novel.demo.app.libraryItemsOf
import com.novel.demo.data.CloudItemRef
import com.novel.demo.data.CloudVersionMeta

/**
 * 云端数据管理：看得见云端有什么，能恢复到任意一版，也能删掉不想留的。
 *
 * 主视图按名字分四区：项目、素材库、插件、背景图——用户认的是名字，
 * 不是「哪一天的那一版」。版本历史单独一区放在最后，旧版本一直留着。
 *
 * 每一区各自分页：版本历史能攒到一百多版，一次全列出来根本翻不到底。
 */
@Composable
internal fun CloudManageScreen(
  account: AccountViewModel,
  onClose: () -> Unit,
  /**
   * 本机各个项目里的人名 / 插件名 / 道具名 / 环境名（按项目 id 记）。
   *
   * 云端索引里的名字要等下一次有改动的备份才写全，
   * 本机这份一直都在：搜「林岚」时两边合起来才找得全。
   */
  localNames: Map<String, List<String>> = emptyMap(),
) {
  val s = LocalStrings.current
  val overview = account.cloudOverview
  var pendingDelete by remember { mutableStateOf<DeleteTarget?>(null) }
  var query by remember { mutableStateOf("") }

  LaunchedEffect(Unit) { account.loadCloudOverview() }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = onClose) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s["common.back"])
      }
      Text(text = s["cloud.title"], style = MaterialTheme.typography.titleMedium)
    }

    // 搜索框常驻顶部：项目 / 素材 / 插件 / 背景图按名字找，版本历史按时间找
    SearchBarField(
      value = query,
      placeholder = s["cloud.search"],
      onValueChange = { query = it },
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )

    if (account.cloudBusy) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(s["cloud.busy"], style = MaterialTheme.typography.bodyMedium)
      }
    }

    account.cloudMessage?.let { message ->
      Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      )
    }

    if (overview == null || overview.empty) {
      Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(s["cloud.empty"], style = MaterialTheme.typography.bodyMedium)
      }
      Spacer(Modifier.height(8.dp))
      return@Column
    }

    // 各区按查询词过滤：条目按名字，版本按时间
    val projects = overview.projects.filter {
      matchesCloudItem(it, query, localNames[it.id].orEmpty())
    }
    // 素材区只摆不是插件的那些：插件有自己的分区，同一条不该在两处各列一遍
    val libraryItems = libraryItemsOf(overview).filter { matchesCloudItem(it, query) }
    val plugins = overview.plugins.filter { matchesCloudItem(it, query) }
    val backgrounds = overview.backgrounds.filter { matchesCloudItem(it, query) }
    val versions = overview.versions.filter { matchesCloudVersion(it, query) }

    if (projects.isEmpty() && libraryItems.isEmpty() && plugins.isEmpty() &&
      backgrounds.isEmpty() && versions.isEmpty()
    ) {
      Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(s["cloud.search.empty"], style = MaterialTheme.typography.bodyMedium)
      }
      Spacer(Modifier.height(8.dp))
      return@Column
    }

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item {
        Column {
          Text(
            text = cloudSummaryOf(s["cloud.summary"], overview),
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            text = s["cloud.hint"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { account.restoreCloudVersion(overview.currentVersion) }, enabled = !account.cloudBusy) {
              Text(s["cloud.restore.latest"], maxLines = 1)
            }
            OutlinedButton(onClick = { account.loadCloudOverview() }, enabled = !account.cloudBusy) {
              Text(s["cloud.refresh"], maxLines = 1)
            }
          }
        }
      }

      // 按名字分区：项目 / 素材库 / 插件 / 背景图
      if (projects.isNotEmpty()) {
        item { SectionTitle(s["cloud.projects"], projects.size) }
        item {
          PagedSection(projects) { item ->
            ItemRow(
              item = item,
              busy = account.cloudBusy,
              matchHint = matchedCloudNames(item, query, localNames[item.id].orEmpty()),
              onDelete = { pendingDelete = DeleteTarget.Item(item) },
            )
          }
        }
      }

      if (libraryItems.isNotEmpty()) {
        item { SectionTitle(s["cloud.library"], libraryItems.size) }
        item {
          PagedSection(libraryItems) { item ->
            ItemRow(
              item = item,
              busy = account.cloudBusy,
              onDelete = { pendingDelete = DeleteTarget.Item(item) },
            )
          }
        }
      }

      if (plugins.isNotEmpty()) {
        item { SectionTitle(s["cloud.plugins"], plugins.size) }
        item {
          PagedSection(plugins) { item ->
            ItemRow(
              item = item,
              busy = account.cloudBusy,
              onDelete = { pendingDelete = DeleteTarget.Item(item) },
            )
          }
        }
      }

      if (backgrounds.isNotEmpty()) {
        item { SectionTitle(s["cloud.backgrounds"], backgrounds.size) }
        item {
          PagedSection(backgrounds) { item ->
            ItemRow(
              item = item,
              busy = account.cloudBusy,
              onDelete = { pendingDelete = DeleteTarget.Item(item) },
            )
          }
        }
      }

      // 版本历史：按时间排的老版本，单独一区放在最后
      // 搜的时候一条都没匹配上就别摆这个区了（空查询时照旧摆着）
      if (versions.isNotEmpty() || normalizeQuery(query).isEmpty()) {
        item { SectionTitle(s["cloud.history"], versions.size) }
        item {
          PagedSection(versions) { meta ->
            VersionRow(
              meta = meta,
              isCurrent = meta.id == overview.currentVersion,
              busy = account.cloudBusy,
              onRestore = { account.restoreCloudVersion(meta.id) },
              onDelete = { pendingDelete = DeleteTarget.Version(meta) },
            )
          }
        }
      }

      item { Spacer(Modifier.height(24.dp)) }
    }
  }

  pendingDelete?.let { target ->
    val label = when (target) {
      is DeleteTarget.Version -> s["cloud.delete.version.confirm"].replace("%s", formatTime(target.meta.createdAt))
      is DeleteTarget.Item -> s["cloud.delete.item.confirm"].replace("%s", target.item.name)
    }
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text(s["cloud.delete.title"]) },
      text = { Text(label) },
      confirmButton = {
        TextButton(
          onClick = {
            when (target) {
              is DeleteTarget.Version -> account.deleteCloudVersion(target.meta.id)
              // 插件按名字删：它在各项目里也在素材库里，名字才是它的身份
              is DeleteTarget.Item -> if (target.item.kind == "plugin") {
                account.deleteCloudPlugin(target.item.name)
              } else {
                account.deleteCloudItem(target.item.kind, target.item.id)
              }
            }
            pendingDelete = null
          },
        ) { Text(s["cloud.delete.yes"]) }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text(s["common.cancel"]) }
      },
    )
  }
}

/**
 * 云端摘要那一行：版本、项目、素材、插件、背景图各多少，一共多大。
 *
 * 个人主页与管理页都显示这一行，占位符只在这里换一遍——
 * 两处各写一份，少换一个就会把 %5$d 这种东西直接露在界面上。
 */
internal fun cloudSummaryOf(format: String, overview: CloudOverview): String =
  format
    .replace("%1\$d", overview.versions.size.toString())
    .replace("%2\$d", overview.projects.size.toString())
    // 素材数与下面那一区看到的条数要对得上：
    // 插件有自己的区，不在素材区里摆着，就不该算进素材数
    .replace("%3\$d", libraryItemsOf(overview).size.toString())
    .replace("%4\$d", overview.plugins.size.toString())
    .replace("%5\$d", overview.backgrounds.size.toString())
    .replace("%6\$s", formatBytes(overview.totalBytes))

/** 要删掉的东西：某一版备份，或某一条内容 */
private sealed interface DeleteTarget {
  data class Version(val meta: CloudVersionMeta) : DeleteTarget

  data class Item(val item: CloudItemRef) : DeleteTarget
}

@Composable
private fun SectionTitle(text: String, count: Int) {
  val s = LocalStrings.current
  Text(
    text = s["cloud.section.count"]
      .replace("%1\$s", text)
      .replace("%2\$d", count.toString()),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 6.dp),
  )
}

/** 一页显示几条 */
private const val PAGE_SIZE = 8

/** 总共几页（空列表也算一页） */
internal fun pageCountOf(total: Int, pageSize: Int): Int =
  if (total <= 0 || pageSize <= 0) 1 else (total + pageSize - 1) / pageSize

/** 第 [page] 页该显示哪一段；页码超出范围时夹回最后一页 */
internal fun <T> pageSliceOf(items: List<T>, page: Int, pageSize: Int): List<T> {
  if (items.isEmpty()) {
    return emptyList()
  }
  val pages = pageCountOf(items.size, pageSize)
  val current = page.coerceIn(0, pages - 1)
  val from = current * pageSize
  return items.subList(from, minOf(from + pageSize, items.size))
}

/**
 * 一段分页的列表：一次只显示一页，页脚能翻页。
 *
 * 每段各记各的页码：项目翻到第二页，不会把版本历史那段的页码也带着跑。
 * 删掉几条之后页码可能超出范围，显示时夹一下。
 */
@Composable
private fun <T> PagedSection(
  items: List<T>,
  pageSize: Int = PAGE_SIZE,
  content: @Composable (T) -> Unit,
) {
  if (items.isEmpty()) {
    return
  }
  val s = LocalStrings.current
  // 列表换了（搜索词变了、删了几条）就回到第一页：
  // 否则删完最后一条，页脚还停在第 5 页，看着像空了
  var page by remember(items) { mutableStateOf(0) }
  val pages = pageCountOf(items.size, pageSize)
  val current = page.coerceIn(0, pages - 1)
  val visible = pageSliceOf(items, current, pageSize)
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    visible.forEach { item ->
      content(item)
    }
    if (pages > 1) {
      PagerRow(
        info = s["cloud.page.info"]
          .replace("%1\$d", (current + 1).toString())
          .replace("%2\$d", pages.toString())
          .replace("%3\$d", items.size.toString()),
        canPrev = current > 0,
        canNext = current < pages - 1,
        onPrev = { page = current - 1 },
        onNext = { page = current + 1 },
      )
    }
  }
}

/** 页脚：翻到上一页 / 下一页 */
@Composable
private fun PagerRow(
  info: String,
  canPrev: Boolean,
  canNext: Boolean,
  onPrev: () -> Unit,
  onNext: () -> Unit,
) {
  val s = LocalStrings.current
  PanelCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      TextButton(onClick = onPrev, enabled = canPrev) { Text(s["cloud.page.prev"]) }
      Text(
        text = info,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      TextButton(onClick = onNext, enabled = canNext) { Text(s["cloud.page.next"]) }
    }
  }
}

@Composable
private fun VersionRow(
  meta: CloudVersionMeta,
  isCurrent: Boolean,
  busy: Boolean,
  onRestore: () -> Unit,
  onDelete: () -> Unit,
) {
  val s = LocalStrings.current
  PanelCard {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = formatTime(meta.createdAt) + if (isCurrent) " · ${s["cloud.current"]}" else "",
            style = MaterialTheme.typography.titleSmall,
          )
          Text(
            text = s["cloud.version.meta"]
              .replace("%1\$d", meta.changed.toString())
              .replace("%2\$s", formatBytes(meta.bytes))
              .replace("%3\$d", meta.projects.toString())
              .replace("%4\$d", meta.library.toString()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        TextButton(onClick = onRestore, enabled = !busy) { Text(s["cloud.restore.this"]) }
        TextButton(onClick = onDelete, enabled = !busy) {
          Text(s["common.delete"], color = MaterialTheme.colorScheme.error)
        }
      }
    }
  }
}

@Composable
private fun ItemRow(
  item: CloudItemRef,
  busy: Boolean,
  matchHint: List<String> = emptyList(),
  onDelete: () -> Unit,
) {
  val s = LocalStrings.current
  PanelCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.name.ifBlank { item.id },
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (item.updatedAt > 0) {
          Text(
            text = formatTime(item.updatedAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        // 命中的是项目里的人 / 插件 / 道具 / 环境时，告诉用户是哪一个命中的
        if (matchHint.isNotEmpty()) {
          Text(
            text = s["app.search.match"].replace("%s", matchHint.joinToString("、")),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      TextButton(onClick = onDelete, enabled = !busy) {
        Text(s["common.delete"], color = MaterialTheme.colorScheme.error)
      }
    }
  }
}
