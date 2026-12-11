package com.novel.demo.novel

import com.novel.demo.data.Project
import com.novel.demo.data.ToolTrace
import com.novel.demo.llm.ToolCall
import com.novel.demo.llm.ToolSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 给模型用的只读现场查询工具。
 *
 * 上下文提示词为了控制长度，只放当前场景相关的摘要与近期数据；
 * 当模型需要确切的人物细节、完整日历区间、某条世界观/道具/环境说明，或需要翻阅以往日记原文与历史快照时，
 * 可以按需调用这里的四个工具现场查证。
 */

private val toolJson = Json { ignoreUnknownKeys = true }

/** 查人物：他在哪些环境里、总体状态、器官状态、和谁什么关系 */
private val characterStatusTool = ToolSpec(
  name = "get_character_status",
  description = "查询人物的当前位置与状态：出现在哪些环境里、总体状态、各器官状态、与谁的关系、" +
    "以及他的标签（标签里写了日历名，就表示这个人归那个历法管）。" +
    "name 留空表示查询全部人物。",
  parameters = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
      put("name", buildJsonObject {
        put("type", "string")
        put("description", "要查询的人物名；留空表示返回全部人物")
      })
    })
  },
)

/** 查日历：每个日历的形状与它记下的日期 */
private val calendarDatesTool = ToolSpec(
  name = "get_calendar_dates",
  description = "查询各个日历的日期信息：每个日历的名称、每年月数、每月天数、自动更新规则，" +
    "以及它记下的日期（年月日、显示名、底色含义、备注）。calendar 留空表示返回全部日历；" +
    "from / to 可以把日期限定在一段范围内（形如 41-1-1）。",
  parameters = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
      put("calendar", buildJsonObject {
        put("type", "string")
        put("description", "日历名；留空表示返回全部日历")
      })
      put("from", buildJsonObject {
        put("type", "string")
        put("description", "起始日期，形如 41-1-1；留空表示不限")
      })
      put("to", buildJsonObject {
        put("type", "string")
        put("description", "结束日期，形如 41-6-30；留空表示不限")
      })
    })
  },
)

/** 查世界观设定、场景环境与道具详情 */
private val worldInfoTool = ToolSpec(
  name = "get_world_info",
  description = "查询项目的世界观设定（worldview）、场景环境及在场角色（environments）、道具状态与来历（items）。" +
    "可按 category 指定只查某一类，并用 keyword 按关键词筛选。",
  parameters = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
      put("category", buildJsonObject {
        put("type", "string")
        put("description", "查询类别：all（全部，默认）、worldview（世界观）、environments（环境）、items（道具）")
      })
      put("keyword", buildJsonObject {
        put("type", "string")
        put("description", "关键词筛选（匹配名称、说明、状态或出场人物）；留空返回全部")
      })
    })
  },
)

/** 查日记原文、身体历史快照与前情摘要 */
private val storyRecordsTool = ToolSpec(
  name = "get_story_records",
  description = "查询历史日记全文（diary）、身体状态历史记录（body）与前情压缩摘要（summaries）。" +
    "提示词中只列出近期日记标题，需要阅读日记正文或回溯早期身体变化时请调用本工具。",
  parameters = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
      put("kind", buildJsonObject {
        put("type", "string")
        put("description", "记录类型：all（全部，默认）、diary（日记全文）、body（身体历史）、summaries（前情摘要）")
      })
      put("keyword", buildJsonObject {
        put("type", "string")
        put("description", "按标题、正文、日期或器官关键词筛选；留空返回最近条目")
      })
      put("limit", buildJsonObject {
        put("type", "integer")
        put("description", "每类最多返回多少条（默认 10，最多 30）")
      })
    })
  },
)

/** 本项目可用的工具清单 */
fun toolSpecs(): List<ToolSpec> = listOf(
  characterStatusTool,
  calendarDatesTool,
  worldInfoTool,
  storyRecordsTool,
)

