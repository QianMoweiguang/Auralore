package com.novel.demo.novel

import com.novel.demo.data.Calendar
import com.novel.demo.data.Project
import com.novel.demo.data.dateKey
import com.novel.demo.llm.ChatTurn

/**
 * 过渡段：换日期时强制让模型写的一段承接文字。
 *
 * 日期只有用户能改。用户把日期挪走以后，剧情就断在两个时间点中间；
 * 下一轮模型直接接着写，常常像硬切。这里让它先写一小段过渡：
 * 从上一轮正文结束的地方，写到新的一天开始的地方。
 *
 * 过渡段只做衔接，不推进主线，也不改任何状态——所以它不带状态块，
 * 写回来的是一段纯文字。
 */

/** 过渡段最多带多少字的上一轮正文尾巴 */
private const val TAIL_CHARS = 900

/** 过渡段正文大概多长：写太短接不上，写太长就喧宾夺主 */
private const val MIN_WORDS = 150
private const val MAX_WORDS = 400

/**
 * 造这一次过渡段的请求。
 *
 * [fromKey] 是换之前的日期，[toKey] 是换之后的日期；
 * [skippedDays] 是中间被跳过的天数（0 表示只往后挪了一天）。
 */
fun buildTransitionTurns(
  project: Project,
  calendar: Calendar?,
  fromKey: String?,
  toKey: String?,
  skippedDays: Int,
): List<ChatTurn> {
  val fromLabel = labelOf(project, fromKey)
  val toLabel = labelOf(project, toKey)
  val gap = when {
    skippedDays <= 0 -> "一天"
    else -> "$skippedDays 天"
  }
  val tail = lastProseTail(project)
  val cast = project.characters
    .filter { character -> character.name.isNotBlank() }
    .take(8)
    .joinToString("、") { character ->
      val role = character.role.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
      character.name + role
    }

  val system = listOf(
    "你在给一部长篇小说写过渡段。",
    "用户把日期往后挪了，你要写一段承接的文字：从上一轮正文结束的地方，写到新的一天开始的地方。",
    "只做衔接：不推进剧情主线，不替用户做决定，不写用户没做过的事，不跳过时间，也不写任何状态块或标签。",
    "语气和上一轮正文保持一致，写$MIN_WORDS 到 $MAX_WORDS 字。",
    "只输出这一段文字本身。",
  ).joinToString("\n")

  val user = buildString {
    append("【上一轮正文结尾】\n")
    if (tail.isEmpty()) {
      append("（还没有正文）\n")
    } else {
      append(tail)
      append('\n')
    }
    append("\n【时间】\n")
    append("从 $fromLabel 到 $toLabel，中间过去了 $gap。\n")
    if (cast.isNotEmpty()) {
      append("\n【在场人物】\n")
      append(cast)
      append('\n')
    }
    append("\n写一段过渡段：接着上面的正文结尾，把时间推到 $toLabel。")
  }

  return listOf(
    ChatTurn("system", system),
    ChatTurn("user", user),
  )
}

/** 某个日期 key 的显示名 */
private fun labelOf(project: Project, key: String?): String {
  if (key.isNullOrBlank()) return "（未知日期）"
  val record = project.dates.find { it.key == key }
  return record?.label?.takeIf { it.isNotBlank() } ?: key
}

/** 上一轮正文的尾巴：过渡段要接的就是它 */
private fun lastProseTail(project: Project): String {
  val last = project.messages.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }
    ?: return ""
  return last.content.takeLast(TAIL_CHARS)
}

/** 日期 key 的拼法，和 data 包里的规则保持一致 */
fun transitionDateKey(calendar: Calendar, year: Int, month: Int, day: Int): String =
  dateKey(calendar.id, year, month, day)
