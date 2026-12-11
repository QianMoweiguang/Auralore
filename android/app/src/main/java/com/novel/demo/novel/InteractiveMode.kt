package com.novel.demo.novel

import com.novel.demo.data.InteractiveReaction
import com.novel.demo.data.InteractiveSession
import com.novel.demo.data.Project
import com.novel.demo.data.createId
import com.novel.demo.llm.ChatTurn

/**
 * 互动分区里的一条：某个项目里的某个角色。
 *
 * 分区本身是 app 级的，不属于任何项目；这一条把「哪个项目的哪个角色」记清楚，
 * 提示词里的人物设定与当下状态都从这里取。
 */
data class InteractiveScene(
  val projectId: String,
  val projectTitle: String,
  /** 完整项目：提示词里要用到人物与环境的设定 */
  val project: Project,
  /** 这一条代表哪个角色 */
  val characterName: String,
  /** 这个角色所在的环境 */
  val environmentName: String,
)

/**
 * 互动模式的纯逻辑：造给模型的提示、拆模型的回答。
 *
 * 互动和正文续写是两回事：
 * 正文是模型自己往下写故事，互动只回应用户刚做的那一个动作。
 * 所以这里的提示词必须把「不推进剧情」写死，拆解也要按角色拆开，
 * 将来接 Live2D 时能按角色对号入座。
 */
object InteractiveMode {

  /** 历史轮次上限：多了既烧 token，也容易让模型以为该往下编 */
  const val HISTORY_TURNS = 6

  /** 场景描述最多带多少字 */
  private const val ENV_LIMIT = 200

  /** 人物小传最多带多少字 */
  private const val SUMMARY_LIMIT = 120

  /** 器官名字最多列几个 */
  private const val ORGAN_LIMIT = 10

  /** 器官的状态文字最多带多少字：插件写下的身体状态要看得见，但也不能把提示词撑爆 */
  private const val ORGAN_STATUS_LIMIT = 120

  /** 送进历史的单条反应最多带多少字 */
  private const val HISTORY_REACTION_LIMIT = 200

  /** 角色之间的关系最多列几条 */
  private const val RELATION_LIMIT = 12

  /** 界面上两两配对最多摆多少对：人数一多组合就爆炸了 */
  const val PAIR_LIMIT = 12

  /**
   * 系统提示：这一段的全部作用就是把模型按在「只回应一个动作」这件事上。
   *
   * 三条禁令（不得推进剧情、不得替用户行动、不得跳过时间）用原话写出来，
   * 模型才不敢自己加戏；输出格式也一并规定好，拆的时候才有角色可认。
   */
  private const val SYSTEM_PROMPT = """你是互动模式的演员。你扮演场景里在场的角色，和用户面对面互动。
用户的每一条消息是他刚做的一个动作。你只回应这一个动作，别的什么都不做。

硬性规则：
1. 只回应用户刚刚给出的那一个动作。不得推进剧情，不得替用户行动，不得跳过时间。
2. 不要写用户做过的事、说过的话、心里想的事；用户只写他做了什么，其余由在场角色完成。
3. 不要另起一段故事，不要写「接下来的第二天」「次日清晨」这类时间跳跃；时间只在用户下一步动作里前进。
4. 每个在场角色各自给出自己的反应，不要让一个角色替别人说话，也不要漏掉任何在场角色。
5. 纯环境描写（没有人动作的句子）单独成行，不要挂到任何角色名下。
6. 只输出这些反应本身，不要解释，不要写标题，不要用 Markdown 列表。

输出格式：每个角色一行，行首是「角色名：」，冒号后面写这一段反应（动作、神态、台词混在一起），行与行之间换行。
例如：
林岚：她抬起头，视线落在门口。
周野：他没有回头，只是把手里的杯子放回桌上。"""

