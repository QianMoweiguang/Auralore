package com.novel.demo.plugin

import com.novel.demo.data.Character
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.Relation
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.createId

/**
 * 面板数据与插件条目之间的桥。
 *
 * 面板里的数据是带类型的模型对象，插件看到的是「字段名到值」的普通映射，
 * 这里的活儿就是把两者对上：每条数据都带上 id，宿主才能逐条核对脚本改了什么。
 *
 * 八个面板都支持：character、relation、environment、worldview、diary、body、item、date。
 * date 面板本来没有 id，用 [DateRecord.key] 顶上；body 面板取的是 project.body.organs。
 *
 * 转换要能往返：entriesOf(withEntries(p, panel, entriesOf(p, panel), now), panel) 与原来的条目一致。
 */
object PanelBridge {

  /** 取某个面板的全部条目 */
  fun entriesOf(project: Project, panel: String): List<PluginEntry> = when (panel) {
    PluginPanels.CHARACTER -> project.characters.map { characterEntry(it) }
    PluginPanels.RELATION -> project.relations.map { relationEntry(it) }
    PluginPanels.ENVIRONMENT -> project.environments.map { environmentEntry(it) }
    PluginPanels.WORLDVIEW -> project.worldview.map { worldviewEntry(it) }
    PluginPanels.DIARY -> project.diary.map { diaryEntry(it) }
    PluginPanels.BODY -> project.body.organs.map { organEntry(it) }
    PluginPanels.ITEM -> project.items.map { itemEntry(it) }
    PluginPanels.DATE -> project.dates.map { dateEntry(it) }
    else -> emptyList()
  }

  /**
   * 把条目写回项目，返回一份新的项目。
   *
   * @param now 写回时的时间戳，用来更新项目与条目的 updatedAt
   */
  fun withEntries(
    project: Project,
    panel: String,
    entries: List<PluginEntry>,
    now: Long,
  ): Project = when (panel) {
    PluginPanels.CHARACTER -> project.copy(
      characters = entries.map { characterOf(it) },
      updatedAt = now,
    )
    PluginPanels.RELATION -> project.copy(
      relations = entries.map { relationOf(it) },
      updatedAt = now,
    )
    PluginPanels.ENVIRONMENT -> project.copy(
      environments = entries.map { environmentOf(it) },
      updatedAt = now,
    )
    PluginPanels.WORLDVIEW -> {
      val before = project.worldview.map { worldviewEntry(it) }
      project.copy(
        worldview = entries.map { entry ->
          val original = before.firstOrNull { it["id"] == entry["id"] }
          val changed = original == null || original != entry
          worldviewOf(entry, if (changed) now else longOf(entry, "updatedAt"))
        },
        updatedAt = now,
      )
    }
    PluginPanels.DIARY -> project.copy(
      diary = entries.map { diaryOf(it) },
      updatedAt = now,
    )
    PluginPanels.BODY -> project.copy(
      body = project.body.copy(organs = entries.map { organOf(it) }),
      updatedAt = now,
    )
    PluginPanels.ITEM -> {
      val before = project.items.map { itemEntry(it) }
      project.copy(
        items = entries.map { entry ->
          val original = before.firstOrNull { it["id"] == entry["id"] }
          val changed = original == null || original != entry
          itemOf(entry, if (changed) now else longOf(entry, "updatedAt"))
        },
        updatedAt = now,
      )
    }
    PluginPanels.DATE -> {
      val dates = entries.map { dateOf(it) }
      val current = project.currentDateKey
      project.copy(
        dates = dates,
        // 当前日期被删掉了，就别再指着它
        currentDateKey = if (current != null && dates.none { it.key == current }) null else current,
        updatedAt = now,
      )
    }
    else -> project
  }

  /**
   * 插件这一轮在某个面板上的改动：改动前与改动后。
   */
  data class PanelWrite(
    val panel: String,
    /** 脚本跑之前这个面板长什么样 */
    val before: List<PluginEntry>,
    /** 脚本跑完之后这个面板长什么样 */
    val after: List<PluginEntry>,
  )

