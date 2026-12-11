package com.novel.demo.novel

import com.novel.demo.data.BodyRecord
import com.novel.demo.data.BodyState
import com.novel.demo.data.Calendar
import com.novel.demo.data.CalendarProbe
import com.novel.demo.data.CalendarRule
import com.novel.demo.data.Character
import com.novel.demo.data.CharacterRecord
import com.novel.demo.data.ColorMeaning
import com.novel.demo.data.DateAdvice
import com.novel.demo.data.DateAdviceKind
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.Relation
import com.novel.demo.data.StateChangeTag
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.createId
import com.novel.demo.data.dateKey
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginBindings
import com.novel.demo.plugin.PluginRevision
import com.novel.demo.plugin.PluginSource
import com.novel.demo.plugin.PluginSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 状态块协议：模型在正文之后输出 <novel-state> JSON 块，这里负责切分、解析与合并。
 * 与 Web 端 src/services/novel/state.ts 逐条对应，行为保持一致。
 */

const val STATE_OPEN = "<novel-state>"
const val STATE_CLOSE = "</novel-state>"

private val json = Json { ignoreUnknownKeys = true }

/** 把原始输出切成「展示用正文」与「状态块内容」；状态块尚未闭合时也先从正文里隐藏 */
fun splitState(raw: String): Pair<String, String?> {
  val lower = raw.lowercase()
  val open = lower.indexOf(STATE_OPEN)
  if (open == -1) {
    return raw to null
  }
  val start = open + STATE_OPEN.length
  val close = lower.indexOf(STATE_CLOSE, start)
  val inner = if (close == -1) raw.substring(start) else raw.substring(start, close)
  return raw.substring(0, open).trimEnd() to inner
}

/** 解析状态块：容忍代码块围栏和标签前后的说明文字；内容不完整或不是对象时返回 null */
fun parseState(raw: String?): JsonObject? {
  if (raw == null) {
    return null
  }
  val cleaned = raw.replace(Regex("```[a-z]*\n?", RegexOption.IGNORE_CASE), "").trim()
  val attempts = mutableListOf(cleaned)
  val first = cleaned.indexOf('{')
  val last = cleaned.lastIndexOf('}')
  if (first != -1 && last > first) {
    attempts += cleaned.substring(first, last + 1)
  }
  attempts.forEach { attempt ->
    val parsed = runCatching { json.parseToJsonElement(attempt) }.getOrNull()
    if (parsed is JsonObject) {
      return parsed
    }
  }
  return repairTruncated(cleaned)
}

/**
 * 模型输出被 max_tokens 截断时的兜底：把残缺的 JSON 补齐。
 *
 * 做法是在残缺文本里找「已经完整写完的那一段」——一个闭合的子对象/数组，或顶层成员之间的逗号——
 * 截在那里，再把还开着的括号补上。这样能保住已经写完整的那些条目，而不是整块丢掉。
 * 逐个候选尝试解析，第一个能解析成功的就用它；都失败才返回 null。
 */
private fun repairTruncated(text: String): JsonObject? {
  val start = text.indexOf('{')
  if (start == -1) {
    return null
  }
  val body = text.substring(start)
  // 候选截断点：位置 + 截在那里时还开着的括号
  val candidates = mutableListOf<Pair<Int, List<Char>>>()
  val stack = ArrayDeque<Char>()
  var inString = false
  var escape = false
  var index = 0
  while (index < body.length) {
    val c = body[index]
    if (inString) {
      when {
        escape -> escape = false
        c == '\\' -> escape = true
        c == '"' -> inString = false
      }
    } else {
      when (c) {
        '"' -> inString = true
        '{' -> stack.addLast('{')
        '[' -> stack.addLast('[')
        '}', ']' -> {
          if (stack.isNotEmpty()) {
            stack.removeLast()
            // 一个子容器写完了：截在这里能保住它里面的内容
            if (stack.isNotEmpty()) {
              candidates += (index + 1) to stack.toList()
            }
          }
        }
        // 顶层成员之间的逗号：截在这里相当于少写了最后一个成员
        ',' -> if (stack.size == 1) {
          candidates += (index + 1) to stack.toList()
        }
      }
    }
    index++
  }
  // 结尾正好落在一个完整值上（没有截在字符串里）时，也可以直接补括号
  if (!inString && stack.size == 1) {
    candidates += body.length to stack.toList()
  }

  for ((position, open) in candidates.asReversed()) {
    val prefix = body.substring(0, position).trimEnd().trimEnd(',')
    val closing = open.asReversed().joinToString("") { if (it == '{') "}" else "]" }
    val parsed = runCatching { json.parseToJsonElement(prefix + closing) }.getOrNull()
    if (parsed is JsonObject) {
      return parsed
    }
  }
  return null
}

