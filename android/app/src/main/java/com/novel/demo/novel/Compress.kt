package com.novel.demo.novel

import com.novel.demo.data.Character
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.Project
import com.novel.demo.data.SettingsRepository
import com.novel.demo.data.Summary
import com.novel.demo.data.Usage
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.createId
import com.novel.demo.llm.ChatTurn
import com.novel.demo.llm.LlmClient
import com.novel.demo.llm.LlmConfig
import com.novel.demo.llm.StreamOptions
import kotlin.math.ceil

/** 粗略的 token 估算：中日韩字符按 0.8，其余按 0.3；只用于判断是否接近上下文上限与拆解占比 */
private fun isCjk(char: Char): Boolean {
  val code = char.code
  return code in 0x2e80..0x9fff || code in 0xf900..0xfaff || code in 0xff00..0xffef
}

fun estimateTokens(text: String): Int {
  var cjk = 0
  var other = 0
  for (char in text) {
    if (isCjk(char)) cjk++ else other++
  }
  return ceil(cjk * 0.8 + other * 0.3).toInt() + 2
}

fun estimateTurnsTokens(turns: List<ChatTurn>): Int =
  turns.sumOf { estimateTokens(it.content) + 4 }

/** 到达上下文上限时，压缩最早的 65% 正文 */
const val COMPRESS_RATIO = 0.65

/** 给本轮回复预留的输出空间：占用达到上限减去预留量时触发压缩 */
fun reserveTokens(limit: Int): Int = minOf(8192, (limit * 0.15).toInt())

/** 当前生效的上下文上限：报错里解析出的上限优先，其次是模型列表声明的上限，最后用设置里的兜底值 */
fun contextLimitOf(project: Project, settings: SettingsRepository): Int =
  project.contextLimit ?: settings.modelContextLimit ?: settings.contextLimit

/**
 * 上下文占用：
 * - 若有最近一次请求的实测 [Project.lastInputTokens]，且记录了测得时的消息 [Project.lastMeasuredMessageId]，
 *   则在实测值基础上叠加该条回复本身及后续新增用户引导的估算增量，使顶栏水位与自动压缩判断实时准确；
 * - 否则按当前完整上下文估算。
 */
fun contextUsageOf(project: Project): Int {
  val measured = project.lastInputTokens
  if (measured != null) {
    val anchorId = project.lastMeasuredMessageId ?: return measured
    val anchorIndex = project.messages.indexOfFirst { it.id == anchorId }
    if (anchorIndex >= 0) {
      val addedAfterMeasurement = project.messages.drop(anchorIndex).sumOf { msg ->
        if (msg.content.isBlank()) 0 else estimateTokens(msg.content) + 4
      }
      return measured + addedAfterMeasurement
    }
    return measured
  }
  return estimateTurnsTokens(buildContext(project))
}

/** 上下文各部分的 Token 构成拆解，供顶栏监控面板可视化展示 */
data class ContextBreakdown(
  val systemRulesTokens: Int,
  val stateTokens: Int,
  val summaryTokens: Int,
  val activeRoundsTokens: Int,
  val pendingTokens: Int,
  val totalTokens: Int,
  val limitTokens: Int,
  val reserveTokens: Int,
  val activeRoundCount: Int,
  val summaryCount: Int,
)

fun analyzeContext(
  project: Project,
  settings: SettingsRepository,
  pendingText: String = "",
  toolsEnabled: Boolean = false,
): ContextBreakdown {
  val fullSystem = buildSystemPrompt(project, toolsEnabled)
  val stateSection = describeState(project)
  val stateTokens = estimateTokens(stateSection)
  val systemRulesTokens = (estimateTokens(fullSystem) - stateTokens).coerceAtLeast(0)
  val summaryTokens = if (project.summaries.isEmpty()) {
    0
  } else {
    estimateTokens(project.summaries.joinToString("\n\n") { it.content }) + 16
  }
  val activeRounds = getActiveRounds(project)
  val activeRoundsTokens = activeRounds.sumOf { roundTokens(it) }
  val lastAnsweredId = activeRounds.lastOrNull()?.assistant?.id
  val tailStart = if (lastAnsweredId != null) {
    project.messages.indexOfFirst { it.id == lastAnsweredId } + 1
  } else {
    0
  }
  val unrespondedTokens = project.messages.drop(tailStart)
    .filter { it.role == "user" && it.content.isNotBlank() }
    .sumOf { estimateTokens(it.content) + 4 }
  val typingTokens = if (pendingText.isBlank()) 0 else estimateTokens(pendingText)
  val pendingTokens = unrespondedTokens + typingTokens
  val limit = contextLimitOf(project, settings)
  val total = contextUsageOf(project) + typingTokens
  return ContextBreakdown(
    systemRulesTokens = systemRulesTokens,
    stateTokens = stateTokens,
    summaryTokens = summaryTokens,
    activeRoundsTokens = activeRoundsTokens,
    pendingTokens = pendingTokens,
    totalTokens = total,
    limitTokens = limit,
    reserveTokens = reserveTokens(limit),
    activeRoundCount = activeRounds.size,
    summaryCount = project.summaries.size,
  )
}

