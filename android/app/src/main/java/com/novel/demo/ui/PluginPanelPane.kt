package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novel.demo.data.Project
import com.novel.demo.plugin.PluginBindings
import com.novel.demo.plugin.PluginCalendarDay
import com.novel.demo.plugin.PluginComponent
import com.novel.demo.plugin.PluginGauge
import com.novel.demo.plugin.PluginPanel
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.PluginStatus
import com.novel.demo.plugin.calendarDaysOf
import com.novel.demo.plugin.plainPairsOf

/**
 * 插件自己声明的面板：显示这个插件在被绑定角色身上留下了什么。
 *
 * 面板不另存一份数据，它看的就是角色面板里的条目——
 * 插件写进去的词条，这里原样摆出来，一眼能看出插件到底做了什么。
 *
 * 摆法：上面一张面板说明卡（哪个插件、这个面板看什么、绑了几个人、留了几条词条），
 * 下面每个被绑定的角色一张卡；角色卡里的词条按插件写的格式拆开，
 * 有数值的画成进度条，「阶段：卵泡期」这种摆成小标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginPanelPane(
  project: Project,
  spec: PluginSpec,
  panel: PluginPanel,
) {
  val s = LocalStrings.current
  val rows = remember(project, spec, panel) { PluginBindings.panelRows(project, spec, panel) }
  val entryCount = rows.sumOf { it.organs.size }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PanePadding,
    verticalArrangement = Arrangement.spacedBy(PaneGap),
  ) {
    item { PanelIntroCard(spec = spec, panel = panel, boundCount = rows.size, entryCount = entryCount) }
    if (rows.isEmpty()) {
      item {
        PanelCard {
          Text(
            text = s["plugin.panel.empty"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    items(rows, key = { it.characterId }) { row ->
      CharacterPanelCard(project, row)
    }
  }
}

/** 面板说明卡：这个面板是谁的、看什么、绑了几个人、留了几条词条 */
@Composable
private fun PanelIntroCard(spec: PluginSpec, panel: PluginPanel, boundCount: Int, entryCount: Int) {
  val s = LocalStrings.current
  PanelCard {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Outlined.Extension,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
          )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = panel.title.ifBlank { spec.name },
            style = MaterialTheme.typography.titleSmall,
          )
          Text(
            text = "${s["plugin.panel.from"]}${spec.name}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (panel.description.isNotBlank()) {
        Text(
          text = panel.description,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CountPill(s["plugin.panel.bound"], boundCount)
        CountPill(s["plugin.panel.entries"], entryCount)
      }
    }
  }
}

/** 统计小胶囊：标签 + 数字 */
@Composable
private fun CountPill(label: String, value: Int) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.width(5.dp))
    Text(
      text = value.toString(),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
    )
  }
}

/** 一个被绑定的角色：头像 + 名字 + 身份，下面是插件在它身上留下的词条 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CharacterPanelCard(project: Project, row: PluginBindings.PanelRow) {
  val s = LocalStrings.current
  PanelCard {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = row.characterName.take(1),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
        Spacer(Modifier.width(8.dp))
        Text(
          text = row.characterName,
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        if (row.role.isNotBlank()) {
          Text(
            text = row.role,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      if (row.organs.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          row.organs.forEach { organ -> OrganGauge(project, organ.name, organ.parsed) }
        }
      }
      row.fields.forEach { (key, value) ->
        if (key != "organs" && key != "role") {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = PluginBindings.fieldLabel(key),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = value, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
      if (row.fields.isEmpty() && row.organs.isEmpty()) {
        Text(
          text = s["plugin.panel.noEntry"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** 一条词条：名字 + 进度条 + 数值 + 描述，下面跟着一排键值对标签 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrganGauge(project: Project, name: String, status: PluginStatus) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = name,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.width(64.dp),
      )
      if (status.hasValue) {
        LevelBar(status.fraction)
        Spacer(Modifier.width(8.dp))
        Text(
          text = amountText(status.value ?: 0, status.max),
          style = MaterialTheme.typography.labelSmall,
          color = levelColor(status.fraction),
        )
      }
      if (status.text.isNotBlank()) {
        Spacer(Modifier.width(8.dp))
        Text(
          text = status.text,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
      }
    }
    // 插件写下的日历预览：往后一个月的经期状态，画成月历
    // 按项目日历的形状核对日期：每月三十天的日历里没有 31 号那种日子
    val shape = project.calendars.firstOrNull()
    val monthsPerYear = shape?.monthsPerYear?.coerceAtLeast(1) ?: 0
    val daysPerMonth = shape?.daysPerMonth?.coerceAtLeast(1) ?: 0
    val days = calendarDaysOf(status, monthsPerYear, daysPerMonth)
    if (days.isNotEmpty()) {
      CalendarGrid(project = project, days = days)
    }
    // 带数的键值对：分泌物量这种，画成一条小进度条
    if (status.gauges.isNotEmpty()) {
      Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(start = 64.dp),
      ) {
        status.gauges.forEach { gauge -> GaugeRow(gauge) }
      }
    }
    // 成分：插件把总量拆成几份时写的，每份一条「占多少」的条
    if (status.components.isNotEmpty()) {
      val groups = status.components.groupBy { it.group }
      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(start = 64.dp),
      ) {
        groups.forEach { (group, items) ->
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = group,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            items.forEach { component -> ComponentRow(component) }
          }
        }
      }
    }
    // 日历预览的那几天已经画成月历了，这里不再摆成一行行标签
    val pairs = plainPairsOf(status, monthsPerYear, daysPerMonth)
    if (pairs.isNotEmpty()) {
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(start = 64.dp),
      ) {
        pairs.forEach { (key, value) -> PairChip(key, value) }
      }
    }
  }
}

/**
 * 月历的格子怎么排。
 *
 * 每一格是一天，格子前面留的空位是这个月一号落在星期几：
 * 日历里第几天落在星期几，是按日历形状算的，不按现实里的日历。
 *
 * @param days 这个月要画的那几天
 * @param monthsPerYear 日历一年几个月
 * @param daysPerMonth 日历每月几天
 * @return 排好的格子：前面的空位用 null 占位，每七天一行
 */