private fun text(value: JsonElement?): String? =
  (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private fun objList(value: JsonElement?): List<JsonObject> =
  (value as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

/** 字符串数组（要移除的器官名、道具名） */
private fun names(value: JsonElement?): List<String> =
  (value as? JsonArray)?.mapNotNull { text(it) } ?: emptyList()

private fun clampInt(value: JsonElement?, min: Int, max: Int): Int? {
  val primitive = value as? JsonPrimitive ?: return null
  val number = primitive.content.toDoubleOrNull() ?: return null
  if (!number.isFinite()) {
    return null
  }
  return number.toInt().coerceIn(min, max)
}

/** 读一个整数但不做范围限制：判断日期范围时要用原始值，不能先钳制 */
private fun rawInt(value: JsonElement?): Int? {
  val primitive = value as? JsonPrimitive ?: return null
  val number = primitive.content.toDoubleOrNull() ?: return null
  if (!number.isFinite()) {
    return null
  }
  return number.toInt()
}

private val HEX = Regex("^#([0-9a-f]{3}|[0-9a-f]{6})$", RegexOption.IGNORE_CASE)

/** 只接受十六进制颜色，避免把任意 CSS 写进样式 */
fun normalizeColor(value: JsonElement?): String? {
  val raw = text(value) ?: return null
  val match = HEX.matchEntire(raw) ?: return null
  val hex = match.groupValues[1].lowercase()
  val full = if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex
  return "#$full"
}

/**
 * 还没写含义的底色。
 *
 * 颜色是模型自己加的，说明也该由它来写：这里把缺说明的颜色列出来，
 * 顺便带上用到它的日期，好让模型说得出来。
 */
data class MissingColor(
  val calendar: Calendar,
  val color: String,
  /** 用到这种底色的日期（最多几条），给模型当上下文 */
  val usedBy: List<String>,
)

/** 日历里所有还没写含义的底色 */
fun missingColorMeanings(project: Project): List<MissingColor> =
  project.calendars.flatMap { calendar ->
    calendar.colors
      .filter { it.meaning.isBlank() }
      .map { entry ->
        val used = project.dates
          .filter { it.calendarId == calendar.id && it.colorId.equals(entry.color, ignoreCase = true) }
          .take(3)
          .map { record ->
            val label = record.label.ifBlank { "${record.year}年${record.month}月${record.day}日" }
            val note = record.note.take(40).replace("\n", " ")
            if (note.isBlank()) label else "$label（$note）"
          }
        MissingColor(calendar, entry.color, used)
      }
  }

/** 底色的唯一标识：同一个日历里的同一种颜色 */
fun colorKey(missing: MissingColor): String = "${missing.calendar.id}|${missing.color}"

/**
 * 还要问模型的底色。
 *
 * 已经问过、模型就是不肯写的不再问：每轮都追着同一个颜色问，
 * 白白烧 token，还把界面上的提示弄得一直不消停。
 */
fun pendingColorMeanings(project: Project, asked: Set<String>): List<MissingColor> =
  missingColorMeanings(project).filterNot { colorKey(it) in asked }

/** 合并期间用的可变日历 */
private class WorkCalendar(
  val id: String,
  var name: String,
  var description: String,
  var monthsPerYear: Int,
  var daysPerMonth: Int,
  val colors: MutableList<ColorMeaning>,
  /** 自动更新规则：有了它，日期由应用按规则算出来 */
  var rule: CalendarRule? = null,
) {
  fun toCalendar(): Calendar =
    Calendar(id, name, description, monthsPerYear, daysPerMonth, colors.map { it.copy() }, rule)

  companion object {
    fun of(calendar: Calendar) = WorkCalendar(
      id = calendar.id,
      name = calendar.name,
      description = calendar.description,
      monthsPerYear = calendar.monthsPerYear,
      daysPerMonth = calendar.daysPerMonth,
      colors = calendar.colors.map { it.copy() }.toMutableList(),
      rule = calendar.rule,
    )
  }
}

private class WorkOrgan(val id: String, var name: String, var status: String) {
  fun toOrgan() = Organ(id, name, status)
}

private class WorkItem(
  val id: String,
  var name: String,
  var status: String,
  var description: String,
  val createdAt: Long,
  var updatedAt: Long,
) {
  fun toItem() = Item(id, name, status, description, createdAt, updatedAt)
}

private class WorkDate(
  val key: String,
  val calendarId: String,
  val year: Int,
  val month: Int,
  val day: Int,
  var label: String,
  var colorId: String?,
  var note: String,
  val messageIds: MutableList<String>,
  /** 由日历规则算出来的日期：规则改了，这些日子会作废重来 */
  var auto: Boolean = false,
) {
  fun toDateRecord() = DateRecord(key, calendarId, year, month, day, label, colorId, note, messageIds.toList(), auto)
}

/**
 * 颜色含义不许写成十六进制色码。
 *
 * 色码只是颜色本身，不能拿来当说明——模型图省事把 `#bfe0e8` 直接写进 meaning 时，
 * 界面就会出现一行看不懂的色码。这里当它没写。
 */
private fun sanitizeMeaning(meaning: String?): String? {
  val trimmed = meaning?.trim() ?: return null
  if (trimmed.isEmpty()) {
    return null
  }
  return if (HEX.matches(trimmed)) null else trimmed
}

private fun upsertColor(calendar: WorkCalendar, color: String, meaning: String?) {
  val existing = calendar.colors.find { it.color == color }
  val clean = sanitizeMeaning(meaning)
  if (existing != null) {
    // 空含义不清空旧含义：日期补丁常常只带颜色、不带含义
    if (!clean.isNullOrBlank() && clean != existing.meaning) {
      calendar.colors[calendar.colors.indexOf(existing)] = existing.copy(meaning = clean)
    }
  } else {
    calendar.colors += ColorMeaning(color, clean ?: "")
  }
}

private fun findCalendar(calendars: List<WorkCalendar>, name: String?): WorkCalendar? {
  if (name == null) {
    return null
  }
  val key = name.lowercase()
  return calendars.find { it.name.lowercase() == key }
}

private fun ensureCalendar(calendars: MutableList<WorkCalendar>, name: String?): WorkCalendar {
  findCalendar(calendars, name)?.let { return it }
  val calendar = WorkCalendar(
    id = createId(),
    name = name ?: "默认日历",
    description = "",
    monthsPerYear = 12,
    daysPerMonth = 30,
    colors = mutableListOf(),
  )
  calendars += calendar
  return calendar
}

private fun defaultLabel(calendar: WorkCalendar, year: Int, month: Int, day: Int) =
  "${calendar.name} ${year}年${month}月${day}日"

/** 状态块里对底色的三种写法：没提、显式清空、设为某个颜色 */
private enum class ColorState { ABSENT, CLEAR, SET }

private class DatePatch(
  val calendar: WorkCalendar,
  val year: Int,
  val month: Int,
  val day: Int,
  val label: String?,
  val color: String?,
  val colorState: ColorState,
  val note: String?,
)

private fun readDatePatch(
  raw: JsonObject,
  calendars: MutableList<WorkCalendar>,
  current: WorkDate?,
  /** 用户指定了日历时，日期一律归到这个日历，不再按模型写的名字新建日历 */
  forcedCalendar: WorkCalendar? = null,
): DatePatch {
  val name = text(raw["calendar"])
  val calendar = if (forcedCalendar != null) {
    forcedCalendar
  } else {
    val picked = if (name != null) {
      ensureCalendar(calendars, name)
    } else {
      calendars.find { it.id == current?.calendarId } ?: ensureCalendar(calendars, null)
    }
    picked
  }
  val sameCalendar = current?.takeIf { it.calendarId == calendar.id }
  val year = clampInt(raw["year"], -99999, 99999) ?: sameCalendar?.year ?: 1
  val month = clampInt(raw["month"], 1, calendar.monthsPerYear) ?: sameCalendar?.month ?: 1
  val day = clampInt(raw["day"], 1, calendar.daysPerMonth) ?: sameCalendar?.day ?: 1
  val colorElement = raw["color"]
  val normalizedColor = if (colorElement is JsonNull) null else normalizeColor(colorElement)
  val colorState = when {
    colorElement == null -> ColorState.ABSENT
    colorElement is JsonNull -> ColorState.CLEAR
    normalizedColor != null -> ColorState.SET
    // 非法颜色按未提供处理，保留原有底色
    else -> ColorState.ABSENT
  }
  return DatePatch(
    calendar = calendar,
    year = year,
    month = month,
    day = day,
    label = text(raw["label"]),
    color = normalizedColor,
    colorState = colorState,
    note = text(raw["note"]),
  )
}

/**
 * 读模型给的日期建议。
 *
 * kind=next 只表示「建议进入下一天」，具体是哪一天由应用按日历算；
 * kind=skip 要给出年月日。写不清楚的建议一律当作没有。
 */
private fun readDateAdvice(
  raw: JsonObject,
  calendars: List<WorkCalendar>,
  current: WorkDate?,
  messageId: String,
  now: Long,
): DateAdvice? {
  val kind = when (text(raw["kind"])?.lowercase()) {
    "next" -> DateAdviceKind.NEXT
    "skip", "jump" -> DateAdviceKind.SKIP
    else -> return null
  }
  val calendar = text(raw["calendar"])?.let { name -> findCalendar(calendars, name) }
    ?: calendars.find { it.id == current?.calendarId }
    ?: calendars.firstOrNull()
    ?: return null
  val sameCalendar = current?.takeIf { it.calendarId == calendar.id }
  val year = clampInt(raw["year"], -99999, 99999) ?: sameCalendar?.year ?: return null
  val month = clampInt(raw["month"], 1, calendar.monthsPerYear) ?: sameCalendar?.month ?: return null
  val day = clampInt(raw["day"], 1, calendar.daysPerMonth) ?: sameCalendar?.day ?: return null
  return DateAdvice(
    id = createId(),
    kind = kind,
    calendarId = calendar.id,
    year = year,
    month = month,
    day = day,
    reason = text(raw["reason"]).orEmpty(),
    messageId = messageId,
    createdAt = now,
  )
}

private fun applyDatePatch(
  dates: MutableList<WorkDate>,
  patch: DatePatch,
  messageId: String? = null,
): WorkDate {
  val key = dateKey(patch.calendar.id, patch.year, patch.month, patch.day)
  var record = dates.find { it.key == key }
  if (record == null) {
    record = WorkDate(
      key = key,
      calendarId = patch.calendar.id,
      year = patch.year,
      month = patch.month,
      day = patch.day,
      label = patch.label ?: defaultLabel(patch.calendar, patch.year, patch.month, patch.day),
      colorId = null,
      note = "",
      messageIds = mutableListOf(),
    )
    dates += record
  }
  patch.label?.let { record.label = it }
  when (patch.colorState) {
    ColorState.ABSENT -> Unit
    ColorState.CLEAR -> record.colorId = null
    ColorState.SET -> {
      val color = patch.color
      if (color != null) {
        upsertColor(patch.calendar, color, null)
        record.colorId = color
      }
    }
  }
  patch.note?.let { record.note = it }
  if (messageId != null && !record.messageIds.contains(messageId)) {
    record.messageIds += messageId
  }
  return record
}

private fun sameName(a: String, b: String) = a.trim().lowercase() == b.trim().lowercase()

private fun applyBody(
  organs: MutableList<WorkOrgan>,
  currentSummary: String,
  raw: JsonObject,
  owned: Set<String>,
): Pair<String, Boolean> {
  var changed = false
  var summary = currentSummary
  val nextSummary = text(raw["summary"])
  if (nextSummary != null && nextSummary != summary) {
    summary = nextSummary
    changed = true
  }
  objList(raw["organs"]).forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val status = text(entry["status"]) ?: ""
    val existing = organs.find { sameName(it.name, name) }
    if (existing != null) {
      // 插件自己写的器官：数值由插件维护，模型改不动
      if (owned.any { it.equals(existing.id, ignoreCase = true) || it.equals(existing.name, ignoreCase = true) }) {
        return@forEach
      }
      if (existing.status != status || existing.name != name) {
        existing.name = name
        existing.status = status
        changed = true
      }
    } else {
      organs += WorkOrgan(createId(), name, status)
      changed = true
    }
  }
  names(raw["remove"]).forEach { value ->
    val before = organs.size
    organs.removeAll { organ ->
      sameName(organ.name, value) &&
        owned.none { it.equals(organ.id, ignoreCase = true) || it.equals(organ.name, ignoreCase = true) }
    }
    if (organs.size != before) {
      changed = true
    }
  }
  return summary to changed
}

private fun applyItems(items: MutableList<WorkItem>, rawItems: List<JsonObject>, removals: List<String>, now: Long) {
  rawItems.forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val status = text(entry["status"])
    val description = text(entry["description"])
    val existing = items.find { sameName(it.name, name) }
    if (existing != null) {
      val nextStatus = status ?: existing.status
      val nextDescription = description ?: existing.description
      if (existing.name != name || nextStatus != existing.status || nextDescription != existing.description) {
        existing.name = name
        existing.status = nextStatus
        existing.description = nextDescription
        existing.updatedAt = now
      }
    } else {
      items += WorkItem(createId(), name, status ?: "", description ?: "", now, now)
    }
  }
  removals.forEach { name ->
    items.removeAll { sameName(it.name, name) }
  }
}

private class WorkCharacter(
  val id: String,
  var name: String,
  var role: String,
  var summary: String,
  val organs: MutableList<WorkOrgan>,
  val tags: MutableList<String> = mutableListOf(),
) {
  fun toCharacter() = Character(id, name, role, summary, organs.map { it.toOrgan() }, tags.toList())
}

private class WorkRelation(
  val id: String,
  var from: String,
  var to: String,
  var label: String,
  var description: String,
) {
  fun toRelation() = Relation(id, from, to, label, description)
}

private class WorkEnvironment(
  val id: String,
  var name: String,
  var description: String,
  val characters: MutableList<String>,
) {
  fun toEnvironment() = Environment(id, name, description, characters.toList())
}

private class WorkWorldview(
  val id: String,
  var name: String,
  var content: String,
  var updatedAt: Long,
) {
  fun toWorldviewEntry() = WorldviewEntry(id, name, content, updatedAt)
}

/** 同一条关系按「谁 → 谁 + 关系名」认，同一对人物可以有多种关系 */
private fun relationKey(from: String, to: String, label: String): String =
  "${from.trim().lowercase()}|${to.trim().lowercase()}|${label.trim().lowercase()}"

