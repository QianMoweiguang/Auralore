package com.novel.demo.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import kotlinx.coroutines.launch

/**
 * 素材库：角色 / 背景 / 环境 / 插件四类可跨项目复用的内容。
 *
 * 复用一律复制副本：把一条内容加进项目，得到的是独立的一份，之后两边互不影响。
 * [pickProjectId] 不为空时是「为这个项目挑素材」的模式，卡片上直接给「加入本项目」。
 */
@Composable
fun LibraryScreen(
  vm: NovelViewModel,
  onBack: () -> Unit,
  pickProjectId: String? = null,
) {
  val s = LocalStrings.current
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var kind by remember { mutableStateOf(LibraryKind.CHARACTER) }
  var editing by remember { mutableStateOf<LibraryItem?>(null) }
  var deleting by remember { mutableStateOf<LibraryItem?>(null) }
  var pickTarget by remember { mutableStateOf<LibraryItem?>(null) }
  // 多选：给项目挑素材时默认开着（一次挑多条才是常态），其它时候由用户自己点开
  var multiSelect by remember { mutableStateOf(pickProjectId != null) }
  var selectedIds by remember { mutableStateOf(emptySet<String>()) }
  // 多选之后一次性复制：先挑项目，再复制
  var batchTarget by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }

  val items = remember(vm.library, kind) { vm.library.filter { it.kind == kind } }
  val visible = remember(items, query) { items.filter { matchesLibraryQuery(it, query) } }
  // 已选中的素材（按素材库里的先后排，复制进去的顺序也就跟着这个顺序）
  val chosen = remember(vm.library, selectedIds) { selectedOf(vm.library, selectedIds) }

  // 筛选条件一变，已选就清空：不然会出现「加进去了但列表里看不见」的错觉
  LaunchedEffect(kind, query) { selectedIds = emptySet() }

  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json")
  ) { uri: Uri? ->
    if (uri == null) {
      return@rememberLauncherForActivityResult
    }
    scope.launch {
      runCatching {
        context.contentResolver.openOutputStream(uri)?.use { stream ->
          stream.write(vm.exportLibrary().toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("无法写入所选文件")
      }
        .onSuccess { vm.showNotice(s["library.export.done"]) }
        .onFailure { error -> vm.showNotice(s["library.export.failed"] + (error.message ?: error.toString())) }
    }
  }

  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri == null) {
      return@rememberLauncherForActivityResult
    }
    scope.launch {
      val picked = readPickedFile(context, uri)
      if (picked.text == null) {
        vm.showNotice(
          "读不到「${picked.name}」的内容" + (picked.error?.let { "：$it" }.orEmpty()) +
            "；换个文件管理器再选一次，或先把文件存到手机本地",
        )
        return@launch
      }
      runCatching { vm.importLibrary(picked.text) }
        .onSuccess { count -> vm.showNotice(s["library.import.done"].replace("%d", count.toString())) }
        .onFailure { error -> vm.showNotice(s["library.import.failed"] + (error.message ?: error.toString())) }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(52.dp)
        .padding(start = 4.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s["common.back"], modifier = Modifier.size(20.dp))
      }
      Text(
        text = s["library.title"],
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .weight(1f)
          .padding(start = 4.dp),
      )
      IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
        Icon(Icons.Outlined.FileUpload, contentDescription = s["library.import"], modifier = Modifier.size(20.dp))
      }
      IconButton(onClick = { exportLauncher.launch("auralore-library.json") }) {
        Icon(Icons.Outlined.FileDownload, contentDescription = s["library.export"], modifier = Modifier.size(20.dp))
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      LibraryKind.entries.forEach { entry ->
        val count = vm.library.count { it.kind == entry }
        ModuleChip(
          label = "${s[kindLabelKey(entry)]} $count",
          checked = entry == kind,
          onClick = {
            kind = entry
            selectedIds = emptySet()
          },
        )
      }
      ModuleChip(
        label = s["library.multi"],
        checked = multiSelect,
        onClick = {
          multiSelect = !multiSelect
          selectedIds = emptySet()
        },
      )
    }

    // 搜索：名字与摘要都能找
    SearchBarField(
      value = query,
      placeholder = s["library.search"],
      onValueChange = { query = it },
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    )

    if (visible.isEmpty()) {
      EmptyHint(if (items.isEmpty()) s["library.empty"] else s["library.search.empty"])
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items(visible, key = { it.id }) { item ->
          LibraryRow(
            item = item,
            picking = pickProjectId != null,
            multiSelect = multiSelect,
            checked = item.id in selectedIds,
            onOpen = { editing = item },
            onPick = {
              val projectId = pickProjectId ?: return@LibraryRow
              vm.copyLibraryItemToProject(item.id, projectId)
              onBack()
            },
            onToggle = { selectedIds = toggleSelected(selectedIds, item.id) },
            onCopyToProject = { pickTarget = item },
            onDelete = { deleting = item },
          )
        }
      }
    }

    // 多选时压在列表底下的一条：已选几条 + 清空 + 确认
    if (multiSelect && chosen.isNotEmpty()) {
      SelectionBar(
        count = chosen.size,
        confirmLabel = if (pickProjectId != null) s["library.multi.pick"] else s["library.multi.copy"],
        onClear = { selectedIds = emptySet() },
        onConfirm = {
          val projectId = pickProjectId
          if (projectId != null) {
            vm.copyLibraryItemsToProject(chosen.map { it.id }, projectId)
            onBack()
          } else {
            batchTarget = true
          }
        },
      )
    }
  }

  editing?.let { target ->
    LibraryItemEditor(
      item = target,
      onDismiss = { editing = null },
      onSave = { updated ->
        vm.updateLibraryItem(updated)
        editing = null
      },
    )
  }

  deleting?.let { target ->
    AlertDialog(
      onDismissRequest = { deleting = null },
      title = { Text(s["library.delete"]) },
      text = { Text(s["library.delete.confirm"].replace("%s", target.name)) },
      confirmButton = {
        TextButton(onClick = {
          vm.removeFromLibrary(target.id)
          deleting = null
        }) { Text(s["library.delete.yes"], color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = { deleting = null }) { Text(s["library.delete.no"]) }
      },
    )
  }

  pickTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { pickTarget = null },
      title = { Text(s["library.copy.title"]) },
      text = {
        if (vm.projects.isEmpty()) {
          Text(s["library.copy.none"])
        } else {
          Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            vm.projects.forEach { summary ->
              Text(
                text = summary.title.ifBlank { s["project.untitled"] },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable {
                    vm.copyLibraryItemToProject(target.id, summary.id)
                    pickTarget = null
                  }
                  .padding(horizontal = 8.dp, vertical = 10.dp),
              )
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { pickTarget = null }) { Text(s["common.cancel"]) }
      },
    )
  }

  // 多选之后的一次性复制：挑一个项目，把选中的全放进去
  if (batchTarget) {
    AlertDialog(
      onDismissRequest = { batchTarget = false },
      title = { Text(s["library.copy.title"]) },
      text = {
        if (vm.projects.isEmpty()) {
          Text(s["library.copy.none"])
        } else {
          Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            vm.projects.forEach { summary ->
              Text(
                text = summary.title.ifBlank { s["project.untitled"] },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .clickable {
                    vm.copyLibraryItemsToProject(chosen.map { it.id }, summary.id)
                    selectedIds = emptySet()
                    batchTarget = false
                  }
                  .padding(horizontal = 8.dp, vertical = 10.dp),
              )
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { batchTarget = false }) { Text(s["common.cancel"]) }
      },
    )
  }
}

