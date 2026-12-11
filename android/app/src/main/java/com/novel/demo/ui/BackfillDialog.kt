package com.novel.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.novel.demo.data.Project
import com.novel.demo.llm.ModelInfo
import com.novel.demo.novel.BackfillSpec
import com.novel.demo.novel.BackfillType
import com.novel.demo.novel.CalendarSpec
import com.novel.demo.novel.parseDateRange

/** 类型在界面上的名字 */
private fun typeLabel(s: Strings, type: BackfillType): String = s["backfill.type.${type.name}"]

/** 这次能补的类型：身体与日记只有对应模块开着才有意义 */
internal fun backfillTypesOf(project: Project): List<BackfillType> = buildList {
  add(BackfillType.CHARACTER)
  add(BackfillType.RELATION)
  add(BackfillType.ENVIRONMENT)
  add(BackfillType.ITEM)
  add(BackfillType.CALENDAR)
  add(BackfillType.DATE)
  add(BackfillType.WORLDVIEW)
  if (project.options.body) {
    add(BackfillType.BODY)
  }
  if (project.options.diary) {
    add(BackfillType.DIARY)
  }
}

/**
 * 补全对话框：选一个模型，再勾要补哪几类数据。
 * 没勾的类型不会进提示词，模型即使顺手写了也不会落库。
 *
 * 勾了「日历」还能指定这个日历的设定（名字、说明、每年月数、每月天数），
 * 勾了「日期」还能限定只生成某段时间的日期；颜色含义表可以要求重填，
 * 重填时同一种颜色改写含义，模型没提到的旧颜色保留。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackfillDialog(
  project: Project,
  currentModel: String,
  fetchModels: suspend () -> List<ModelInfo>,
  busy: Boolean,
  onDismiss: () -> Unit,
  onConfirm: (model: String, types: Set<BackfillType>, spec: BackfillSpec) -> Unit,
) {
  val s = LocalStrings.current
  val available = remember(project.options) { backfillTypesOf(project) }
  var model by remember { mutableStateOf(currentModel) }
  var models by remember { mutableStateOf<List<ModelInfo>>(emptyList()) }
  var loading by remember { mutableStateOf(true) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var selected by remember { mutableStateOf(available.toSet()) }

  // 指定日历
  var calendarName by remember { mutableStateOf("") }
  var calendarDescription by remember { mutableStateOf("") }
  var monthsPerYear by remember { mutableStateOf("") }
  var daysPerMonth by remember { mutableStateOf("") }
  var refillColors by remember { mutableStateOf(false) }
  // 日期范围
  var rangeFrom by remember { mutableStateOf("") }
  var rangeTo by remember { mutableStateOf("") }

  LaunchedEffect(Unit) {
    loading = true
    runCatching { fetchModels() }
      .onSuccess {
        models = it
        loadError = null
      }
      .onFailure { loadError = it.message ?: s["backfill.models.failed"] }
    loading = false
  }

  val range = parseDateRange(rangeFrom, rangeTo)
  val rangeBroken = (rangeFrom.isNotBlank() || rangeTo.isNotBlank()) && range == null

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["backfill.title"]) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
          text = s["backfill.model"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
          value = model,
          onValueChange = { model = it },
          singleLine = true,
          label = { Text(s["settings.modelName"]) },
        )
        Spacer(Modifier.height(6.dp))
        when {
          loading -> Text(
            text = s["settings.modelList.loading"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          loadError != null -> Text(
            text = "${s["backfill.models.failed"]}$loadError",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
          )
          models.isEmpty() -> Text(
            text = s["settings.modelList.empty"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          else -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            models.forEach { info ->
              ModuleChip(
                label = info.id,
                checked = info.id == model,
                onClick = { model = info.id },
              )
            }
          }
        }

        Spacer(Modifier.height(12.dp))
        Text(
          text = s["backfill.types"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          available.forEach { type ->
            val checked = type in selected
            ModuleChip(
              label = typeLabel(s, type),
              checked = checked,
              onClick = {
                selected = if (checked) selected - type else selected + type
              },
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = s["backfill.types.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 2.dp),
        )

        // 指定日历：告诉模型要建哪个历法、每年几个月、每月几天
        if (BackfillType.CALENDAR in selected) {
          Spacer(Modifier.height(14.dp))
          Text(
            text = s["backfill.calendar.section"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(4.dp))
          OutlinedTextField(
            value = calendarName,
            onValueChange = { calendarName = it },
            singleLine = true,
            label = { Text(s["backfill.calendar.name"]) },
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(4.dp))
          OutlinedTextField(
            value = calendarDescription,
            onValueChange = { calendarDescription = it },
            singleLine = true,
            label = { Text(s["backfill.calendar.description"]) },
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(4.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = monthsPerYear,
              onValueChange = { monthsPerYear = it.filter { ch -> ch.isDigit() }.take(3) },
              singleLine = true,
              label = { Text(s["backfill.calendar.monthsPerYear"]) },
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = daysPerMonth,
              onValueChange = { daysPerMonth = it.filter { ch -> ch.isDigit() }.take(3) },
              singleLine = true,
              label = { Text(s["backfill.calendar.daysPerMonth"]) },
              modifier = Modifier.weight(1f),
            )
          }
          Spacer(Modifier.height(6.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = refillColors, onCheckedChange = { refillColors = it })
            Spacer(Modifier.width(8.dp))
            Text(
              text = s["backfill.calendar.refill"],
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(
            text = s["backfill.calendar.refill.hint"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        // 日期范围：只生成这段时间里的日期
        if (BackfillType.DATE in selected) {
          Spacer(Modifier.height(14.dp))
          Text(
            text = s["backfill.date.range"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(4.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = rangeFrom,
              onValueChange = { rangeFrom = it },
              singleLine = true,
              label = { Text(s["backfill.date.range.from"]) },
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = rangeTo,
              onValueChange = { rangeTo = it },
              singleLine = true,
              label = { Text(s["backfill.date.range.to"]) },
              modifier = Modifier.weight(1f),
            )
          }
          Text(
            text = if (rangeBroken) s["backfill.date.range.invalid"] else s["backfill.date.range.hint"],
            style = MaterialTheme.typography.labelSmall,
            color = if (rangeBroken) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
          )
          if (busy) {
            Spacer(Modifier.height(10.dp))
            // 补全要跑一整轮模型：不给点动静，用户还以为按钮没按上
            LoadingHint(text = s["loading.backfilling"])
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        enabled = !busy && !rangeBroken && selected.isNotEmpty() && model.isNotBlank(),
        onClick = {
          val spec = BackfillSpec(
            // 没勾的类型不带要求过去，免得没勾也改数据
            calendar = calendarName.trim().takeIf { it.isNotEmpty() && BackfillType.CALENDAR in selected }?.let {
              CalendarSpec(
                name = it,
                description = calendarDescription.trim(),
                monthsPerYear = monthsPerYear.toIntOrNull(),
                daysPerMonth = daysPerMonth.toIntOrNull(),
              )
            },
            range = if (BackfillType.DATE in selected) range else null,
            refillColors = refillColors && BackfillType.CALENDAR in selected,
          )
          onConfirm(model.trim(), selected, spec)
        },
      ) { Text(s["backfill.start"]) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}