/**
 * 合并模型写来的人物词条。
 *
 * [ownership] 是这个角色身上归插件管的东西：插件自己写的器官与绑定标签。
 * 模型改人物时绕开这些地方——冲掉了插件就得重新初始化（参数重抽、数值回到原样），
 * 绑定标签被整组替换掉还会让插件直接解绑。
 */
private fun applyCharacters(
  characters: MutableList<WorkCharacter>,
  entries: List<JsonObject>,
  removals: List<String>,
  ownership: Map<String, PluginBindings.Ownership>,
) {
  entries.forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val character = characters.find { sameName(it.name, name) }
      ?: WorkCharacter(createId(), name, "", "", mutableListOf()).also { characters += it }
    character.name = name
    text(entry["role"])?.let { character.role = it }
    text(entry["summary"])?.let { character.summary = it }
    val own = ownership[character.id] ?: PluginBindings.Ownership.EMPTY
    objList(entry["organs"]).forEach { organRaw ->
      val organName = text(organRaw["name"]) ?: return@forEach
      val status = text(organRaw["status"]) ?: ""
      val organ = character.organs.find { sameName(it.name, organName) }
      if (organ == null) {
        // 插件占着的位置留给插件自己填，模型不要另起一条同名器官
        if (own.protects("", organName)) {
          return@forEach
        }
        character.organs += WorkOrgan(createId(), organName, status)
      } else if (own.protects(organ.id, organ.name)) {
        // 插件写的器官：状态由插件维护，模型改不动
      } else {
        organ.name = organName
        organ.status = status
      }
    }
    names(entry["remove"]).forEach { value ->
      character.organs.removeAll { organ ->
        sameName(organ.name, value) && !own.protects(organ.id, organ.name)
      }
    }
    // 标签：模型写上来的都记下；写 tags 就是整组替换，写 tagsRemove 才是删指定的几个
    if (entry["tags"] is JsonArray) {
      // 插件绑定靠的标签先留一份：整组替换不能把插件的绑定冲掉
      val keepTags = character.tags.filter { tag -> own.tags.any { sameName(it, tag) } }
      val tags = names(entry["tags"]).filter { it.isNotBlank() }
      character.tags.clear()
      tags.forEach { tag ->
        if (character.tags.none { sameName(it, tag) }) {
          character.tags += tag
        }
      }
      keepTags.forEach { tag ->
        if (character.tags.none { sameName(it, tag) }) {
          character.tags += tag
        }
      }
    }
    names(entry["tagsRemove"]).forEach { value ->
      // 插件绑定标签不许被删掉：解绑要在插件面板里做，不是一句状态块就能解开的
      if (own.tags.any { sameName(it, value) }) {
        return@forEach
      }
      character.tags.removeAll { sameName(it, value) }
    }
  }
  removals.forEach { value -> characters.removeAll { sameName(it.name, value) } }
}

private fun applyRelations(
  relations: MutableList<WorkRelation>,
  entries: List<JsonObject>,
  removals: List<JsonObject>,
) {
  entries.forEach { entry ->
    val from = text(entry["from"]) ?: return@forEach
    val to = text(entry["to"]) ?: return@forEach
    if (sameName(from, to)) {
      return@forEach
    }
    val label = text(entry["label"]) ?: ""
    val description = text(entry["description"])
    val existing = relations.find { relationKey(it.from, it.to, it.label) == relationKey(from, to, label) }
    if (existing == null) {
      relations += WorkRelation(createId(), from, to, label, description ?: "")
    } else {
      description?.let { existing.description = it }
    }
  }
  removals.forEach { entry ->
    val from = text(entry["from"]) ?: return@forEach
    val to = text(entry["to"]) ?: return@forEach
    val label = text(entry["label"])
    relations.removeAll { relation ->
      sameName(relation.from, from) &&
        sameName(relation.to, to) &&
        (label == null || sameName(relation.label, label))
    }
  }
}

private fun applyEnvironments(
  environments: MutableList<WorkEnvironment>,
  entries: List<JsonObject>,
  removals: List<String>,
) {
  entries.forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val environment = environments.find { sameName(it.name, name) }
      ?: WorkEnvironment(createId(), name, "", mutableListOf()).also { environments += it }
    environment.name = name
    text(entry["description"])?.let { environment.description = it }
    if (entry["characters"] is JsonArray) {
      // 给了出场名单就整组替换：这一轮谁在这个环境里，模型比谁都清楚
      val cast = names(entry["characters"])
      environment.characters.clear()
      cast.forEach { value ->
        if (environment.characters.none { sameName(it, value) }) {
          environment.characters += value
        }
      }
    }
  }
  removals.forEach { value -> environments.removeAll { sameName(it.name, value) } }
}

/**
 * 世界观：按名字认领同一条。
 * 新名字就新建一条；同名且写了说明就改写它（世界观本来就允许随剧情修订），
 * 只写名字不写说明时保持原样。
 */
private fun applyWorldview(
  worldview: MutableList<WorkWorldview>,
  entries: List<JsonObject>,
  removals: List<String>,
  now: Long,
) {
  entries.forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val content = text(entry["content"])
    val existing = worldview.find { sameName(it.name, name) }
    if (existing == null) {
      worldview += WorkWorldview(createId(), name, content ?: "", now)
    } else {
      existing.name = name
      if (!content.isNullOrBlank() && content != existing.content) {
        existing.content = content
        existing.updatedAt = now
      }
    }
  }
  removals.forEach { value -> worldview.removeAll { sameName(it.name, value) } }
}

/** 一次日历合并的结果：颜色含义改了几条 */
private data class CalendarMerge(val colorsChanged: Int)

/**
 * 读日历的自动更新规则。
 *
 * kind 认 cycle（每隔几天）/ monthly（每月固定几天）/ note（只记一句规则），
 * 其它写法一律当 note，免得模型写错字段就让规则失效。
 */
private fun readCalendarRule(raw: JsonObject): CalendarRule? {
  val kind = text(raw["kind"])?.lowercase()?.takeIf { it in listOf("cycle", "monthly", "note") } ?: "note"
  val everyDays = clampInt(raw["everyDays"], 1, 400) ?: 0
  val daysOfMonth = mutableListOf<Int>()
  (raw["daysOfMonth"] as? JsonArray)?.forEach { element ->
    clampInt(element, 1, 400)?.let { daysOfMonth += it }
  }
  return CalendarRule(
    kind = kind,
    everyDays = everyDays,
    daysOfMonth = daysOfMonth,
    startYear = clampInt(raw["startYear"], -99999, 99999) ?: 0,
    startMonth = clampInt(raw["startMonth"], 1, 100) ?: 1,
    startDay = clampInt(raw["startDay"], 1, 400) ?: 1,
    label = text(raw["label"]) ?: "",
    color = normalizeColor(raw["color"]),
    description = text(raw["description"]) ?: "",
  )
}

/** 日历的自动更新规则：模型给了就换掉，明确置空就取消 */
private fun applyRule(calendar: WorkCalendar, raw: JsonObject) {
  when (val element = raw["rule"]) {
    is JsonNull -> calendar.rule = null
    is JsonObject -> readCalendarRule(element)?.let { calendar.rule = it }
    else -> Unit
  }
}

/**
 * 按规则把日历的日期算出来。
 *
 * 已经有的同一天只补空着的字段；模型明确写过的标签与备注不动。
 * 截止日用当前日期（同一个日历里的），没有就用一个日历年。
 */
private fun applyCalendarRules(
  calendars: List<WorkCalendar>,
  dates: MutableList<WorkDate>,
  currentDateKey: String?,
  range: DateRange? = null,
): Int {
  var added = 0
  val current = dates.find { it.key == currentDateKey }
  calendars.forEach { calendar ->
    val rule = calendar.rule ?: return@forEach
    val until = current
      ?.takeIf { it.calendarId == calendar.id }
      ?.let { RuleDate(it.year, it.month, it.day) }
    calendarRuleDates(calendar.toCalendar(), rule, until, range).forEach { point ->
      val key = dateKey(calendar.id, point.year, point.month, point.day)
      val existing = dates.find { it.key == key }
      if (existing == null) {
        rule.color?.let { color -> upsertColor(calendar, color, null) }
        dates += WorkDate(
          key = key,
          calendarId = calendar.id,
          year = point.year,
          month = point.month,
          day = point.day,
          label = rule.label.ifBlank { defaultLabel(calendar, point.year, point.month, point.day) },
          colorId = rule.color,
          note = "",
          messageIds = mutableListOf(),
          auto = true,
        )
        added++
      } else {
        if (existing.label.isEmpty() && rule.label.isNotBlank()) {
          existing.label = rule.label
        }
        if (existing.colorId == null && rule.color != null) {
          upsertColor(calendar, rule.color, null)
          existing.colorId = rule.color
        }
        // 老版本生成的规则日期没有 auto 标记：空着、标签又正好是规则给的那一句，就算它是规则算出来的
        if (!existing.auto &&
          existing.note.isEmpty() &&
          existing.messageIds.isEmpty() &&
          ((rule.label.isNotBlank() && existing.label == rule.label) ||
            existing.label == defaultLabel(calendar, point.year, point.month, point.day))
        ) {
          existing.auto = true
        }
      }
    }
  }
  return added
}

/**
 * 把状态块里的 calendar / calendars 合并进日历表。
 *
 * 单个 calendar 是「这一个日历」，calendars 是「另外那些用途不同的历法」，
 * 各自按名字新建或修改。
 */
private fun mergeCalendars(calendars: MutableList<WorkCalendar>, raw: JsonObject) {
  (raw["calendar"] as? JsonObject)?.let { mergeCalendarFields(calendars, it) }
  objList(raw["calendars"]).forEach { mergeCalendarFields(calendars, it) }
}

