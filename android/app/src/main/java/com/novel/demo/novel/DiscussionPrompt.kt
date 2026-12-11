package com.novel.demo.novel

import com.novel.demo.data.DiscussionSession
import com.novel.demo.data.Project
import com.novel.demo.llm.ChatTurn

/**
 * 讨论模式：用户和 AI 助手讨论剧情往哪走。
 *
 * 助手能自己调用工具查项目的当前状态（人物、日历、世界观、道具、日记），
 * 权限跟用户在界面上看到的一样——它查得到的东西，用户都查得到。
 * 讨论定稿以后，助手把结论压成一条提示词；用户点了「用这条提示词生成」，
 * 才拿它去续写正文。
 *
 * 讨论本身不写正文，也不改任何结构化数据：它只是把用户脑子里的想法说清楚。
 */

/** 讨论历史最多带多少条进上下文：再多就费 token，老人也会被淹没 */
private const val MAX_HISTORY = 24

/** 项目摘要最多写多少字 */
private const val DIGEST_CHARS = 1200

/** 最近正文最多带多少字的尾巴 */
private const val TAIL_CHARS = 600

/**
 * 故事还没开始时用的锚点。
 *
 * 用一个固定值而不是空串：升级前的旧记录里根本没有锚点（落空串），
 * 空串留给「旧记录」，这样旧的那场永远不会被当成这一轮的讨论接着用。
 */
const val ANCHOR_NO_STORY = "no-story"

/**
 * 剧情写到哪儿了：最近一段正文的 id。
 *
 * 过渡段不算——它是同一段的承接文字，换了日期不等于换了场，
 * 不该因此把讨论重置掉。真正写了一段新的正文，才算换了一场。
 */
private fun storyHeadOf(project: Project): String =
  project.messages.lastOrNull {
    it.role == "assistant" && it.kind != "transition" && it.content.trim().isNotEmpty()
  }?.id ?: ANCHOR_NO_STORY

/**
 * 这一轮该接着哪场讨论。
 *
 * 剧情往前走了一步（写了新的一段），就另开一场讨论：
 * 上一场聊的是上一段的事，混进来模型就会把旧话题当成「接下来该写的」，
 * 剧情在原地打转。剧情没动，就接着上次那场聊。
 *
 * @return 该接着的讨论；null 表示该另开一场
 */
fun discussionSessionFor(project: Project): DiscussionSession? {
  val head = storyHeadOf(project)
  return project.discussionSessions.lastOrNull { it.anchorMessageId == head }
}

/**
 * 这一轮要用的讨论：剧情没动就接着上次那场，动了就另开一场干净的。
 *
 * 另开的那场 [DiscussionSession.finalPrompt] 是空的——
 * 面板上不该再挂着上一轮定下来的提示词，那看着像是「接下来要写的」，
 * 其实是上一轮写过了的。
 */
fun discussionFor(project: Project, newId: String, now: Long): DiscussionSession =
  discussionSessionFor(project) ?: DiscussionSession(
    id = newId,
    createdAt = now,
    anchorMessageId = storyHeadOf(project),
  )

/** 造一次讨论请求的上下文 */
fun buildDiscussionTurns(
  project: Project,
  session: DiscussionSession,
  userText: String,
): List<ChatTurn> {
  val system = listOf(
    "你是这部小说的剧情顾问。用户正在和你讨论剧情接下来怎么走。",
    "你的权限和用户一样：需要细节就用工具去查当前状态（人物、日历、世界观、道具、日记都能查）。",
    "回答要具体、可执行：给出具体的走向、具体的场景、具体的人物动作，少说空话。",
    "不要写正文，不要续写剧情，不要输出状态块；你只负责把讨论理清楚。",
    "中文回答。",
  ).joinToString("\n")

  val turns = mutableListOf<ChatTurn>()
  turns += ChatTurn("system", system)
  turns += ChatTurn("user", discussionDigest(project))
  session.messages.takeLast(MAX_HISTORY).forEach { message ->
    turns += if (message.role == "user") {
      ChatTurn("user", message.content)
    } else {
      ChatTurn("assistant", message.content)
    }
  }
  turns += ChatTurn("user", userText)
  return turns
}

/** 造「定稿提示词」这一次请求的上下文 */
fun buildDiscussionFinalizeTurns(
  project: Project,
  session: DiscussionSession,
): List<ChatTurn> {
  val system = listOf(
    "你在给一部小说定稿下一轮的创作提示词。",
    "用户和你讨论完了剧情走向，现在要你把讨论的结论压成一条可以直接交给写手模型的提示词。",
    "这条提示词要写清楚：接下来写哪一段、谁在场、发生什么、情绪与节奏怎么走、要注意什么。",
    "按这次讨论里**最后确认的结论**来定稿，并且接着【最近正文结尾】往下写：",
    "要是中途改过主意，以最后一次改的为准；已经商定但没改的部分照样算数，别丢掉。",
    "更早的段落早就写进正文了，不要再写一遍，也不要退回前面写过的段落。",
    "要具体，不要写「继续剧情」这种空话；也不要复述整段讨论。",
    "只输出这条提示词本身，一段话，不要标题、不要解释、不要引号。",
  ).joinToString("\n")

  val turns = mutableListOf<ChatTurn>()
  turns += ChatTurn("system", system)
  turns += ChatTurn("user", discussionDigest(project))
  session.messages.takeLast(MAX_HISTORY).forEach { message ->
    turns += if (message.role == "user") {
      ChatTurn("user", message.content)
    } else {
      ChatTurn("assistant", message.content)
    }
  }
  turns += ChatTurn("user", "把这次讨论里**最后确认的结论**定稿成一条创作提示词，接着【最近正文结尾】往下写。现在就写这条提示词。")
  return turns
}

/** 讨论时给助手看的项目摘要：够它聊，又不至于把上下文吃光 */
private fun discussionDigest(project: Project): String {
  val lines = mutableListOf<String>()
  lines += "【作品设定】"
  lines += project.premise.ifBlank { "（还没写设定）" }.take(DIGEST_CHARS)
  val current = project.dates.find { it.key == project.currentDateKey }
  lines += "【当前日期】${current?.label ?: "尚未设定"}"
  if (project.characters.isNotEmpty()) {
    lines += "【人物】"
    project.characters.take(12).forEach { character ->
      val role = character.role.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
      val summary = character.summary.take(40).ifBlank { "（没写状态）" }
      lines += "- ${character.name}$role：$summary"
    }
  }
  if (project.environments.isNotEmpty()) {
    lines += "【场景】"
    project.environments.take(8).forEach { environment ->
      lines += "- ${environment.name}：${environment.description.take(40)}" +
        (if (environment.characters.isEmpty()) "" else "（在场：${environment.characters.joinToString("、")}）")
    }
  }
  val tail = project.messages.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }
  if (tail != null) {
    lines += "【最近正文结尾】"
    lines += tail.content.takeLast(TAIL_CHARS)
  }
  return lines.joinToString("\n")
}