private fun argText(arguments: JsonObject, key: String): String? =
  (arguments[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

private fun argInt(arguments: JsonObject, key: String, default: Int, min: Int, max: Int): Int {
  val raw = (arguments[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: return default
  return raw.coerceIn(min, max)
}

/** 执行一次工具调用，返回给模型看的 JSON 文本 */
fun executeTool(project: Project, call: ToolCall): String =
  when (call.name) {
    "get_character_status" -> characterStatusResult(project, call.arguments)
    "get_calendar_dates" -> calendarDatesResult(project, call.arguments)
    "get_world_info" -> worldInfoResult(project, call.arguments)
    "get_story_records" -> storyRecordsResult(project, call.arguments)
    else -> buildJsonObject {
      put("error", "没有这个工具：${call.name}")
    }.toString()
  }

/** 执行工具并同时生成可读的轨迹记录，供界面展示模型查了什么、拿到了什么 */
fun executeToolWithTrace(project: Project, call: ToolCall): Pair<String, ToolTrace> {
  val result = executeTool(project, call)
  val trace = ToolTrace(
    name = call.name,
    summary = describeToolCall(call),
    resultSummary = summarizeToolResult(call, result),
    resultRaw = result.take(1200),
  )
  return result to trace
}

/** 把工具调用转换成简短的人类可读描述 */
fun describeToolCall(call: ToolCall): String = when (call.name) {
  "get_character_status" -> {
    val name = argText(call.arguments, "name")
    if (name == null) "查询全部人物状态" else "查询人物：$name"
  }
  "get_calendar_dates" -> {
    val cal = argText(call.arguments, "calendar") ?: "全部日历"
    val from = argText(call.arguments, "from")
    val to = argText(call.arguments, "to")
    val range = listOfNotNull(from, to).takeIf { it.isNotEmpty() }?.joinToString(" ~ ")
    if (range == null) "查询日历：$cal" else "查询日历：$cal ($range)"
  }
  "get_world_info" -> {
    val category = when (argText(call.arguments, "category")?.lowercase()) {
      "worldview" -> "世界观"
      "environments" -> "场景环境"
      "items" -> "道具"
      else -> "世界观/环境/道具"
    }
    val keyword = argText(call.arguments, "keyword")
    if (keyword == null) "查询$category" else "查询$category：$keyword"
  }
  "get_story_records" -> {
    val kind = when (argText(call.arguments, "kind")?.lowercase()) {
      "diary" -> "日记原文"
      "body" -> "身体记录"
      "summaries" -> "前情摘要"
      else -> "日记与历史记录"
    }
    val keyword = argText(call.arguments, "keyword")
    if (keyword == null) "查阅$kind" else "查阅$kind：$keyword"
  }
  else -> call.name
}

/** 从工具返回的 JSON 提取一行简明计数，方便用户在消息卡片上速览 */
fun summarizeToolResult(call: ToolCall, resultJson: String): String {
  val obj = runCatching { toolJson.parseToJsonElement(resultJson) as? JsonObject }.getOrNull()
    ?: return "已完成查询"
  (obj["error"] as? JsonPrimitive)?.content?.let { return it }
  return when (call.name) {
    "get_character_status" -> {
      val list = obj["characters"] as? JsonArray
      val names = list?.mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.content }.orEmpty()
      if (names.isEmpty()) "未找到匹配人物" else "返回 ${names.size} 名人物（${names.take(3).joinToString("、")}）"
    }
    "get_calendar_dates" -> {
      val cals = obj["calendars"] as? JsonArray ?: JsonArray(emptyList())
      val dateCount = cals.sumOf { (((it as? JsonObject)?.get("dates")) as? JsonArray)?.size ?: 0 }
      "返回 ${cals.size} 个日历 · $dateCount 条日期"
    }
    "get_world_info" -> {
      val parts = listOfNotNull(
        (obj["worldview"] as? JsonArray)?.let { "世界观 ${it.size}" },
        (obj["environments"] as? JsonArray)?.let { "环境 ${it.size}" },
        (obj["items"] as? JsonArray)?.let { "道具 ${it.size}" },
      )
      parts.joinToString(" · ").ifEmpty { "无匹配条目" }
    }
    "get_story_records" -> {
      val parts = listOfNotNull(
        (obj["diary"] as? JsonArray)?.let { "日记 ${it.size} 篇" },
        (obj["bodyRecords"] as? JsonArray)?.let { "身体快照 ${it.size} 条" },
        (obj["summaries"] as? JsonArray)?.let { "摘要 ${it.size} 段" },
      )
      parts.joinToString(" · ").ifEmpty { "无历史记录" }
    }
    else -> "已完成查询"
  }
}

/** 人物位置由环境里的出场名单反推：谁出现在这个环境，就算在这个环境 */
internal fun locationsOf(project: Project, name: String): List<String> =
  project.environments
    .filter { environment -> environment.characters.any { it.equals(name, ignoreCase = true) } }
    .map { environment -> environment.name }

private fun characterStatusResult(project: Project, arguments: JsonObject): String {
  val wanted = argText(arguments, "name")
  val exact = project.characters.filter { wanted == null || it.name.equals(wanted, ignoreCase = true) }
  val matched = if (exact.isNotEmpty() || wanted == null) {
    exact
  } else {
    project.characters.filter { it.name.contains(wanted, ignoreCase = true) }
  }
  val characters = matched.map { character ->
    buildJsonObject {
      put("name", character.name)
      put("role", character.role)
      put("status", character.summary)
      put(
        "tags",
        buildJsonArray {
          character.tags.forEach { tag -> add(JsonPrimitive(tag)) }
        },
      )
      put(
        "locations",
        buildJsonArray {
          locationsOf(project, character.name).forEach { location -> add(JsonPrimitive(location)) }
        },
      )
      put(
        "organs",
        buildJsonArray {
          character.organs.forEach { organ ->
            add(
              buildJsonObject {
                put("name", organ.name)
                put("status", organ.status)
              },
            )
          }
        },
      )
      put(
        "relations",
        buildJsonArray {
          project.relations
            .filter { relation ->
              relation.from.equals(character.name, ignoreCase = true) ||
                relation.to.equals(character.name, ignoreCase = true)
            }
            .forEach { relation ->
              add(
                buildJsonObject {
                  val other = if (relation.from.equals(character.name, ignoreCase = true)) relation.to else relation.from
                  put("with", other)
                  put("label", relation.label)
                  put("description", relation.description)
                },
              )
            }
        },
      )
    }
  }
  return buildJsonObject {
    put("characters", JsonArray(characters))
  }.toString()
}

private fun calendarDatesResult(project: Project, arguments: JsonObject): String {
  val wanted = argText(arguments, "calendar")
  val from = parseDatePoint(argText(arguments, "from"))
  val to = parseDatePoint(argText(arguments, "to"))
  val current = project.dates.find { it.key == project.currentDateKey }
  val calendars = project.calendars
    .filter { wanted == null || it.name.equals(wanted, ignoreCase = true) || it.name.contains(wanted, ignoreCase = true) }
    .map { calendar ->
      val dates = project.dates
        .filter { date -> date.calendarId == calendar.id }
        .filter { date -> inRange(date.year, date.month, date.day, from, to) }
        .map { date ->
          buildJsonObject {
            put("year", date.year)
            put("month", date.month)
            put("day", date.day)
            put("label", date.label)
            put("color", date.colorId ?: "")
            put(
              "meaning",
              calendar.colors.firstOrNull { it.color == date.colorId }?.meaning ?: "",
            )
            put("note", date.note)
          }
        }
      buildJsonObject {
        put("name", calendar.name)
        put("description", calendar.description)
        put("monthsPerYear", calendar.monthsPerYear)
        put("daysPerMonth", calendar.daysPerMonth)
        // 有自动更新规则时把规则也报出来：那些日子是按规则算出来的
        put("rule", calendar.rule?.let { describeRule(it) } ?: "")
        put(
          "currentDate",
          if (current != null && current.calendarId == calendar.id) {
            "${current.year}-${current.month}-${current.day}"
          } else {
            ""
          },
        )
        put("dates", JsonArray(dates))
      }
    }
  return buildJsonObject {
    put("calendars", JsonArray(calendars))
  }.toString()
}

private fun worldInfoResult(project: Project, arguments: JsonObject): String {
  val category = argText(arguments, "category")?.lowercase() ?: "all"
  val keyword = argText(arguments, "keyword")
  fun matches(vararg fields: String): Boolean =
    keyword == null || fields.any { it.contains(keyword, ignoreCase = true) }

  return buildJsonObject {
    if (category == "all" || category == "worldview") {
      val list = project.worldview
        .filter { matches(it.name, it.content) }
        .map { entry ->
          buildJsonObject {
            put("name", entry.name)
            put("content", entry.content)
          }
        }
      put("worldview", JsonArray(list))
    }
    if (category == "all" || category == "environments") {
      val list = project.environments
        .filter { matches(it.name, it.description, it.characters.joinToString(" ")) }
        .map { env ->
          buildJsonObject {
            put("name", env.name)
            put("description", env.description)
            put("characters", buildJsonArray { env.characters.forEach { add(JsonPrimitive(it)) } })
          }
        }
      put("environments", JsonArray(list))
    }
    if (category == "all" || category == "items") {
      val list = project.items
        .filter { matches(it.name, it.status, it.description) }
        .map { item ->
          buildJsonObject {
            put("name", item.name)
            put("status", item.status)
            put("description", item.description)
          }
        }
      put("items", JsonArray(list))
    }
  }.toString()
}

private fun storyRecordsResult(project: Project, arguments: JsonObject): String {
  val kind = argText(arguments, "kind")?.lowercase() ?: "all"
  val keyword = argText(arguments, "keyword")
  val limit = argInt(arguments, "limit", default = 10, min = 1, max = 30)
  fun dateLabel(dateKey: String?): String =
    dateKey?.let { key -> project.dates.find { it.key == key }?.label }.orEmpty()
  fun matches(vararg fields: String): Boolean =
    keyword == null || fields.any { it.contains(keyword, ignoreCase = true) }

  return buildJsonObject {
    if (kind == "all" || kind == "diary") {
      val list = project.diary
        .filter { entry -> matches(entry.title, entry.content, dateLabel(entry.dateKey)) }
        .takeLast(limit)
        .map { entry ->
          buildJsonObject {
            put("title", entry.title.ifBlank { "无题" })
            put("date", dateLabel(entry.dateKey))
            put("content", entry.content)
          }
        }
      put("diary", JsonArray(list))
    }
    if (kind == "all" || kind == "body") {
      val list = project.bodyRecords
        .filter { record ->
          matches(
            record.summary,
            dateLabel(record.dateKey),
            record.organs.joinToString(" ") { "${it.name} ${it.status}" },
          )
        }
        .takeLast(limit)
        .map { record ->
          buildJsonObject {
            put("date", dateLabel(record.dateKey))
            put("summary", record.summary)
            put(
              "organs",
              buildJsonArray {
                record.organs.forEach { organ ->
                  add(buildJsonObject {
                    put("name", organ.name)
                    put("status", organ.status)
                  })
                }
              },
            )
          }
        }
      put("bodyRecords", JsonArray(list))
    }
    if (kind == "all" || kind == "summaries") {
      val list = project.summaries
        .filter { matches(it.content) }
        .takeLast(limit)
        .map { JsonPrimitive(it.content) }
      put("summaries", JsonArray(list))
    }
  }.toString()
}

/** 日期在不在给定的闭区间里；两端都空表示不限 */
private fun inRange(year: Int, month: Int, day: Int, from: DatePoint?, to: DatePoint?): Boolean {
  if (from != null && compare(year, month, day, from) < 0) {
    return false
  }
  if (to != null && compare(year, month, day, to) > 0) {
    return false
  }
  return true
}

private fun compare(year: Int, month: Int, day: Int, point: DatePoint): Int {
  if (year != point.year) {
    return year.compareTo(point.year)
  }
  if (month != point.month) {
    return month.compareTo(point.month)
  }
  return day.compareTo(point.day)
}

/** 供工具参数使用的日期解析：形如 41-1-1 */
internal fun parseDatePoint(text: String?): DatePoint? {
  val trimmed = text?.trim().orEmpty()
  if (trimmed.isEmpty()) {
    return null
  }
  val parts = trimmed.split("-")
  if (parts.size != 3) {
    return null
  }
  val year = parts[0].trim().toIntOrNull() ?: return null
  val month = parts[1].trim().toIntOrNull() ?: return null
  val day = parts[2].trim().toIntOrNull() ?: return null
  return DatePoint(year, month, day)
}
