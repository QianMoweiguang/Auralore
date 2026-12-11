package com.novel.demo.data

import java.util.UUID
import kotlinx.serialization.Serializable
import com.novel.demo.plugin.PluginRun
import com.novel.demo.plugin.PluginSpec

/**
 * 动态小说项目的数据模型。
 * 字段名与 Web 端（src/services/project/types.ts）以及导出文件完全一致，两端可以互相导入。
 */

fun createId(): String = UUID.randomUUID().toString()

/** 器官：名字与文字状态描述都由模型决定 */
@Serializable
data class Organ(
  val id: String,
  val name: String,
  val status: String = "",
)

/** 某一时刻的身体数据 */
@Serializable
data class BodyState(
  val summary: String = "",
  val organs: List<Organ> = emptyList(),
)

/**
 * 人物：每个人物有自己的总体状态与器官列表。
 * 早先只有一份 [Project.body]（未归属人物的身体数据），补全时模型可以把它认领到某个角色名下。
 */
@Serializable
data class Character(
  val id: String,
  val name: String,
  /** 身份或定位，例如「主角」「父亲」 */
  val role: String = "",
  val summary: String = "",
  val organs: List<Organ> = emptyList(),
  /** 标签：模型的补充标注；写上某个日历名就等于把日历绑到这个角色身上 */
  val tags: List<String> = emptyList(),
)

/** 人物关系：from / to 是人物名，label 是关系名（例如「父女」「宿敌」） */
@Serializable
data class Relation(
  val id: String,
  val from: String,
  val to: String,
  val label: String = "",
  val description: String = "",
)

/** 环境：场景说明，以及在这个环境里出场的角色名 */
@Serializable
data class Environment(
  val id: String,
  val name: String,
  val description: String = "",
  val characters: List<String> = emptyList(),
)

/**
 * 世界观条目：名称 + 说明。
 * 与人物、环境一样由模型维护：剧情里出现新的设定就新增一条，
 * 设定发生变化时按名字改写同一条。
 */
@Serializable
data class WorldviewEntry(
  val id: String,
  val name: String,
  val content: String = "",
  val updatedAt: Long = 0,
)

/** 身体数据记录：每轮有变化时留一份快照，按日期可查 */
@Serializable
data class BodyRecord(
  val id: String,
  val messageId: String,
  val dateKey: String? = null,
  val summary: String = "",
  val organs: List<Organ> = emptyList(),
  val createdAt: Long = 0,
)

@Serializable
data class DiaryEntry(
  val id: String,
  val messageId: String,
  val dateKey: String? = null,
  val title: String = "",
  val content: String = "",
  val createdAt: Long = 0,
)

/**
 * 大模型给出的日期建议。
 *
 * 日期只有用户能改：模型不能把当前日期挪走，只能把「建议进入下一天 / 建议跳到某一天」
 * 写在这里，用户点了才生效。
 */
@Serializable
data class DateAdvice(
  val id: String,
  /** [DateAdviceKind] 里的取值 */
  val kind: String = DateAdviceKind.NEXT,
  val calendarId: String = "",
  val year: Int = 0,
  val month: Int = 1,
  val day: Int = 1,
  /** 建议的理由，给人看 */
  val reason: String = "",
  /** 给出建议的那一轮正文 */
  val messageId: String = "",
  val createdAt: Long = 0,
)

/** [DateAdvice.kind] 的取值 */
object DateAdviceKind {
  /** 进入下一天 */
  const val NEXT = "next"

  /** 跳到指定日期 */
  const val SKIP = "skip"
}

/**
 * 人物状态快照：某一轮人物的状态或器官变了就留一份，按日期可查。
 *
 * 跳过日期时要预览「那一天的角色状态」，靠的就是这份记录；
 * 某一天之前没有记录时，界面会明说「沿用当前状态」。
 */
@Serializable
data class CharacterRecord(
  val id: String,
  val characterId: String,
  val characterName: String = "",
  val messageId: String = "",
  val dateKey: String? = null,
  val summary: String = "",
  val organs: List<Organ> = emptyList(),
  val createdAt: Long = 0,
)

/** 道具：名字、状态、说明都由模型决定 */
@Serializable
data class Item(
  val id: String,
  val name: String,
  val status: String = "",
  val description: String = "",
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
)

