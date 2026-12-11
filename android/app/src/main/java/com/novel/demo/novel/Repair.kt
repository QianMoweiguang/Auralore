package com.novel.demo.novel

import com.novel.demo.data.CalendarProbe
import com.novel.demo.llm.ChatTurn
import kotlinx.serialization.json.JsonObject

/**
 * 结构化输出的「像 agent 一样改到对为止」。
 *
 * 正文不需要规范，模型写多少算多少；状态块、补全块、重写片段这些要按协议来的地方，
 * 解析不过就把原文和错因发回去，让模型自己改，改对了才收下。
 */

/**
 * 状态块合不合格：能解析，而且里面没有格式问题。
 *
 * 光能解析不算数——字段写错了（底色不是十六进制色码之类）也算不合规范，
 * 要发回去让模型改到对为止。
 */
fun stateBlockIsAcceptable(state: JsonObject?): Boolean =
  state != null && describeStateIssues(state).isEmpty()

/** 状态块出了什么问题：给模型看的一句话说明 */
fun describeStateProblem(raw: String?): String {
  if (raw == null || raw.isBlank()) {
    return "这一轮没有输出状态块。"
  }
  val issues = mutableListOf<String>()
  val parsed = parseState(raw)
  if (parsed == null) {
    issues += "这段不是合法的 JSON，解析不出来。"
  } else {
    issues += describeStateIssues(parsed)
    if (issues.isEmpty()) {
      issues += "这个状态块虽然能解析，但里面的内容还不合规范。"
    }
  }
  val trimmed = raw.trim()
  if (trimmed.length > 1200) {
    issues += "（你上一次的输出太长，这里只给最后 1200 个字符：……${trimmed.takeLast(1200)}）"
  }
  return issues.joinToString(" ")
}

/**
 * 让模型把状态块改到对为止的请求。
 *
 * [prose] 是这一轮已经写好、也已经给用户看的正文——正文不改，只补状态块；
 * 为 null 表示这次本来就不该有正文（补全任务）。
 * [bad] 是模型上一次给的状态块（没有就传 null），[problem] 是错因。
 */
fun buildStateRepairContext(prose: String?, bad: String?, problem: String): List<ChatTurn> {
  val system = listOf(
    if (prose == null) {
      "你是一部「动态小说」的资料管理员。这是一个只输出结构化数据的任务："
    } else {
      "你是一部「动态小说」的创作引擎。这一轮的正文已经写完并交给用户了，正文不用重写；"
    },
    "现在只差结构化数据：请把状态块重新输出一遍，输出到能被解析为止。",
    "",
    "## 输出格式（必须严格遵守）",
    "只输出一个状态块，标签独占一行，中间是合法 JSON：",
    "",
    STATE_OPEN,
    "{",
    "}",
    STATE_CLOSE,
    "",
    "绝对不要输出正文、解释、标题或代码块围栏，状态块之外不要写任何字。",
  ).joinToString("\n")

  val user = buildString {
    if (prose != null) {
      appendLine("## 本轮正文（已经交给用户，不要重写）")
      appendLine(if (prose.isBlank()) "（这一轮没有正文）" else prose.trim())
      appendLine()
    }
    if (bad != null && bad.isNotBlank()) {
      appendLine("## 你上一次输出的状态块")
      appendLine(bad.trim())
      appendLine()
    }
    appendLine("## 问题")
    appendLine(problem.trim())
    appendLine()
    appendLine("## 要求")
    appendLine("- 把不合规范的地方改对，字段与上一次保持一致；没有要改的就照原样再写一遍。")
    appendLine("- 只输出状态块，不要写正文。")
  }
  return listOf(ChatTurn("system", system), ChatTurn("user", user))
}

/** 重写片段不合格的原因 */
fun describeRewriteProblem(raw: String): String = when {
  raw.isBlank() -> "上一次没有返回任何内容。"
  else -> "上一次返回的内容不是可直接替换的片段：可能是空的、带了状态块，或者带了说明文字。"
}

/**
 * 日历规则的试算核对请求。
 *
 * 应用按模型给的规则试算了一次，把结果告诉模型：它要么确认规则没问题（清掉试算），
 * 要么改写规则再试一次。
 */
fun buildProbeCheckContext(probe: CalendarProbe, ruleText: String): List<ChatTurn> {
  val system = listOf(
    "你是一部「动态小说」的创作引擎。你刚给一个日历写了自动更新规则，应用按规则试算了一次。",
    "现在请核对这条规则算出来的日子对不对。",
    "",
    "## 输出格式（必须严格遵守）",
    "只输出一个状态块，标签独占一行，中间是合法 JSON：",
    "",
    STATE_OPEN,
    "{",
    "}",
    STATE_CLOSE,
    "",
    "绝对不要输出正文、解释或代码块围栏，状态块之外不要写任何字。",
  ).joinToString("\n")

  val user = buildString {
    appendLine("## 日历")
    appendLine("「${probe.calendarName}」")
    appendLine()
    appendLine("## 规则")
    appendLine(ruleText)
    appendLine()
    appendLine("## 试算结果")
    appendLine(probe.result.trim())
    appendLine()
    appendLine("## 要求")
    appendLine("- 规则算出来的日子符合你的本意：只输出 {\"calendarProbe\": null} 表示确认无误，不要再写别的。")
    appendLine("- 规则不对：写出改好的规则 {\"calendar\":{\"name\":\"${probe.calendarName}\",\"rule\":{...}}}；")
    appendLine("  还想换一天再试，就在状态块里带上 calendarProbe 写新的虚拟日期。")
    appendLine("- 只输出状态块，不要写正文。")
  }
  return listOf(ChatTurn("system", system), ChatTurn("user", user))
}

/**
 * 让模型把重写片段改到对为止的请求。
 *
 * 重写要的是一段能直接替换原文的片段：不能空、不能带状态块、不能带解释。
 *
 * [repairNote] 用来补一条这次重写特有的要求（比如「时间必须停在当前日期」），
 * 没有就不加。
 */
fun buildRewriteRepairContext(
  fragment: String,
  bad: String,
  problem: String,
  repairNote: String = "",
): List<ChatTurn> {
  val requirements = listOf(
    "你是一部「动态小说」的创作引擎，现在按导演的要求重写正文里的一个片段。",
    "",
    "## 要求",
    "- 只输出这一段的改写版本，它会原样替换原文里选中的那一段。",
    "- 不要解释，不要加引号、标题或代码块围栏，不要输出状态块。",
    "- 输出长度与原片段相当，语法角色与信息量保持一致。",
  )
  val note = repairNote.trim()
  val system = buildString {
    requirements.forEach { appendLine(it) }
    if (note.isNotEmpty()) appendLine("- $note")
  }.trimEnd()

  val user = buildString {
    appendLine("## 要重写的片段")
    appendLine(fragment.trim())
    appendLine()
    appendLine("## 你上一次返回的内容")
    appendLine(bad.trim().ifEmpty { "（空的）" })
    appendLine()
    appendLine("## 问题")
    appendLine(problem.trim())
    appendLine()
    appendLine("## 要求")
    appendLine("- 只输出改写后的片段本身，别的都不要写。")
    if (repairNote.trim().isNotEmpty()) {
      appendLine("- $repairNote")
    }
  }
  return listOf(ChatTurn("system", system), ChatTurn("user", user))
}
