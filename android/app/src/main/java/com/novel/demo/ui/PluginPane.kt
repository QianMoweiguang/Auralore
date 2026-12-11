package com.novel.demo.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.novel.demo.data.Project
import com.novel.demo.app.NovelViewModel.PluginImportChoice
import com.novel.demo.app.NovelViewModel.PluginImportConflict
import com.novel.demo.plugin.PluginBindings
import com.novel.demo.plugin.PluginImportFile
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginRevision
import com.novel.demo.plugin.PluginRun
import com.novel.demo.plugin.PluginRunSources
import com.novel.demo.plugin.PluginSource
import com.novel.demo.plugin.PluginSpec

/**
 * 插件面板：项目里的插件清单、启用开关、导入、让模型写、运行与审批。
 *
 * 插件脚本在沙箱里跑；它能碰哪些面板、每轮最多改多少条都由宿主强制执行。
 * 模型改写「用户从外部导入的插件」时不会直接生效，要在这里点头。
 */
@Composable
internal fun PluginPane(
  project: Project,
  busy: Boolean,
  onToggle: (pluginId: String, enabled: Boolean) -> Unit,
  onToggleAsk: (pluginId: String, enabled: Boolean) -> Unit,
  onRun: (pluginId: String?) -> Unit,
  onRemove: (pluginId: String) -> Unit,
  onImportFile: (PluginImportFile) -> Unit,
  onAskAgent: (pluginId: String?, instruction: String) -> Unit,
  onApprove: (pluginId: String) -> Unit,
  onReject: (pluginId: String) -> Unit,
  onSaveToLibrary: (pluginId: String) -> Unit,
  conflict: PluginImportConflict? = null,
  onResolveConflict: (choice: PluginImportChoice) -> Unit = {},
) {
  val s = LocalStrings.current
  val context = LocalContext.current
  var expandedId by remember { mutableStateOf<String?>(null) }
  var asking by remember { mutableStateOf(false) }
  var askTargetId by remember { mutableStateOf<String?>(null) }
  var revisionTarget by remember { mutableStateOf<PluginSpec?>(null) }

  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) {
      return@rememberLauncherForActivityResult
    }
    onImportFile(readPluginFile(context, uri))
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        // 不按类型过滤：各家文件管理器对 .json 报的类型五花八门，按类型过滤会把插件文件直接灰掉
        onClick = { importLauncher.launch(arrayOf("*/*")) },
        enabled = !busy,
      ) { Text(s["plugin.import"], style = MaterialTheme.typography.labelMedium) }
      TextButton(
        onClick = {
          askTargetId = null
          asking = true
        },
        enabled = !busy,
      ) { Text(s["plugin.agent"], style = MaterialTheme.typography.labelMedium) }
      Spacer(Modifier.weight(1f))
      TextButton(onClick = { onRun(null) }, enabled = !busy) {
        Text(s["plugin.runAll"], style = MaterialTheme.typography.labelMedium)
      }
    }

    if (project.plugins.isEmpty()) {
      EmptyHint(s["plugin.empty"], modifier = Modifier.weight(1f))
      return@Column
    }

    if (busy) {
      // 插件跑一轮要向模型提问（还会自己写插件）：给个转圈，别让人干等
      LoadingHint(
        text = s["loading.thinking"],
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      )
    }

    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PanePadding,
      verticalArrangement = Arrangement.spacedBy(PaneGap),
    ) {
      items(project.plugins, key = { it.id }) { spec ->
        PluginCard(
          project = project,
          spec = spec,
          runs = project.pluginRuns.filter { it.pluginId == spec.id }.takeLast(8),
          expanded = expandedId == spec.id,
          busy = busy,
          onToggle = { onToggle(spec.id, it) },
          onToggleAsk = { onToggleAsk(spec.id, it) },
          onExpand = { expandedId = if (expandedId == spec.id) null else spec.id },
          onRun = { onRun(spec.id) },
          onRemove = { onRemove(spec.id) },
          onAskAgent = {
            askTargetId = spec.id
            asking = true
          },
          onSaveToLibrary = { onSaveToLibrary(spec.id) },
          onOpenRevision = { revisionTarget = spec },
        )
      }
    }
  }

  if (asking) {
    AgentPluginDialog(
      editing = askTargetId != null,
      onDismiss = { asking = false },
      onSubmit = { instruction ->
        asking = false
        onAskAgent(askTargetId, instruction)
      },
    )
  }

  revisionTarget?.let { spec ->
    spec.pendingRevision?.let { revision ->
      PluginRevisionDialog(
        spec = spec,
        revision = revision,
        onDismiss = { revisionTarget = null },
        onApprove = {
          revisionTarget = null
          onApprove(spec.id)
        },
        onReject = {
          revisionTarget = null
          onReject(spec.id)
        },
      )
    }
  }

  conflict?.let { pending ->
    AlertDialog(
      onDismissRequest = { onResolveConflict(PluginImportChoice.CANCEL) },
      title = { Text("项目里已经有「${pending.pluginName}」了") },
      text = {
        Text(
          text = "这个文件是同名插件的另一份。替换会用文件里的内容更新它（启用状态与运行记录都留着）；" +
            "都留着则两份都放进项目。",
          style = MaterialTheme.typography.bodySmall,
        )
      },
      confirmButton = {
        TextButton(onClick = { onResolveConflict(PluginImportChoice.REPLACE) }) { Text("替换") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { onResolveConflict(PluginImportChoice.CANCEL) }) {
            Text(s["common.cancel"], style = MaterialTheme.typography.labelMedium)
          }
          TextButton(onClick = { onResolveConflict(PluginImportChoice.KEEP_BOTH) }) {
            Text("都留着", style = MaterialTheme.typography.labelMedium)
          }
        }
      },
    )
  }
}