  /**
   * 把插件这一轮的改动补到最新项目上：只改插件真的动过的地方。
   *
   * 插件跑的时候项目可能又被改过（模型刚写完一轮）。
   * 这时整份覆盖会把别人刚写的东西抹掉，整份丢弃又让这一轮算出来的数值白改。
   * 所以逐字段比对：插件动过哪几个字段，就只把这几个字段写到最新项目上；
   * 别人同时动过的字段以别人为准，不抢。
   */
  fun mergeWrite(project: Project, write: PanelWrite, now: Long): Project = when (write.panel) {
    PluginPanels.CHARACTER -> mergeCharacters(project, write, now)
    PluginPanels.DATE -> mergeDates(project, write, now)
    else -> withEntries(project, write.panel, write.after, now)
  }

  /** 人物：插件动过的器官与标签补到最新的人物身上，总体描述不抢别人改过的 */
  private fun mergeCharacters(project: Project, write: PanelWrite, now: Long): Project {
    val beforeById = write.before.associateBy { idOf(it) }
    val afterById = write.after.associateBy { idOf(it) }
    val characters = project.characters.map { character ->
      val after = afterById[character.id] ?: return@map character
      val before = beforeById[character.id] ?: return@map character
      val organs = mergeOrgans(character.organs, before, after)
      val tags = mergeTags(character.tags, before, after)
      val summary = mergeText(character.summary, before, after, "summary")
      character.copy(organs = organs, tags = tags, summary = summary)
    }
    // 插件新建的人物：补上
    val known = project.characters.map { it.id }.toSet()
    val added = write.after
      .filter { idOf(it) !in known && beforeById[idOf(it)] == null }
      .map { characterOf(it) }
    return project.copy(characters = characters + added, updatedAt = now)
  }

  /** 器官：插件改过哪几个，就只改哪几个；别的器官原样留着 */
  private fun mergeOrgans(
    current: List<Organ>,
    before: PluginEntry,
    after: PluginEntry,
  ): List<Organ> {
    val beforeOrgans = maps(before, "organs").associateBy { idOf(it) }
    val changed = maps(after, "organs").filter { organ ->
      val old = beforeOrgans[idOf(organ)]
      old == null || old["status"] != organ["status"] || old["name"] != organ["name"]
    }
    if (changed.isEmpty()) {
      return current
    }
    var out = current.toMutableList()
    changed.forEach { organ ->
      val id = idOf(organ)
      val at = out.indexOfFirst { it.id == id }
      val converted = organOf(organ)
      if (at >= 0) {
        out[at] = converted
      } else {
        out.add(converted)
      }
    }
    return out
  }

  /** 标签：插件消费掉的那几个要去掉，它新加的要加上 */
  private fun mergeTags(
    current: List<String>,
    before: PluginEntry,
    after: PluginEntry,
  ): List<String> {
    val beforeTags = strings(before, "tags")
    val afterTags = strings(after, "tags")
    if (beforeTags == afterTags) {
      return current
    }
    val removed = beforeTags.filter { it !in afterTags }
    val added = afterTags.filter { it !in beforeTags }
    var out = current.filter { it !in removed }.toMutableList()
    added.forEach { tag ->
      if (out.none { it == tag }) {
        out.add(tag)
      }
    }
    return out
  }

  /** 文字字段：插件改过就照插件的，别人同时改过就以别人的为准 */
  private fun mergeText(
    current: String,
    before: PluginEntry,
    after: PluginEntry,
    key: String,
  ): String {
    val old = text(before, key)
    val next = text(after, key)
    if (old == next) {
      return current
    }
    return if (current == old) next else current
  }

  /** 日期：插件改过的备注补上；它新建的日期补进来 */
  private fun mergeDates(project: Project, write: PanelWrite, now: Long): Project {
    val beforeByKey = write.before.associateBy { idOf(it) }
    val afterByKey = write.after.associateBy { idOf(it) }
    val dates = project.dates.map { record ->
      val after = afterByKey[record.key] ?: return@map record
      val before = beforeByKey[record.key] ?: return@map record
      record.copy(
        note = mergeText(record.note, before, after, "note"),
        label = mergeText(record.label, before, after, "label"),
      )
    }
    val known = project.dates.map { it.key }.toSet()
    val added = write.after
      .filter { idOf(it) !in known && beforeByKey[idOf(it)] == null }
      .map { dateOf(it) }
    return project.copy(dates = dates + added, updatedAt = now)
  }