fun calendarCells(
  days: List<PluginCalendarDay>,
  monthsPerYear: Int,
  daysPerMonth: Int,
): List<List<PluginCalendarDay?>> {
  val firstIndex = days.minByOrNull { it.year * monthsPerYear + it.month }?.let {
    (it.year * monthsPerYear + (it.month - 1)) * daysPerMonth
  } ?: 0
  // 一号前面留几个空位：按日历形状算它落在星期几
  val offset = ((firstIndex % 7) + 7) % 7
  val cells: List<PluginCalendarDay?> = List(offset) { null } + days.sortedBy { it.day }
  return cells.chunked(7).map { week ->
    week + List(7 - week.size) { null }
  }
}

/**
 * 月历：插件写下的往后一个月的状态。
 *
 * 每一格是一天，格子上写那天的状态；经期、易孕期、排卵日用不同的颜色标出来。
 * 星期按项目的日历形状排：日历里第几天落在星期几，是按这个算的。
 */
@Composable
private fun CalendarGrid(project: Project, days: List<PluginCalendarDay>) {
  val shape = project.calendars.firstOrNull()
  val monthsPerYear = shape?.monthsPerYear?.coerceAtLeast(1) ?: 12
  val daysPerMonth = shape?.daysPerMonth?.coerceAtLeast(1) ?: 30
  val months = days.groupBy { it.year to it.month }
  Column(
    modifier = Modifier.padding(start = 64.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    months.forEach { (yearMonth, list) ->
      val (year, month) = yearMonth
      Text(
        text = "${year}年${month}月",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(modifier = Modifier.fillMaxWidth()) {
        WEEK_LABELS.forEach { label ->
          Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
          )
        }
      }
      calendarCells(list, monthsPerYear, daysPerMonth).forEach { week ->
        Row(modifier = Modifier.fillMaxWidth()) {
          week.forEach { cell ->
            Box(
              modifier = Modifier
                .weight(1f)
                .height(38.dp),
              contentAlignment = Alignment.Center,
            ) {
              if (cell != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Text(
                    text = cell.day.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                  )
                  Text(
                    text = cell.status,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.sp,
                    color = calendarStatusColor(cell.status),
                    maxLines = 1,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

/** 星期头 */
private val WEEK_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

/** 月历里那天的状态用什么颜色 */
@Composable
private fun calendarStatusColor(status: String): Color = when {
  status.contains("经期") -> MaterialTheme.colorScheme.error
  status.contains("排卵") -> MaterialTheme.colorScheme.tertiary
  status.contains("易孕") -> MaterialTheme.colorScheme.primary
  else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 一个带数的键值对：「分泌物 29/100 透明稀薄」 */
@Composable
private fun GaugeRow(gauge: PluginGauge) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = gauge.key,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.width(64.dp),
      )
      LevelBar(gauge.fraction, width = 56.dp)
      Spacer(Modifier.width(8.dp))
      Text(
        text = amountText(gauge.value, gauge.max),
        style = MaterialTheme.typography.labelSmall,
        color = levelColor(gauge.fraction),
      )
    }
    // 说明另起一行：跟条挤在一行里容易被折成两半
    if (gauge.text.isNotBlank()) {
      Text(
        text = gauge.text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 64.dp),
      )
    }
  }
}

/** 一个成分：名字 + 条 + 「多少占多少（百分之几）」 */
@Composable
private fun ComponentRow(component: PluginComponent) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = component.name,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.width(64.dp),
      )
      // 成分的条用同一个颜色：它表示「占多少」，不是「有多危险」
      LevelBar(component.fraction, width = 56.dp, color = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text(
        text = if (component.max > 0) {
          "${component.value}/${component.max}（${component.percent}%）"
        } else {
          // 没有分母就不写百分比，也不编一个分母出来
          "${component.value}"
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    if (component.text.isNotBlank()) {
      Text(
        text = component.text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 64.dp),
      )
    }
  }
}

/** 数值条：低绿、中黄、高红 */
@Composable
private fun LevelBar(fraction: Float, width: Dp = 72.dp, color: Color = Color.Unspecified) {
  val fill = if (color == Color.Unspecified) levelColor(fraction) else color
  Box(
    modifier = Modifier
      .width(width)
      .height(6.dp)
      .clip(RoundedCornerShape(3.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHighest),
  ) {
    Box(
      modifier = Modifier
        .fillMaxHeight()
        .fillMaxWidth(fraction)
        .clip(RoundedCornerShape(3.dp))
        .background(fill),
    )
  }
}

/** 键值对小标签：「阶段 卵泡期」 */
@Composable
private fun PairChip(key: String, value: String) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(100))
      .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
      .padding(horizontal = 8.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = key,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.width(4.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary,
    )
  }
}

/** 数值越高越要显眼 */
@Composable
private fun levelColor(fraction: Float): Color = when {
  fraction >= 0.7f -> MaterialTheme.colorScheme.error
  fraction >= 0.4f -> Color(0xFFF59E0B)
  else -> Color(0xFF10B981)
}

/** 数值怎么写：没有分母就只写数值，不编一个分母出来 */
private fun amountText(value: Int, max: Int): String =
  if (max > 0) "$value/$max" else "$value"