  /**
   * 开一场新的互动。
   *
   * 在场角色是这个环境里的全部角色（人数不限）——点谁就和谁说话，
   * 同一个环境里的其他人也在场；用户点的那个人排在最前面。
   * 环境在项目里找不到时，至少把他自己算进来。
   */
  fun newSession(scene: InteractiveScene): InteractiveSession {
    val environmentCast = scene.project.environments
      .firstOrNull { it.name == scene.environmentName }
      ?.characters
      ?.map { it.trim() }
      ?.filter { it.isNotEmpty() }
      .orEmpty()
    val cast = if (scene.characterName.isNotBlank() && scene.characterName !in environmentCast) {
      listOf(scene.characterName) + environmentCast
    } else {
      environmentCast
    }
    val now = System.currentTimeMillis()
    return InteractiveSession(
      id = createId(),
      projectId = scene.projectId,
      environmentName = scene.environmentName,
      characterNames = cast,
      turns = emptyList(),
      createdAt = now,
      updatedAt = now,
    )
  }

  /** 当天的第几分钟写成「HH:MM」；超过一天也不怕，照样往上加 */
  fun clockLabel(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val hour = (safe / 60) % 24
    val minute = safe % 60
    return String.format("%02d:%02d", hour, minute)
  }

  /**
   * 造给模型的这一轮对话。
   *
   * 只给互动需要的东西：场景、位置、时间、在场角色的设定与当下状态、关系、最近几轮互动、用户这一次的动作。
   * 整本人物档案不灌进来——互动要的是角色当下的反应，不是设定复读。
   *
   * 场景信息（环境名、在场角色）以会话里的为准，人物设定去 [scene] 的完整项目里取。
   */
  fun buildTurns(scene: InteractiveScene, session: InteractiveSession, action: String): List<ChatTurn> {
    val project = scene.project
    val body = StringBuilder()

    // 【场景】环境名 + 环境描述
    body.append("\n【场景】").append(session.environmentName.ifBlank { "（未选择）" }).append('\n')
    val environment = project.environments.find { it.name == session.environmentName }
    val envDescription = environment?.description?.trim().orEmpty()
    if (envDescription.isNotEmpty()) {
      body.append(envDescription.take(ENV_LIMIT)).append('\n')
    }

    // 【位置】面对面是硬要求：写清楚，模型才不会写成书信往来的口气
    body.append("\n【位置】\n")
    body.append("你和在场的角色面对面：你们正对着彼此，距离很近，看得清对方的表情。\n")

    // 【时间】日期跟主项目共用；时刻精确到分，用户可以自己拨
    val current = project.dates.find { it.key == project.currentDateKey }
    body.append("\n【时间】\n")
    body.append("当前日期：")
      .append(current?.label?.trim()?.takeIf { it.isNotEmpty() } ?: "（项目还没定日期）")
      .append('\n')
    body.append("当前时刻：").append(clockLabel(session.clockMinutes)).append('\n')

    // 【在场角色】设定 + 当下状态：插件写下的生理状态也要看得见
    body.append("\n【在场角色】\n")
    if (session.characterNames.isEmpty()) {
      body.append("（这里现在没有角色）\n")
    } else {
      session.characterNames.forEach { name ->
        body.append("- ").append(name)
        val character = project.characters.find { it.name == name }
        character?.role?.trim()?.takeIf { it.isNotEmpty() }?.let {
          body.append("（").append(it).append("）")
        }
        character?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let {
          body.append("：").append(it.take(SUMMARY_LIMIT))
        }
        val organs = character?.organs.orEmpty()
          .filter { it.name.trim().isNotEmpty() }
          .take(ORGAN_LIMIT)
        if (organs.isNotEmpty()) {
          body.append("｜当下状态：")
          body.append(
            organs.joinToString("；") { organ ->
              val status = organ.status.trim()
              if (status.isEmpty()) {
                organ.name.trim()
              } else {
                "${organ.name.trim()}（${status.take(ORGAN_STATUS_LIMIT)}）"
              }
            },
          )
        }
        body.append('\n')
      }
    }

    // 【关系】我和谁的关系由用户定；角色之间的关系也由用户定，
    // 项目里已经有的关系先垫底，用户在同一对角色上写过就以用户的为准。
    val relations = mutableListOf<String>()
    session.relations.forEach { (name, relation) ->
      val text = relation.trim()
      if (text.isNotEmpty()) {
        relations.add("我和 $name 的关系：$text")
      }
    }
    val pairLines = LinkedHashMap<String, String>()
    project.relations.take(RELATION_LIMIT).forEach { relation ->
      val text = relationTextOf(relation.label, relation.description)
      if (text.isNotEmpty()) {
        pairLines[sortedKeyOf(relation.from, relation.to)] =
          "${relation.from} 和 ${relation.to}：$text"
      }
    }
    // 用户写过就盖掉项目里的（同一对角色，按排序键认）；写成空的就是要删掉这一对
    session.pairRelations.forEach { (key, raw) ->
      val parts = key.split('|')
      if (parts.size != 2) {
        return@forEach
      }
      val text = raw.trim()
      val sorted = sortedKeyOf(parts[0], parts[1])
      if (text.isEmpty()) {
        pairLines.remove(sorted)
      } else {
        pairLines[sorted] = "${parts[0]} 和 ${parts[1]}：$text"
      }
    }
    relations.addAll(pairLines.values)
    if (relations.isNotEmpty()) {
      body.append("\n【关系】\n")
      relations.forEach { line ->
        body.append("- ").append(line).append('\n')
      }
    }

    // 【最近互动】多轮要接得上，模型才记得刚才发生了什么
    val history = session.turns.takeLast(HISTORY_TURNS)
    if (history.isNotEmpty()) {
      body.append("\n【最近互动】\n")
      history.forEachIndexed { index, turn ->
        body.append("第").append(index + 1).append("轮\n")
        body.append("你：").append(turn.action.trim()).append('\n')
        turn.reactions.forEach { reaction ->
          if (reaction.character.isNotBlank()) {
            body.append(reaction.character).append("：")
              .append(reaction.text.take(HISTORY_REACTION_LIMIT)).append('\n')
          } else {
            body.append("（旁白）").append(reaction.text.take(HISTORY_REACTION_LIMIT)).append('\n')
          }
        }
      }
    }

    // 【你的动作】用户这一次的动作
    body.append("\n【你的动作】\n").append(action.trim())

    return listOf(
      ChatTurn("system", SYSTEM_PROMPT),
      ChatTurn("user", body.toString()),
    )
  }