/** 插件声明的面板在抽屉标签里的前缀 */
internal const val PLUGIN_PANEL_PREFIX = "pluginpanel|"

/** 插件声明的面板的标签 key */
internal fun pluginPanelKey(pluginId: String, panelId: String): String =
  "$PLUGIN_PANEL_PREFIX$pluginId|$panelId"

/** 插件文件最多这么大：真插件只有几十 KB，再大基本是选错了文件 */
private const val MAX_PLUGIN_FILE_BYTES = 4 * 1024 * 1024

/**
 * 把用户挑的文件读成文本。
 *
 * 读不出来时把原因一起带回去（没有权限、文件已被挪走、根本不是文本），
 * 界面上才能说清楚是哪一类问题，而不是一律「不是插件文件」。
 */
private fun readPluginFile(context: Context, uri: Uri): PluginImportFile {
  val picked = readPickedFile(context, uri)
  if (picked.text == null) {
    return PluginImportFile(picked.name, null, picked.error)
  }
  if (picked.text.length > MAX_PLUGIN_FILE_BYTES) {
    return PluginImportFile(picked.name, null, "文件太大，不像是插件文件")
  }
  return PluginImportFile(picked.name, picked.text)
}

@Composable
private fun PluginCard(
  project: Project,
  spec: PluginSpec,
  runs: List<PluginRun>,
  expanded: Boolean,
  busy: Boolean,
  onToggle: (Boolean) -> Unit,
  onToggleAsk: (Boolean) -> Unit,
  onExpand: () -> Unit,
  onRun: () -> Unit,
  onRemove: () -> Unit,
  onAskAgent: () -> Unit,
  onSaveToLibrary: () -> Unit,
  onOpenRevision: () -> Unit,
) {
  val s = LocalStrings.current
  PanelCard {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(spec.name, style = MaterialTheme.typography.titleSmall)
          Text(
            text = "${sourceLabel(spec.source)} · v${spec.version} · ${spec.language}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = spec.enabled, onCheckedChange = onToggle, enabled = !busy)
      }
      if (spec.description.isNotBlank()) {
        Text(spec.description, style = MaterialTheme.typography.bodySmall)
      }
      // 绑定关系：这个插件管哪些人，一眼就能看见
      val boundNames = remember(project, spec) { PluginBindings.boundNames(project, spec) }
      val bindingText = when {
        spec.bindings.isEmpty() -> s["plugin.binding.self"]
        boundNames.isEmpty() -> s["plugin.binding.none"]
        else -> boundNames.joinToString("、")
      }
      Text(
        text = "${s["plugin.binding"]}：$bindingText",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (spec.panels.isNotEmpty()) {
        Text(
          text = "${s["plugin.panels"]}：${spec.panels.joinToString("、") { it.title.ifBlank { it.id } }}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      // 插件通信：发布到哪些通道、订阅哪些通道
      if (spec.channels.publish.isNotEmpty() || spec.channels.subscribe.isNotEmpty()) {
        Text(
          text = buildString {
            append(s["plugin.channels"])
            append("：")
            if (spec.channels.publish.isNotEmpty()) {
              append(s["plugin.channels.publish"])
              append(spec.channels.publish.joinToString("、"))
            }
            if (spec.channels.subscribe.isNotEmpty()) {
              if (isNotEmpty()) {
                append("　")
              }
              append(s["plugin.channels.subscribe"])
              append(spec.channels.subscribe.joinToString("、"))
            }
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      // 模型问答：插件声明了问题才显示开关；默认关着，用户自己打开
      if (spec.asks.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(s["plugin.ask"], style = MaterialTheme.typography.labelSmall)
            Text(
              text = s["plugin.ask.hint"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(checked = spec.askEnabled, onCheckedChange = onToggleAsk, enabled = !busy)
        }
      }
      if (spec.pendingRevision != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = s["plugin.pending"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = onOpenRevision) {
            Text(s["plugin.pending.view"], style = MaterialTheme.typography.labelMedium)
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onExpand) {
          Text(if (expanded) s["plugin.collapse"] else s["plugin.detail"], style = MaterialTheme.typography.labelMedium)
        }
        TextButton(onClick = onRun, enabled = !busy) {
          Text(s["plugin.run"], style = MaterialTheme.typography.labelMedium)
        }
        TextButton(onClick = onAskAgent, enabled = !busy) {
          Text(s["plugin.agent.edit"], style = MaterialTheme.typography.labelMedium)
        }
      }

      if (expanded) {
        Spacer(Modifier.height(4.dp))
        Text(s["plugin.permissions"], style = MaterialTheme.typography.labelLarge)
        Text(
          text = "${s["plugin.targets"]}：${spec.targets.joinToString("、").ifEmpty { s["common.empty"] }}",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          text = "${s["plugin.constraints.max"]}：${spec.constraints.maxChangesPerRound}",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          text = "${s["plugin.constraints.create"]}：${yesNo(spec.constraints.allowCreate)}　" +
            "${s["plugin.constraints.delete"]}：${yesNo(spec.constraints.allowDelete)}",
          style = MaterialTheme.typography.bodySmall,
        )
        if (spec.constraints.editableFields.isNotEmpty()) {
          Text(
            text = "${s["plugin.constraints.fields"]}：${spec.constraints.editableFields.joinToString("、")}",
            style = MaterialTheme.typography.bodySmall,
          )
        }

        // 要问模型的问题：写清楚插件会问什么，用户才好决定要不要打开
        if (spec.asks.isNotEmpty()) {
          Spacer(Modifier.height(4.dp))
          Text(s["plugin.ask.questions"], style = MaterialTheme.typography.labelLarge)
          spec.asks.forEach { ask ->
            Text(
              text = "· ${ask.key}：${ask.question}",
              style = MaterialTheme.typography.bodySmall,
            )
          }
          if (!spec.askEnabled) {
            Text(
              text = s["plugin.ask.off"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Spacer(Modifier.height(4.dp))
        Text(s["plugin.script"], style = MaterialTheme.typography.labelLarge)
        Text(
          text = spec.script,
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState()),
        )

        Spacer(Modifier.height(4.dp))
        Text(s["plugin.runs"], style = MaterialTheme.typography.labelLarge)
        if (runs.isEmpty()) {
          Text(
            text = s["plugin.runs.empty"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          runs.reversed().forEach { run ->
            // 这一轮实际改动了哪些角色，一并写出来
            val affected = if (run.affectedCharacters.isEmpty()) {
              ""
            } else {
              " · ${run.affectedCharacters.joinToString("、")}"
            }
            // 这一轮是谁触发的：互动轮标出来，跟正文轮分开
            val from = if (run.source == PluginRunSources.INTERACTIVE) {
              "[${s["plugin.run.source.interactive"]}] "
            } else {
              ""
            }
            Text(
              text = "${if (run.ok) "✓" else "✗"} $from${run.panel} · ${run.changed}$affected · ${run.message}",
              style = MaterialTheme.typography.labelSmall,
              color = if (run.ok) {
                MaterialTheme.colorScheme.onSurfaceVariant
              } else {
                MaterialTheme.colorScheme.error
              },
            )
          }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          TextButton(onClick = onSaveToLibrary) {
            Text(s["library.save"], style = MaterialTheme.typography.labelMedium)
          }
          TextButton(onClick = onRemove) {
            Text(s["common.delete"], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
          }
        }
      }
    }
  }
}

/** 让模型写一个插件 / 改写一个插件 */
@Composable
private fun AgentPluginDialog(
  editing: Boolean,
  onDismiss: () -> Unit,
  onSubmit: (String) -> Unit,
) {
  val s = LocalStrings.current
  var instruction by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (editing) s["plugin.agent.edit"] else s["plugin.agent"]) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = if (editing) s["plugin.agent.edit.hint"] else s["plugin.agent.hint"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = instruction,
          onValueChange = { instruction = it },
          placeholder = { Text(s["plugin.agent.placeholder"]) },
          minLines = 3,
          maxLines = 6,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onSubmit(instruction) }, enabled = instruction.isNotBlank()) {
        Text(s["plugin.agent.send"])
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(s["common.cancel"]) } },
  )
}

/** 模型改写外部导入插件的审批：改动前后并排摆出来，用户点头才生效 */
@Composable
private fun PluginRevisionDialog(
  spec: PluginSpec,
  revision: PluginRevision,
  onDismiss: () -> Unit,
  onApprove: () -> Unit,
  onReject: () -> Unit,
) {
  val s = LocalStrings.current
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("${s["plugin.revision.title"]}：${spec.name}") },
    text = {
      Column(
        modifier = Modifier
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = s["plugin.revision.hint"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (revision.note.isNotBlank()) {
          Text(revision.note, style = MaterialTheme.typography.bodySmall)
        }
        Text(
          text = "${s["plugin.targets"]}：${spec.targets.joinToString("、").ifEmpty { "—" }} → " +
            revision.targets.joinToString("、").ifEmpty { "—" },
          style = MaterialTheme.typography.labelSmall,
        )
        Text(s["plugin.diff.before"], style = MaterialTheme.typography.labelLarge)
        Text(
          text = spec.script,
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
        )
        Text(s["plugin.diff.after"], style = MaterialTheme.typography.labelLarge)
        Text(
          text = revision.script,
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
        )
      }
    },
    confirmButton = { TextButton(onClick = onApprove) { Text(s["plugin.approve"]) } },
    dismissButton = { TextButton(onClick = onReject) { Text(s["plugin.reject"]) } },
  )
}

@Composable
private fun sourceLabel(source: String): String {
  val s = LocalStrings.current
  return when (source) {
    PluginSource.IMPORTED -> s["plugin.source.imported"]
    PluginSource.AGENT -> s["plugin.source.agent"]
    else -> s["plugin.source.builtin"]
  }
}

@Composable
private fun yesNo(value: Boolean): String {
  val s = LocalStrings.current
  return if (value) s["common.yes"] else s["common.no"]
}

/** 抽屉顶部显示当前生效的插件 */
@Composable
internal fun ActivePluginStrip(project: Project) {
  val s = LocalStrings.current
  val active = project.plugins.filter { it.enabled }
  if (active.isEmpty()) {
    return
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = s["plugin.active"],
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = active.joinToString("、") { it.name },
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary,
      maxLines = 1,
    )
  }
}

/** 插件声明的面板名，界面上用中文说 */
internal fun panelLabel(panel: String): String = when (panel) {
  PluginPanels.CHARACTER -> "人物"
  PluginPanels.RELATION -> "关系"
  PluginPanels.ENVIRONMENT -> "环境"
  PluginPanels.WORLDVIEW -> "背景"
  PluginPanels.DIARY -> "日记"
  PluginPanels.BODY -> "身体"
  PluginPanels.ITEM -> "道具"
  PluginPanels.DATE -> "日期"
  else -> panel
}
