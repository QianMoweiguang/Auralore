package com.novel.demo.novel

import com.novel.demo.data.BodyRecord
import com.novel.demo.data.Calendar
import com.novel.demo.data.CharacterRecord
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.dateKey

/**
 * 日期流程：进入下一天、跳过一段日期。
 *
 * 日期只有用户能改。这里负责把「跳过去会变成什么样」算清楚给用户看：
 * 被跳过的每一天在日历上是什么状态、目标那天各个角色是什么状态。
 */

/** 当天已经做了多少轮正文就算「太多」：到了这个数，应用自己也会劝用户进入下一天 */
const val CROWDED_DAY_ROUNDS = 8

/** 被跳过或被选中的某一天在日历上的状态 */
data class DayState(
  val date: RuleDate,
  val key: String,
  /** 已经存在的日期记录；没有就是 null */
  val existing: DateRecord?,
  /** 按日历规则算出来的那句话：这天是不是规则命中的日子、前后最近的规则日 */
  val computed: String,
  /** 这一天已经有的日记 */
  val diaries: List<DiaryEntry>,
) {
  val label: String get() = existing?.label?.takeIf { it.isNotBlank() }
    ?: "${date.year}年${date.month}月${date.day}日"
}

/** 某个角色在目标日期的状态 */
data class CharacterState(
  val name: String,
  val role: String,
  val summary: String,
  val organs: List<Organ>,
  /** true 表示这份状态来自那一天之前的历史快照；false 表示沿用当前状态 */
  val fromRecord: Boolean,
)

/** 跳过日期之前的预览：用户看到这些才决定要不要跳 */
data class DatePreview(
  val calendar: Calendar,
  /** 从哪一天跳起；项目还没有当前日期时为 null */
  val from: DateRecord?,
  val target: RuleDate,
  val targetKey: String,
  /** 被跳过的每一天（不含起点，含终点） */
  val days: List<DayState>,
  /** 目标日期当天的日历状态 */
  val targetDay: DayState,
  /** 目标日期各个角色的状态 */
  val characters: List<CharacterState>,
  /** 目标日期之前最近的一份身体记录；没有就是 null */
  val bodyRecord: BodyRecord?,
  /** 预览被截断了：跳过的天数超过上限，只列了前一段 */
  val truncated: Boolean,
)

/** 目标日期的 key */
fun targetKeyOf(calendar: Calendar, target: RuleDate): String =
  dateKey(calendar.id, target.year, target.month, target.day)

/** 项目当前日期所在的日历；没有当前日期时取第一个日历 */
fun currentCalendarOf(project: Project): Calendar? {
  val current = project.dates.find { it.key == project.currentDateKey }
  return project.calendars.find { it.id == current?.calendarId } ?: project.calendars.firstOrNull()
}

/** 当前日期已经写了多少轮正文 */
fun roundsOnCurrentDate(project: Project): Int {
  val key = project.currentDateKey ?: return 0
  val record = project.dates.find { it.key == key } ?: return 0
  return record.messageIds.count { id -> project.messages.any { it.id == id && it.role == "assistant" } }
}

/** 今天是不是已经做得太多：该由应用出面劝用户进入下一天了 */
fun isDayCrowded(project: Project): Boolean = roundsOnCurrentDate(project) >= CROWDED_DAY_ROUNDS

/**
 * 上一轮正文写在哪一天。
 *
 * 正文挂在它所属那一天的日期记录上（messageIds）。今天写的正文不算「上一轮」——
 * 这里找的是今天之前、正文落在那儿的那一天，也就是「从哪一天接着写」。
 */
fun lastWrittenDate(project: Project): DateRecord? {
  val current = project.dates.find { it.key == project.currentDateKey } ?: return null
  val calendar = project.calendars.find { it.id == current.calendarId } ?: return null
  val written = project.messages.filter { it.role == "assistant" }.map { it.id }.toSet()
  if (written.isEmpty()) {
    return null
  }
  val today = dateIndexOf(calendar, RuleDate(current.year, current.month, current.day))
  return project.dates
    .filter { it.calendarId == calendar.id && it.messageIds.any { id -> id in written } }
    .map { record -> record to dateIndexOf(calendar, RuleDate(record.year, record.month, record.day)) }
    .filter { (_, index) -> index < today }
    .maxByOrNull { (_, index) -> index }
    ?.first
}

/**
 * 上一轮正文到今天之间空掉的日子。
 *
 * 用户可以跳过日期。跳过去之后模型看不见这几天，只会照着上一轮接着写——
 * 这里把空掉的日子算出来，好让提示词里明明白白地告诉它「过了几天」。
 */
data class TimeGap(
  /** 上一轮正文写在哪一天 */
  val last: DateRecord,
  /** 空掉了几天（含今天这一轮） */
  val days: Int,
  /** 空掉的每一天：不含上一轮那一天，含今天 */
  val skipped: List<RuleDate>,
)

/** 空掉的日子；没有跳过、或者还没写过正文时是 null */
fun timeGapOf(project: Project): TimeGap? {
  val last = lastWrittenDate(project) ?: return null
  val current = project.dates.find { it.key == project.currentDateKey } ?: return null
  val calendar = project.calendars.find { it.id == current.calendarId } ?: return null
  val from = RuleDate(last.year, last.month, last.day)
  val to = RuleDate(current.year, current.month, current.day)
  val skipped = datesBetween(calendar, from, to, limit = MAX_GAP_DAYS)
  if (skipped.isEmpty()) {
    return null
  }
  return TimeGap(last = last, days = skipped.size, skipped = skipped)
}