/** 一种底色及其含义，含义由模型自定义 */
@Serializable
data class ColorMeaning(
  /** 归一化后的十六进制颜色，同时作为标识 */
  val color: String,
  val meaning: String = "",
)

/**
 * 日历的自动更新规则：模型给出算法，日期由应用算出来。
 *
 * 有了规则，模型就不必每轮重复写一遍这些日期——它只要改规则，剩下的由应用按规则补齐。
 */
@Serializable
data class CalendarRule(
  /** 计算方式：cycle（每隔几天）/ monthly（每月固定几天）/ note（只记一句规则，日期仍由模型给） */
  val kind: String = "note",
  /** cycle：每隔几天算一次 */
  val everyDays: Int = 0,
  /** monthly：每月里的第几天，可多个 */
  val daysOfMonth: List<Int> = emptyList(),
  /** cycle 的起点 */
  val startYear: Int = 0,
  val startMonth: Int = 1,
  val startDay: Int = 1,
  /** 算出来的日期叫什么 */
  val label: String = "",
  /** 算出来的日期用哪个底色 */
  val color: String? = null,
  /** 规则说明 */
  val description: String = "",
)

/** 日历：模型可以创建多个，各自的月份与天数可以不同 */
@Serializable
data class Calendar(
  val id: String,
  val name: String,
  val description: String = "",
  val monthsPerYear: Int = 12,
  val daysPerMonth: Int = 30,
  val colors: List<ColorMeaning> = emptyList(),
  /** 自动更新规则：有规则时日期由应用按规则算出来 */
  val rule: CalendarRule? = null,
)

/**
 * 日历规则的试算：模型指定一个「虚拟日期」，应用按规则算一次给它看，
 * 用来检查规则写得对不对。
 *
 * 试算出来的日期不写进项目的日期表，只是给模型看的结果。
 */
@Serializable
data class CalendarProbe(
  val id: String,
  /** 试算的日历名 */
  val calendarName: String,
  /** 已有日历的 id；试算的是虚拟日历时为 null */
  val calendarId: String? = null,
  /** 虚拟日历的形状（试算已有日历时用日历自己的） */
  val monthsPerYear: Int = 12,
  val daysPerMonth: Int = 30,
  /** 虚拟日期：假设这一天 */
  val year: Int = 0,
  val month: Int = 1,
  val day: Int = 1,
  /** 候选规则；为空表示试算日历上现有的规则 */
  val rule: CalendarRule? = null,
  /** 模型确认规则无误：试算收工，但这份报告留着给人看 */
  val confirmed: Boolean = false,
  /** 试算结果：给模型看的说明 */
  val result: String = "",
  val createdAt: Long = 0,
)

/** 日期记录：key 为 `${calendarId}|${year}-${month}-${day}` */
@Serializable
data class DateRecord(
  val key: String,
  val calendarId: String,
  val year: Int,
  val month: Int,
  val day: Int,
  val label: String = "",
  val colorId: String? = null,
  val note: String = "",
  /** 落在这一天的正文消息 */
  val messageIds: List<String> = emptyList(),
  /** 由日历规则自动算出来的日期：规则改了，这些日子会作废重来 */
  val auto: Boolean = false,
)

@Serializable
data class Usage(
  val inputTokens: Int? = null,
  val outputTokens: Int? = null,
  /** 服务端在 usage 里声明的上下文上限；没有声明时为 null */
  val contextLimit: Int? = null,
  /** 这一轮的输出速度：每秒多少 token；算不出来时为 0 */
  val tokensPerSecond: Int = 0,
  /** 前缀缓存命中的输入 token；服务端未返回时为 null */
  val cachedTokens: Int? = null,
)

/** 一轮续写中模型调用查询工具的轨迹，供界面展开查看 */
@Serializable
data class ToolTrace(
  val name: String,
  val summary: String = "",
  val resultSummary: String = "",
  val resultRaw: String = "",
)

/** 本轮状态块产生的面板数据变更摘要，点击可直达对应抽屉页 */
@Serializable
data class StateChangeTag(
  val tab: String,
  val label: String,
)

