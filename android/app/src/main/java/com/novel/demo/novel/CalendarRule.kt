package com.novel.demo.novel

import com.novel.demo.data.Calendar
import com.novel.demo.data.CalendarProbe
import com.novel.demo.data.CalendarRule

/** 日历里的一个日子：年、月、日 */
data class RuleDate(val year: Int, val month: Int, val day: Int)

/** 一个日子在这个日历里的序号 */
private fun indexOf(months: Int, days: Int, year: Int, month: Int, day: Int): Int {
  val safeMonth = month.coerceIn(1, months)
  val safeDay = day.coerceIn(1, days)
  return year * months * days + (safeMonth - 1) * days + (safeDay - 1)
}

private fun yearOf(months: Int, days: Int, index: Int): Int = Math.floorDiv(index, months * days)

private fun monthOf(months: Int, days: Int, index: Int): Int {
  val rest = Math.floorMod(index, months * days)
  return rest / days + 1
}

private fun dateOf(months: Int, days: Int, index: Int): RuleDate {
  val year = yearOf(months, days, index)
  val rest = Math.floorMod(index, months * days)
  val month = rest / days + 1
  val day = rest % days + 1
  return RuleDate(year, month, day)
}

/**
 * 规则命中的日子序号：落在 [fromIndex, toIndex] 之间的都算数。
 *
 * - cycle：每隔 everyDays 天一次，起点是规则写的起始日；
 * - monthly：每月固定的那几天；
 * - note：只记一句规则，算不出日子。
 */
private fun ruleIndices(
  months: Int,
  days: Int,
  rule: CalendarRule,
  fromIndex: Int,
  toIndex: Int,
): List<Int> {
  if (toIndex < fromIndex) {
    return emptyList()
  }
  val indices = mutableListOf<Int>()
  val startIndex = indexOf(months, days, rule.startYear, rule.startMonth, rule.startDay)
  when (rule.kind) {
    "cycle" -> {
      val every = rule.everyDays.coerceIn(1, 400)
      var index = startIndex
      // 起点早于下界时往后取到第一个落在区间里的周期点，周期相位不变
      if (index < fromIndex) {
        val steps = (fromIndex - index + every - 1) / every
        index += steps * every
      }
      var guard = 0
      while (index <= toIndex && guard < MAX_RULE_DATES) {
        indices += index
        index += every
        guard++
      }
    }
    "monthly" -> {
      val daysOfMonth = rule.daysOfMonth.filter { it in 1..days }.distinct().sorted()
      if (daysOfMonth.isNotEmpty()) {
        // 从「规则起始月」与「区间下界所在月」里较晚的那个月开始
        val ruleMonth = indexOf(months, days, rule.startYear, rule.startMonth, 1)
        val fromMonth = indexOf(months, days, yearOf(months, days, fromIndex), monthOf(months, days, fromIndex), 1)
        var monthStart = maxOf(ruleMonth, fromMonth)
        var guard = 0
        while (guard < MAX_RULE_DATES) {
          daysOfMonth.forEach { day ->
            val index = monthStart + (day - 1)
            if (index in fromIndex..toIndex && guard < MAX_RULE_DATES) {
              indices += index
              guard++
            }
          }
          monthStart += days
          if (monthStart > toIndex) {
            break
          }
        }
      }
    }
    else -> Unit
  }
  return indices
}

/**
 * 按规则算出这个日历该有的日期。
 *
 * - cycle：每隔 [CalendarRule.everyDays] 天一次，从起点开始，按这个日历自己的月长与年长推算；
 * - monthly：每月里的固定几天；
 * - note：只记一句规则，算不出日期（日期仍由模型给）。
 *
 * [until] 是截止日：算到这一天为止（含）。没有截止日就按「从起点开始的一个日历年」算。
 * [within] 是可选的范围：只在这段里算，范围外的日子不生成（补全时用户限定了范围就用它）。
 */
fun calendarRuleDates(
  calendar: Calendar,
  rule: CalendarRule,
  until: RuleDate?,
  within: DateRange? = null,
): List<RuleDate> {
  val months = calendar.monthsPerYear.coerceIn(1, 100)
  val days = calendar.daysPerMonth.coerceIn(1, 400)
  val yearLength = months * days
  val startIndex = indexOf(months, days, rule.startYear, rule.startMonth, rule.startDay)

  // 没有截止日就按「从起点开始的一个日历年」算：起点那天算起，本年的最后一天为止
  var limit = until?.let { indexOf(months, days, it.year, it.month, it.day) } ?: (startIndex + yearLength - 1)
  var lower = 0
  within?.let { range ->
    val from = indexOf(months, days, range.from.year, range.from.month, range.from.day)
    val to = indexOf(months, days, range.to.year, range.to.month, range.to.day)
    if (to < limit) limit = to
    if (from > lower) lower = from
  }
  val from = maxOf(startIndex, lower)
  return ruleIndices(months, days, rule, from, limit).map { dateOf(months, days, it) }
}

/** 最多算多少天，防止规则写歪了把项目撑爆 */
private const val MAX_RULE_DATES = 400

/** 这个日子在日历里的序号：日期流程（进入下一天、跳过日期）按它比先后 */
fun dateIndexOf(calendar: Calendar, date: RuleDate): Int = indexOf(
  calendar.monthsPerYear.coerceIn(1, 100),
  calendar.daysPerMonth.coerceIn(1, 400),
  date.year,
  date.month,
  date.day,
)