/** 空掉的日子最多列这么多天：再长就用天数一句话带过 */
private const val MAX_GAP_DAYS = 31

/** 一个日子在日历上的计算状态：规则命不命中、前后最近的规则日 */
fun describeDayState(calendar: Calendar, date: RuleDate): String {
  val rule = calendar.rule ?: return "这个日历没有自动更新规则，这一天不会被自动生成"
  val result = probeRule(calendar, rule, date)
  val label = rule.label.ifBlank { "规则日" }
  return if (result.hit) {
    val color = rule.color?.let { "，底色 $it" } ?: ""
    "规则命中：$label$color"
  } else {
    val previous = result.previous?.let { "${it.year}年${it.month}月${it.day}日" } ?: "（前面没有）"
    val next = result.next?.let { "${it.year}年${it.month}月${it.day}日" } ?: "（后面没有）"
    "规则不命中；上一个规则日 $previous，下一个规则日 $next"
  }
}

private fun dayStateOf(project: Project, calendar: Calendar, date: RuleDate): DayState {
  val key = targetKeyOf(calendar, date)
  return DayState(
    date = date,
    key = key,
    existing = project.dates.find { it.key == key },
    computed = describeDayState(calendar, date),
    diaries = project.diary.filter { it.dateKey == key },
  )
}

/** 一个日期 key 在它所属日历里的序号；查不到就是 null */
private fun orderOf(project: Project, key: String?): Int? {
  val record = key?.let { wanted -> project.dates.find { it.key == wanted } } ?: return null
  val calendar = project.calendars.find { it.id == record.calendarId } ?: return null
  return dateIndexOf(calendar, RuleDate(record.year, record.month, record.day))
}

/**
 * 某个角色在某个日期之前最近的一份状态快照。
 *
 * 只认同一个日历里的先后；跨日历的记录不比较。
 */
fun characterRecordAt(project: Project, characterId: String, targetKey: String): CharacterRecord? {
  val targetOrder = orderOf(project, targetKey) ?: return null
  return project.characterRecords
    .filter { it.characterId == characterId }
    .mapNotNull { record -> orderOf(project, record.dateKey)?.let { order -> order to record } }
    .filter { (order, _) -> order <= targetOrder }
    .maxByOrNull { (order, _) -> order }
    ?.second
}

/** 目标日期各个角色的状态：有历史快照就用快照，没有就沿用当前状态 */
fun characterStatesAt(project: Project, targetKey: String): List<CharacterState> =
  project.characters.map { character ->
    val record = characterRecordAt(project, character.id, targetKey)
    if (record != null) {
      CharacterState(
        name = character.name,
        role = character.role,
        summary = record.summary,
        organs = record.organs,
        fromRecord = true,
      )
    } else {
      CharacterState(
        name = character.name,
        role = character.role,
        summary = character.summary,
        organs = character.organs,
        fromRecord = false,
      )
    }
  }

/** 目标日期之前最近的一份身体记录 */
fun bodyRecordAt(project: Project, targetKey: String): BodyRecord? {
  val targetOrder = orderOf(project, targetKey) ?: return null
  return project.bodyRecords
    .mapNotNull { record -> orderOf(project, record.dateKey)?.let { order -> order to record } }
    .filter { (order, _) -> order <= targetOrder }
    .maxByOrNull { (order, _) -> order }
    ?.second
}

private const val MAX_PREVIEW_DAYS = 60

/**
 * 跳过日期的预览：从当前日期跳到 [target] 之前，把中间每一天和目标那天算给用户看。
 *
 * [calendar] 缺省用当前日期所在的日历。目标日期不晚于当前日期时返回 null——
 * 往回跳没有「被跳过的日子」可言，交给用户自己在日历上点选。
 */
fun previewDateSkip(project: Project, target: RuleDate, calendar: Calendar? = null): DatePreview? {
  val cal = calendar ?: currentCalendarOf(project) ?: return null
  val from = project.dates.find { it.key == project.currentDateKey && it.calendarId == cal.id }
    ?: project.dates.filter { it.calendarId == cal.id }
      .maxByOrNull { dateIndexOf(cal, RuleDate(it.year, it.month, it.day)) }
  val fromDate = from?.let { RuleDate(it.year, it.month, it.day) } ?: return null
  if (dateIndexOf(cal, target) <= dateIndexOf(cal, fromDate)) {
    return null
  }
  val all = datesBetween(cal, fromDate, target, limit = MAX_PREVIEW_DAYS + 1)
  val truncated = all.size > MAX_PREVIEW_DAYS
  val days = all.take(MAX_PREVIEW_DAYS).map { dayStateOf(project, cal, it) }
  val targetKey = targetKeyOf(cal, target)
  return DatePreview(
    calendar = cal,
    from = from,
    target = target,
    targetKey = targetKey,
    days = days,
    targetDay = dayStateOf(project, cal, target),
    characters = characterStatesAt(project, targetKey),
    bodyRecord = bodyRecordAt(project, targetKey),
    truncated = truncated,
  )
}

/** 进入下一天的预览 */
fun previewNextDay(project: Project): DatePreview? {
  val cal = currentCalendarOf(project) ?: return null
  val from = project.dates.find { it.key == project.currentDateKey && it.calendarId == cal.id }
    ?: project.dates.filter { it.calendarId == cal.id }
      .maxByOrNull { dateIndexOf(cal, RuleDate(it.year, it.month, it.day)) }
    ?: return null
  return previewDateSkip(project, nextDateOf(cal, RuleDate(from.year, from.month, from.day)), cal)
}