/** 各类大模型调用（续写、工具、压缩、补全、自我修正、重写、规则试算、底色补齐）的明细记录 */
@Serializable
data class LlmCallLog(
  val id: String,
  val kind: String,
  val model: String = "",
  val inputTokens: Int = 0,
  val outputTokens: Int = 0,
  val elapsedMs: Long = 0,
  val tokensPerSecond: Int = 0,
  val note: String = "",
  val createdAt: Long = 0,
)

/** role: "user" | "assistant"；status: "streaming" | "done" | "stopped" | "error" */
@Serializable
data class StoryMessage(
  val id: String,
  val role: String,
  /** 展示用正文：助手消息在解析后去掉状态块与内嵌思考块 */
  val content: String = "",
  /** 助手消息原始输出，解析失败或排查状态块时可查看 */
  val raw: String? = null,
  /** 模型的思考链文本（reasoning_content / thinking_delta / <think>），不混入正文 */
  val reasoning: String? = null,
  val createdAt: Long = 0,
  val status: String? = null,
  val error: String? = null,
  /** 状态块无法解析时的提示；正文仍然保留 */
  val stateIssue: String? = null,
  val usage: Usage? = null,
  /** 最近一次片段重写之前的原文，用于撤销；没有重写过时为 null */
  val rewriteBackup: String? = null,
  /** 本轮模型调用过的查询工具记录 */
  val toolTraces: List<ToolTrace> = emptyList(),
  /** 本轮状态块对面板数据造成的变更标签 */
  val stateChanges: List<StateChangeTag> = emptyList(),
  /** 本轮生成耗时（毫秒） */
  val elapsedMs: Long = 0,
  /**
   * 这条消息的种类：空串是普通正文轮次，
   * "transition" 是换日期时自动写的过渡段（没有配对的用户引导）。
   */
  val kind: String = "",
)

/** 上下文压缩摘要：覆盖到 upToMessageId 为止的正文 */
@Serializable
data class Summary(
  val id: String,
  val content: String,
  val upToMessageId: String,
  val createdAt: Long = 0,
)

/**
 * 互动模式：一个角色对用户动作的反应。
 *
 * 单独拆出来是为了以后接 Live2D：谁的反应、什么表情、什么动作，
 * 都能按角色对号入座，不用从头再拆一遍文本。
 */
@Serializable
data class InteractiveReaction(
  /** 角色名 */
  val character: String,
  /** 这一段反应：动作、神态、台词混在一起写 */
  val text: String = "",
  /** 表情或神态关键词；模型没给就是空 */
  val expression: String = "",
)

/** 互动模式的一条记录：用户输入一个动作，角色们各自反应 */
@Serializable
data class InteractiveTurn(
  val id: String,
  /** 用户输入的动作 */
  val action: String = "",
  /** 模型给出的反应：每个角色一条 */
  val reactions: List<InteractiveReaction> = emptyList(),
  /** 模型这一轮的原话，拼起来留一份方便整体看 */
  val raw: String = "",
  /** 这一轮发生在当天的第几分钟：时间精确到分，回头看能对上 */
  val clockMinutes: Int = 0,
  val createdAt: Long = 0,
  /**
   * 这一条的种类：空串是普通互动轮次（用户写了个动作，角色回应），
   * "transition" 是跳过时间时自动补的过渡段——它不是谁的动作，
   * 是把断掉的剧情接起来的一段承接文字，界面上要标出来，别混进普通轮次。
   */
  val kind: String = "",
)

/**
 * 互动模式的一次会话：固定一个环境，角色人数不限。
 *
 * 用户在这个环境里写动作，模型只回应这个动作，不自己往下编剧情。
 */
@Serializable
data class InteractiveSession(
  val id: String,
  /** 这个会话属于哪个项目：互动分区是 app 级的，但会话跟着项目走 */
  val projectId: String = "",
  /** 环境名：这次互动发生在哪儿 */
  val environmentName: String = "",
  /** 在场的角色名，顺序即出场顺序 */
  val characterNames: List<String> = emptyList(),
  /**
   * 我和每个角色的关系：角色名 -> 关系说法。
   *
   * 用户自己定（「同事」「刚认识的房东」……），模型照着这个说话。
   */
  val relations: Map<String, String> = emptyMap(),
  /**
   * 在场角色两两之间的关系：键是「A|B」（按名字排序，两边顺序不影响），值是关系说法。
   *
   * 和 [relations] 分开存：「我和 TA」是一类，「TA 和 TB」是另一类，
   * 界面上也是两排，不能混在一张表里。
   * 用户在这里写的会盖掉项目里同一对角色的关系。
   */
  val pairRelations: Map<String, String> = emptyMap(),
  /**
   * 当前时刻：当天的第几分钟。
   *
   * 互动里的时间是精确到分钟的，用户可以自己拨快拨慢（+5 分钟、跳到某个时刻）。
   * 提示词里的【时间】会写上这个时刻，模型就知道现在几点。
   */
  val clockMinutes: Int = 0,
  val turns: List<InteractiveTurn> = emptyList(),
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
)