private fun mergeCalendarFields(calendars: MutableList<WorkCalendar>, calendarRaw: JsonObject) {
  val name = text(calendarRaw["name"]) ?: return
  val calendar = ensureCalendar(calendars, name)
  text(calendarRaw["description"])?.let { calendar.description = it }
  clampInt(calendarRaw["monthsPerYear"], 1, 100)?.let { calendar.monthsPerYear = it }
  clampInt(calendarRaw["daysPerMonth"], 1, 400)?.let { calendar.daysPerMonth = it }
  applyRule(calendar, calendarRaw)
  objList(calendarRaw["colors"]).forEach { entry ->
    val color = normalizeColor(entry["color"])
    if (color != null) {
      upsertColor(calendar, color, text(entry["meaning"]))
    }
  }
}

/**
 * 规则改了：这个日历之前由规则算出来的日期要重新算。
 *
 * 但只作废「空着的」那些：写了备注、挂了正文，或者被身体/日记记录引用过的日期，
 * 都是实打实的数据——规则哪怕每个字都变了，这些日期也不能消失。
 */
private fun dropChangedAutoDates(
  project: Project,
  calendars: List<WorkCalendar>,
  dates: MutableList<WorkDate>,
  /** 被身体记录或日记引用着的日期 */
  referenced: Set<String>,
  currentDateKey: String?,
) {
  project.calendars.forEach { old ->
    val updated = calendars.find { it.id == old.id } ?: return@forEach
    if (updated.rule == old.rule) {
      return@forEach
    }
    // 旧规则算出来的那批日子：老版本存的日期没有 auto 标记，把旧规则重算一遍找回来
    val oldRule = old.rule
    val oldKeys: Set<String> = if (oldRule != null) {
      val until = dates
        .find { it.key == currentDateKey && it.calendarId == old.id }
        ?.let { RuleDate(it.year, it.month, it.day) }
      calendarRuleDates(old, oldRule, until)
        .map { dateKey(old.id, it.year, it.month, it.day) }
        .toSet()
    } else {
      emptySet()
    }
    val oldLabel = old.rule?.label.orEmpty()
    // 更早的规则算出来的、还空着的日子：标签就是旧规则给的那一句，一并作废
    val staleByLabel = oldLabel.isNotEmpty()
    dates.removeAll { date ->
      date.calendarId == old.id &&
        (date.auto || date.key in oldKeys || (staleByLabel && date.label == oldLabel)) &&
        date.note.isEmpty() &&
        date.messageIds.isEmpty() &&
        date.key !in referenced
    }
    // 还留着的那些：标签还是旧规则给的就跟着新规则换，模型自己写的标签不动
    val newLabel = updated.rule?.label.orEmpty()
    if (oldLabel.isNotEmpty() && oldLabel != newLabel) {
      dates.filter { it.calendarId == old.id && (it.auto || it.key in oldKeys) && it.label == oldLabel }
        .forEach { date -> date.label = newLabel.ifEmpty { date.label } }
    }
  }
}

private fun toWorkDate(record: DateRecord): WorkDate = WorkDate(
  key = record.key,
  calendarId = record.calendarId,
  year = record.year,
  month = record.month,
  day = record.day,
  label = record.label,
  colorId = record.colorId,
  note = record.note,
  messageIds = record.messageIds.toMutableList(),
  auto = record.auto,
)

/**
 * 日历规则的试算。
 *
 * 模型写 calendarProbe 就是指定一个「虚拟日期」，应用按规则算一次，
 * 把算出来的日子写在试算结果里给它看——它据此判断规则写得对不对。
 * 写 null 表示取消试算。试算出来的日期不写进项目的日期表。
 */
private fun applyProbes(
  raw: JsonObject,
  calendars: List<WorkCalendar>,
  existing: List<CalendarProbe>,
  now: Long,
): List<CalendarProbe> {
  val element = raw["calendarProbe"]
  if (element is JsonNull) {
    // 模型确认规则无误：试算收工，但这份报告留着，界面上还能看到算得对不对
    return existing.map { recomputeProbe(it.copy(confirmed = true), calendars) }
  }
  if (element !is JsonObject) {
    // 这一轮没提试算：留着之前的试算，但按新规则重算一次结果
    return existing.map { recomputeProbe(it, calendars) }
  }
  val name = text(element["calendar"]) ?: return existing.map { recomputeProbe(it, calendars) }
  val calendar = calendars.find { it.name.equals(name, ignoreCase = true) }
  // 候选规则：写了就拿它试算，日历上现有的规则不动
  val candidate = (element["rule"] as? JsonObject)?.let { readCalendarRule(it) }
  val monthsPerYear = calendar?.monthsPerYear
    ?: clampInt(element["monthsPerYear"], 1, 100)
    ?: 12
  val daysPerMonth = calendar?.daysPerMonth
    ?: clampInt(element["daysPerMonth"], 1, 400)
    ?: 30
  val probe = CalendarProbe(
    id = createId(),
    calendarName = calendar?.name ?: name,
    calendarId = calendar?.id,
    monthsPerYear = monthsPerYear,
    daysPerMonth = daysPerMonth,
    year = clampInt(element["year"], -99999, 99999) ?: 0,
    month = clampInt(element["month"], 1, 100) ?: 1,
    day = clampInt(element["day"], 1, 400) ?: 1,
    rule = candidate,
    createdAt = now,
  )
  return listOf(recomputeProbe(probe, calendars))
}

/** 按规则重算一次试算结果 */
private fun recomputeProbe(probe: CalendarProbe, calendars: List<WorkCalendar>): CalendarProbe {
  val calendar = probe.calendarId?.let { id -> calendars.find { it.id == id } }
  val shape = calendar?.toCalendar()
    ?: Calendar("", probe.calendarName, "", probe.monthsPerYear, probe.daysPerMonth)
  val rule = probe.rule ?: calendar?.rule
    ?: return probe.copy(result = "这个日历还没有规则：先给它写一条 rule，再来试算。")
  val result = probeRule(shape, rule, RuleDate(probe.year, probe.month, probe.day))
  return probe.copy(result = describeProbe(probe, result, describeRule(rule)))
}

/**
 * 只应用日历相关的字段：模型改规则时用，别把人物、日记之类又写一遍。
 */
fun applyCalendarOnly(project: Project, raw: JsonObject, now: Long): Project {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  mergeCalendars(calendars, raw)
  val dates = project.dates.map { toWorkDate(it) }.toMutableList()
  val referenced = project.bodyRecords.mapNotNull { it.dateKey }.toSet() +
    project.diary.mapNotNull { it.dateKey }.toSet()
  dropChangedAutoDates(project, calendars, dates, referenced, project.currentDateKey)
  applyCalendarRules(calendars, dates, project.currentDateKey)
  val probes = applyProbes(raw, calendars, project.probes, now)
  return project.copy(
    calendars = calendars.map { it.toCalendar() },
    dates = dates.map { it.toDateRecord() },
    probes = probes,
    updatedAt = now,
  )
}

/**
 * 只合并底色含义。
 *
 * 专门给「模型补齐缺的颜色说明」用：只认颜色，别的一概不碰——
 * 规则、历法形状、日期都不动，免得模型顺口改个规则就把已有日期作废掉。
 *
 * 只填已经存在、还空着的颜色：模型临时编出来的颜色不加。
 */
fun applyColorMeanings(project: Project, raw: JsonObject, now: Long): Project {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  val entries = mutableListOf<JsonObject>()
  (raw["calendar"] as? JsonObject)?.let { entries += it }
  entries += objList(raw["calendars"])
  entries.forEach { entry ->
    val name = text(entry["name"]) ?: return@forEach
    val calendar = calendars.find { it.name.equals(name, ignoreCase = true) } ?: return@forEach
    objList(entry["colors"]).forEach { colorEntry ->
      val color = normalizeColor(colorEntry["color"]) ?: return@forEach
      val known = calendar.colors.find { it.color == color } ?: return@forEach
      // 含义写成色码的，当它没写；已经写过的也不用再改
      val meaning = sanitizeMeaning(text(colorEntry["meaning"])) ?: return@forEach
      if (known.meaning.isEmpty() && meaning != known.meaning) {
        calendar.colors[calendar.colors.indexOf(known)] = known.copy(meaning = meaning)
      }
    }
  }
  return project.copy(
    calendars = calendars.map { it.toCalendar() },
    updatedAt = now,
  )
}

/**
 * 把模型写的一个日历合并进日历表。
 *
 * [allowShape] 为 false 时不采纳模型写的每年月数与每月天数（用户指定的优先）。
 * 颜色含义：新的直接加；重填时同一种颜色改含义；不重填时只补空着的含义。
 */
private fun mergeCalendarEntry(
  calendar: WorkCalendar,
  raw: JsonObject,
  spec: BackfillSpec,
  justCreated: Boolean,
  allowShape: Boolean,
): CalendarMerge {
  // 说明：用户指定的优先，其次才轮到模型补空
  if (spec.calendar?.description?.isNotBlank() != true && calendar.description.isEmpty()) {
    text(raw["description"])?.let { calendar.description = it }
  }
  // 自动更新规则：模型给了就换掉
  applyRule(calendar, raw)
  // 每年几月、每月几天：用户指定的优先；用户没写时才让模型补（只对新建的日历）
  if (allowShape && justCreated) {
    clampInt(raw["monthsPerYear"], 1, 100)?.let { calendar.monthsPerYear = it }
    clampInt(raw["daysPerMonth"], 1, 400)?.let { calendar.daysPerMonth = it }
  }
  var changed = 0
  objList(raw["colors"]).forEach { entry ->
    val color = normalizeColor(entry["color"]) ?: return@forEach
    // 含义写成十六进制色码的，当它没写
    val meaning = sanitizeMeaning(text(entry["meaning"]))
    val known = calendar.colors.find { it.color == color }
    if (known == null) {
      calendar.colors += ColorMeaning(color, meaning ?: "")
      changed++
    } else if (spec.refillColors) {
      // 重填：同一种颜色直接改含义；模型没提到的旧颜色原样留着
      if (!meaning.isNullOrBlank() && meaning != known.meaning) {
        calendar.colors[calendar.colors.indexOf(known)] = known.copy(meaning = meaning)
        changed++
      }
    } else if (known.meaning.isEmpty() && meaning != null) {
      calendar.colors[calendar.colors.indexOf(known)] = known.copy(meaning = meaning)
      changed++
    }
  }
  return CalendarMerge(changed)
}