/**
 * 多选时压在列表底下的一条：已选几条 + 清空 + 确认。
 *
 * 确认的文案随场景变：给项目挑素材时是「加入本项目」，
 * 在素材库里自己选时是「复制到项目」（还得再挑一个项目）。
 */
@Composable
private fun SelectionBar(
  count: Int,
  confirmLabel: String,
  onClear: () -> Unit,
  onConfirm: () -> Unit,
) {
  val s = LocalStrings.current
  Surface(
    modifier = Modifier.fillMaxWidth(),
    tonalElevation = 3.dp,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = s["library.multi.selected"].replace("%d", count.toString()),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onClear) { Text(s["library.multi.clear"]) }
      Button(onClick = onConfirm) { Text(confirmLabel) }
    }
  }
}

private fun kindLabelKey(kind: LibraryKind): String = when (kind) {
  LibraryKind.CHARACTER -> "library.kind.character"
  LibraryKind.BACKGROUND -> "library.kind.background"
  LibraryKind.ENVIRONMENT -> "library.kind.environment"
  LibraryKind.PLUGIN -> "library.kind.plugin"
}

@Composable
private fun LibraryRow(
  item: LibraryItem,
  picking: Boolean,
  multiSelect: Boolean,
  checked: Boolean,
  onOpen: () -> Unit,
  onPick: () -> Unit,
  onToggle: () -> Unit,
  onCopyToProject: () -> Unit,
  onDelete: () -> Unit,
) {
  val s = LocalStrings.current
  var menuOpen by remember { mutableStateOf(false) }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
      .background(MaterialTheme.colorScheme.surface)
      // 多选时点一行是勾上／取消，不是打开或加入
      .clickable(
        onClick = when {
          multiSelect -> onToggle
          picking -> onPick
          else -> onOpen
        },
      )
      .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (multiSelect) {
      Checkbox(checked = checked, onCheckedChange = { onToggle() })
      Spacer(Modifier.width(6.dp))
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = item.name,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (item.summary.isNotBlank()) {
        Spacer(Modifier.height(3.dp))
        Text(
          text = item.summary,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text = if (item.origin.isBlank()) s["library.origin.none"] else s["library.origin"].replace("%s", item.origin),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (picking) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = if (multiSelect) s["library.pick.multi.hint"] else s["library.pick.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
    Box {
      IconButton(onClick = { menuOpen = true }) {
        Icon(Icons.Default.MoreVert, contentDescription = s["project.more"], modifier = Modifier.size(18.dp))
      }
      DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
          text = { Text(s["library.edit"]) },
          onClick = {
            menuOpen = false
            onOpen()
          },
        )
        DropdownMenuItem(
          text = { Text(s["library.copy"]) },
          onClick = {
            menuOpen = false
            onCopyToProject()
          },
        )
        DropdownMenuItem(
          text = { Text(s["library.delete"], color = MaterialTheme.colorScheme.error) },
          onClick = {
            menuOpen = false
            onDelete()
          },
        )
      }
    }
  }
}

/** 查看与编辑一条素材；插件的脚本只读，改脚本要走审批 */
@Composable
private fun LibraryItemEditor(
  item: LibraryItem,
  onDismiss: () -> Unit,
  onSave: (LibraryItem) -> Unit,
) {
  val s = LocalStrings.current
  var name by remember(item.id) { mutableStateOf(item.name) }
  var summary by remember(item.id) { mutableStateOf(item.summary) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["library.edit"]) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          singleLine = true,
          label = { Text(s["library.name"]) },
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = summary,
          onValueChange = { summary = it },
          label = { Text(s["library.summary"]) },
          minLines = 3,
        )
        item.plugin?.let { plugin ->
          Spacer(Modifier.height(8.dp))
          Text(
            text = "${s["library.plugin.targets"]}：${plugin.targets.joinToString("、")}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = plugin.script,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .padding(8.dp),
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
          return@TextButton
        }
        onSave(withEditedText(item, trimmed, summary))
      }) { Text(s["common.save"]) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

/** 把改过的名字与摘要写回这条素材对应的原始数据里 */
private fun withEditedText(item: LibraryItem, name: String, summary: String): LibraryItem = when (item.kind) {
  LibraryKind.CHARACTER -> item.copy(
    name = name,
    summary = summary,
    character = item.character?.copy(name = name, summary = summary),
  )
  LibraryKind.BACKGROUND -> item.copy(
    name = name,
    summary = summary,
    background = item.background?.copy(name = name, content = summary),
  )
  LibraryKind.ENVIRONMENT -> item.copy(
    name = name,
    summary = summary,
    environment = item.environment?.copy(name = name, description = summary),
  )
  LibraryKind.PLUGIN -> item.copy(
    name = name,
    summary = summary,
    plugin = item.plugin?.copy(name = name, description = summary),
  )
}