  /**
   * 一对角色的键：按给定的顺序拼起来（界面上怎么摆的就是怎么存的）。
   *
   * 查找关系时用 [sortedKeyOf]，那边两边的顺序不影响是不是同一对。
   */
  fun pairKeyOf(first: String, second: String): String =
    "${first.trim()}|${second.trim()}"

  /** 查找用的键：两个名字按字典序排好，所以「A 和 B」与「B 和 A」是同一对 */
  fun sortedKeyOf(first: String, second: String): String {
    val a = first.trim()
    val b = second.trim()
    return if (a <= b) "$a|$b" else "$b|$a"
  }

  /** 关系名与关系说明合成一句话；都没有就是空 */
  private fun relationTextOf(label: String, description: String): String {
    val name = label.trim()
    val note = description.trim()
    return when {
      name.isEmpty() -> note
      note.isEmpty() -> name
      else -> "$name（$note）"
    }
  }

  /**
   * 拆模型的回答：一个角色一条反应。
   *
   * 模型不守格式是常事，所以这里按行拆、每一行单独判断：
   * - 「角色名：反应」且名字在在场名单里 → 这一条算这个角色的反应；
   * - 名字不在名单里，或者这一行压根没有「名字：」→ 整行保留下来，当作旁白；
   * - 一行里塞了好几个角色 → 再按名字切一刀。
   *
   * 最后如果一个角色都没拆出来（模型完全没按格式说话），
   * 整段原文装进一条旁白里，一个字都不丢。
   */
  fun parseReplies(raw: String, cast: List<String>): List<InteractiveReaction> {
    val text = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
    if (text.isEmpty()) return emptyList()

    val names = cast.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val out = mutableListOf<InteractiveReaction>()
    var matchedAny = false

    text.split('\n').forEach { line ->
      val trimmed = stripBullet(line.trim())
      if (trimmed.isEmpty()) return@forEach
      val separator = firstSeparator(trimmed)
      if (separator < 0) {
        // 没有「名字：」的纯描写行：整行当旁白
        out += narration(trimmed)
        return@forEach
      }
      val prefix = trimmed.substring(0, separator)
      val rest = trimmed.substring(separator + 1).trim()
      val name = matchCast(prefix, names)
      if (name == null) {
        // 名字不在在场名单里：文本保留，但不挂到任何人名下
        out += narration(trimmed)
        return@forEach
      }
      matchedAny = true
      out += splitByNames(rest, names, name)
    }

    if (!matchedAny) {
      // 模型完全没按格式输出：整段装进一条旁白，别丢内容
      return listOf(narration(text))
    }
    return out
  }