/**
  * 把模型的状态块合并进项目，返回新的项目对象。
  * 日历、日期、道具始终可用；身体数据与日记只在对应模块开启时生效。
  */
fun applyState(project: Project, raw: JsonObject, messageId: String, now: Long): Project {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  val dates = project.dates.map { toWorkDate(it) }.toMutableList()
  val organs = project.body.organs.map { WorkOrgan(it.id, it.name, it.status) }.toMutableList()
  var bodySummary = project.body.summary
  val items = project.items.map { WorkItem(it.id, it.name, it.status, it.description, it.createdAt, it.updatedAt) }
    .toMutableList()
  val bodyRecords = project.bodyRecords.toMutableList()
  val diary = project.diary.toMutableList()
  var currentDateKey = project.currentDateKey
  val characters = project.characters.map { character ->
    WorkCharacter(
      character.id,
      character.name,
      character.role,
      character.summary,
      character.organs.map { WorkOrgan(it.id, it.name, it.status) }.toMutableList(),
      character.tags.toMutableList(),
    )
  }.toMutableList()
  val relations = project.relations.map { WorkRelation(it.id, it.from, it.to, it.label, it.description) }.toMutableList()
  val environments = project.environments.map {
    WorkEnvironment(it.id, it.name, it.description, it.characters.toMutableList())
  }.toMutableList()
  val worldview = project.worldview.map {
    WorkWorldview(it.id, it.name, it.content, it.updatedAt)
  }.toMutableList()

  // 插件自己占着的地方：模型改写时绕开，插件的账本才不会被冲掉
  val ownership = PluginBindings.ownershipOf(project)
  val bodyOwned = PluginBindings.bodyOwnershipOf(project)

  // 日历：按名字新建或修改，底色含义按颜色合并
  mergeCalendars(calendars, raw)
  // 规则改了：这个日历之前由规则算出来的日期作废，等下按新规则重算
  // （只作废空着的那些：写了备注、挂了正文的日期不能丢）
  val referenced = bodyRecords.mapNotNull { it.dateKey }.toSet() + diary.mapNotNull { it.dateKey }.toSet()
  dropChangedAutoDates(project, calendars, dates, referenced, currentDateKey)

  val currentDate = dates.find { it.key == currentDateKey }

  // 日期只有用户能改。模型写 date 只能给「当前日期」补标签、备注与底色；
  // 它要是把本轮正文放到了别的一天，那不是改日期，而是一条等用户点头的建议。
  var advice: DateAdvice? = project.dateAdvice
  val dateRaw = raw["date"] as? JsonObject
  if (dateRaw != null) {
    val patch = readDatePatch(dateRaw, calendars, currentDate)
    val key = dateKey(patch.calendar.id, patch.year, patch.month, patch.day)
    if (currentDateKey == null) {
      // 项目还没有当前日期：第一条日期由模型建出来，之后就归用户管了
      currentDateKey = applyDatePatch(dates, patch, messageId).key
    } else if (key == currentDateKey) {
      applyDatePatch(dates, patch, messageId)
    } else {
      // 那一天照记不误（它是数据），但当前日期一步不动
      applyDatePatch(dates, patch)
      advice = DateAdvice(
        id = createId(),
        kind = DateAdviceKind.SKIP,
        calendarId = patch.calendar.id,
        year = patch.year,
        month = patch.month,
        day = patch.day,
        reason = "模型把本轮正文放到了这一天",
        messageId = messageId,
        createdAt = now,
      )
      // 本轮正文仍然挂在当前日期下
      val record = dates.find { it.key == currentDateKey }
      if (record != null && messageId.isNotEmpty() && !record.messageIds.contains(messageId)) {
        record.messageIds += messageId
      }
    }
  } else if (currentDateKey != null) {
    // 没有给出日期时沿用当前日期，只把本轮正文挂到该日期下
    val record = dates.find { it.key == currentDateKey }
    if (record != null && !record.messageIds.contains(messageId)) {
      record.messageIds += messageId
    }
  }

  // 模型主动给出的日期建议：建议进入下一天，或者建议跳到某一天
  when (val adviceRaw = raw["dateAdvice"]) {
    is JsonNull -> advice = null
    is JsonObject -> readDateAdvice(adviceRaw, calendars, currentDate, messageId, now)?.let { advice = it }
    else -> Unit
  }

  // 其他日期：只改底色、备注或名称，不关联正文
  objList(raw["dates"]).forEach { entry ->
    applyDatePatch(dates, readDatePatch(entry, calendars, currentDate))
  }

  if (project.options.body) {
    (raw["body"] as? JsonObject)?.let { bodyRaw ->
      val (summary, changed) = applyBody(organs, bodySummary, bodyRaw, bodyOwned)
      bodySummary = summary
      if (changed) {
        bodyRecords += BodyRecord(
          id = createId(),
          messageId = messageId,
          dateKey = currentDateKey,
          summary = bodySummary,
          organs = organs.map { it.toOrgan() },
          createdAt = now,
        )
      }
    }
  }

  if (raw["items"] is JsonArray || raw["itemsRemove"] is JsonArray) {
    applyItems(items, objList(raw["items"]), names(raw["itemsRemove"]), now)
  }

  // 人物、关系、环境始终可用：它们不属于任何可选模块
  val characterRecords = project.characterRecords.toMutableList()
  if (raw["characters"] is JsonArray || raw["charactersRemove"] is JsonArray) {
    applyCharacters(characters, objList(raw["characters"]), names(raw["charactersRemove"]), ownership)
    // 人物状态变了就留一份快照：跳过日期时要预览「那一天的角色状态」，靠的就是它
    characters.forEach { work ->
      val after = work.toCharacter()
      val before = project.characters.find { it.id == after.id }
      if (before == null || before.summary != after.summary || before.organs != after.organs) {
        characterRecords += CharacterRecord(
          id = createId(),
          characterId = after.id,
          characterName = after.name,
          messageId = messageId,
          dateKey = currentDateKey,
          summary = after.summary,
          organs = after.organs,
          createdAt = now,
        )
      }
    }
  }
  if (raw["relations"] is JsonArray || raw["relationsRemove"] is JsonArray) {
    applyRelations(relations, objList(raw["relations"]), objList(raw["relationsRemove"]))
  }
  if (raw["environments"] is JsonArray || raw["environmentsRemove"] is JsonArray) {
    applyEnvironments(environments, objList(raw["environments"]), names(raw["environmentsRemove"]))
  }
  if (raw["worldview"] is JsonArray || raw["worldviewRemove"] is JsonArray) {
    applyWorldview(worldview, objList(raw["worldview"]), names(raw["worldviewRemove"]), now)
  }

  if (project.options.diary) {
    objList(raw["diary"]).forEach { entry ->
      val content = text(entry["content"]) ?: return@forEach
      // 日记可以自己指定日期：补被跳过的日子时用得上；不写就归到当前日期
      val ownDateKey = (entry["date"] as? JsonObject)?.let { dateRaw ->
        applyDatePatch(dates, readDatePatch(dateRaw, calendars, currentDate)).key
      }
      diary += DiaryEntry(
        id = createId(),
        messageId = messageId,
        dateKey = ownDateKey ?: currentDateKey,
        title = text(entry["title"]) ?: "",
        content = content,
        createdAt = now,
      )
    }
  }

  // 自动更新：按规则把日历的日期算出来（有同一天就只补空字段）
  applyCalendarRules(calendars, dates, currentDateKey)

  // 规则试算：模型指定一个虚拟日期，应用按规则算一次给它看
  val probes = applyProbes(raw, calendars, project.probes, now)

  return project.copy(
    calendars = calendars.map { it.toCalendar() },
    dates = dates.map { it.toDateRecord() },
    body = BodyState(summary = bodySummary, organs = organs.map { it.toOrgan() }),
    items = items.map { it.toItem() },
    bodyRecords = bodyRecords,
    diary = diary,
    currentDateKey = currentDateKey,
    characters = characters.map { it.toCharacter() },
    relations = relations.map { it.toRelation() },
    environments = environments.map { it.toEnvironment() },
    worldview = worldview.map { it.toWorldviewEntry() },
    probes = probes,
    dateAdvice = advice,
    characterRecords = characterRecords,
    // 下一段推荐整组替换：本轮没给就等于清空，上一轮的推荐不会留到这一轮之后
    suggestions = names(raw["suggest"]).map { it.trim() }.filter { it.isNotEmpty() }.take(6),
    updatedAt = now,
  )
}

/**
 * 只把日记按指定日期补进去：用户跳过一段日期之后，让模型补写被跳过那几天的日记。
 *
 * 这个入口不碰当前日期，也不碰任何别的数据；日历只认已有的，模型没写日期的日记一律丢弃，
 * 免得它把跳过期间的日记挂到当前日期上，或者凭空造出一个日历。
 */