/** 讨论模式的一条消息：role 为 "user" 或 "assistant" */
@Serializable
data class DiscussionMessage(
  val id: String,
  val role: String,
  val content: String = "",
  val createdAt: Long = 0,
  /** 助手这一轮调用过的查询工具记录 */
  val toolTraces: List<ToolTrace> = emptyList(),
)

/**
 * 讨论模式的一次会话：用户和 AI 助手讨论剧情走向。
 *
 * 讨论定稿后由模型把结论压成一条提示词，用户点头才拿去生成正文。
 *
 * [anchorMessageId] 是这场讨论开始时故事写到哪一条消息：
 * 剧情往前写了新的段落，就另开一场讨论——
 * 旧的那场还在记录里，但不再混进新一轮。
 * 混着说，模型会把最早就聊过的那一段当成「接下来该写的」，剧情就原地打转。
 */
@Serializable
data class DiscussionSession(
  val id: String,
  val messages: List<DiscussionMessage> = emptyList(),
  /** 定稿后的提示词；空表示还没定稿 */
  val finalPrompt: String = "",
  /** 这场讨论开始时，故事写到的最后一条消息 id */
  val anchorMessageId: String = "",
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
)

/** 结构化状态；重新生成或删除最后一轮时整体还原 */
@Serializable
data class StoryState(
  val body: BodyState = BodyState(),
  val bodyRecords: List<BodyRecord> = emptyList(),
  val diary: List<DiaryEntry> = emptyList(),
  val items: List<Item> = emptyList(),
  val calendars: List<Calendar> = emptyList(),
  val dates: List<DateRecord> = emptyList(),
  val currentDateKey: String? = null,
  val characters: List<Character> = emptyList(),
  val relations: List<Relation> = emptyList(),
  val environments: List<Environment> = emptyList(),
  val worldview: List<WorldviewEntry> = emptyList(),
  /** 日历规则的试算（模型用虚拟日期检查规则对不对） */
  val probes: List<CalendarProbe> = emptyList(),
  /** 大模型给出的日期建议；用户采纳或忽略之后清空 */
  val dateAdvice: DateAdvice? = null,
  /** 人物状态快照：按日期可查每个角色当时的状态 */
  val characterRecords: List<CharacterRecord> = emptyList(),
)

@Serializable
data class ProjectOptions(
  /** 日记模块 */
  val diary: Boolean = false,
  /** 身体数据模块 */
  val body: Boolean = false,
)

@Serializable
data class UndoSnapshot(
  val messageId: String,
  val state: StoryState,
)

/**
 * 新项目引导的四个步骤：人物 → 环境（场景）→ 世界观 → 插件。
 *
 * 新建的项目必须把这四步都和模型讨论完，才能进入创作；[DONE] 表示引导已经走完。
 * 字段的默认值就是 [DONE]，所以以前存下来的项目不会被新流程拦住。
 */
object SetupStage {
  const val CHARACTER = "character"
  const val ENVIRONMENT = "environment"
  const val WORLDVIEW = "worldview"
  const val PLUGIN = "plugin"
  const val DONE = "done"

  /** 引导的固定顺序 */
  val ORDER = listOf(CHARACTER, ENVIRONMENT, WORLDVIEW, PLUGIN)

  /** 这一步对应素材库里的哪一类 */
  fun kindOf(stage: String): LibraryKind = when (stage) {
    CHARACTER -> LibraryKind.CHARACTER
    ENVIRONMENT -> LibraryKind.ENVIRONMENT
    WORLDVIEW -> LibraryKind.BACKGROUND
    else -> LibraryKind.PLUGIN
  }

