package com.novel.demo.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.novel.demo.data.Calendar
import com.novel.demo.data.Character
import com.novel.demo.data.Environment
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.Relation
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.novel.locationsOf

/**
 * 名字大小写不同也算同一个人：统一成第一次出现的写法。
 */
internal fun canonicalNames(values: List<String>): Map<String, String> {
  val map = LinkedHashMap<String, String>()
  values.forEach { value ->
    val trimmed = value.trim()
    val key = trimmed.lowercase()
    if (key.isNotEmpty() && !map.containsKey(key)) {
      map[key] = trimmed
    }
  }
  return map
}

internal fun canonicalId(canonical: Map<String, String>, name: String): String =
  canonical[name.trim().lowercase()] ?: name.trim()

/** 环境图里环境与角色可能同名，节点 ID 必须分命名空间，否则两者会共用一个位置 */
internal fun environmentNodeId(name: String): String = "环境:$name"

internal fun characterNodeId(name: String): String = "角色:$name"

/** 人物：每个人物一张卡，展示身份、所在场景、总体状态、绑定日历标签与器官，支持搜索与手动增删改 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun CharacterPane(
  project: Project,
  onSaveCharacter: (id: String?, name: String, role: String, summary: String, tagsText: String, organs: List<Organ>) -> Unit = { _, _, _, _, _, _ -> },
  onDeleteCharacter: (id: String) -> Unit = {},
  onOpenCalendar: (calendarId: String) -> Unit = {},
  onSaveToLibrary: (id: String) -> Unit = {},
  onDiscussCreate: () -> Unit = {},
) {
  val s = LocalStrings.current
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<Character?>(null) }
  var creating by remember { mutableStateOf(false) }

  val filtered = remember(project.characters, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) project.characters else project.characters.filter { ch ->
      ch.name.lowercase().contains(q) ||
        ch.role.lowercase().contains(q) ||
        ch.summary.lowercase().contains(q) ||
        ch.tags.any { it.lowercase().contains(q) }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    PaneToolbar(
      query = query,
      showSearch = project.characters.size >= 3,
      onQueryChange = { query = it },
      onAdd = { creating = true },
      onDiscuss = onDiscussCreate,
    )
    if (project.characters.isEmpty()) {
      EmptyHint(s["character.empty"], modifier = Modifier.weight(1f))
    } else if (filtered.isEmpty()) {
      EmptyHint(s["common.empty"], modifier = Modifier.weight(1f))
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(PaneGap),
      ) {
        items(filtered, key = { it.id }) { character ->
          val locs = remember(project.environments, character.name) {
            locationsOf(project, character.name)
          }
          PanelCard(modifier = Modifier.animateItem()) {
            Column {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(character.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { onSaveToLibrary(character.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Save,
                    contentDescription = s["library.save"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
                IconButton(onClick = { editing = character }, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Outlined.Edit, contentDescription = s["common.edit"], modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onDeleteCharacter(character.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Delete,
                    contentDescription = s["common.delete"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
              }
              if (character.role.isNotBlank() || locs.isNotEmpty()) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  if (character.role.isNotBlank()) {
                    Text(
                      text = character.role,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  if (locs.isNotEmpty()) {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      modifier = Modifier
                        .clip(RoundedCornerShape(100))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(11.dp),
                      )
                      Spacer(Modifier.width(3.dp))
                      Text(
                        text = locs.joinToString("、"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                      )
                    }
                  }
                }
              }
              if (character.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                  text = character.summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (character.tags.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                  text = s["character.tags"],
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  character.tags.forEach { tag ->
                    val bound = boundCalendar(tag, project.calendars)
                    TagChip(
                      tag = tag,
                      calendar = bound != null,
                      onClick = bound?.let { cal -> { onOpenCalendar(cal.id) } },
                    )
                  }
                }
              }
              if (character.organs.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                  text = s["body.organs"],
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                character.organs.forEach { organ -> OrganRow(organ.name, organ.status) }
              }
            }
          }
        }
      }
    }
  }

  if (creating || editing != null) {
    val target = editing
    var name by remember(target?.id) { mutableStateOf(target?.name.orEmpty()) }
    var role by remember(target?.id) { mutableStateOf(target?.role.orEmpty()) }
    var summary by remember(target?.id) { mutableStateOf(target?.summary.orEmpty()) }
    var tagsText by remember(target?.id) { mutableStateOf(target?.tags?.joinToString("、").orEmpty()) }
    AlertDialog(
      onDismissRequest = {
        creating = false
        editing = null
      },
      title = { Text(if (target == null) s["common.add"] else s["common.edit"]) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(s["tab.character"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = role,
            onValueChange = { role = it },
            label = { Text("身份 / 定位") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = summary,
            onValueChange = { summary = it },
            label = { Text(s["body.summary"]) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = tagsText,
            onValueChange = { tagsText = it },
            label = { Text(s["character.tags"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = name.isNotBlank(),
          onClick = {
            onSaveCharacter(target?.id, name, role, summary, tagsText, target?.organs ?: emptyList())
            creating = false
            editing = null
          },
        ) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = {
          creating = false
          editing = null
        }) { Text(s["common.cancel"]) }
      },
    )
  }
}

/**
 * 标签命中哪个日历：名字完全一样、名字里有这个词，或者名字以这个词开头。
 */