fun applySkippedDiaries(project: Project, raw: JsonObject, messageId: String, now: Long): Pair<Project, Int> {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  val dates = project.dates.map { toWorkDate(it) }.toMutableList()
  val current = dates.find { it.key == project.currentDateKey }
  val diary = project.diary.toMutableList()
  var added = 0
  objList(raw["diary"]).forEach { entry ->
    val content = text(entry["content"]) ?: return@forEach
    val dateRaw = entry["date"] as? JsonObject ?: return@forEach
    val calendar = text(dateRaw["calendar"])?.let { name -> findCalendar(calendars, name) }
      ?: calendars.find { it.id == current?.calendarId }
      ?: return@forEach
    val year = clampInt(dateRaw["year"], -99999, 99999) ?: return@forEach
    val month = clampInt(dateRaw["month"], 1, calendar.monthsPerYear) ?: return@forEach
    val day = clampInt(dateRaw["day"], 1, calendar.daysPerMonth) ?: return@forEach
    val patch = DatePatch(
      calendar = calendar,
      year = year,
      month = month,
      day = day,
      label = text(dateRaw["label"]),
      color = null,
      colorState = ColorState.ABSENT,
      note = text(dateRaw["note"]),
    )
    val record = applyDatePatch(dates, patch)
    val title = text(entry["title"]) ?: ""
    val duplicated = diary.any {
      it.dateKey == record.key && it.title.trim() == title.trim() && it.content.trim() == content.trim()
    }
    if (!duplicated) {
      diary += DiaryEntry(
        id = createId(),
        messageId = messageId,
        dateKey = record.key,
        title = title,
        content = content,
        createdAt = now,
      )
      added++
    }
  }
  if (added == 0) {
    return project to 0
  }
  return project.copy(
    calendars = calendars.map { it.toCalendar() },
    dates = dates.map { it.toDateRecord() },
    diary = diary,
    updatedAt = now,
  ) to added
}

/**
 * 一次最多跳过多少天：跳得太远时宁可让用户分几次跳，也不要一口气造出几千条日期。
 */
const val MAX_SKIP_DAYS = 400

/**
 * 用户把日期跳到 [target]：把中间每一天（含终点）补成日期记录，并把当前日期挪过去。
 *
 * 这是用户点的，不是模型点的——模型只有建议权。规则命中的日子按规则给标签与底色，
 * 并标成 auto，以后规则改了它们会跟着重算。目标不晚于当前日期、或者跨得太远时返回 null。
 */
fun applyDateSkip(project: Project, calendarId: String, target: RuleDate, now: Long): Project? {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  val calendar = calendars.find { it.id == calendarId } ?: return null
  val shape = calendar.toCalendar()
  val dates = project.dates.map { toWorkDate(it) }.toMutableList()
  val from = dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id }
    ?: dates.filter { it.calendarId == calendar.id }
      .maxByOrNull { dateIndexOf(shape, RuleDate(it.year, it.month, it.day)) }
    ?: return null
  val fromDate = RuleDate(from.year, from.month, from.day)
  val span = dateIndexOf(shape, target) - dateIndexOf(shape, fromDate)
  if (span <= 0 || span > MAX_SKIP_DAYS) {
    return null
  }
  datesBetween(shape, fromDate, target, limit = MAX_SKIP_DAYS).forEach { point ->
    val key = dateKey(calendar.id, point.year, point.month, point.day)
    if (dates.none { it.key == key }) {
      val rule = calendar.rule
      val hit = rule != null && probeRule(shape, rule, point).hit
      if (hit) {
        rule?.color?.let { color -> upsertColor(calendar, color, null) }
      }
      dates += WorkDate(
        key = key,
        calendarId = calendar.id,
        year = point.year,
        month = point.month,
        day = point.day,
        label = if (hit && !rule?.label.isNullOrBlank()) {
          rule!!.label
        } else {
          defaultLabel(calendar, point.year, point.month, point.day)
        },
        colorId = if (hit) rule?.color else null,
        note = "",
        messageIds = mutableListOf(),
        auto = hit,
      )
    }
  }
  return project.copy(
    calendars = calendars.map { it.toCalendar() },
    dates = dates.map { it.toDateRecord() },
    currentDateKey = dateKey(calendar.id, target.year, target.month, target.day),
    dateAdvice = null,
    updatedAt = now,
  )
}

/**
 * 创建页专用：把模型这一轮确认下来的条目立刻落库。
 *
 * 只认人物、环境、世界观三类，且一律不删——创建页是「每确定一个就建一个」，
 * 不做删除，也不碰日期、日记、身体这些别的数据。返回这次建好或改写的条目名。
 *
 * [only] 限定这一次只认哪一类：创建页的提示词只让模型写一个字段，
 * 模型偶尔会顺手多写别的字段，这里按类别挡掉，避免人物讨论到一半冒出个世界观条目。
 */
fun applyCreatedPieces(
  project: Project,
  raw: JsonObject,
  now: Long,
  only: LibraryKind? = null,
): Pair<Project, List<String>> {
  val allowCharacters = only == null || only == LibraryKind.CHARACTER
  val allowEnvironments = only == null || only == LibraryKind.ENVIRONMENT
  val allowWorldview = only == null || only == LibraryKind.BACKGROUND
  val characters = project.characters.map { character ->
    WorkCharacter(
      character.id,
      character.name,
      character.role,
      character.summary,
      character.organs.map { WorkOrgan(it.id, it.name, it.status) }.toMutableList(),
      character.tags.toMutableList(),
    )
  }.toMutableList()
  val environments = project.environments.map {
    WorkEnvironment(it.id, it.name, it.description, it.characters.toMutableList())
  }.toMutableList()
  val worldview = project.worldview.map {
    WorkWorldview(it.id, it.name, it.content, it.updatedAt)
  }.toMutableList()

  val touched = mutableListOf<String>()
  if (allowCharacters) {
    objList(raw["characters"]).forEach { entry -> text(entry["name"])?.let { touched += it } }
  }
  if (allowEnvironments) {
    objList(raw["environments"]).forEach { entry -> text(entry["name"])?.let { touched += it } }
  }
  if (allowWorldview) {
    objList(raw["worldview"]).forEach { entry -> text(entry["name"])?.let { touched += it } }
  }

  if (allowCharacters) {
    applyCharacters(characters, objList(raw["characters"]), emptyList(), PluginBindings.ownershipOf(project))
  }
  if (allowEnvironments) applyEnvironments(environments, objList(raw["environments"]), emptyList())
  if (allowWorldview) applyWorldview(worldview, objList(raw["worldview"]), emptyList(), now)

  if (touched.isEmpty()) {
    return project to emptyList()
  }
  return project.copy(
    characters = characters.map { it.toCharacter() },
    environments = environments.map { it.toEnvironment() },
    worldview = worldview.map { it.toWorldviewEntry() },
    updatedAt = now,
  ) to touched.distinct()
}

/**
 * 创建页专用：把模型这一轮确认下来的插件立刻落库（默认不启用，由用户自己打开）。
 *
 * 同名的插件再写一次就是改写它；用户从外部导入的插件被模型改写时不直接生效，
 * 只存成待审版本，要用户点头——和插件面板里的规矩一样。返回这次建好或改写的插件名。
 */
fun applyCreatedPlugins(project: Project, raw: JsonObject, now: Long): Pair<Project, List<String>> {
  val drafts = objList(raw["plugins"]).mapNotNull { entry ->
    (PluginCodec.readDraft(entry.toString()) as? PluginCodec.DraftResult.Ok)?.draft
  }
  if (drafts.isEmpty()) {
    return project to emptyList()
  }
  val touched = mutableListOf<String>()
  var plugins = project.plugins
  drafts.forEach { draft ->
    val old = plugins.firstOrNull { it.name.equals(draft.name, ignoreCase = true) }
    when {
      old == null -> {
        plugins = plugins + PluginSpec(
          id = createId(),
          name = draft.name,
          version = 1,
          description = draft.description,
          language = draft.language,
          script = draft.script,
          targets = draft.targets,
          constraints = draft.constraints,
          hints = draft.hints,
          bindings = draft.bindings,
          panels = draft.panels,
          source = PluginSource.AGENT,
          enabled = false,
          createdAt = now,
          updatedAt = now,
        )
      }
      old.source == PluginSource.IMPORTED -> {
        // 用户导入的插件：模型改写要用户点头
        plugins = plugins.map { spec ->
          if (spec.id != old.id) {
            spec
          } else {
            spec.copy(
              pendingRevision = PluginRevision(
                script = draft.script,
                description = draft.description,
                targets = draft.targets,
                constraints = draft.constraints,
                bindings = draft.bindings,
                panels = draft.panels,
                note = draft.note,
                createdAt = now,
              ),
              updatedAt = now,
            )
          }
        }
      }
      else -> {
        plugins = plugins.map { spec ->
          if (spec.id != old.id) {
            spec
          } else {
            spec.copy(
              description = draft.description,
              language = draft.language,
              script = draft.script,
              targets = draft.targets,
              constraints = draft.constraints,
              hints = draft.hints,
              bindings = draft.bindings,
              panels = draft.panels,
              pendingRevision = null,
              updatedAt = now,
            )
          }
        }
      }
    }
    touched += old?.name ?: draft.name
  }
  return project.copy(plugins = plugins, updatedAt = now) to touched.distinct()
}

