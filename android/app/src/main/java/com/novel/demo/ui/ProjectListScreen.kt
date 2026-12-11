package com.novel.demo.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.ProjectSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale as JavaLocale

internal fun formatTime(value: Long): String =
  SimpleDateFormat("yyyy-MM-dd HH:mm", JavaLocale.getDefault()).format(Date(value))

/** 把 #rrggbb 解析成颜色；解析失败时返回 null */
internal fun parseHexColor(value: String?): Color? {
  if (value == null) {
    return null
  }
  val hex = value.removePrefix("#")
  if (hex.length != 6) {
    return null
  }
  val number = hex.toLongOrNull(16) ?: return null
  return Color(0xFF000000 or number)
}

/** 根据背景色明度选择深色或浅色前景字，避免浅色底上出现白字看不清 */
internal fun contrastTextFor(background: Color): Color =
  if (background.luminance() > 0.52f) Color(0xFF0F1115) else Color.White

/**
 * 项目列表首页：顶栏只留应用名与设置入口，搜索收进汇总行，其余导航交给底部两格。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectListScreen(
  vm: NovelViewModel,
  onOpenSettings: () -> Unit,
) {
  val s = LocalStrings.current
  var renameTarget by remember { mutableStateOf<ProjectSummary?>(null) }
  var deleteTarget by remember { mutableStateOf<ProjectSummary?>(null) }
  var query by remember { mutableStateOf("") }
  var searchExpanded by remember { mutableStateOf(false) }

  // 标题、摘要、里面的人物 / 插件 / 道具 / 环境，命中一样算
  val filtered = remember(vm.projects, query) {
    vm.projects.filter { matchesProjectQuery(it, query) }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    WallpaperBackground(vm.settings.homeBackground, modifier = Modifier.fillMaxSize())
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
    ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(52.dp)
        .padding(start = 16.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = s["app.title"],
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = onOpenSettings) {
        Icon(
          imageVector = Icons.Outlined.Settings,
          contentDescription = s["project.settings"],
          modifier = Modifier.size(20.dp),
        )
      }
    }

    Row(
      modifier = Modifier
        .padding(horizontal = 12.dp, vertical = 4.dp)
        .fillMaxWidth()
        .height(42.dp)
        .shadow(2.dp, RoundedCornerShape(100))
        .clip(RoundedCornerShape(100))
        .background(MaterialTheme.colorScheme.primary)
        .clickable { vm.createProject() },
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = Icons.Default.Add,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = s["project.new"],
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onPrimary,
        fontWeight = FontWeight.Medium,
      )
    }

    Spacer(Modifier.height(10.dp))

    if (vm.projects.isEmpty()) {
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = s["app.welcome.title"],
          style = MaterialTheme.typography.titleMedium,
          textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = s["app.welcome.body"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    } else {
      val totalWords = vm.projects.sumOf { it.words }
      val totalTokens = vm.projects.sumOf { it.tokens }
      Column(modifier = Modifier.weight(1f)) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, bottom = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = buildString {
              append("${vm.projects.size} ${s["app.unit.projects"]}")
              if (totalWords > 0) {
                append(" · ${formatTokens(totalWords)} ${s["app.unit.words"]}")
              }
              append(" · ${formatTokens(totalTokens)} ${s["app.unit.tokens"]}")
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (vm.projects.size >= 2) {
            Box(
              modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable {
                  searchExpanded = !searchExpanded
                  if (!searchExpanded) query = ""
                },
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                contentDescription = s["app.search"],
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }

        AnimatedVisibility(
          visible = searchExpanded && vm.projects.size >= 2,
          enter = expandVertically() + fadeIn(),
          exit = shrinkVertically() + fadeOut(),
        ) {
          SearchBarField(
            value = query,
            placeholder = s["app.search"],
            onValueChange = { query = it },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
          )
        }

        if (filtered.isEmpty()) {
          EmptyHint(s["app.search.empty"], modifier = Modifier.weight(1f))
        } else {
          LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(filtered, key = { it.id }) { summary ->
              ProjectRow(
                summary = summary,
                matchHint = matchedNames(summary, query),
                onOpen = { vm.openProject(summary.id) },
                onRename = { renameTarget = summary },
                onDuplicate = { vm.duplicateProject(summary.id, s["project.duplicate.suffix"]) },
                onDelete = { deleteTarget = summary },
                modifier = Modifier.animateItem(),
              )
            }
          }
        }
      }
    }
  }
  }

  renameTarget?.let { target ->
    var title by remember(target.id) { mutableStateOf(target.title) }
    AlertDialog(
      onDismissRequest = { renameTarget = null },
      title = { Text(s["project.rename"]) },
      text = {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          singleLine = true,
          label = { Text(s["project.name.hint"]) },
        )
      },
      confirmButton = {
        TextButton(onClick = {
          vm.renameProject(target.id, title.trim())
          renameTarget = null
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { renameTarget = null }) { Text(s["common.cancel"]) }
      },
    )
  }

  deleteTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { deleteTarget = null },
      title = { Text(s["project.delete"]) },
      text = { Text(s["project.delete.confirm"]) },
      confirmButton = {
        TextButton(onClick = {
          vm.removeProject(target.id)
          deleteTarget = null
        }) { Text(s["project.delete.yes"], color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = { deleteTarget = null }) { Text(s["project.delete.no"]) }
      },
    )
  }
}

@Composable
internal fun SearchBarField(
  value: String,
  placeholder: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Default.Search,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(16.dp),
    )
    Spacer(Modifier.width(8.dp))
    Box(modifier = Modifier.weight(1f)) {
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
          if (value.isEmpty()) {
            Text(
              text = placeholder,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
          }
          inner()
        },
      )
    }
    if (value.isNotEmpty()) {
      Icon(
        imageVector = Icons.Default.Close,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
          .size(16.dp)
          .clickable { onValueChange("") },
      )
    }
  }
}

@Composable
private fun ProjectRow(
  summary: ProjectSummary,
  matchHint: List<String> = emptyList(),
  onOpen: () -> Unit,
  onRename: () -> Unit,
  onDuplicate: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  var menuOpen by remember { mutableStateOf(false) }
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
      .background(MaterialTheme.colorScheme.surface)
      .clickable(onClick = onOpen)
      .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = summary.title.ifBlank { s["project.untitled"] },
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (summary.rounds > 0) {
          Spacer(Modifier.width(6.dp))
          Text(
            text = "${summary.rounds} ${s["app.unit.rounds"]}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
              .clip(RoundedCornerShape(100))
              .background(MaterialTheme.colorScheme.primaryContainer)
              .padding(horizontal = 6.dp, vertical = 1.dp),
          )
        }
      }
      if (summary.preview.isNotBlank()) {
        Spacer(Modifier.height(3.dp))
        Text(
          text = summary.preview,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      // 命中的是项目里的人 / 插件 / 道具 / 环境时，告诉用户是哪一个命中的
      if (matchHint.isNotEmpty()) {
        Spacer(Modifier.height(3.dp))
        Text(
          text = s["app.search.match"].replace("%s", matchHint.joinToString("、")),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text = buildString {
          append(formatTime(summary.updatedAt))
          if (summary.words > 0) {
            append(" · ${formatTokens(summary.words)} ${s["app.unit.words"]}")
          }
          append(" · ${formatTokens(summary.tokens)} ${s["app.unit.tokens"]}")
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Box {
      IconButton(onClick = { menuOpen = true }) {
        Icon(
          imageVector = Icons.Default.MoreVert,
          contentDescription = s["project.more"],
          modifier = Modifier.size(18.dp),
        )
      }
      DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
          text = { Text(s["project.rename"]) },
          onClick = {
            menuOpen = false
            onRename()
          },
        )
        DropdownMenuItem(
          text = { Text(s["project.duplicate"]) },
          onClick = {
            menuOpen = false
            onDuplicate()
          },
        )
        DropdownMenuItem(
          text = { Text(s["project.delete"], color = MaterialTheme.colorScheme.error) },
          onClick = {
            menuOpen = false
            onDelete()
          },
        )
      }
    }
  }
}

/** 空状态占位 */
@Composable
internal fun EmptyHint(text: String, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .fillMaxSize()
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

/** 面板里的卡片容器：1dp 细边框 + 12dp 圆角，不抢正文视觉 */
@Composable
internal fun PanelCard(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surface)
      .padding(12.dp)
  ) { content() }
}