  /** 下一步是什么；最后一步的后面是 [DONE] */
  fun next(stage: String): String {
    val index = ORDER.indexOf(stage)
    return if (index < 0 || index == ORDER.lastIndex) DONE else ORDER[index + 1]
  }

  /** 这一步在四步里排第几（从 1 开始）；已经走完时是 0 */
  fun positionOf(stage: String): Int = ORDER.indexOf(stage) + 1

  fun isGuided(stage: String): Boolean = stage != DONE && stage in ORDER
}

@Serializable
data class Project(
  val id: String,
  val title: String = "",
  val premise: String = "",
  /**
   * 本项目的「输出优化系统提示词」：每次续写正文时追加到系统提示词里，
   * 用来约束文风、节奏、视角等。留空表示不追加。
   */
  val outputPrompt: String = "",
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
  val options: ProjectOptions = ProjectOptions(),
  val messages: List<StoryMessage> = emptyList(),
  val summaries: List<Summary> = emptyList(),
  /** 模型侧返回的上下文上限；没有时为 null */
  val contextLimit: Int? = null,
  /** 最近一次请求实际占用的输入 token */
  val lastInputTokens: Int? = null,
  /** 测得 [lastInputTokens] 时的末尾消息 id，用于叠加新增消息的估算增量 */
  val lastMeasuredMessageId: String? = null,
  /** 压缩、补全、自我修正、重写、试算、底色补齐等辅助调用累计消耗的 token */
  val auxiliaryTokens: Int = 0,
  /** 最近的大模型调用明细（最多保留 30 条） */
  val callLogs: List<LlmCallLog> = emptyList(),
  /** 最后一轮开始前的结构化状态快照，只保留最新一轮 */
  val undo: UndoSnapshot? = null,
  val body: BodyState = BodyState(),
  val bodyRecords: List<BodyRecord> = emptyList(),
  val diary: List<DiaryEntry> = emptyList(),
  val items: List<Item> = emptyList(),
  val calendars: List<Calendar> = emptyList(),
  val dates: List<DateRecord> = emptyList(),
  val currentDateKey: String? = null,
  /** 人物：各自的总体状态与器官；早先的 [body] 是还没归属人物的身体数据 */
  val characters: List<Character> = emptyList(),
  /** 人物关系，from / to 是人物名 */
  val relations: List<Relation> = emptyList(),
  /** 环境与该环境内的出场角色 */
  val environments: List<Environment> = emptyList(),
  /** 世界观条目：名称 + 说明，模型可新增与改写 */
  val worldview: List<WorldviewEntry> = emptyList(),
  /** 日历规则的试算：模型用虚拟日期检查规则对不对 */
  val probes: List<CalendarProbe> = emptyList(),
  /** 大模型给出的日期建议；用户采纳或忽略之后清空 */
  val dateAdvice: DateAdvice? = null,
  /** 人物状态快照：按日期可查每个角色当时的状态 */
  val characterRecords: List<CharacterRecord> = emptyList(),
  /**
   * 最新一轮给出的「下一段内容推荐」；只作提示，不进正文。
   * 每轮结束整组替换，上一轮的推荐一次性抛弃。
   */
  val suggestions: List<String> = emptyList(),
  /** 本项目的插件副本：从素材库复制而来，各项目独立，互不影响 */
  val plugins: List<PluginSpec> = emptyList(),
  /** 最近的插件运行记录，最多保留 50 条 */
  val pluginRuns: List<PluginRun> = emptyList(),
  /** 互动模式的会话记录 */
  val interactiveSessions: List<InteractiveSession> = emptyList(),
  /** 讨论模式的会话记录：用户与 AI 助手讨论剧情走向 */
  val discussionSessions: List<DiscussionSession> = emptyList(),
  /** 这个项目自己的背景图文件名；null 表示用主页那套或者不铺 */
  val backgroundImage: String? = null,
  /**
   * 新项目引导走到哪一步了：[SetupStage] 里的取值。
   *
   * 不是 [SetupStage.DONE] 时不能进入创作，只能继续和模型讨论设定。
   */
  val setupStage: String = SetupStage.DONE,
)