/** 序号还原成这个日历里的一个日子 */
fun dateAtIndex(calendar: Calendar, index: Int): RuleDate = dateOf(
  calendar.monthsPerYear.coerceIn(1, 100),
  calendar.daysPerMonth.coerceIn(1, 400),
  index,
)

/** 这个日历里 from 的下一天 */
fun nextDateOf(calendar: Calendar, from: RuleDate): RuleDate =
  dateAtIndex(calendar, dateIndexOf(calendar, from) + 1)

/**
 * 从 from 的下一天到 to（含）之间的每一天。
 *
 * to 不晚于 from 时为空；最多 [limit] 天，超出就截断——跳过太远时只预览前一段。
 */
fun datesBetween(calendar: Calendar, from: RuleDate, to: RuleDate, limit: Int = 400): List<RuleDate> {
  val fromIndex = dateIndexOf(calendar, from)
  val toIndex = dateIndexOf(calendar, to)
  if (toIndex <= fromIndex) {
    return emptyList()
  }
  return (fromIndex + 1..toIndex).take(limit).map { dateAtIndex(calendar, it) }
}

/** 试算的结果：规则在虚拟日期上会算出哪些日子 */
data class ProbeResult(
  /** 到虚拟日期为止，规则算出来的日子 */
  val dates: List<RuleDate>,
  /** 虚拟日期本身是不是规则算出来的日子 */
  val hit: Boolean,
  /** 虚拟日期之前最近的一个规则日子 */
  val previous: RuleDate?,
  /** 虚拟日期之后最近的一个规则日子 */
  val next: RuleDate?,
)

/**
 * 试算：假设「现在」是 [probe] 这一天，这条规则会算出哪些日子。
 *
 * 用来让模型检查规则写得对不对——比如它以为每逢初一是 tide day，
 * 试算一下就知道这条规则根本不会落在那一天。
 */
fun probeRule(calendar: Calendar, rule: CalendarRule, probe: RuleDate): ProbeResult {
  val months = calendar.monthsPerYear.coerceIn(1, 100)
  val days = calendar.daysPerMonth.coerceIn(1, 400)
  val probeIndex = indexOf(months, days, probe.year, probe.month, probe.day)
  val startIndex = indexOf(months, days, rule.startYear, rule.startMonth, rule.startDay)
  val yearLength = months * days

  val before = ruleIndices(months, days, rule, startIndex, probeIndex)
  // 再往后取满一年，够找出虚拟日期之后的下一个日子
  val after = ruleIndices(months, days, rule, startIndex, probeIndex + yearLength)
  val all = (before + after).distinct().sorted()

  return ProbeResult(
    dates = before.map { dateOf(months, days, it) },
    hit = all.any { it == probeIndex },
    previous = all.lastOrNull { it < probeIndex }?.let { dateOf(months, days, it) },
    next = all.firstOrNull { it > probeIndex }?.let { dateOf(months, days, it) },
  )
}

/** 试算结果的一段说明，给模型看 */
fun describeProbe(probe: CalendarProbe, result: ProbeResult, ruleText: String): String {
  val sb = StringBuilder()
  sb.append("日历「${probe.calendarName}」在虚拟日期 ${probe.year}年${probe.month}月${probe.day}日 上的试算：\n")
  sb.append("- 用的规则：$ruleText\n")
  if (result.dates.isEmpty()) {
    sb.append("- 这条规则算不出任何日期（检查 kind、everyDays、daysOfMonth、起始日这些字段）\n")
  } else {
    val list = result.dates.take(12).joinToString("、") { "${it.year}-${it.month}-${it.day}" }
    sb.append("- 按规则算出来的日期（到虚拟日期为止，共 ${result.dates.size} 个）：$list")
    sb.append(if (result.dates.size > 12) " ……\n" else "\n")
  }
  if (result.hit) {
    sb.append("- 虚拟日期这一天正是规则算出来的日子\n")
  } else {
    val previous = result.previous?.let { "${it.year}-${it.month}-${it.day}" } ?: "（前面没有）"
    val next = result.next?.let { "${it.year}-${it.month}-${it.day}" } ?: "（后面没有）"
    sb.append("- 虚拟日期这一天不是规则算出来的日子；前面最近的是 $previous，后面最近的是 $next\n")
  }
  return sb.toString()
}

/** 试算用的规则说明：候选规则优先，否则用日历上现有的规则 */
fun probeRuleText(project: com.novel.demo.data.Project, probe: CalendarProbe): String {
  val rule = probe.rule ?: project.calendars.find { it.id == probe.calendarId }?.rule
  return rule?.let { describeRule(it) } ?: "（还没有规则）"
}

/** 规则的一句话说明，给模型看 */
fun describeRule(rule: CalendarRule): String = when (rule.kind) {
  "cycle" -> {
    val every = rule.everyDays.coerceIn(1, 400)
    "每 $every 天一次，从 ${rule.startYear}年${rule.startMonth}月${rule.startDay}日起" +
      if (rule.label.isNotBlank()) "，标签「${rule.label}」" else ""
  }
  "monthly" -> {
    val days = rule.daysOfMonth.filter { it > 0 }.sorted().joinToString("、")
    if (days.isEmpty()) "每月固定几天（还没写明是哪几天）" else "每月第 $days 天" +
      if (rule.label.isNotBlank()) "，标签「${rule.label}」" else ""
  }
  else -> rule.description.ifBlank { "按模型给的说法自动更新" }
}