internal fun boundCalendar(tag: String, calendars: List<Calendar>): Calendar? {
  val key = tag.trim().lowercase()
  if (key.isEmpty()) {
    return null
  }
  return calendars.firstOrNull { calendar ->
    val name = calendar.name.trim().lowercase()
    name == key ||
      name.split('-', ' ', '_', '·', '・').any { it.trim() == key } ||
      (key.length >= 3 && name.startsWith(key))
  }
}

/** 人物标签：命中日历名的标签带日历图标，点击可直达该日历 */
@Composable
private fun TagChip(tag: String, calendar: Boolean, onClick: (() -> Unit)? = null) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .clip(RoundedCornerShape(100))
      .background(
        if (calendar) {
          MaterialTheme.colorScheme.secondaryContainer
        } else {
          MaterialTheme.colorScheme.surfaceContainerHighest
        }
      )
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(horizontal = 8.dp, vertical = 3.dp),
  ) {
    if (calendar) {
      Icon(
        imageVector = Icons.Default.CalendarMonth,
        contentDescription = null,
        modifier = Modifier.size(12.dp),
        tint = MaterialTheme.colorScheme.primary,
      )
      Spacer(Modifier.width(4.dp))
    }
    Text(
      text = tag,
      style = MaterialTheme.typography.labelSmall,
      color = if (calendar) {
        MaterialTheme.colorScheme.primary
      } else {
        MaterialTheme.colorScheme.onSurfaceVariant
      },
    )
  }
}

/** 世界观：模型维护的设定条目，支持关键词搜索与手动增删改 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WorldviewPane(
  project: Project,
  onSaveWorldview: (id: String?, name: String, content: String) -> Unit = { _, _, _ -> },
  onDeleteWorldview: (id: String) -> Unit = {},
  onSaveToLibrary: (id: String) -> Unit = {},
  onDiscussCreate: () -> Unit = {},
) {
  val s = LocalStrings.current
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<WorldviewEntry?>(null) }
  var creating by remember { mutableStateOf(false) }

  val filtered = remember(project.worldview, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) project.worldview else project.worldview.filter {
      it.name.lowercase().contains(q) || it.content.lowercase().contains(q)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    PaneToolbar(
      query = query,
      showSearch = project.worldview.size >= 3,
      onQueryChange = { query = it },
      onAdd = { creating = true },
      onDiscuss = onDiscussCreate,
    )
    if (project.worldview.isEmpty()) {
      EmptyHint(s["worldview.empty"], modifier = Modifier.weight(1f))
    } else if (filtered.isEmpty()) {
      EmptyHint(s["common.empty"], modifier = Modifier.weight(1f))
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(PaneGap),
      ) {
        items(filtered, key = { it.id }) { entry ->
          PanelCard(modifier = Modifier.animateItem()) {
            Column {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { onSaveToLibrary(entry.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Save,
                    contentDescription = s["library.save"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
                IconButton(onClick = { editing = entry }, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Outlined.Edit, contentDescription = s["common.edit"], modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onDeleteWorldview(entry.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Delete,
                    contentDescription = s["common.delete"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
              }
              if (entry.content.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                  text = entry.content,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    }
  }

  if (creating || editing != null) {
    val target = editing
    var name by remember(target?.id) { mutableStateOf(target?.name.orEmpty()) }
    var content by remember(target?.id) { mutableStateOf(target?.content.orEmpty()) }
    AlertDialog(
      onDismissRequest = {
        creating = false
        editing = null
      },
      title = { Text(if (target == null) s["common.add"] else s["common.edit"]) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(s["tab.worldview"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text(s["item.description"]) },
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = name.isNotBlank(),
          onClick = {
            onSaveWorldview(target?.id, name, content)
            creating = false
            editing = null
          },
        ) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = {
          creating = false
          editing = null
        }) { Text(s["common.cancel"]) }
      },
    )
  }
}

/**
 * 关系图：节点是人物，有向连线带关系名。
 *
 * 点节点看关系；点连线可以断开或者改关系描述；连线模式下先后点两个人物就新建一条关系。
 */