/** 状态块里被模型提到但格式不合法的字段，供界面提示 */
fun describeStateIssues(raw: JsonObject): List<String> {
  val issues = mutableListOf<String>()
  fun checkColor(value: JsonElement?, where: String) {
    if (value != null && value !is JsonNull && normalizeColor(value) == null) {
      val shown = (value as? JsonPrimitive)?.content ?: value.toString()
      issues += "$where 的底色「$shown」不是 #rrggbb 十六进制颜色，已忽略"
    }
  }
  (raw["calendar"] as? JsonObject)?.let { calendar ->
    objList(calendar["colors"]).forEach { checkColor(it["color"], "日历") }
    (calendar["rule"] as? JsonObject)?.let { checkColor(it["color"], "日历规则") }
  }
  objList(raw["calendars"]).forEach { calendar ->
    objList(calendar["colors"]).forEach { checkColor(it["color"], "日历") }
    (calendar["rule"] as? JsonObject)?.let { checkColor(it["color"], "日历规则") }
  }
  (raw["date"] as? JsonObject)?.let { checkColor(it["color"], "当前日期") }
  objList(raw["dates"]).forEach { checkColor(it["color"], "日期") }
  return issues
}

/**
 * 对比一轮状态块合并前后的差异，生成可点击跳转面板的变更摘要胶囊。
 */
fun diffStateChanges(before: Project, after: Project, raw: JsonObject?): List<StateChangeTag> {
  if (raw == null) return emptyList()
  val tags = mutableListOf<StateChangeTag>()

  if (after.currentDateKey != null && (after.currentDateKey != before.currentDateKey || raw["date"] is JsonObject)) {
    val current = after.dates.find { it.key == after.currentDateKey }
    if (current != null) {
      tags += StateChangeTag("date", current.label)
    }
  } else if (after.calendars != before.calendars || after.dates.size != before.dates.size || raw["dates"] is JsonArray) {
    val delta = after.dates.size - before.dates.size
    tags += StateChangeTag("date", if (delta > 0) "日期 +$delta" else "日历更新")
  }

  if (after.characters != before.characters) {
    val added = after.characters.size - before.characters.size
    val touched = objList(raw["characters"]).size
    val label = when {
      added > 0 -> "人物 +$added"
      touched > 0 -> "人物 ×$touched"
      else -> "人物更新"
    }
    tags += StateChangeTag("character", label)
  }

  if (after.relations != before.relations) {
    val added = after.relations.size - before.relations.size
    tags += StateChangeTag("relation", if (added > 0) "关系 +$added" else "关系更新")
  }

  if (after.environments != before.environments) {
    val added = after.environments.size - before.environments.size
    val firstEnv = objList(raw["environments"]).firstOrNull()?.let { text(it["name"]) }
    tags += StateChangeTag(
      "environment",
      when {
        firstEnv != null && objList(raw["environments"]).size == 1 -> "场景：$firstEnv"
        added > 0 -> "环境 +$added"
        else -> "环境更新"
      },
    )
  }

  if (after.worldview != before.worldview) {
    val added = after.worldview.size - before.worldview.size
    tags += StateChangeTag("worldview", if (added > 0) "世界观 +$added" else "世界观修订")
  }

  if (after.items != before.items) {
    val added = after.items.size - before.items.size
    val touched = objList(raw["items"]).size
    tags += StateChangeTag(
      "item",
      when {
        added > 0 -> "道具 +$added"
        touched > 0 -> "道具 ×$touched"
        else -> "道具变动"
      },
    )
  }

  if (after.diary.size > before.diary.size) {
    tags += StateChangeTag("diary", "日记 +${after.diary.size - before.diary.size}")
  }

  if (after.body != before.body) {
    tags += StateChangeTag("body", "身体更新")
  }

  return tags
}

/** 补全时可以指定只补哪几类数据；模型多给的类别一律不写入 */
enum class BackfillType {
  CALENDAR,
  DATE,
  BODY,
  CHARACTER,
  RELATION,
  ENVIRONMENT,
  ITEM,
  DIARY,
  WORLDVIEW;

  companion object {
    val ALL: Set<BackfillType> = entries.toSet()
  }
}

/** 补全结果：各类数据各新增了多少，供界面提示 */
data class BackfillCounts(
  val calendars: Int = 0,
  val dates: Int = 0,
  val organs: Int = 0,
  val items: Int = 0,
  val diary: Int = 0,
  val characters: Int = 0,
  val relations: Int = 0,
  val environments: Int = 0,
  /** 世界观里新增或改写的条目数 */
  val worldview: Int = 0,
  /** 被角色认领走的旧器官数 */
  val claimed: Int = 0,
  /** 颜色含义表里新增或改写的条目数 */
  val colors: Int = 0,
) {
  val total: Int
    get() = calendars + dates + organs + items + diary + characters + relations + environments +
      worldview + claimed + colors
}

/**
 * 按已有正文补全结构化数据：默认只补空缺，不改写、不删除任何已有内容。
 *
 * 与 [applyState] 的区别：
 * - 不接受 remove / itemsRemove，补全不会删掉已经记下的东西；
 * - 已有的器官、道具、日期只填空字段，写了内容的字段原样保留；
 * - 日记按「标题 + 正文」去重，重复补全不会多出一样的条目；
 * - 不动下一段推荐（推荐属于最后一轮正文）；
 * - [types] 之外的类别整块跳过：模型没被要求补的东西，即使它顺手写了也不会落库。
 *
 * [spec] 是用户额外给的要求：指定要生成哪个日历、只生成某段时间的日期，
 * 以及是否重填颜色含义表（重填时同一种颜色改写含义，没提到的旧颜色保留）。
 */