  /**
   * 某个面板的条目有哪些字段。
   *
   * 插件新增条目时只能带这些字段：多出来的字段宿主不认，会被丢掉。
   * 字段名与下面各个 entry 构造器一一对应，改一处就得改另一处。
   */
  fun fieldsOf(panel: String): Set<String> = when (panel) {
    PluginPanels.CHARACTER -> setOf("id", "name", "role", "summary", "organs", "tags")
    PluginPanels.RELATION -> setOf("id", "from", "to", "label", "description")
    PluginPanels.ENVIRONMENT -> setOf("id", "name", "description", "characters")
    PluginPanels.WORLDVIEW -> setOf("id", "name", "content", "updatedAt")
    PluginPanels.DIARY -> setOf("id", "messageId", "dateKey", "title", "content", "createdAt")
    PluginPanels.BODY -> setOf("id", "name", "status")
    PluginPanels.ITEM -> setOf("id", "name", "status", "description", "createdAt", "updatedAt")
    PluginPanels.DATE -> setOf(
      "id", "calendarId", "year", "month", "day", "label", "colorId", "note", "messageIds", "auto",
    )
    else -> emptySet()
  }

  // ---------------- 项目数据 -> 条目 ----------------
  private fun characterEntry(character: Character): PluginEntry = linkedMapOf<String, Any?>(
    "id" to character.id,
    "name" to character.name,
    "role" to character.role,
    "summary" to character.summary,
    "organs" to character.organs.map { organEntry(it) },
    "tags" to character.tags,
  )

  private fun relationEntry(relation: Relation): PluginEntry = linkedMapOf<String, Any?>(
    "id" to relation.id,
    "from" to relation.from,
    "to" to relation.to,
    "label" to relation.label,
    "description" to relation.description,
  )

  private fun environmentEntry(environment: Environment): PluginEntry = linkedMapOf<String, Any?>(
    "id" to environment.id,
    "name" to environment.name,
    "description" to environment.description,
    "characters" to environment.characters,
  )

  private fun worldviewEntry(entry: WorldviewEntry): PluginEntry = linkedMapOf<String, Any?>(
    "id" to entry.id,
    "name" to entry.name,
    "content" to entry.content,
    "updatedAt" to entry.updatedAt,
  )

  private fun diaryEntry(entry: DiaryEntry): PluginEntry = linkedMapOf<String, Any?>(
    "id" to entry.id,
    "messageId" to entry.messageId,
    "dateKey" to entry.dateKey,
    "title" to entry.title,
    "content" to entry.content,
    "createdAt" to entry.createdAt,
  )

  private fun organEntry(organ: Organ): PluginEntry = linkedMapOf<String, Any?>(
    "id" to organ.id,
    "name" to organ.name,
    "status" to organ.status,
  )

  private fun itemEntry(item: Item): PluginEntry = linkedMapOf<String, Any?>(
    "id" to item.id,
    "name" to item.name,
    "status" to item.status,
    "description" to item.description,
    "createdAt" to item.createdAt,
    "updatedAt" to item.updatedAt,
  )

  private fun dateEntry(record: DateRecord): PluginEntry = linkedMapOf<String, Any?>(
    // date 面板没有 id，用 key 顶上
    "id" to record.key,
    "calendarId" to record.calendarId,
    "year" to record.year,
    "month" to record.month,
    "day" to record.day,
    "label" to record.label,
    "colorId" to record.colorId,
    "note" to record.note,
    "messageIds" to record.messageIds,
    "auto" to record.auto,
  )

  // ---------------- 条目 -> 项目数据 ----------------