/** 项目列表元数据 */
@Serializable
data class ProjectSummary(
  val id: String,
  val title: String,
  val createdAt: Long,
  val updatedAt: Long,
  /** 这个项目累计用掉的 token（输入 + 输出 + 辅助调用） */
  val tokens: Int = 0,
  /** 正文轮次数 */
  val rounds: Int = 0,
  /** 累计正文字数 */
  val words: Int = 0,
  /** 列表卡片上的一行内容摘要 */
  val preview: String = "",
  /**
   * 项目里可以搜到的名字：人物、插件、道具、环境。
   *
   * 主页搜项目时，除了标题与摘要，还应该能搜到项目里的人与插件——
   * 「林岚在哪个项目里」这种问题，搜名字比翻项目列表快得多。
   */
  val searchableNames: List<String> = emptyList(),
)

/** 项目累计用掉的 token（正文对话 + 压缩/补全/修正/重写等辅助调用） */
fun Project.tokensUsed(): Int = messages.sumOf { message ->
  val usage = message.usage ?: return@sumOf 0
  (usage.inputTokens ?: 0) + (usage.outputTokens ?: 0)
} + auxiliaryTokens

/** 统计小说可见字数（去除空白符） */
fun countStoryChars(text: String): Int = text.count { !it.isWhitespace() }

fun Project.storyCharCount(): Int =
  messages.filter { it.role == "assistant" }.sumOf { countStoryChars(it.content) }

fun Project.roundCount(): Int =
  messages.count { it.role == "assistant" && it.content.isNotBlank() }

fun Project.previewText(): String {
  val latest = messages.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content
  val raw = latest ?: premise
  return raw
    .replace(Regex("[#*>`~_\\-]+"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(72)
}

fun Project.toSummary(): ProjectSummary =
  ProjectSummary(
    id = id,
    title = title,
    createdAt = createdAt,
    updatedAt = updatedAt,
    tokens = tokensUsed(),
    rounds = roundCount(),
    words = storyCharCount(),
    preview = previewText(),
    searchableNames = searchableNamesOf(),
  )

/**
 * 项目里能被搜到的名字：人物、插件、道具、环境。
 *
 * 去重、去掉空名，顺序按人物 → 插件 → 道具 → 环境。
 */
fun Project.searchableNamesOf(): List<String> {
  val names = LinkedHashSet<String>()
  characters.forEach { if (it.name.isNotBlank()) names.add(it.name.trim()) }
  plugins.forEach { if (it.name.isNotBlank()) names.add(it.name.trim()) }
  items.forEach { if (it.name.isNotBlank()) names.add(it.name.trim()) }
  environments.forEach { if (it.name.isNotBlank()) names.add(it.name.trim()) }
  return names.toList()
}

fun emptyStoryState(): StoryState = StoryState()

fun createProject(id: String, now: Long): Project =
  Project(id = id, createdAt = now, updatedAt = now)

fun dateKey(calendarId: String, year: Int, month: Int, day: Int): String =
  "$calendarId|$year-$month-$day"

/** 取出状态快照，用于在重新生成或删除最后一轮时还原 */
fun Project.snapshotState(): StoryState =
  StoryState(
    body = BodyState(summary = body.summary, organs = body.organs.map { it.copy() }),
    bodyRecords = bodyRecords.map { record -> record.copy(organs = record.organs.map { it.copy() }) },
    diary = diary.map { it.copy() },
    items = items.map { it.copy() },
    calendars = calendars.map { calendar -> calendar.copy(colors = calendar.colors.map { it.copy() }) },
    dates = dates.map { it.copy(messageIds = it.messageIds.toList()) },
    currentDateKey = currentDateKey,
    characters = characters.map { character ->
      character.copy(organs = character.organs.map { it.copy() })
    },
    relations = relations.map { it.copy() },
    environments = environments.map { it.copy(characters = it.characters.toList()) },
    worldview = worldview.map { it.copy() },
    probes = probes.map { it.copy() },
    dateAdvice = dateAdvice,
    characterRecords = characterRecords.map { record ->
      record.copy(organs = record.organs.map { it.copy() })
    },
  )

/** 导出文件结构，与 Web 端 src/services/project/backup.ts 一致 */
@Serializable
data class BackupFile(
  val format: String = BACKUP_FORMAT,
  val version: Int = BACKUP_VERSION,
  val exportedAt: Long,
  val projects: List<Project>,
)

const val BACKUP_FORMAT = "novel-demo-projects"
const val BACKUP_VERSION = 1