fun applyBackfill(
  project: Project,
  raw: JsonObject,
  now: Long,
  types: Set<BackfillType> = BackfillType.ALL,
  spec: BackfillSpec = BackfillSpec(),
): Pair<Project, BackfillCounts> {
  val calendars = project.calendars.map { WorkCalendar.of(it) }.toMutableList()
  val dates = project.dates.map { toWorkDate(it) }.toMutableList()
  val organs = project.body.organs.map { WorkOrgan(it.id, it.name, it.status) }.toMutableList()
  var bodySummary = project.body.summary
  val items = project.items.map { WorkItem(it.id, it.name, it.status, it.description, it.createdAt, it.updatedAt) }
    .toMutableList()
  val diary = project.diary.toMutableList()
  val characters = project.characters.map { character ->
    WorkCharacter(
      character.id,
      character.name,
      character.role,
      character.summary,
      character.organs.map { WorkOrgan(it.id, it.name, it.status) }.toMutableList(),
      character.tags.toMutableList(),
    )
  }.toMutableList()
  val relations = project.relations.map { WorkRelation(it.id, it.from, it.to, it.label, it.description) }.toMutableList()
  val environments = project.environments.map {
    WorkEnvironment(it.id, it.name, it.description, it.characters.toMutableList())
  }.toMutableList()
  val worldview = project.worldview.map {
    WorkWorldview(it.id, it.name, it.content, it.updatedAt)
  }.toMutableList()
  var currentDateKey = project.currentDateKey
  var addedCalendars = 0
  var addedDates = 0
  var addedOrgans = 0
  var addedItems = 0
  var addedDiary = 0
  var addedCharacters = 0
  var addedRelations = 0
  var addedEnvironments = 0
  var addedWorldview = 0
  var claimed = 0
  var changedColors = 0

  // 用户指定的日历：先按指定建好；模型报的日历名不同时一律以它为准
  // 没勾「日历」这一类时不按指定建日历，免得没勾类型也改数据
  var targetCalendar: WorkCalendar? = null
  var targetIsNew = false
  if (BackfillType.CALENDAR in types) {
    spec.calendar?.takeIf { it.name.isNotBlank() }?.let { wanted ->
      val existing = findCalendar(calendars, wanted.name)
      val calendar = existing ?: ensureCalendar(calendars, wanted.name).also {
        addedCalendars++
        targetIsNew = true
      }
      wanted.description.takeIf { it.isNotBlank() }?.let { calendar.description = it }
      wanted.monthsPerYear?.let { calendar.monthsPerYear = it.coerceIn(1, 100) }
      wanted.daysPerMonth?.let { calendar.daysPerMonth = it.coerceIn(1, 400) }
      targetCalendar = calendar
    }
  }

  // 日历：没有同名的才新建；已有的只补空着的说明与底色含义
  if (BackfillType.CALENDAR in types) {
    // 模型报的 calendar：指定了日历时以你填的为准，模型报的名字作废
    (raw["calendar"] as? JsonObject)?.let { calendarRaw ->
      val target = targetCalendar
      if (target != null) {
        val merged = mergeCalendarEntry(
          calendar = target,
          raw = calendarRaw,
          spec = spec,
          justCreated = targetIsNew,
          allowShape = spec.calendar?.monthsPerYear == null,
        )
        changedColors += merged.colorsChanged
      } else {
        val name = text(calendarRaw["name"]) ?: return@let
        val found = findCalendar(calendars, name)
        val calendar = found ?: ensureCalendar(calendars, name).also { addedCalendars++ }
        val merged = mergeCalendarEntry(
          calendar = calendar,
          raw = calendarRaw,
          spec = spec,
          justCreated = found == null,
          allowShape = true,
        )
        changedColors += merged.colorsChanged
      }
    }
    // 模型另外列出的 calendars：那是「另有用途的历法」，照单新建，不被指定的日历吞掉
    objList(raw["calendars"]).forEach { calendarRaw ->
      val name = text(calendarRaw["name"]) ?: return@forEach
      val target = targetCalendar
      if (target != null && sameName(target.name, name)) {
        // 就是你指定的那个：按你填的设定来
        val merged = mergeCalendarEntry(
          calendar = target,
          raw = calendarRaw,
          spec = spec,
          justCreated = targetIsNew,
          allowShape = false,
        )
        changedColors += merged.colorsChanged
        return@forEach
      }
      val found = findCalendar(calendars, name)
      val calendar = found ?: ensureCalendar(calendars, name).also { addedCalendars++ }
      val merged = mergeCalendarEntry(
        calendar = calendar,
        raw = calendarRaw,
        spec = spec,
        justCreated = found == null,
        allowShape = true,
      )
      changedColors += merged.colorsChanged
    }
  }

  // 日期：没有的建出来（不关联正文），已有的只填空字段
  val currentDate = dates.find { it.key == currentDateKey }
  val datePatches = mutableListOf<JsonObject>()
  if (BackfillType.DATE in types) {
    (raw["date"] as? JsonObject)?.let { datePatches += it }
    datePatches += objList(raw["dates"])
  }
  datePatches.forEach { entry ->
    // 指定了日历时，模型写的日历名一律作废，日期都归到指定的那个日历
    val patch = readDatePatch(entry, calendars, currentDate, targetCalendar)
    // 指定了时间范围时，范围之外的日期一律不建。
    // 判断用模型给的原始年月日：月份超出一个日历的月数时，钳制后可能反而落进范围里。
    if (spec.range != null) {
      val rawYear = rawInt(entry["year"])
      val rawMonth = rawInt(entry["month"])
      val rawDay = rawInt(entry["day"])
      val point = if (rawYear != null && rawMonth != null && rawDay != null) {
        DatePoint(rawYear, rawMonth, rawDay)
      } else {
        DatePoint(patch.year, patch.month, patch.day)
      }
      if (!spec.range.contains(point)) {
        return@forEach
      }
    }
    val key = dateKey(patch.calendar.id, patch.year, patch.month, patch.day)
    val record = dates.find { it.key == key }
    if (record == null) {
      applyDatePatch(dates, patch)
      addedDates++
      if (currentDateKey == null && entry === datePatches.firstOrNull()) {
        currentDateKey = key
      }
    } else {
      if (record.label.isEmpty()) {
        patch.label?.let { record.label = it }
      }
      if (record.note.isEmpty()) {
        patch.note?.let { record.note = it }
      }
      if (record.colorId == null && patch.colorState == ColorState.SET) {
        patch.color?.let { color ->
          upsertColor(patch.calendar, color, null)
          record.colorId = color
        }
      }
    }
  }

  // 身体：只补新的器官和空着的状态，不接受 remove
  if (project.options.body && BackfillType.BODY in types) {
    (raw["body"] as? JsonObject)?.let { bodyRaw ->
      if (bodySummary.isBlank()) {
        text(bodyRaw["summary"])?.let { bodySummary = it }
      }
      objList(bodyRaw["organs"]).forEach { entry ->
        val name = text(entry["name"]) ?: return@forEach
        val status = text(entry["status"]) ?: ""
        val existing = organs.find { sameName(it.name, name) }
        if (existing == null) {
          organs += WorkOrgan(createId(), name, status)
          addedOrgans++
        } else if (existing.status.isBlank() && status.isNotBlank()) {
          existing.status = status
        }
      }
    }
  }

  // 道具：只补新的和空着的字段，不接受 itemsRemove
  if (BackfillType.ITEM in types) {
    objList(raw["items"]).forEach { entry ->
      val name = text(entry["name"]) ?: return@forEach
      val status = text(entry["status"])
      val description = text(entry["description"])
      val existing = items.find { sameName(it.name, name) }
      if (existing == null) {
        items += WorkItem(createId(), name, status ?: "", description ?: "", now, now)
        addedItems++
      } else {
        if (existing.status.isBlank() && !status.isNullOrBlank()) {
          existing.status = status
          existing.updatedAt = now
        }
        if (existing.description.isBlank() && !description.isNullOrBlank()) {
          existing.description = description
          existing.updatedAt = now
        }
      }
    }
  }

  // 日记：标题 + 正文都相同的不再追加
  if (project.options.diary && BackfillType.DIARY in types) {
    val lastMessageId = project.messages.lastOrNull { it.role == "assistant" }?.id.orEmpty()
    objList(raw["diary"]).forEach { entry ->
      val content = text(entry["content"]) ?: return@forEach
      val title = text(entry["title"]) ?: ""
      val duplicated = diary.any { it.title.trim() == title.trim() && it.content.trim() == content.trim() }
      if (!duplicated) {
        diary += DiaryEntry(
          id = createId(),
          messageId = lastMessageId,
          dateKey = currentDateKey,
          title = title,
          content = content,
          createdAt = now,
        )
        addedDiary++
      }
    }
  }

  // 人物：只补新人物与空字段；claim 用来把还没归属人物的旧器官认领到某个角色名下
  val claimants = mutableListOf<WorkCharacter>()
  if (BackfillType.CHARACTER in types) {
    objList(raw["characters"]).forEach { entry ->
      val name = text(entry["name"]) ?: return@forEach
      val existing = characters.find { sameName(it.name, name) }
      val character = if (existing == null) {
        WorkCharacter(createId(), name, "", "", mutableListOf()).also {
          characters += it
          addedCharacters++
        }
      } else {
        existing
      }
      character.name = name
      if (character.role.isBlank()) {
        text(entry["role"])?.let { character.role = it }
      }
      if (character.summary.isBlank()) {
        text(entry["summary"])?.let { character.summary = it }
      }
      objList(entry["organs"]).forEach { organRaw ->
        val organName = text(organRaw["name"]) ?: return@forEach
        val status = text(organRaw["status"]) ?: ""
        val organ = character.organs.find { sameName(it.name, organName) }
        if (organ == null) {
          character.organs += WorkOrgan(createId(), organName, status)
        } else if (organ.status.isBlank() && status.isNotBlank()) {
          organ.status = status
        }
      }
      if (project.options.body) {
        names(entry["claim"]).forEach { value ->
          val legacy = organs.firstOrNull { sameName(it.name, value) } ?: return@forEach
          if (character.organs.none { sameName(it.name, legacy.name) }) {
            character.organs += WorkOrgan(createId(), legacy.name, legacy.status)
          }
          organs.remove(legacy)
          claimed++
          if (claimants.none { it.id == character.id }) {
            claimants += character
          }
        }
      }
    }
    // 旧器官被认领干净、且只有一个角色认领时，把「未归属」的总体状态一并交给它
    if (project.options.body && organs.isEmpty() && bodySummary.isNotBlank() &&
      claimants.size == 1 && claimants.first().summary.isBlank()
    ) {
      claimants.first().summary = bodySummary
      bodySummary = ""
    }
  }

  // 关系：同一对人 + 同一个关系名只记一条，已有说明不覆盖
  if (BackfillType.RELATION in types) {
    objList(raw["relations"]).forEach { entry ->
      val from = text(entry["from"]) ?: return@forEach
      val to = text(entry["to"]) ?: return@forEach
      if (sameName(from, to)) {
        return@forEach
      }
      val label = text(entry["label"]) ?: ""
      val existing = relations.find { relationKey(it.from, it.to, it.label) == relationKey(from, to, label) }
      if (existing == null) {
        relations += WorkRelation(createId(), from, to, label, text(entry["description"]) ?: "")
        addedRelations++
      } else if (existing.description.isBlank()) {
        text(entry["description"])?.let { existing.description = it }
      }
    }
  }

  // 环境：没有同名的才新建；已有的只补空着的说明，出场名单只增不减
  if (BackfillType.ENVIRONMENT in types) {
    objList(raw["environments"]).forEach { entry ->
      val name = text(entry["name"]) ?: return@forEach
      val existing = environments.find { sameName(it.name, name) }
      val environment = if (existing == null) {
        WorkEnvironment(createId(), name, "", mutableListOf()).also {
          environments += it
          addedEnvironments++
        }
      } else {
        existing
      }
      if (environment.description.isBlank()) {
        text(entry["description"])?.let { environment.description = it }
      }
      names(entry["characters"]).forEach { value ->
        if (environment.characters.none { sameName(it, value) }) {
          environment.characters += value
        }
      }
    }
  }

  // 世界观：没有同名的才新建；同名的按模型写的内容改写
  if (BackfillType.WORLDVIEW in types) {
    objList(raw["worldview"]).forEach { entry ->
      val name = text(entry["name"]) ?: return@forEach
      val content = text(entry["content"]) ?: ""
      val existing = worldview.find { sameName(it.name, name) }
      if (existing == null) {
        worldview += WorkWorldview(createId(), name, content, now)
        addedWorldview++
      } else if (content.isNotBlank() && content != existing.content) {
        existing.content = content
        existing.updatedAt = now
        addedWorldview++
      }
    }
  }

  // 自动更新：按规则把日历的日期算出来（用户限定了范围就只在范围里算）
  applyCalendarRules(calendars, dates, currentDateKey, spec.range)

  // 规则试算：模型也可以在补全时指定一个虚拟日期试试规则
  val probes = applyProbes(raw, calendars, project.probes, now)

  val next = project.copy(
    calendars = calendars.map { it.toCalendar() },
    dates = dates.map { it.toDateRecord() },
    body = BodyState(summary = bodySummary, organs = organs.map { it.toOrgan() }),
    items = items.map { it.toItem() },
    diary = diary,
    currentDateKey = currentDateKey,
    characters = characters.map { it.toCharacter() },
    relations = relations.map { it.toRelation() },
    environments = environments.map { it.toEnvironment() },
    worldview = worldview.map { it.toWorldviewEntry() },
    probes = probes,
    updatedAt = now,
  )
  return next to BackfillCounts(
    calendars = addedCalendars,
    dates = addedDates,
    organs = addedOrgans,
    items = addedItems,
    diary = addedDiary,
    characters = addedCharacters,
    relations = addedRelations,
    environments = addedEnvironments,
    worldview = addedWorldview,
    claimed = claimed,
    colors = changedColors,
  )
}