  /** 旁白反应：character 留空表示这不是任何人的反应 */
  private fun narration(text: String): InteractiveReaction =
    InteractiveReaction(character = "", text = text, expression = expressionOf(text))

  /**
   * 一行里可能塞了好几个角色（模型偶尔会这么写）：
   * 找出后面还跟着「名字：」的地方，切成各自的反应。
   */
  private fun splitByNames(
    body: String,
    names: List<String>,
    firstName: String,
  ): List<InteractiveReaction> {
    if (names.isEmpty()) {
      return listOf(InteractiveReaction(firstName, body.trim(), expressionOf(body)))
    }
    val regex = Regex("(?<![\\p{L}\\p{N}])(${nameAlternation(names)})[：:]")
    val matches = regex.findAll(body).toList()
    if (matches.isEmpty()) {
      return listOf(InteractiveReaction(firstName, body.trim(), expressionOf(body)))
    }
    val out = mutableListOf<InteractiveReaction>()
    val head = body.substring(0, matches.first().range.first).trim()
    out += InteractiveReaction(firstName, head, expressionOf(head))
    matches.forEachIndexed { index, match ->
      val name = match.groupValues[1]
      val start = match.range.last + 1
      val end = if (index + 1 < matches.size) matches[index + 1].range.first else body.length
      val part = body.substring(start, end).trim()
      out += InteractiveReaction(name, part, expressionOf(part))
    }
    return out
  }

  /** 在场名单里的名字才算角色；模型写成「林岚（医生）」也认得 */
  private fun matchCast(prefix: String, names: List<String>): String? {
    val clean = prefix.trim().trim('「', '」', '『', '』', '【', '】', '"', '\'', '“', '”')
    if (clean.isEmpty()) return null
    names.firstOrNull { it == clean }?.let { return it }
    val stripped = clean.replace(Regex("[（(【\\[][^）)\\]】]*[）)\\]】]"), "").trim()
    if (stripped.isEmpty()) return null
    return names.firstOrNull { it == stripped }
  }

  /** 半角冒号与全角冒号都认，谁在前面用谁 */
  private fun firstSeparator(line: String): Int {
    val full = line.indexOf('：')
    val half = line.indexOf(':')
    return when {
      full < 0 -> half
      half < 0 -> full
      else -> minOf(full, half)
    }
  }

  /** 列表符号只是排版，去掉它，别混进正文 */
  private fun stripBullet(line: String): String {
    val prefixes = listOf("- ", "* ", "• ", "· ", "+ ", "– ", "— ")
    val prefix = prefixes.firstOrNull { line.startsWith(it) } ?: return line
    return line.removePrefix(prefix).trim()
  }

  /** 名字先按长的排：「林岚」与「林」同时在场时，先试「林岚」 */
  private fun nameAlternation(names: List<String>): String =
    names.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

  /** 表情 / 神态关键词；抽不到就是空 */
  private val EXPRESSION_KEYWORDS = listOf(
    "冷笑", "大笑", "轻笑", "苦笑", "微笑", "笑了笑", "笑了", "皱眉", "挑眉",
    "眯起眼", "眯眼", "瞪大眼", "愣住", "惊讶", "沉默", "叹气", "摇头", "点头",
    "慌乱", "愤怒", "生气", "不屑", "平静", "温柔", "警觉", "犹豫",
  )

  /**
   * 从一段反应里抽出表情 / 神态关键词。
   *
   * 取正文里最早出现的那个关键词；同样位置时取更长的那个（「苦笑」比「笑」准）。
   */
  internal fun expressionOf(text: String): String {
    var best = ""
    var bestIndex = Int.MAX_VALUE
    EXPRESSION_KEYWORDS.forEach { keyword ->
      val index = text.indexOf(keyword)
      if (index < 0) return@forEach
      val better = index < bestIndex || (index == bestIndex && keyword.length > best.length)
      if (better) {
        best = keyword
        bestIndex = index
      }
    }
    return best
  }
}
