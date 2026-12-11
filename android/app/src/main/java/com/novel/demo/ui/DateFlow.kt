package com.novel.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novel.demo.data.Calendar
import com.novel.demo.data.DateAdviceKind
import com.novel.demo.data.Project
import com.novel.demo.novel.CharacterState
import com.novel.demo.novel.DatePreview
import com.novel.demo.novel.DayState
import com.novel.demo.novel.RuleDate
import com.novel.demo.novel.currentCalendarOf
import com.novel.demo.novel.dateAtIndex
import com.novel.demo.novel.dateIndexOf
import com.novel.demo.novel.isDayCrowded
import com.novel.demo.novel.nextDateOf
import com.novel.demo.novel.roundsOnCurrentDate

/**
 * 日期面板顶部的「推进日期」卡片。
 *
 * 日期只有用户能改：这里是把日期往后推的唯一入口。模型给了建议、或者今天已经写得太多时，
 * 卡片会把理由说出来；用户可以进入下一天、跳到别的日期（先预览），或者把建议忽略掉。
 */
@Composable
internal fun DateAdvanceCard(
  project: Project,
  busy: Boolean,
  busyLabel: String = "",
  onNextDay: () -> Unit,
  onPickDate: () -> Unit,
  onOpenAdvice: (RuleDate) -> Unit,
  onDismissAdvice: () -> Unit,
) {
  val s = LocalStrings.current
  val calendar = currentCalendarOf(project) ?: return
  val current = project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id } ?: return
  val rounds = roundsOnCurrentDate(project)
  val advice = project.dateAdvice
  val crowded = isDayCrowded(project)
  val adviceDate = advice
    ?.takeIf { it.calendarId == calendar.id }
    ?.let { RuleDate(it.year, it.month, it.day) }
    ?.takeIf { dateIndexOf(calendar, it) > dateIndexOf(calendar, RuleDate(current.year, current.month, current.day)) }

  PanelCard {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = s["dateflow.title"],
        style = MaterialTheme.typography.titleSmall,
      )
      Text(
        text = "${current.label} · ${s["dateflow.today"]} $rounds ${s["app.unit.rounds"]}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      when {
        advice != null && advice.kind == DateAdviceKind.NEXT -> {
          Text(
            text = s["dateflow.advice.next"] + advice.reason.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        advice != null -> {
          Text(
            text = "${s["dateflow.advice.skip"]} ${advice.year}年${advice.month}月${advice.day}日" +
              advice.reason.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        crowded -> {
          Text(
            text = s["dateflow.crowded"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(onClick = onNextDay, enabled = !busy) {
          Text(s["dateflow.next"])
        }
        OutlinedButton(onClick = onPickDate, enabled = !busy) {
          Text(s["dateflow.pick"])
        }
        if (advice != null && advice.kind == DateAdviceKind.SKIP && adviceDate != null) {
          TextButton(onClick = { onOpenAdvice(adviceDate) }, enabled = !busy) {
            Text(s["dateflow.advice.open"])
          }
        }
        if (advice != null) {
          TextButton(onClick = onDismissAdvice, enabled = !busy) {
            Text(s["dateflow.dismiss"])
          }
        }
      }
      if (busy) {
        if (busyLabel.isNotEmpty()) {
          // 正在补日记或写过渡段：转圈 + 说明，别让人以为按钮没按上
          LoadingHint(text = busyLabel)
        } else {
          Text(
            text = s["dateflow.busy"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

/** 选一个要跳到的日子：快捷按钮 + 年月日微调 */
@Composable
internal fun SkipDatePickerDialog(
  project: Project,
  calendar: Calendar,
  onDismiss: () -> Unit,
  onPick: (RuleDate) -> Unit,
) {
  val s = LocalStrings.current
  val current = project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id }
    ?: project.dates.filter { it.calendarId == calendar.id }
      .maxByOrNull { dateIndexOf(calendar, RuleDate(it.year, it.month, it.day)) }
  val base = current?.let { RuleDate(it.year, it.month, it.day) } ?: RuleDate(1, 1, 1)
  val baseIndex = dateIndexOf(calendar, base)
  var year by remember { mutableStateOf(base.year) }
  var month by remember { mutableStateOf(base.month) }
  var day by remember { mutableStateOf(base.day) }
  val target = RuleDate(
    year = year,
    month = month.coerceIn(1, calendar.monthsPerYear),
    day = day.coerceIn(1, calendar.daysPerMonth),
  )
  val ahead = dateIndexOf(calendar, target) - baseIndex

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["dateflow.pick.title"]) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "${s["date.current"]}：${current?.label ?: s["common.empty"]}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(1, 3, 7, 30).forEach { offset ->
            val point = dateAtIndex(calendar, baseIndex + offset)
            ModuleChip(
              label = if (offset == 1) s["dateflow.next"] else "$offset${s["dateflow.days.later"]}",
              checked = dateIndexOf(calendar, target) == baseIndex + offset,
              onClick = {
                year = point.year
                month = point.month
                day = point.day
              },
            )
          }
        }
        StepperRow(
          label = s["dateflow.year"],
          value = year,
          onChange = { year = it },
        )
        StepperRow(
          label = s["dateflow.month"],
          value = month,
          onChange = { month = it.coerceIn(1, calendar.monthsPerYear) },
        )
        StepperRow(
          label = s["dateflow.day"],
          value = day,
          onChange = { day = it.coerceIn(1, calendar.daysPerMonth) },
        )
        Text(
          text = if (ahead > 0) {
            "${s["dateflow.pick.ahead"]} $ahead ${s["dateflow.days"]}"
          } else {
            s["dateflow.pick.behind"]
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (ahead > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onPick(target) }, enabled = ahead > 0) {
        Text(s["dateflow.pick.preview"])
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

@Composable
private fun StepperRow(label: String, value: Int, onChange: (Int) -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    IconButton(onClick = { onChange(value - 1) }, modifier = Modifier.size(32.dp)) {
      Icon(Icons.Default.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    Text(
      text = value.toString(),
      style = MaterialTheme.typography.titleSmall,
      modifier = Modifier.width(56.dp),
    )
    IconButton(onClick = { onChange(value + 1) }, modifier = Modifier.size(32.dp)) {
      Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
    }
  }
}

/**
 * 跳过日期之前的预览：被跳过的每一天在日历上是什么状态、目标那天各个角色是什么状态。
 *
 * 用户看完才决定要不要跳；确认之后应用才把日期挪过去，并让模型补被跳过那几天的日记。
 */
@Composable
internal fun SkipPreviewDialog(
  preview: DatePreview,
  busy: Boolean,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  val s = LocalStrings.current
  val skipped = preview.days.dropLast(1)
  val target = preview.targetDay
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text("${s["dateflow.skip.title"]} → ${target.label}")
    },
    text = {
      Column(
        modifier = Modifier
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        SectionTitle(s["dateflow.skip.calendar"])
        DayStateBlock(target)

        SectionTitle("${s["dateflow.skip.days"]}（${skipped.size}）")
        if (skipped.isEmpty()) {
          Text(
            text = s["dateflow.skip.days.none"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          skipped.take(12).forEach { day -> DayStateBlock(day) }
          if (skipped.size > 12) {
            Text(
              text = "… ${s["dateflow.skip.more"]} ${skipped.size - 12} ${s["dateflow.days"]}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (preview.truncated) {
            Text(
              text = s["dateflow.skip.truncated"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }

        SectionTitle(s["dateflow.skip.characters"])
        if (preview.characters.isEmpty()) {
          Text(
            text = s["dateflow.skip.characters.none"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          preview.characters.forEach { state -> CharacterStateBlock(state) }
        }

        if (preview.bodyRecord != null) {
          SectionTitle(s["dateflow.skip.body"])
          Text(
            text = preview.bodyRecord.summary.ifBlank { s["common.empty"] },
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onConfirm, enabled = !busy) {
        Text(
          if (skipped.isEmpty()) {
            s["dateflow.skip.confirm"]
          } else {
            "${s["dateflow.skip.confirm"]}（${s["dateflow.skip.diary"]} ${skipped.size}）"
          },
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

@Composable
private fun SectionTitle(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelLarge,
    fontWeight = FontWeight.SemiBold,
  )
}

@Composable
private fun DayStateBlock(day: DayState) {
  val s = LocalStrings.current
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(text = day.label, style = MaterialTheme.typography.bodyMedium)
    Text(
      text = day.computed,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val existing = day.existing
    if (existing != null && existing.note.isNotBlank()) {
      Text(
        text = "${s["date.note"]}：${existing.note}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (day.diaries.isNotEmpty()) {
      Text(
        text = "${s["date.diary"]}：${day.diaries.size}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    Spacer(Modifier.height(2.dp))
  }
}

@Composable
private fun CharacterStateBlock(state: CharacterState) {
  val s = LocalStrings.current
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = state.name + state.role.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = if (state.fromRecord) s["dateflow.skip.character.record"] else s["dateflow.skip.character.current"],
        style = MaterialTheme.typography.labelSmall,
        color = if (state.fromRecord) {
          MaterialTheme.colorScheme.primary
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
      )
    }
    if (state.summary.isNotBlank()) {
      Text(
        text = state.summary,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    state.organs.take(6).forEach { organ ->
      Text(
        text = "· ${organ.name}：${organ.status.ifBlank { "（未描述）" }}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp),
      )
    }
  }
}

/** 下一个要预览的日子：模型建议的那天 */
internal fun adviceTargetOf(project: Project): RuleDate? {
  val advice = project.dateAdvice ?: return null
  if (advice.kind != DateAdviceKind.SKIP) {
    return null
  }
  return RuleDate(advice.year, advice.month, advice.day)
}

/** 进入下一天的目标日期 */
internal fun nextDayTargetOf(project: Project): RuleDate? {
  val calendar = currentCalendarOf(project) ?: return null
  val current = project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id } ?: return null
  return nextDateOf(calendar, RuleDate(current.year, current.month, current.day))
}
