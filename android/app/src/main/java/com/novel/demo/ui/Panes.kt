package com.novel.demo.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.data.Calendar
import com.novel.demo.data.ColorMeaning
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Item
import com.novel.demo.data.Project
import com.novel.demo.data.dateKey
import com.novel.demo.novel.RuleDate
import com.novel.demo.novel.describeRule
import com.novel.demo.novel.previewDateSkip

internal val PanePadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
internal val PaneGap = 8.dp

/** 面板顶部工具条：快速搜索 + 「和模型讨论着建」+ 新增按钮 */
@Composable
internal fun PaneToolbar(
  query: String,
  showSearch: Boolean,
  onQueryChange: (String) -> Unit,
  onAdd: (() -> Unit)? = null,
  onDiscuss: (() -> Unit)? = null,
) {
  val s = LocalStrings.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    if (showSearch) {
      SearchBarField(
        value = query,
        placeholder = s["common.search"],
        onValueChange = onQueryChange,
        modifier = Modifier.weight(1f),
      )
    } else {
      Spacer(Modifier.weight(1f))
    }
    if (onDiscuss != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.secondaryContainer)
          .clickable(onClick = onDiscuss)
          .padding(horizontal = 10.dp, vertical = 6.dp),
      ) {
        Text(
          text = s["create.open"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
    }
    if (onAdd != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.primaryContainer)
          .clickable(onClick = onAdd)
          .padding(horizontal = 10.dp, vertical = 6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Add,
          contentDescription = s["common.add"],
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text(
          text = s["common.add"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiaryPane(
  project: Project,
  onSaveDiary: (id: String?, title: String, content: String) -> Unit = { _, _, _ -> },
  onDeleteDiary: (id: String) -> Unit = {},
) {
  val s = LocalStrings.current
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<DiaryEntry?>(null) }
  var creating by remember { mutableStateOf(false) }

  val filtered = remember(project.diary, query) {
    val q = query.trim().lowercase()
    val reversed = project.diary.reversed()
    if (q.isEmpty()) reversed else reversed.filter {
      it.title.lowercase().contains(q) || it.content.lowercase().contains(q)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    PaneToolbar(
      query = query,
      showSearch = project.diary.size >= 3,
      onQueryChange = { query = it },
      onAdd = { creating = true },
    )
    if (project.diary.isEmpty()) {
      EmptyHint(s["diary.empty"], modifier = Modifier.weight(1f))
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
                Text(
                  text = entry.title.ifBlank { s["diary.untitled"] },
                  style = MaterialTheme.typography.titleSmall,
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { editing = entry }, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Outlined.Edit, contentDescription = s["common.edit"], modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onDeleteDiary(entry.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Delete,
                    contentDescription = s["common.delete"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
              }
              dateLabelOf(project, entry.dateKey)?.let { label ->
                Text(
                  text = label,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Spacer(Modifier.height(4.dp))
              Text(entry.content, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
      }
    }
  }

  if (creating || editing != null) {
    val target = editing
    var title by remember(target?.id) { mutableStateOf(target?.title.orEmpty()) }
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
            value = title,
            onValueChange = { title = it },
            label = { Text(s["tab.diary"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = content.isNotBlank(),
          onClick = {
            onSaveDiary(target?.id, title, content)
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

@Composable
fun BodyPane(project: Project) {
  val s = LocalStrings.current
  val hasCurrent = project.body.organs.isNotEmpty() || project.body.summary.isNotEmpty()
  if (!hasCurrent && project.bodyRecords.isEmpty()) {
    EmptyHint(s["body.empty"])
    return
  }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PanePadding,
    verticalArrangement = Arrangement.spacedBy(PaneGap),
  ) {
    if (hasCurrent) {
      item {
        PanelCard {
          Column {
            if (project.characters.isNotEmpty()) {
              Text(
                text = s["body.unassigned"],
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = s["body.unassigned.hint"],
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(6.dp))
            }
            Text(
              text = s["body.summary"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = project.body.summary.ifBlank { s["common.empty"] },
              style = MaterialTheme.typography.bodySmall,
            )
            if (project.body.organs.isNotEmpty()) {
              Spacer(Modifier.height(8.dp))
              Text(
                text = s["body.organs"],
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(2.dp))
              project.body.organs.forEach { organ ->
                OrganRow(organ.name, organ.status)
              }
            }
          }
        }
      }
    }
    if (project.bodyRecords.isNotEmpty()) {
      item {
        Text(
          text = s["body.records"],
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
      items(project.bodyRecords.reversed(), key = { it.id }) { record ->
        PanelCard {
          Column {
            dateLabelOf(project, record.dateKey)?.let { label ->
              Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (record.summary.isNotEmpty()) {
              Text(record.summary, style = MaterialTheme.typography.bodySmall)
            }
            record.organs.forEach { organ ->
              OrganRow(organ.name, organ.status)
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun OrganRow(name: String, status: String) {
  val s = LocalStrings.current
  Row(modifier = Modifier.padding(top = 3.dp)) {
    Text(
      text = name,
      style = MaterialTheme.typography.labelMedium,
      modifier = Modifier.width(72.dp),
    )
    Text(
      text = status.ifBlank { s["body.noStatus"] },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemPane(
  project: Project,
  onSaveItem: (id: String?, name: String, status: String, description: String) -> Unit = { _, _, _, _ -> },
  onDeleteItem: (id: String) -> Unit = {},
  onUse: (Item) -> Unit,
) {
  val s = LocalStrings.current
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<Item?>(null) }
  var creating by remember { mutableStateOf(false) }

  val filtered = remember(project.items, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) project.items else project.items.filter {
      it.name.lowercase().contains(q) || it.status.lowercase().contains(q) || it.description.lowercase().contains(q)
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    PaneToolbar(
      query = query,
      showSearch = project.items.size >= 3,
      onQueryChange = { query = it },
      onAdd = { creating = true },
    )
    if (project.items.isEmpty()) {
      EmptyHint(s["item.empty"], modifier = Modifier.weight(1f))
    } else if (filtered.isEmpty()) {
      EmptyHint(s["common.empty"], modifier = Modifier.weight(1f))
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PanePadding,
        verticalArrangement = Arrangement.spacedBy(PaneGap),
      ) {
        item {
          Text(
            text = s["story.items"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        items(filtered, key = { it.id }) { item ->
          PanelCard(modifier = Modifier.animateItem().clickable { onUse(item) }) {
            Column {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { editing = item }, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Outlined.Edit, contentDescription = s["common.edit"], modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { onDeleteItem(item.id) }, modifier = Modifier.size(28.dp)) {
                  Icon(
                    Icons.Outlined.Delete,
                    contentDescription = s["common.delete"],
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                  )
                }
              }
              Text(
                text = "${s["item.status"]}：${item.status.ifBlank { s["body.noStatus"] }}",
                style = MaterialTheme.typography.bodySmall,
              )
              if (item.description.isNotBlank()) {
                Text(
                  text = "${s["item.description"]}：${item.description}",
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
    var status by remember(target?.id) { mutableStateOf(target?.status.orEmpty()) }
    var description by remember(target?.id) { mutableStateOf(target?.description.orEmpty()) }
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
            label = { Text(s["tab.item"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = status,
            onValueChange = { status = it },
            label = { Text(s["item.status"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text(s["item.description"]) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = name.isNotBlank(),
          onClick = {
            onSaveItem(target?.id, name, status, description)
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

private fun dateLabelOf(project: Project, key: String?): String? =
  key?.let { project.dates.find { date -> date.key == it }?.label }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DatePane(
  project: Project,
  initialCalendarId: String? = null,
  onUpdateDateRecord: (dateKey: String, label: String, note: String, setAsCurrent: Boolean) -> Unit = { _, _, _, _ -> },
  onUpdateColorMeaning: (calendarId: String, color: String, meaning: String) -> Unit = { _, _, _ -> },
  onJump: (String) -> Unit,
  onNextDay: () -> Unit = {},
  onSkipToDate: (calendarId: String, year: Int, month: Int, day: Int) -> Unit = { _, _, _, _ -> },
  onDismissAdvice: () -> Unit = {},
  busy: Boolean = false,
  busyLabel: String = "",
) {
  val s = LocalStrings.current
  if (project.calendars.isEmpty()) {
    EmptyHint(s["date.empty"])
    return
  }
  val calendarIds = project.calendars.joinToString(",") { it.id }
  var calendarId by remember(calendarIds) {
    mutableStateOf(
      initialCalendarId?.takeIf { wanted -> project.calendars.any { it.id == wanted } }
        ?: project.dates.find { it.key == project.currentDateKey }?.calendarId
        ?: project.calendars.first().id
    )
  }
  LaunchedEffect(initialCalendarId) {
    if (initialCalendarId != null && project.calendars.any { it.id == initialCalendarId }) {
      calendarId = initialCalendarId
    }
  }
  val calendar: Calendar = project.calendars.find { it.id == calendarId } ?: project.calendars.first()
  val anchor: DateRecord? = remember(project, calendar.id) {
    project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id }
      ?: project.dates.filter { it.calendarId == calendar.id }
        .maxByOrNull { it.year * 10000 + it.month * 100 + it.day }
  }
  var year by remember(calendar.id) { mutableStateOf(anchor?.year ?: 1) }
  var month by remember(calendar.id) { mutableStateOf(anchor?.month ?: 1) }
  var selectedKey by remember(calendar.id) { mutableStateOf(anchor?.key) }
  var editingColor by remember { mutableStateOf<ColorMeaning?>(null) }
  var editingDate by remember { mutableStateOf<DateRecord?>(null) }
  var pickingDate by remember { mutableStateOf(false) }
  var previewTarget by remember { mutableStateOf<RuleDate?>(null) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PanePadding,
    verticalArrangement = Arrangement.spacedBy(PaneGap),
  ) {
    item {
      DateAdvanceCard(
        project = project,
        busy = busy,
        busyLabel = busyLabel,
        onNextDay = onNextDay,
        onPickDate = { pickingDate = true },
        onOpenAdvice = { previewTarget = it },
        onDismissAdvice = onDismissAdvice,
      )
    }
    if (project.calendars.size > 1) {
      item {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          project.calendars.forEach { entry ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              ModuleChip(
                label = entry.name,
                checked = entry.id == calendar.id,
                onClick = { calendarId = entry.id },
              )
              if (entry.rule != null) {
                Spacer(Modifier.width(3.dp))
                Icon(
                  imageVector = Icons.Default.Update,
                  contentDescription = null,
                  modifier = Modifier.size(12.dp),
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        }
      }
    }
    if (calendar.description.isNotEmpty()) {
      item {
        Text(
          text = calendar.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    calendar.rule?.let { rule ->
      item {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Default.Update,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = "${s["date.rule"]}：${describeRule(rule)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    project.probes.filter { probe ->
      probe.calendarId == calendar.id || probe.calendarName.equals(calendar.name, ignoreCase = true)
    }.forEach { probe ->
      item {
        PanelCard {
          Column {
            Text(
              text = buildString {
                append("${s["date.probe"]}：${probe.year}年${probe.month}月${probe.day}日")
                if (probe.confirmed) {
                  append("（${s["date.probe.confirmed"]}）")
                }
              },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = probe.result.ifBlank { s["date.probe.empty"] },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = {
            if (month > 1) month-- else {
              month = calendar.monthsPerYear
              year--
            }
          },
          modifier = Modifier.size(32.dp),
        ) {
          Icon(Icons.Default.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Text(
          text = "${calendar.name} ${year}年${month}月",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleSmall,
        )
        IconButton(
          onClick = {
            if (month < calendar.monthsPerYear) month++ else {
              month = 1
              year++
            }
          },
          modifier = Modifier.size(32.dp),
        ) {
          Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
        }
      }
    }
    item {
      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        (1..calendar.daysPerMonth).toList().chunked(7).forEach { week ->
          Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            week.forEach { day ->
              val key = dateKey(calendar.id, year, month, day)
              val record = project.dates.find { it.key == key }
              DayCell(
                day = day,
                colorId = record?.colorId,
                hasNote = !record?.note.isNullOrBlank() || !record?.messageIds.isNullOrEmpty(),
                selected = key == selectedKey,
                isCurrent = key == project.currentDateKey,
                onClick = { selectedKey = key },
              )
            }
            repeat(7 - week.size) {
              Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    }
    if (calendar.colors.isNotEmpty()) {
      item {
        PanelCard {
          Column {
            Text(
              text = s["date.legend"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            calendar.colors.forEach { entry ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(6.dp))
                  .clickable { editingColor = entry }
                  .padding(vertical = 4.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(
                  modifier = Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(parseHexColor(entry.color) ?: MaterialTheme.colorScheme.outline)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                  text = entry.meaning.ifBlank { s["date.color.unnamed"] },
                  style = MaterialTheme.typography.bodySmall,
                  color = if (entry.meaning.isBlank()) {
                    MaterialTheme.colorScheme.primary
                  } else {
                    MaterialTheme.colorScheme.onSurface
                  },
                  modifier = Modifier.weight(1f),
                )
                Icon(
                  imageVector = Icons.Outlined.Edit,
                  contentDescription = s["date.editColor"],
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(13.dp),
                )
              }
            }
          }
        }
      }
    }
    item {
      val record = project.dates.find { it.key == selectedKey }
      DateDetail(
        project = project,
        record = record,
        onEditRecord = { editingDate = it },
        onSetCurrent = { onUpdateDateRecord(it.key, it.label, it.note, true) },
        onJump = onJump,
      )
    }
  }

  editingColor?.let { target ->
    var meaning by remember(target.color) { mutableStateOf(target.meaning) }
    AlertDialog(
      onDismissRequest = { editingColor = null },
      title = { Text("${s["date.editColor"]} (${target.color})") },
      text = {
        OutlinedTextField(
          value = meaning,
          onValueChange = { meaning = it },
          label = { Text(s["date.legend"]) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          onUpdateColorMeaning(calendar.id, target.color, meaning)
          editingColor = null
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { editingColor = null }) { Text(s["common.cancel"]) }
      },
    )
  }

  editingDate?.let { target ->
    var label by remember(target.key) { mutableStateOf(target.label) }
    var note by remember(target.key) { mutableStateOf(target.note) }
    var setCurrent by remember(target.key) { mutableStateOf(target.key == project.currentDateKey) }
    AlertDialog(
      onDismissRequest = { editingDate = null },
      title = { Text(s["date.editRecord"]) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text(s["tab.date"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(s["date.note"]) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(s["date.setCurrent"], style = MaterialTheme.typography.bodySmall)
            Switch(checked = setCurrent, onCheckedChange = { setCurrent = it })
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          onUpdateDateRecord(target.key, label, note, setCurrent)
          editingDate = null
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { editingDate = null }) { Text(s["common.cancel"]) }
      },
    )
  }

  if (pickingDate) {
    SkipDatePickerDialog(
      project = project,
      calendar = calendar,
      onDismiss = { pickingDate = false },
      onPick = { point ->
        pickingDate = false
        previewTarget = point
      },
    )
  }

  previewTarget?.let { target ->
    val preview = remember(project, calendar.id, target) { previewDateSkip(project, target, calendar) }
    if (preview == null) {
      // 目标日期不晚于当前日期：没得跳，直接把预览收掉
      LaunchedEffect(target) { previewTarget = null }
    } else {
      SkipPreviewDialog(
        preview = preview,
        busy = busy,
        onDismiss = { previewTarget = null },
        onConfirm = {
          previewTarget = null
          onSkipToDate(calendar.id, target.year, target.month, target.day)
        },
      )
    }
  }
}

@Composable
private fun RowScope.DayCell(
  day: Int,
  colorId: String?,
  hasNote: Boolean,
  selected: Boolean,
  isCurrent: Boolean,
  onClick: () -> Unit,
) {
  val parsed = parseHexColor(colorId)
  val background = parsed ?: MaterialTheme.colorScheme.surfaceContainerHigh
  val fgColor = if (parsed != null) contrastTextFor(parsed) else MaterialTheme.colorScheme.onSurface
  Box(
    modifier = Modifier
      .weight(1f)
      .aspectRatio(1f)
      .clip(RoundedCornerShape(6.dp))
      .background(background)
      .then(
        if (selected) {
          Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
        } else {
          Modifier
        }
      )
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = day.toString(),
      style = MaterialTheme.typography.labelSmall,
      color = fgColor,
    )
    if (isCurrent) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(2.dp)
          .size(5.dp)
          .clip(RoundedCornerShape(3.dp))
          .background(if (parsed != null) fgColor else MaterialTheme.colorScheme.primary)
      )
    } else if (hasNote) {
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = 2.dp)
          .size(4.dp)
          .clip(RoundedCornerShape(2.dp))
          .background(fgColor.copy(alpha = 0.65f))
      )
    }
  }
}

@Composable
private fun DateDetail(
  project: Project,
  record: DateRecord?,
  onEditRecord: (DateRecord) -> Unit,
  onSetCurrent: (DateRecord) -> Unit,
  onJump: (String) -> Unit,
) {
  val s = LocalStrings.current
  if (record == null) {
    PanelCard {
      Text(
        text = s["common.empty"],
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    return
  }
  val calendar = project.calendars.find { it.id == record.calendarId }
  val meaning = calendar?.colors?.find { it.color == record.colorId }?.meaning
  val messages = project.messages.filter { record.messageIds.contains(it.id) }
  val bodyRecords = project.bodyRecords.filter { it.dateKey == record.key }
  val diary = project.diary.filter { it.dateKey == record.key }

  PanelCard {
    Column {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(record.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (record.key == project.currentDateKey) {
          Text(
            text = s["date.current"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
              .clip(RoundedCornerShape(100))
              .background(MaterialTheme.colorScheme.primaryContainer)
              .padding(horizontal = 6.dp, vertical = 1.dp),
          )
        } else {
          TextButton(onClick = { onSetCurrent(record) }) {
            Text(s["date.setCurrent"], style = MaterialTheme.typography.labelSmall)
          }
        }
        IconButton(onClick = { onEditRecord(record) }, modifier = Modifier.size(28.dp)) {
          Icon(Icons.Outlined.Edit, contentDescription = s["date.editRecord"], modifier = Modifier.size(15.dp))
        }
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text = "${s["date.legend"]}：${if (record.colorId == null) {
          s["date.noColor"]
        } else {
          meaning?.takeIf { it.isNotBlank() } ?: s["date.color.unnamed"]
        }}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (record.note.isNotEmpty()) {
        Text("${s["date.note"]}：${record.note}", style = MaterialTheme.typography.bodySmall)
      }
      if (messages.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = s["date.messages"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        messages.forEach { message ->
          Text(
            text = message.content.take(60).replace("\n", " "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onJump(message.id) }
              .padding(vertical = 3.dp),
          )
        }
      }
      if (bodyRecords.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = s["date.body"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        bodyRecords.forEach { entry ->
          Text(
            text = entry.summary.ifBlank { entry.organs.joinToString("；") { "${it.name} ${it.status}" } },
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
      if (diary.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = s["date.diary"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        diary.forEach { entry ->
          Text(
            text = "${entry.title.ifBlank { s["diary.untitled"] }}：${entry.content.take(60)}",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
    }
  }
}