  private fun characterOf(entry: PluginEntry): Character = Character(
    id = identityOf(entry),
    name = text(entry, "name"),
    role = text(entry, "role"),
    summary = text(entry, "summary"),
    organs = maps(entry, "organs").map { organOf(it) },
    tags = strings(entry, "tags"),
  )

  private fun relationOf(entry: PluginEntry): Relation = Relation(
    id = identityOf(entry),
    from = text(entry, "from"),
    to = text(entry, "to"),
    label = text(entry, "label"),
    description = text(entry, "description"),
  )

  private fun environmentOf(entry: PluginEntry): Environment = Environment(
    id = identityOf(entry),
    name = text(entry, "name"),
    description = text(entry, "description"),
    characters = strings(entry, "characters"),
  )

  private fun worldviewOf(entry: PluginEntry, updatedAt: Long): WorldviewEntry = WorldviewEntry(
    id = identityOf(entry),
    name = text(entry, "name"),
    content = text(entry, "content"),
    updatedAt = updatedAt,
  )

  private fun diaryOf(entry: PluginEntry): DiaryEntry = DiaryEntry(
    id = identityOf(entry),
    messageId = text(entry, "messageId"),
    dateKey = nullableText(entry, "dateKey"),
    title = text(entry, "title"),
    content = text(entry, "content"),
    createdAt = longOf(entry, "createdAt"),
  )

  private fun organOf(entry: PluginEntry): Organ = Organ(
    id = identityOf(entry),
    name = text(entry, "name"),
    status = text(entry, "status"),
  )

  private fun itemOf(entry: PluginEntry, updatedAt: Long): Item = Item(
    id = identityOf(entry),
    name = text(entry, "name"),
    status = text(entry, "status"),
    description = text(entry, "description"),
    createdAt = longOf(entry, "createdAt"),
    updatedAt = updatedAt,
  )

  private fun dateOf(entry: PluginEntry): DateRecord = DateRecord(
    key = idOf(entry),
    calendarId = text(entry, "calendarId"),
    year = intOf(entry, "year"),
    month = intOf(entry, "month"),
    day = intOf(entry, "day"),
    label = text(entry, "label"),
    colorId = nullableText(entry, "colorId"),
    note = text(entry, "note"),
    messageIds = strings(entry, "messageIds"),
    auto = booleanOf(entry, "auto"),
  )

  // ---------------- 取值的小工具 ----------------

  /** 条目里的 id */
  private fun idOf(entry: PluginEntry): String = entry["id"]?.toString()?.trim().orEmpty()

  /** 条目的身份：没有 id 就新给一个，宿主不替脚本保留空身份 */
  private fun identityOf(entry: PluginEntry): String = idOf(entry).ifEmpty { createId() }

  /** 文本字段 */
  private fun text(entry: PluginEntry, key: String): String = entry[key]?.toString().orEmpty()

  /** 可以是空的文本字段 */
  private fun nullableText(entry: PluginEntry, key: String): String? = entry[key]?.toString()

  /** 整数时间戳之类的字段 */
  private fun longOf(entry: PluginEntry, key: String): Long = (entry[key] as? Number)?.toLong() ?: 0L

  /** 整数字段 */
  private fun intOf(entry: PluginEntry, key: String): Int = (entry[key] as? Number)?.toInt() ?: 0

  /** 布尔字段 */
  private fun booleanOf(entry: PluginEntry, key: String): Boolean = when (val value = entry[key]) {
    null -> false
    is Boolean -> value
    is Number -> value.toDouble() != 0.0
    else -> value.toString() == "true"
  }

  /** 字符串列表字段 */
  private fun strings(entry: PluginEntry, key: String): List<String> =
    (entry[key] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()

  /** 嵌套的条目列表字段 */
  private fun maps(entry: PluginEntry, key: String): List<PluginEntry> =
    (entry[key] as? List<*>)?.mapNotNull { raw ->
      val map = raw as? Map<*, *> ?: return@mapNotNull null
      val item = LinkedHashMap<String, Any?>()
      map.forEach { (name, value) -> item[name.toString()] = value }
      item
    } ?: emptyList()
}