@Composable
fun RelationPane(
  project: Project,
  onAddRelation: (from: String, to: String, label: String, description: String) -> Unit = { _, _, _, _ -> },
  onRemoveRelation: (relationId: String) -> Unit = {},
  onUpdateRelation: (relationId: String, label: String, description: String) -> Unit = { _, _, _ -> },
) {
  val s = LocalStrings.current
  var selectedNode by remember(project.id) { mutableStateOf("") }
  var selectedEdgeId by remember(project.id) { mutableStateOf("") }
  var connectMode by remember(project.id) { mutableStateOf(false) }
  var connectSource by remember(project.id) { mutableStateOf<String?>(null) }
  var pendingConnect by remember { mutableStateOf<Pair<String, String>?>(null) }
  var editingRelation by remember { mutableStateOf<Relation?>(null) }
  var disconnecting by remember { mutableStateOf<Relation?>(null) }

  val canonical = remember(project) {
    canonicalNames(project.characters.map { it.name } + project.relations.flatMap { listOf(it.from, it.to) })
  }
  val nodes = canonical.values.map { GraphNode(it, it, GraphNodeKind.CHARACTER) }
  val edges = project.relations.map { relation ->
    GraphEdge(
      from = canonicalId(canonical, relation.from),
      to = canonicalId(canonical, relation.to),
      label = relation.label,
      id = relation.id,
    )
  }
  if (nodes.isEmpty()) {
    EmptyHint(s["relation.empty"])
    return
  }
  val selectedRelation = project.relations.firstOrNull { it.id == selectedEdgeId }
  val related = project.relations.filter { relation ->
    canonicalId(canonical, relation.from) == selectedNode || canonicalId(canonical, relation.to) == selectedNode
  }

  Column(modifier = Modifier.fillMaxSize()) {
    // 连线模式下这一行改成下一步该点哪里：放在图外面，不会盖住左上角的人物
    if (connectMode) {
      GraphLegend(
        text = if (connectSource == null) s["graph.connect.first"] else s["graph.connect.second"],
        highlight = true,
      )
    } else {
      GraphLegend(s["relation.legend"])
    }
    EditableGraphView(
      nodes = nodes,
      edges = edges,
      selectedNodeId = selectedNode,
      onSelectNode = { selectedNode = it },
      selectedEdgeId = selectedEdgeId,
      onSelectEdge = { selectedEdgeId = it },
      directed = true,
      connectMode = connectMode,
      connectSource = connectSource,
      onConnectSourceChange = { connectSource = it },
      onConnect = { from, to ->
        connectSource = null
        pendingConnect = from to to
      },
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    )

    GraphActionBar(
      selectedNode = selectedNode,
      selectedEdge = selectedRelation != null,
      connectMode = connectMode,
      // 已经选中的人物直接当起点：点「连线」之后只要再点另一个人物
      onStartConnect = {
        connectMode = true
        connectSource = selectedNode.takeIf { it.isNotEmpty() }
      },
      onCancelConnect = {
        connectMode = false
        connectSource = null
      },
      onDisconnect = { disconnecting = selectedRelation },
      onRelabel = { editingRelation = selectedRelation },
    )

    AnimatedVisibility(
      visible = selectedNode.isNotEmpty(),
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      PanelCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        // 详情卡最多占这么高：关系多的时候在卡片里滚动，不能把上面的图挤没
        Column(
          modifier = Modifier
            .heightIn(max = 200.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          Text(selectedNode, style = MaterialTheme.typography.titleSmall)
          if (related.isEmpty()) {
            Text(
              text = s["relation.none"],
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            related.forEach { relation ->
              Spacer(Modifier.height(4.dp))
              Text(
                text = "${relation.from} → ${relation.to}：${relation.label.ifBlank { s["relation.unnamed"] }}",
                style = MaterialTheme.typography.bodySmall,
              )
              if (relation.description.isNotBlank()) {
                Text(
                  text = relation.description,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    }
  }

  pendingConnect?.let { (from, to) ->
    RelationDialog(
      title = s["graph.connect.title"],
      initialLabel = "",
      initialDescription = "",
      subject = "$from → $to",
      onDismiss = {
        pendingConnect = null
        connectMode = false
        connectSource = null
      },
      onConfirm = { label, description ->
        pendingConnect = null
        connectMode = false
        connectSource = null
        onAddRelation(from, to, label, description)
      },
    )
  }

  editingRelation?.let { relation ->
    RelationDialog(
      title = s["graph.relabel.title"],
      initialLabel = relation.label,
      initialDescription = relation.description,
      subject = "${relation.from} → ${relation.to}",
      onDismiss = { editingRelation = null },
      onConfirm = { label, description ->
        editingRelation = null
        onUpdateRelation(relation.id, label, description)
      },
    )
  }

  disconnecting?.let { relation ->
    AlertDialog(
      onDismissRequest = { disconnecting = null },
      title = { Text(s["graph.disconnect.title"]) },
      text = {
        Text("${relation.from} → ${relation.to}：${relation.label.ifBlank { s["relation.unnamed"] }}")
      },
      confirmButton = {
        TextButton(onClick = {
          disconnecting = null
          selectedEdgeId = ""
          onRemoveRelation(relation.id)
        }) { Text(s["graph.disconnect.confirm"], color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { disconnecting = null }) { Text(s["common.cancel"]) } },
    )
  }
}

/** 关系名与说明的输入弹窗：新建关系和改关系描述共用 */
@Composable
private fun RelationDialog(
  title: String,
  initialLabel: String,
  initialDescription: String,
  subject: String? = null,
  onDismiss: () -> Unit,
  onConfirm: (label: String, description: String) -> Unit,
) {
  val s = LocalStrings.current
  var label by remember { mutableStateOf(initialLabel) }
  var description by remember { mutableStateOf(initialDescription) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 先告诉用户这条关系是哪两个人之间的，免得改错
        if (!subject.isNullOrBlank()) {
          Text(
            text = subject,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text(s["relation.label"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text(s["relation.description"]) },
          minLines = 2,
          maxLines = 4,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(label.trim(), description.trim()) }) { Text(s["common.save"]) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(s["common.cancel"]) } },
  )
}

/** 拓扑图上方的一行说明：这张图怎么读 */
@Composable
private fun GraphLegend(text: String, highlight: Boolean = false) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
  )
}

/** 拓扑图下方的操作条：连线、断线、改描述 */
@Composable
internal fun GraphActionBar(
  selectedNode: String,
  selectedEdge: Boolean,
  connectMode: Boolean,
  onStartConnect: () -> Unit,
  onCancelConnect: () -> Unit,
  onDisconnect: () -> Unit,
  onRelabel: () -> Unit,
  relabelLabel: String? = null,
) {
  val s = LocalStrings.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (connectMode) {
      TextButton(onClick = onCancelConnect) { Text(s["graph.connect.cancel"], style = MaterialTheme.typography.labelMedium) }
    } else {
      TextButton(onClick = onStartConnect, enabled = selectedNode.isNotEmpty()) {
        Text(s["graph.connect"], style = MaterialTheme.typography.labelMedium)
      }
    }
    TextButton(onClick = onRelabel, enabled = selectedEdge) {
      Text(relabelLabel ?: s["graph.relabel"], style = MaterialTheme.typography.labelMedium)
    }
    TextButton(onClick = onDisconnect, enabled = selectedEdge) {
      Text(
        s["graph.disconnect"],
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.error,
      )
    }
  }
}

/** 环境图：方角节点是环境，胶囊节点是出场角色，连线表示「谁出现在这里」 */
@Composable
fun EnvironmentPane(
  project: Project,
  onSaveToLibrary: (id: String) -> Unit = {},
  onDiscussCreate: () -> Unit = {},
  onSetCast: (environmentName: String, characterName: String, present: Boolean) -> Unit = { _, _, _ -> },
  onUpdateDescription: (environmentId: String, description: String) -> Unit = { _, _ -> },
) {
  val s = LocalStrings.current
  var selected by remember(project.id) { mutableStateOf("") }
  var selectedEdgeId by remember(project.id) { mutableStateOf("") }
  var connectMode by remember(project.id) { mutableStateOf(false) }
  var connectSource by remember(project.id) { mutableStateOf<String?>(null) }
  var editingEnvironment by remember { mutableStateOf<Environment?>(null) }
  val environmentNames = project.environments.map { it.name }
  val canonical = remember(project) {
    canonicalNames(environmentNames + project.environments.flatMap { it.characters })
  }
  val nodes = environmentNames.distinct().map { GraphNode(environmentNodeId(it), it, GraphNodeKind.ENVIRONMENT) } +
    project.environments.flatMap { it.characters }
      .map { canonicalId(canonical, it) }
      .distinct()
      .map { GraphNode(characterNodeId(it), it, GraphNodeKind.CHARACTER) }
  val edges = project.environments.flatMap { environment ->
    environment.characters.map { name ->
      val characterId = characterNodeId(canonicalId(canonical, name))
      GraphEdge(
        from = environmentNodeId(environment.name),
        to = characterId,
        label = "",
        id = "${environmentNodeId(environment.name)}->$characterId",
      )
    }
  }
  val selectedName = selected.substringAfter(':', "")
  val selectedEnvironment = project.environments.find { environmentNodeId(it.name) == selected }
  val appearsIn = project.environments.filter { environment ->
    environment.characters.any { characterNodeId(canonicalId(canonical, it)) == selected }
  }
  // 选中的那条线：环境名 + 角色名
  val selectedEdgePair = remember(selectedEdgeId, edges) {
    edges.firstOrNull { it.id == selectedEdgeId }?.let { edge ->
      edge.from.substringAfter(':') to edge.to.substringAfter(':')
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.End,
    ) {
      ModuleChip(label = s["create.open"], checked = false, onClick = onDiscussCreate)
    }
    if (project.environments.isEmpty()) {
      EmptyHint(s["environment.empty"], modifier = Modifier.weight(1f))
      return@Column
    }
    if (connectMode) {
      GraphLegend(
        text = if (connectSource == null) s["graph.connect.first"] else s["graph.connect.second"],
        highlight = true,
      )
    } else {
      GraphLegend(s["environment.legend"])
    }
    EditableGraphView(
      nodes = nodes,
      edges = edges,
      selectedNodeId = selected,
      onSelectNode = { selected = it },
      selectedEdgeId = selectedEdgeId,
      onSelectEdge = { selectedEdgeId = it },
      directed = true,
      connectMode = connectMode,
      connectSource = connectSource,
      onConnectSourceChange = { connectSource = it },
      onConnect = { from, to ->
        connectSource = null
        // 一端是环境、一端是角色才算数
        val fromIsEnvironment = project.environments.any { environmentNodeId(it.name) == from }
        val toIsEnvironment = project.environments.any { environmentNodeId(it.name) == to }
        if (fromIsEnvironment != toIsEnvironment) {
          val environmentName = (if (fromIsEnvironment) from else to).substringAfter(':')
          val characterName = (if (fromIsEnvironment) to else from).substringAfter(':')
          onSetCast(environmentName, characterName, true)
          connectMode = false
        }
      },
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    )
    GraphActionBar(
      selectedNode = selected,
      selectedEdge = selectedEdgePair != null,
      connectMode = connectMode,
      onStartConnect = {
        connectMode = true
        connectSource = selected.takeIf { it.isNotEmpty() }
      },
      onCancelConnect = {
        connectMode = false
        connectSource = null
      },
      onDisconnect = {
        selectedEdgePair?.let { (environmentName, characterName) ->
          onSetCast(environmentName, characterName, false)
          selectedEdgeId = ""
        }
      },
      onRelabel = {
        selectedEdgePair?.let { (environmentName, _) ->
          editingEnvironment = project.environments.find { it.name == environmentName }
        }
      },
      relabelLabel = s["graph.relabel.environment"],
    )
    AnimatedVisibility(
      visible = selectedEnvironment != null || appearsIn.isNotEmpty(),
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      PanelCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        // 同样限高：出场角色多的时候不能把图挤没
        Column(
          modifier = Modifier
            .heightIn(max = 200.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          Text(selectedName, style = MaterialTheme.typography.titleSmall)
          if (selectedEnvironment != null) {
            if (selectedEnvironment.description.isNotBlank()) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = selectedEnvironment.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = "${s["environment.cast"]}：${
                selectedEnvironment.characters.joinToString("、").ifBlank { s["environment.noCast"] }
              }",
              style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { onSaveToLibrary(selectedEnvironment.id) }) {
              Text(s["library.save"], style = MaterialTheme.typography.labelMedium)
            }
          } else {
            Spacer(Modifier.height(4.dp))
            Text(
              text = "${s["environment.appearsIn"]}：${appearsIn.joinToString("、") { it.name }}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }

  editingEnvironment?.let { environment ->
    var description by remember(environment.id) { mutableStateOf(environment.description) }
    AlertDialog(
      onDismissRequest = { editingEnvironment = null },
      title = { Text("${s["graph.relabel.environment"]}：${environment.name}") },
      text = {
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          minLines = 2,
          maxLines = 5,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          editingEnvironment = null
          onUpdateDescription(environment.id, description.trim())
        }) { Text(s["common.save"]) }
      },
      dismissButton = { TextButton(onClick = { editingEnvironment = null }) { Text(s["common.cancel"]) } },
    )
  }
}