/** 本轮是否会超出上下文上限 */
fun needsCompression(project: Project, settings: SettingsRepository, pendingText: String): Boolean {
  val limit = contextLimitOf(project, settings)
  val extra = if (pendingText.isBlank()) 0 else estimateTokens(pendingText)
  return contextUsageOf(project) + extra > limit - reserveTokens(limit)
}

private fun roundTokens(round: Round): Int =
  estimateTokens(round.user.content) + estimateTokens(round.assistant.content) + 8

/**
 * 选出要压缩的轮次：按顺序累加，直到覆盖未压缩正文的 65%；至少压缩一轮，并且至少留一轮原文。
 */
fun planCompression(project: Project): List<Round>? {
  val rounds = getActiveRounds(project)
  if (rounds.size < 2) {
    return null
  }
  val total = rounds.sumOf { roundTokens(it) }
  val target = total * COMPRESS_RATIO
  var accumulated = 0
  var count = 0
  for (round in rounds) {
    if (count >= rounds.size - 1) {
      break
    }
    accumulated += roundTokens(round)
    count++
    if (accumulated >= target) {
      break
    }
  }
  return if (count > 0) rounds.take(count) else null
}

private val SUMMARY_SYSTEM = listOf(
  "你是小说编辑，负责把已经写完的小说前情压缩成摘要，供后续续写时参考。",
  "要求：",
  "- 用第三人称概述，按时间顺序写，不要评论，不要续写新剧情。",
  "- 保留：出场人物与关系、已发生的事件、当前时间与地点、埋下的伏笔、道具及其状态、身体状态的变化、日记的要点。",
  "- 与更早的前情脉络自然衔接，人名、历法名与专有名词严格保持一致。",
  "- 不超过 800 字，只输出摘要正文。",
).joinToString("\n")

private fun roundsToText(rounds: List<Round>): String =
  rounds.mapIndexed { index, round ->
    "## 第 ${index + 1} 段\n【剧情引导】${round.user.content}\n【正文】${round.assistant.content}"
  }.joinToString("\n\n")

/** 把选中的轮次交给模型压缩成一段摘要，同时返回本次调用的 token 用量 */
suspend fun summarizeRounds(
  client: LlmClient,
  config: LlmConfig,
  rounds: List<Round>,
  premise: String = "",
  previousSummary: String = "",
): Pair<String, Usage?> {
  val userPrompt = buildString {
    if (premise.isNotBlank()) {
      appendLine("【作品设定参考】")
      appendLine(premise.trim().take(600))
      appendLine()
    }
    if (previousSummary.isNotBlank()) {
      appendLine("【更早的前情脉络（仅作衔接参考，请勿重复抄写）】")
      appendLine(previousSummary.trim().takeLast(500))
      appendLine()
    }
    appendLine("请把下面这一段新的小说剧情压缩成前情摘要：")
    appendLine()
    append(roundsToText(rounds))
  }
  val turns = listOf(
    ChatTurn("system", SUMMARY_SYSTEM),
    ChatTurn("user", userPrompt),
  )
  val (text, usage) = client.complete(config, turns, StreamOptions(maxTokens = 2048))
  val summary = text.trim()
  if (summary.isEmpty()) {
    throw IllegalStateException("模型没有返回摘要内容")
  }
  return summary to usage
}

/** 压缩后得到的新项目：摘要追加在末尾，覆盖到被压缩的最后一轮回复 */
fun withSummary(project: Project, rounds: List<Round>, content: String, now: Long): Project {
  val lastId = rounds.lastOrNull()?.assistant?.id ?: return project
  return project.copy(
    summaries = project.summaries + Summary(id = createId(), content = content, upToMessageId = lastId, createdAt = now),
    // 压缩后占用已经变化，下次判断改用估算，直到下一次请求返回实际用量
    lastInputTokens = null,
    lastMeasuredMessageId = null,
    updatedAt = now,
  )
}

/** 点击道具名后插入输入框的文本：模型会把它当作本轮使用的道具数据 */
fun formatItemText(item: Item): String {
  val status = item.status.trim().ifEmpty { "—" }
  val description = item.description.trim().ifEmpty { "—" }
  return "【道具：${item.name}】状态：$status；说明：$description"
}

/** 点击人物胶囊插入输入框的导演调度引用 */
fun formatCharacterText(character: Character, locations: List<String> = emptyList()): String {
  val parts = mutableListOf<String>()
  if (character.role.isNotBlank()) parts += character.role.trim()
  if (locations.isNotEmpty()) parts += "位于${locations.joinToString("/")}"
  if (character.summary.isNotBlank()) parts += character.summary.trim()
  return if (parts.isEmpty()) {
    "【人物：${character.name}】"
  } else {
    "【人物：${character.name}（${parts.joinToString("；")}）】"
  }
}

/** 点击环境胶囊插入输入框的场景切换引用 */
fun formatEnvironmentText(environment: Environment): String {
  val desc = environment.description.trim()
  return if (desc.isEmpty()) "【场景：${environment.name}】" else "【场景：${environment.name}（$desc）】"
}

/** 点击世界观胶囊插入输入框的设定引用 */
fun formatWorldviewText(entry: WorldviewEntry): String {
  val content = entry.content.trim().take(48)
  return if (content.isEmpty()) "【设定：${entry.name}】" else "【设定：${entry.name}：$content】"
}
