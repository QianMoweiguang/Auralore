package com.novel.demo

import com.novel.demo.data.ApiProtocol
import com.novel.demo.data.AppJson
import com.novel.demo.data.BackupCodec
import com.novel.demo.data.BackupError
import com.novel.demo.data.BodyRecord
import com.novel.demo.data.BodyState
import com.novel.demo.data.Calendar
import com.novel.demo.data.CalendarProbe
import com.novel.demo.data.CalendarRule
import com.novel.demo.data.Character
import com.novel.demo.data.ColorMeaning
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.ProjectOptions
import com.novel.demo.data.ProjectRepository
import com.novel.demo.data.Provider
import com.novel.demo.data.Relation
import com.novel.demo.data.StoryMessage
import com.novel.demo.data.Summary
import com.novel.demo.data.UndoSnapshot
import com.novel.demo.data.Usage
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.activeProvider
import com.novel.demo.data.removeProvider
import com.novel.demo.data.upsertProvider
import com.novel.demo.data.createProject
import com.novel.demo.data.dateKey
import com.novel.demo.data.snapshotState
import com.novel.demo.data.tokensUsed
import com.novel.demo.data.toSummary
import com.novel.demo.data.writeAtomically
import com.novel.demo.llm.ChatTurn
import com.novel.demo.llm.LlmConfig
import com.novel.demo.llm.LlmErrorKind
import com.novel.demo.llm.LlmException
import com.novel.demo.llm.SseEvent
import com.novel.demo.llm.StreamEvent
import com.novel.demo.llm.StreamOptions
import com.novel.demo.llm.ToolCall
import com.novel.demo.llm.ToolCallCollector
import com.novel.demo.llm.anthropicBody
import com.novel.demo.llm.openAiBody
import com.novel.demo.llm.readAnthropicEvent
import com.novel.demo.llm.readOpenAiEvent
import com.novel.demo.llm.readWholeResponse
import com.novel.demo.llm.isRetryable
import com.novel.demo.llm.isContextError
import com.novel.demo.llm.parseContextLimit
import com.novel.demo.novel.STATE_OPEN
import com.novel.demo.novel.BackfillType
import com.novel.demo.novel.BackfillSpec
import com.novel.demo.novel.CalendarSpec
import com.novel.demo.novel.DatePoint
import com.novel.demo.novel.DateRange
import com.novel.demo.novel.parseDateRange
import com.novel.demo.novel.applyBackfill
import com.novel.demo.novel.applyState
import com.novel.demo.novel.buildBackfillContext
import com.novel.demo.novel.buildContext
import com.novel.demo.novel.buildProbeCheckContext
import com.novel.demo.novel.buildStateRepairContext
import com.novel.demo.novel.buildRewriteContext
import com.novel.demo.novel.buildSystemPrompt
import com.novel.demo.novel.calendarRuleDates
import com.novel.demo.novel.probeRule
import com.novel.demo.novel.RuleDate
import com.novel.demo.novel.cleanRewrite
import com.novel.demo.novel.describeRule
import com.novel.demo.novel.describeProbe
import com.novel.demo.novel.describeStateIssues
import com.novel.demo.novel.describeStateProblem
import com.novel.demo.novel.applyCalendarOnly
import com.novel.demo.novel.applyColorMeanings
import com.novel.demo.novel.buildColorMeaningContext
import com.novel.demo.novel.colorKey
import com.novel.demo.novel.missingColorMeanings
import com.novel.demo.novel.pendingColorMeanings
import com.novel.demo.novel.estimateTokens
import com.novel.demo.novel.executeTool
import com.novel.demo.novel.getActiveRounds
import com.novel.demo.novel.parseState
import com.novel.demo.novel.planCompression
import com.novel.demo.novel.splitState
import com.novel.demo.novel.stateBlockIsAcceptable
import com.novel.demo.novel.toolSpecs
import com.novel.demo.ui.StoryRow
import com.novel.demo.ui.GRAPH_NODE_GAP
import com.novel.demo.ui.boundCalendar
import com.novel.demo.ui.formatSpeed
import com.novel.demo.ui.formatTokens
import com.novel.demo.ui.GRAPH_NODE_HEIGHT
import com.novel.demo.ui.GRAPH_NODE_WIDTH
import com.novel.demo.ui.GraphEdge
import com.novel.demo.ui.backfillTypesOf
import com.novel.demo.ui.buildStoryRows
import com.novel.demo.ui.canonicalId
import com.novel.demo.ui.canonicalNames
import com.novel.demo.ui.characterNodeId
import com.novel.demo.ui.clampEnd
import com.novel.demo.ui.clampStart
import com.novel.demo.ui.environmentNodeId
import com.novel.demo.ui.layoutGraph
import com.novel.demo.ui.roundRanges
import com.novel.demo.ui.snapToBoundary
import com.novel.demo.ui.wordRangeAt
import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Web 端导出文件的样本：字段与 src/services/project/backup.ts 序列化出来的结构一致 */
private const val WEB_EXPORT = """
{
  "format": "novel-demo-projects",
  "version": 1,
  "exportedAt": 1796753423743,
  "projects": [
    {
      "id": "p1",
      "title": "雾港",
      "premise": "侦探小说",
      "createdAt": 1000,
      "updatedAt": 2000,
      "options": { "diary": true, "body": true },
      "messages": [
        { "id": "m1", "role": "user", "content": "写开篇", "createdAt": 1000 },
        {
          "id": "m2",
          "role": "assistant",
          "content": "## 第一章\n\n正文",
          "raw": "## 第一章\n\n正文\n<novel-state>{}</novel-state>",
          "createdAt": 1001,
          "status": "done",
          "stateIssue": "某个提示",
          "usage": { "inputTokens": 120, "outputTokens": 45, "contextLimit": 65536 }
        },
        { "id": "bad", "role": "system", "content": "应被丢弃" }
      ],
      "summaries": [
        { "id": "s1", "content": "前情摘要", "upToMessageId": "m2", "createdAt": 1500 }
      ],
      "contextLimit": 65536,
      "lastInputTokens": 120,
      "undo": {
        "messageId": "m2",
        "state": {
          "body": { "summary": "虚弱", "organs": [{ "id": "o1", "name": "心脏", "status": "过快" }] },
          "bodyRecords": [],
          "diary": [],
          "items": [],
          "calendars": [],
          "dates": [],
          "currentDateKey": null
        }
      },
      "body": { "summary": "虚弱", "organs": [{ "id": "o1", "name": "心脏", "status": "过快" }] },
      "bodyRecords": [
        {
          "id": "br1",
          "messageId": "m2",
          "dateKey": "cal|1-1-1",
          "summary": "虚弱",
          "organs": [{ "id": "o1", "name": "心脏", "status": "过快" }],
          "createdAt": 1001
        }
      ],
      "diary": [
        { "id": "d1", "messageId": "m2", "dateKey": "cal|1-1-1", "title": "第一日", "content": "日记正文", "createdAt": 1001 }
      ],
      "items": [
        { "id": "i1", "name": "怀表", "status": "停摆", "description": "来历不明", "createdAt": 1001, "updatedAt": 1001 }
      ],
      "calendars": [
        {
          "id": "cal",
          "name": "主历",
          "description": "通用历法",
          "monthsPerYear": 12,
          "daysPerMonth": 30,
          "colors": [{ "color": "#e5484d", "meaning": "危险" }]
        }
      ],
      "dates": [
        {
          "key": "cal|1-1-1",
          "calendarId": "cal",
          "year": 1,
          "month": 1,
          "day": 1,
          "label": "主历 1年1月1日",
          "colorId": "#e5484d",
          "note": "醒来",
          "messageIds": ["m2"]
        }
      ],
      "currentDateKey": "cal|1-1-1"
    }
  ]
}
"""

class BackupCodecTest {

  @Test
  fun parsesWebExport() {
    val projects = BackupCodec.parse(WEB_EXPORT)
    assertEquals(1, projects.size)
    val project = projects.first()
    assertEquals("p1", project.id)
    assertEquals("雾港", project.title)
    assertTrue(project.options.diary)
    assertTrue(project.options.body)
    // 不合格的消息被丢掉，其余字段保留
    assertEquals(2, project.messages.size)
    val reply = project.messages[1]
    assertEquals("done", reply.status)
    assertEquals("某个提示", reply.stateIssue)
    assertEquals(Usage(inputTokens = 120, outputTokens = 45, contextLimit = 65536), reply.usage)
    assertNotNull(reply.raw)
    assertEquals(1, project.summaries.size)
    assertEquals(65536, project.contextLimit)
    assertEquals(120, project.lastInputTokens)
    assertNotNull(project.undo)
    assertEquals("m2", project.undo?.messageId)
    assertEquals(1, project.body.organs.size)
    assertEquals(1, project.bodyRecords.size)
    assertEquals(1, project.diary.size)
    assertEquals(1, project.items.size)
    assertEquals(1, project.calendars.size)
    assertEquals(listOf(ColorMeaning("#e5484d", "危险")), project.calendars.first().colors)
    assertEquals(listOf("m2"), project.dates.first().messageIds)
    assertEquals("cal|1-1-1", project.currentDateKey)
  }

  @Test
  fun roundTripKeepsData() {
    val first = BackupCodec.parse(WEB_EXPORT)
    val text = BackupCodec.serialize(first, now = 42)
    val second = BackupCodec.parse(text)
    assertEquals(first, second)
  }

  @Test
  fun rejectsForeignFiles() {
    listOf(
      "不是 JSON",
      """{"format":"other","projects":[]}""",
      """{"format":"novel-demo-projects"}""",
      """{"format":"novel-demo-projects","projects":[{"title":"没有 id"}]}""",
    ).forEach { text ->
      try {
        BackupCodec.parse(text)
        fail("应当拒绝：$text")
      } catch (expected: BackupError) {
        assertTrue(expected.message!!.isNotEmpty())
      }
    }
  }

  /** 把安卓端导出的内容写到文件，供 Web 端 parseBackup 交叉校验 */
  @Test
  fun writesExportForCrossCheck() {
    val path = System.getProperty("novel.exportPath")?.takeIf { it.isNotBlank() } ?: return
    val projects = BackupCodec.parse(WEB_EXPORT)
    File(path).writeText(BackupCodec.serialize(projects, now = 1796753423743), Charsets.UTF_8)
  }
}

class StateTest {

  private fun project(options: ProjectOptions = ProjectOptions(diary = true, body = true)): Project =
    createProject("p", 0).copy(options = options)

  private fun state(json: String): JsonObject = parseState(json)!!

  @Test
  fun suggestionsReplaceWholeSetAndClearWhenAbsent() {
    val first = applyState(project(), state("""{"suggest":["A","B"]}"""), messageId = "m1", now = 1)
    assertEquals(listOf("A", "B"), first.suggestions)
    // 下一轮整组替换，上一轮的推荐不保留
    val second = applyState(first, state("""{"suggest":["C"]}"""), messageId = "m2", now = 2)
    assertEquals(listOf("C"), second.suggestions)
    // 本轮状态块里没有 suggest，等于清空
    val third = applyState(second, state("{}"), messageId = "m3", now = 3)
    assertTrue(third.suggestions.isEmpty())
  }

  @Test
  fun suggestionsDropBlanksAndCapAtSix() {
    val result = applyState(
      project(),
      state("""{"suggest":["  ","A","B","C","D","E","F","G"]}"""),
      messageId = "m1",
      now = 1,
    )
    assertEquals(listOf("A", "B", "C", "D", "E", "F"), result.suggestions)
  }

  @Test
  fun createsCalendarDateOrgansItemsDiary() {
    val result = applyState(
      project(),
      state(
        """
        {
          "calendar": { "name": "主历", "monthsPerYear": 12, "daysPerMonth": 30,
            "colors": [{ "color": "#E5484D", "meaning": "危险" }] },
          "date": { "calendar": "主历", "year": 1, "month": 1, "day": 1, "color": "#e5484d", "note": "醒来" },
          "body": { "summary": "虚弱", "organs": [{ "name": "心脏", "status": "过快" }] },
          "items": [{ "name": "怀表", "status": "停摆", "description": "来历不明" }],
          "diary": [{ "title": "第一日", "content": "日记" }]
        }
        """
      ),
      messageId = "m2",
      now = 100,
    )

    assertEquals(1, result.calendars.size)
    // 颜色归一化成小写六位
    assertEquals("#e5484d", result.calendars.first().colors.first().color)
    assertEquals(1, result.dates.size)
    assertTrue(result.currentDateKey!!.endsWith("|1-1-1"))
    assertEquals(listOf("m2"), result.dates.first().messageIds)
    assertEquals("虚弱", result.body.summary)
    assertEquals(listOf("心脏"), result.body.organs.map { it.name })
    assertEquals(1, result.bodyRecords.size)
    assertEquals(1, result.items.size)
    assertEquals(1, result.diary.size)
  }

  @Test
  fun updatesAndRemovesByName() {
    val base = project().copy(
      body = BodyState("虚弱", listOf(Organ("o1", "心脏", "过快"), Organ("o2", "肺", "咳嗽"))),
      items = listOf(Item("i1", "怀表", "停摆", "来历不明", 1, 1)),
    )
    val result = applyState(
      base,
      state("""{ "body": { "organs": [{ "name": "心脏", "status": "平稳" }], "remove": ["肺"] },
        "items": [{ "name": "怀表", "status": "走时" }], "itemsRemove": ["不存在的道具"] }"""),
      messageId = "m3",
      now = 200,
    )
    assertEquals(listOf("心脏"), result.body.organs.map { it.name })
    assertEquals("平稳", result.body.organs.first().status)
    assertEquals("走时", result.items.first().status)
    // 状态没变的字段保留原值
    assertEquals("来历不明", result.items.first().description)
    assertEquals(1, result.bodyRecords.size)
  }

  @Test
  fun explicitNullClearsColorAndInvalidColorIsReported() {
    val base = project().copy(
      calendars = listOf(Calendar("cal", "主历", "", 12, 30, listOf(ColorMeaning("#e5484d", "危险")))),
      dates = listOf(DateRecord(dateKey("cal", 1, 1, 1), "cal", 1, 1, 1, "主历 1年1月1日", "#e5484d", "", listOf("m1"))),
      currentDateKey = dateKey("cal", 1, 1, 1),
    )
    val cleared = applyState(base, state("""{ "date": { "color": null } }"""), "m2", 10)
    assertNull(cleared.dates.first().colorId)

    val raw = state("""{ "date": { "color": "red" } }""")
    val kept = applyState(base, raw, "m2", 10)
    assertEquals("#e5484d", kept.dates.first().colorId)
    assertEquals(1, describeStateIssues(raw).size)
  }

  @Test
  fun ignoresBodyAndDiaryWhenModulesOff() {
    val result = applyState(
      project(ProjectOptions(diary = false, body = false)),
      state("""{ "body": { "summary": "虚弱", "organs": [{ "name": "心脏" }] }, "diary": [{ "content": "日记" }] }"""),
      "m2",
      10,
    )
    assertTrue(result.body.organs.isEmpty())
    assertTrue(result.bodyRecords.isEmpty())
    assertTrue(result.diary.isEmpty())
  }

  @Test
  fun splitStateHidesUnclosedBlock() {
    val (text, json) = splitState("正文\n<novel-state>{\"a\":1}")
    assertEquals("正文", text)
    assertNotNull(json)
    val (plain, none) = splitState("只有正文")
    assertEquals("只有正文", plain)
    assertNull(none)
  }
}

class PromptAndCompressTest {

  private fun round(index: Int) = StoryMessage("u$index", "user", "引导$index", createdAt = index.toLong()) to
    StoryMessage("a$index", "assistant", "正文$index ".repeat(40), createdAt = index.toLong(), status = "done")

  private fun projectWithRounds(count: Int): Project {
    val messages = mutableListOf<StoryMessage>()
    repeat(count) { index ->
      val (user, assistant) = round(index)
      messages += user
      messages += assistant
    }
    return createProject("p", 0).copy(messages = messages)
  }

  @Test
  fun estimateTokensCountsCjkHeavier() {
    assertTrue(estimateTokens("中文中文") > estimateTokens("abcd"))
  }

  @Test
  fun planCompressionCoversAbout65PercentAndKeepsLastRound() {
    val project = projectWithRounds(4)
    val plan = planCompression(project)!!
    // 4 轮里压缩最早的 65%：至少 1 轮，且至少留 1 轮原文
    assertTrue(plan.size in 1..3)
    assertEquals(0, plan.first().index)
    // 留出的最后一轮不进摘要
    assertTrue(plan.none { it.assistant.id == "a3" })
  }

  @Test
  fun planCompressionNeedsTwoRounds() {
    assertNull(planCompression(projectWithRounds(1)))
    assertNull(planCompression(createProject("p", 0)))
  }

  @Test
  fun contextUsesSummaryAndSkipsCoveredRounds() {
    val project = projectWithRounds(3).copy(
      summaries = listOf(Summary("s1", "前情摘要", "a0", 1)),
    )
    val active = getActiveRounds(project)
    assertEquals(listOf("a1", "a2"), active.map { it.assistant.id })

    val turns: List<ChatTurn> = buildContext(project)
    assertEquals("system", turns.first().role)
    assertTrue(turns.any { it.content.contains("【前情摘要】") })
    assertTrue(turns.none { it.content.contains("正文0") })
    assertTrue(turns.any { it.content.contains("正文2") })
    // 相邻同角色消息被合并，user / assistant 交替
    turns.zipWithNext().forEach { (a, b) -> assertTrue(a.role != b.role) }
  }

  @Test
  fun contextIncludesTrailingUserGuide() {
    val project = projectWithRounds(1).let { base ->
      base.copy(messages = base.messages + StoryMessage("u9", "user", "新的引导", createdAt = 9))
    }
    assertTrue(buildContext(project).last().content == "新的引导")
  }
}

/** 片段重写：选中位置要在原文里标出来，结果里不能混进标记、围栏或状态块 */
class RewriteTest {

  private val content = "The wake came back. Later the tide came back again."

  private fun project(): Project = createProject("p", 0).copy(
    premise = "侦探小说",
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("a1", "assistant", content, createdAt = 2),
    ),
  )

  @Test
  fun marksOnlyTheSelectedOccurrence() {
    val base = project()
    val start = content.lastIndexOf("came back")
    val end = start + "came back".length
    val turns = buildRewriteContext(base, base.messages[1], start, end, "更紧张")
    // 只有设定 + 原文这一轮，不带历史
    assertEquals(2, turns.size)
    val user = turns[1].content
    // 只在原文正文行里统计标记，标题行里提到标记不算
    val original = user.substringAfter("## 原文").substringAfter('\n').substringBefore("## 要重写的片段")
    assertEquals(1, Regex("⟦").findAll(original).count())
    assertEquals(1, Regex("⟧").findAll(original).count())
    // 标记落在第二次出现上，第一次保持原样
    assertTrue(user.contains("The wake came back."))
    assertTrue(user.contains("tide ⟦came back⟧ again"))
    assertTrue(user.contains("更紧张"))
    assertTrue(turns[0].content.contains("长度与原片段相当"))
  }

  @Test
  fun clampsOutOfRangeSelection() {
    val base = project()
    val turns = buildRewriteContext(base, base.messages[1], -5, content.length + 50, "更紧张")
    assertTrue(turns[1].content.contains("⟦$content⟧"))
  }

  @Test
  fun cleanRewriteStripsMarkersFencesAndState() {
    assertEquals("tighter", cleanRewrite("⟦tighter⟧"))
    assertEquals("tighter", cleanRewrite("```\ntighter\n```"))
    assertEquals("tighter", cleanRewrite("tighter\n<novel-state>{\"suggest\":[]}</novel-state>"))
  }
}

/** 流式事件解析：思考与正文要分开，Anthropic 的 thinking 也要认 */
class StreamParseTest {

  private class Collected {
    val text = StringBuilder()
    val reasoning = StringBuilder()
    var usage: Usage? = null
  }

  private fun openAi(vararg events: Pair<String, String>): Collected {
    val out = Collected()
    events.forEach { (name, data) ->
      readOpenAiEvent(
        SseEvent(name, data),
        onText = { out.text.append(it) },
        onUsage = { out.usage = it },
        onReasoning = { out.reasoning.append(it) },
      )
    }
    return out
  }

  private fun anthropic(vararg events: Pair<String, String>): Collected {
    val out = Collected()
    events.forEach { (name, data) ->
      readAnthropicEvent(
        SseEvent(name, data),
        onText = { out.text.append(it) },
        onUsage = { out.usage = it },
        onReasoning = { out.reasoning.append(it) },
      )
    }
    return out
  }

  @Test
  fun openAiSeparatesReasoningFromText() {
    val out = openAi(
      "message" to """{"choices":[{"delta":{"reasoning_content":"think"}}]}""",
      "message" to """{"choices":[{"delta":{"content":"say"}}]}""",
      "message" to """{"choices":[{"delta":{"content":" it"}}]}""",
    )
    assertEquals("think", out.reasoning.toString())
    assertEquals("say it", out.text.toString())
  }

  @Test
  fun openAiAcceptsReasoningAliasAndIgnoresDone() {
    val out = openAi(
      "message" to """{"choices":[{"delta":{"reasoning":"a"}}]}""",
      "message" to "[DONE]",
    )
    assertEquals("a", out.reasoning.toString())
    assertEquals("", out.text.toString())
  }

  @Test
  fun openAiTextOnlyStillWorks() {
    val out = openAi("message" to """{"choices":[{"delta":{"content":"hello"}}]}""")
    assertEquals("hello", out.text.toString())
    assertEquals("", out.reasoning.toString())
  }

  @Test
  fun anthropicReadsThinkingAndTextDeltas() {
    val out = anthropic(
      "content_block_delta" to """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"why"}}""",
      "content_block_delta" to """{"type":"content_block_delta","delta":{"type":"text_delta","text":"because"}}""",
      "message_delta" to """{"type":"message_delta","usage":{"output_tokens":7}}""",
    )
    assertEquals("why", out.reasoning.toString())
    assertEquals("because", out.text.toString())
    assertEquals(7, out.usage?.outputTokens)
  }

  @Test
  fun anthropicErrorEventThrows() {
    try {
      anthropic("error" to """{"type":"error","error":{"message":"boom"}}""")
      fail("应当抛出 LlmException")
    } catch (expected: LlmException) {
      assertEquals(LlmErrorKind.STREAM, expected.kind)
    }
  }

  @Test
  fun wholeResponseCarriesReasoningToo() {
    val payload = AppJson.parseToJsonElement(
      """{"choices":[{"message":{"content":"body","reasoning_content":"thought"}}]}"""
    )
    val events = readWholeResponse(payload)
    assertEquals("body", (events.filterIsInstance<StreamEvent.Text>().single()).delta)
    assertEquals("thought", (events.filterIsInstance<StreamEvent.Reasoning>().single()).delta)
  }
}

/** 自绘选择工具：点击选词与手柄对齐，边界落在完整码位上 */
class SelectionTest {

  @Test
  fun picksWholeEnglishWord() {
    val text = "The footprints did not turn around."
    assertEquals("footprints", text.substring(wordRangeAt(text, 6)))
    // 点在词中间、词尾都得到同一个词
    assertEquals(wordRangeAt(text, 6), wordRangeAt(text, 13))
    assertEquals("did", text.substring(wordRangeAt(text, 16)))
  }

  @Test
  fun picksSingleCjkCharacterAndPunctuation() {
    val text = "她推开门，走了。"
    assertEquals("推", text.substring(wordRangeAt(text, 1)))
    assertEquals("，", text.substring(wordRangeAt(text, 4)))
  }

  @Test
  fun tapOnSpaceTakesNextWord() {
    val text = "The footprints   did"
    assertEquals("did", text.substring(wordRangeAt(text, 15)))
    // 末尾的空白没有下一个词，取前面最近的一个
    assertEquals("did", text.substring(wordRangeAt(text, text.length - 1)))
  }

  @Test
  fun keepsEmojiAndSurrogatesIntact() {
    val text = "a🙂b"
    val range = wordRangeAt(text, 1)
    assertEquals(1, range.first)
    assertEquals(3, range.last + 1)
    assertEquals("🙂", text.substring(range))
    // 手柄落在代理对中间时退回完整码位的起点
    assertEquals(1, snapToBoundary(text, 2))
    assertEquals(3, snapToBoundary(text, 3))
  }

  @Test
  fun snapsToGraphemeBoundaries() {
    // 组合字符：e + 组合重音符是一个字素
    val combining = "ae\u0301b"
    assertEquals(1, snapToBoundary(combining, 2))
    assertEquals(3, snapToBoundary(combining, 3))
    // ZWJ 家庭表情整体不可拆
    val family = "x👨\u200D👩\u200D👧y"
    assertEquals(1, snapToBoundary(family, 2))
    assertEquals(1, snapToBoundary(family, 4))
    assertEquals(1, wordRangeAt(family, 3).first)
  }

  @Test
  fun selectsWholeGraphemeNotHalfCodePoint() {
    // 词被空格隔开，组合字符跟着它的基字符一起被选中
    val combining = "x e\u0301 y"
    assertEquals("e\u0301", combining.substring(wordRangeAt(combining, 2)))
    val family = "x👨\u200D👩\u200D👧y"
    assertEquals("👨\u200D👩\u200D👧", family.substring(wordRangeAt(family, 3)))
  }

  @Test
  fun handleClampsNeverSplitGraphemes() {
    val emoji = "a🙂b"
    // 起点落在表情中间：退回表情之前
    assertEquals(1, clampStart(emoji, 2, 3))
    // 终点落在表情中间且不大于起点：取起点之后的下一个边界，不会塌成空选区
    assertEquals(3, clampEnd(emoji, 2, 1))
    val combining = "ae\u0301b"
    assertEquals(3, clampEnd(combining, 2, 1))
    assertEquals(1, clampStart(combining, 2, 3))
    // 普通文本的夹取照常
    assertEquals(2, clampStart("abcd", 2, 4))
    assertEquals(3, clampEnd("abcd", 3, 1))
  }

  @Test
  fun clampsOutOfRangeOffsets() {
    val text = "abc"
    assertEquals("abc", text.substring(wordRangeAt(text, -5)))
    assertEquals("abc", text.substring(wordRangeAt(text, 99)))
    assertEquals(IntRange.EMPTY, wordRangeAt("", 0))
    assertEquals(0, snapToBoundary(text, -1))
    assertEquals(3, snapToBoundary(text, 10))
  }

  @Test
  fun handlesRepeatedPhrasesByPosition() {
    val text = "came back, then came back"
    val second = text.lastIndexOf("came back")
    // 选的是第二处而不是第一处
    val range = wordRangeAt(text, second + 2)
    assertEquals(second, range.first)
    assertEquals("came", text.substring(range))
  }
}

/** 正文页的行：日期分隔线不能重复，同一天被隔开也只插一次 */
class StoryRowsTest {

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("m1", "assistant", "a", createdAt = 1),
      StoryMessage("m2", "assistant", "b", createdAt = 2),
      StoryMessage("m3", "assistant", "c", createdAt = 3),
    ),
    dates = listOf(
      DateRecord("cal|1-1-1", "cal", 1, 1, 1, messageIds = listOf("m1", "m3")),
      DateRecord("cal|1-1-2", "cal", 1, 1, 2, messageIds = listOf("m2")),
    ),
  )

  @Test
  fun insertsEachDateBarOnce() {
    val rows = buildStoryRows(project())
    val bars = rows.filterIsInstance<StoryRow.DateBar>()
    assertEquals(listOf("cal|1-1-1", "cal|1-1-2"), bars.map { it.date.key })
    // 第一天的分隔线落在它的第一条正文之前
    val firstBarIndex = rows.indexOfFirst { it is StoryRow.DateBar }
    assertTrue(rows[firstBarIndex + 1] is StoryRow.Message)
  }

  @Test
  fun keysAreUnique() {
    val keys = buildStoryRows(project()).map { row ->
      when (row) {
        is StoryRow.DateBar -> "date:${row.date.key}#${row.uid}"
        is StoryRow.Message -> "message:${row.message.id}"
      }
    }
    assertEquals(keys.size, keys.toSet().size)
  }
}

/** 供交叉校验脚本读取的辅助：把解析结果打印成摘要 */class ExportSummaryTest {
  @Test
  fun printsSummary() {
    val project = BackupCodec.parse(WEB_EXPORT).first()
    println("export-summary id=${project.id} messages=${project.messages.size} dates=${project.dates.size}")
    assertEquals(2, project.messages.size)
  }
}

/**
 * 保存项目必须是原子的。
 * 旧写法「先删目标、再把临时文件改名过去」在两次保存交错时会把手里的项目文件整个删掉，
 * 这里用并发写入把这个缺陷钉住。
 */
class AtomicWriteTest {

  private fun tempDir(): File {
    val dir = File(System.getProperty("java.io.tmpdir"), "novel-atomic-${System.nanoTime()}")
    dir.mkdirs()
    return dir
  }

  @Test
  fun concurrentWritesNeverLoseTheFile() {
    val dir = tempDir()
    try {
      val target = File(dir, "p.json")
      val threads = 6
      val rounds = 25
      val expected = buildSet {
        add("{\"writer\":-1,\"round\":-1}")
        for (t in 0 until threads) {
          for (r in 0 until rounds) {
            add("{\"writer\":$t,\"round\":$r}")
          }
        }
      }
      writeAtomically(target, "{\"writer\":-1,\"round\":-1}")
      val start = java.util.concurrent.CountDownLatch(1)
      val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
      val workers = (0 until threads).map { t ->
        Thread {
          try {
            start.await()
            repeat(rounds) { r -> writeAtomically(target, "{\"writer\":$t,\"round\":$r}") }
          } catch (error: Throwable) {
            errors.add(error)
          }
        }
      }
      workers.forEach { it.start() }
      start.countDown()
      workers.forEach { it.join() }

      assertTrue("保存过程中不应抛错：$errors", errors.isEmpty())
      assertTrue("并发保存后项目文件必须还在", target.exists())
      val text = target.readText(Charsets.UTF_8)
      assertTrue("文件内容必须是某一次完整写入，而不是半截：$text", text in expected)
      assertEquals("不应残留临时文件", 0, dir.listFiles()!!.count { it.name.endsWith(".tmp") })
    } finally {
      dir.listFiles()?.forEach { it.delete() }
      dir.delete()
    }
  }

  @Test
  fun overwritesExistingFileAndCreatesParentDir() {
    val dir = tempDir()
    try {
      val target = File(dir, "nested/p.json")
      writeAtomically(target, "first")
      writeAtomically(target, "second")
      assertEquals("second", target.readText(Charsets.UTF_8))
    } finally {
      dir.listFiles()?.forEach { it.delete() }
      dir.delete()
    }
  }

  /** 覆盖失败时必须保留磁盘上原有的内容，绝不能「先删后改名」 */
  @Test
  fun keepsExistingTargetWhenReplaceFails() {
    val dir = tempDir()
    try {
      // 目标是一个非空目录：任何改名覆盖都会失败
      val target = File(dir, "p.json")
      target.mkdirs()
      val keeper = File(target, "keep.txt")
      keeper.writeText("still here", Charsets.UTF_8)
      var thrown: Throwable? = null
      try {
        writeAtomically(target, "should not land")
      } catch (error: Throwable) {
        thrown = error
      }
      assertNotNull("覆盖失败应当抛错，而不是静默丢数据", thrown)
      assertTrue("原来的目录必须还在", target.isDirectory)
      assertEquals("原来目录里的内容必须还在", "still here", keeper.readText(Charsets.UTF_8))
      assertEquals("不应残留临时文件", 0, dir.listFiles()!!.count { it.name.endsWith(".tmp") })
    } finally {
      File(dir, "p.json/keep.txt").delete()
      File(dir, "p.json").delete()
      dir.listFiles()?.forEach { it.delete() }
      dir.delete()
    }
  }
}

/** 按正文补全：只补空缺，不改写、不删除、不动下一段推荐 */
class BackfillTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    options = ProjectOptions(diary = true, body = true),
    suggestions = listOf("旧推荐"),
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
    body = BodyState(summary = "右手受伤", organs = listOf(Organ("o1", "右手", "擦伤"))),
    items = listOf(Item("i1", "旧道具", "完好", "旧说明", 1, 1)),
    diary = listOf(DiaryEntry("d1", "m1", null, "第一天", "今天下雨", 1)),
  )

  @Test
  fun onlyFillsGapsAndNeverOverwrites() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"body":{"summary":"全身完好","organs":[{"name":"右手","status":"骨折"},{"name":"左手","status":"完好"}]},
         "items":[{"name":"旧道具","status":"损坏","description":"新说明"},{"name":"新道具","status":"全新","description":"来历"}],
         "diary":[{"title":"第一天","content":"今天下雨"},{"title":"第二天","content":"放晴"}],
         "suggest":["不该生效"]}
        """.trimIndent(),
      ),
      now = 10,
    )
    // 已经写好内容的一律原样保留
    assertEquals("右手受伤", next.body.summary)
    assertEquals("擦伤", next.body.organs.first { it.name == "右手" }.status)
    assertEquals("完好", next.items.first { it.name == "旧道具" }.status)
    assertEquals("旧说明", next.items.first { it.name == "旧道具" }.description)
    // 缺的补上
    assertEquals("完好", next.body.organs.first { it.name == "左手" }.status)
    assertEquals("全新", next.items.first { it.name == "新道具" }.status)
    assertEquals(2, next.diary.size)
    assertEquals("第二天", next.diary.last().title)
    // 推荐属于最后一轮正文，补全不动它
    assertEquals(listOf("旧推荐"), next.suggestions)
    assertEquals(1, counts.organs)
    assertEquals(1, counts.items)
    assertEquals(1, counts.diary)
    assertEquals(3, counts.total)
  }

  @Test
  fun ignoresRemovalsAndSkipsDuplicateDiary() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"body":{"remove":["右手"]},"itemsRemove":["旧道具"],
         "diary":[{"title":"第一天","content":"今天下雨"}]}
        """.trimIndent(),
      ),
      now = 10,
    )
    assertEquals(1, next.body.organs.size)
    assertEquals(1, next.items.size)
    assertEquals(1, next.diary.size)
    assertEquals(0, counts.total)
  }

  @Test
  fun contextIsExtractionOnlyAndCarriesProse() {
    val turns = buildBackfillContext(project())
    assertEquals(2, turns.size)
    assertEquals("system", turns[0].role)
    assertTrue(turns[0].content.contains(STATE_OPEN))
    assertTrue(turns[0].content.contains("不要续写剧情"))
    // 正文放在同一条用户消息里，避免模型把它当成对话接着写
    assertEquals("user", turns[1].role)
    assertTrue(turns[1].content.contains("正文"))
    assertTrue(turns[1].content.contains("只输出状态块"))
  }

  @Test
  fun createsMissingCalendarAndDate() {
    val (next, counts) = applyBackfill(
      createProject("p", 0),
      state(
        """
        {"calendar":{"name":"雾港历","monthsPerYear":10,"daysPerMonth":20,"colors":[{"color":"#ff0000","meaning":"忌日"}]},
         "date":{"calendar":"雾港历","year":3,"month":2,"day":1,"note":"开篇"}}
        """.trimIndent(),
      ),
      now = 10,
    )
    assertEquals(1, next.calendars.size)
    assertEquals(10, next.calendars.first().monthsPerYear)
    assertEquals(1, next.dates.size)
    assertEquals("开篇", next.dates.first().note)
    assertEquals(1, counts.calendars)
    assertEquals(1, counts.dates)
  }
}

/** 自动重试只针对值得重试的失败 */
class RetryTest {

  @Test
  fun retriesTransientFailuresOnly() {
    assertTrue(LlmException(LlmErrorKind.NETWORK, "断网").isRetryable())
    assertTrue(LlmException(LlmErrorKind.STREAM, "流中断").isRetryable())
    assertTrue(LlmException(LlmErrorKind.PROTOCOL, "解析失败").isRetryable())
    assertTrue(LlmException(LlmErrorKind.HTTP, "服务繁忙", status = 429).isRetryable())
    assertTrue(LlmException(LlmErrorKind.HTTP, "网关错误", status = 502).isRetryable())
    assertTrue(LlmException(LlmErrorKind.HTTP, "未知", status = null).isRetryable())
    assertFalse(LlmException(LlmErrorKind.HTTP, "未授权", status = 401).isRetryable())
    assertFalse(LlmException(LlmErrorKind.HTTP, "参数错误", status = 400).isRetryable())
    assertFalse(LlmException(LlmErrorKind.CONTEXT, "超限").isRetryable())
  }

  @Test
  fun aContextErrorIsRecognizedAndTheLimitIsReadFromTheMessage() {
    // 服务端的原话：提示词有多长、上下文上限是多少，两个数字都在里面
    val message = "request exceeds the context window: prompt (70036 tokens) " +
      "leaves no room to answer in the context (65536); requests are never truncated"
    assertTrue(isContextError(message))
    // 取的是上下文上限，不是提示词长度
    assertEquals(65536, parseContextLimit(message))
    assertFalse(isContextError("服务繁忙，请稍后再试"))
  }

  @Test
  fun theContextLimitIsAlsoReadFromTheUsualWordings() {
    assertEquals(32768, parseContextLimit("maximum context length: 32768 tokens"))
    assertEquals(8192, parseContextLimit("上下文上限 8192 tokens"))
  }
}

/** 人物、关系、环境：状态块合并与补全的类型过滤、认领 */
class WorldDataTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    options = ProjectOptions(diary = true, body = true),
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
    body = BodyState(summary = "右手受伤", organs = listOf(Organ("o1", "右手", "擦伤"), Organ("o2", "左手", "完好"))),
  )

  @Test
  fun mergesCharactersRelationsAndEnvironments() {
    val first = applyState(
      project(),
      state(
        """
        {"characters":[{"name":"Ada","role":"主角","summary":"疲惫","organs":[{"name":"右手","status":"擦伤"}]}],
         "relations":[{"from":"Ada","to":"父亲","label":"父女","description":"疏远"}],
         "environments":[{"name":"阁楼","description":"临湾的阁楼","characters":["Ada"]}]}
        """.trimIndent(),
      ),
      messageId = "m1",
      now = 10,
    )
    assertEquals(1, first.characters.size)
    assertEquals("主角", first.characters.first().role)
    assertEquals(listOf("右手"), first.characters.first().organs.map { it.name })
    assertEquals(1, first.relations.size)
    assertEquals(1, first.environments.size)
    assertEquals(listOf("Ada"), first.environments.first().characters)

    // 同一对人物 + 同一个关系名只记一条；环境出场名单整组替换
    val second = applyState(
      first,
      state(
        """
        {"characters":[{"name":"ada","organs":[{"name":"左手","status":"发抖"}]}],
         "relations":[{"from":"Ada","to":"父亲","label":"父女","description":"更疏远"},
                      {"from":"Ada","to":"父亲","label":"债主"}],
         "environments":[{"name":"阁楼","characters":["Ada","父亲"]}],
         "charactersRemove":["不存在的人"]}
        """.trimIndent(),
      ),
      messageId = "m2",
      now = 20,
    )
    assertEquals(1, second.characters.size)
    assertEquals(listOf("右手", "左手"), second.characters.first().organs.map { it.name })
    assertEquals(2, second.relations.size)
    assertEquals("更疏远", second.relations.first { it.label == "父女" }.description)
    assertEquals(listOf("Ada", "父亲"), second.environments.first().characters)

    // 撤销还原要带上这三类数据
    assertEquals(second.characters, second.snapshotState().characters)
    assertEquals(second.relations, second.snapshotState().relations)
    assertEquals(second.environments, second.snapshotState().environments)
  }

  @Test
  fun removesRelationsAndEnvironments() {
    val base = applyState(
      project(),
      state(
        """
        {"relations":[{"from":"Ada","to":"B","label":"朋友"},{"from":"Ada","to":"C","label":"对手"}],
         "environments":[{"name":"阁楼"},{"name":"码头"}]}
        """.trimIndent(),
      ),
      messageId = "m1",
      now = 10,
    )
    val next = applyState(
      base,
      state("""{"relationsRemove":[{"from":"Ada","to":"B"}],"environmentsRemove":["码头"]}"""),
      messageId = "m2",
      now = 20,
    )
    assertEquals(listOf("对手"), next.relations.map { it.label })
    assertEquals(listOf("阁楼"), next.environments.map { it.name })
  }

  @Test
  fun backfillOnlyWritesSelectedTypes() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"characters":[{"name":"Ada","summary":"疲惫"}],
         "relations":[{"from":"Ada","to":"父亲","label":"父女"}],
         "environments":[{"name":"阁楼"}],
         "items":[{"name":"怀表","status":"停摆"}],
         "diary":[{"title":"第一天","content":"下雨"}],
         "body":{"summary":"全身完好"}}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.CHARACTER, BackfillType.RELATION),
    )
    // 选中的两类写进去了
    assertEquals(1, next.characters.size)
    assertEquals(1, next.relations.size)
    // 模型顺手多写的类别一律不落库
    assertTrue(next.environments.isEmpty())
    assertTrue(next.items.isEmpty())
    assertTrue(next.diary.isEmpty())
    assertEquals("右手受伤", next.body.summary)
    assertEquals(2, counts.total)
    assertEquals(1, counts.characters)
    assertEquals(1, counts.relations)
    assertEquals(0, counts.environments)
  }

  @Test
  fun backfillClaimsLegacyOrgansForACharacter() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"characters":[{"name":"Ada","role":"主角","claim":["右手"]}]}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.CHARACTER),
    )
    // 认领的器官搬到角色名下，没认领的留在「未归属」
    assertEquals(listOf("右手"), next.characters.first().organs.map { it.name })
    assertEquals("擦伤", next.characters.first().organs.first().status)
    assertEquals(listOf("左手"), next.body.organs.map { it.name })
    // 还有器官没被认领，总体状态留在原处
    assertEquals("右手受伤", next.body.summary)
    assertEquals(1, counts.claimed)
    assertEquals(1, counts.characters)
  }

  @Test
  fun claimingEveryOrganHandsOverTheLegacySummary() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"characters":[{"name":"Ada","claim":["右手","左手"]}]}"""),
      now = 10,
      types = setOf(BackfillType.CHARACTER),
    )
    assertTrue(next.body.organs.isEmpty())
    assertEquals("", next.body.summary)
    assertEquals("右手受伤", next.characters.first().summary)
  }

  @Test
  fun backfillNeverRemovesOrOverwritesWorldData() {
    val base = applyState(
      project(),
      state(
        """
        {"characters":[{"name":"Ada","summary":"疲惫"}],
         "relations":[{"from":"Ada","to":"B","label":"朋友","description":"旧说明"}],
         "environments":[{"name":"阁楼","description":"旧环境","characters":["Ada"]}]}
        """.trimIndent(),
      ),
      messageId = "m1",
      now = 10,
    )
    val (next, counts) = applyBackfill(
      base,
      state(
        """
        {"characters":[{"name":"Ada","summary":"精力充沛","role":"主角"}],
         "relations":[{"from":"Ada","to":"B","label":"朋友","description":"新说明"}],
         "environments":[{"name":"阁楼","description":"新环境","characters":["B"]}],
         "charactersRemove":["Ada"],"relationsRemove":[{"from":"Ada","to":"B"}],"environmentsRemove":["阁楼"]}
        """.trimIndent(),
      ),
      now = 20,
    )
    assertEquals("疲惫", next.characters.first().summary)
    assertEquals("主角", next.characters.first().role)
    assertEquals("旧说明", next.relations.first().description)
    assertEquals("旧环境", next.environments.first().description)
    // 出场名单只增不减
    assertEquals(listOf("Ada", "B"), next.environments.first().characters)
    assertEquals(0, counts.total)
  }

  @Test
  fun backfillContextOnlyDocumentsSelectedTypes() {
    val turns = buildBackfillContext(project(), setOf(BackfillType.CHARACTER, BackfillType.ENVIRONMENT))
    val system = turns.first().content
    assertTrue(system.contains("characters"))
    assertTrue(system.contains("environments"))
    assertTrue(system.contains("claim"))
    assertFalse(system.contains("- items："))
    assertFalse(system.contains("- diary："))
    assertFalse(system.contains("- calendar："))
  }
}

/** 拓扑图布局：同一份数据永远同一张图，节点不出界、互不重叠 */
class GraphLayoutTest {

  private val nodes = listOf("Ada", "父亲", "B", "C", "D")
  private val edges = listOf(
    GraphEdge("Ada", "父亲", "父女"),
    GraphEdge("Ada", "B", "朋友"),
    GraphEdge("B", "C", "对手"),
    GraphEdge("C", "D", "旧识"),
  )
  private val width = 1100f
  private val height = 1600f

  @Test
  fun layoutIsDeterministicAndInsideTheViewport() {
    val first = layoutGraph(nodes, edges, width, height)
    val second = layoutGraph(nodes, edges, width, height)
    assertEquals(first, second)
    assertEquals(nodes.toSet(), first.keys)
    first.values.forEach { position ->
      assertTrue(position.x in GRAPH_NODE_WIDTH / 2f..(width - GRAPH_NODE_WIDTH / 2f))
      assertTrue(position.y in GRAPH_NODE_HEIGHT / 2f..(height - GRAPH_NODE_HEIGHT / 2f))
    }
  }

  @Test
  fun nodesNeverOverlapEachOther() {
    assertEveryNodeApart(layoutGraph(nodes, edges, width, height), GRAPH_NODE_WIDTH, GRAPH_NODE_HEIGHT, GRAPH_NODE_GAP)
  }

  @Test
  fun ignoresEdgesToUnknownNodesAndKeepsSingletonsCentered() {
    val single = layoutGraph(listOf("Ada"), listOf(GraphEdge("Ada", "不存在")), width, height)
    assertEquals(1, single.size)
    assertEquals(width / 2f, single.getValue("Ada").x)
    val two = layoutGraph(listOf("Ada", "B"), listOf(GraphEdge("Ada", "B"), GraphEdge("Ada", "B")), width, height)
    assertEquals(2, two.size)
  }

  @Test
  fun deviceSizedLayoutKeepsEveryNodeApart() {
    // 真机抽屉里的实际尺寸：宽 1100px、节点按 3.2 的密度换算成像素
    val density = 3.2f
    val names = listOf(
      "Ada Quill", "Tobin Quill", "Ada 的父亲（港务记录员）", "Merridew",
      "Marguerite 的十一个具名船员", "第十二人（未具名）", "the man writing in the ledger",
    )
    val relations = listOf(
      GraphEdge("Tobin Quill", "Ada Quill", "兄妹"),
      GraphEdge("Ada 的父亲（港务记录员）", "Tobin Quill", "父与死去的儿子"),
      GraphEdge("the man writing in the ledger", "Ada Quill", "索要登记的存在"),
      GraphEdge("Merridew", "Ada Quill", "旧识，隔门相对"),
      GraphEdge("第十二人（未具名）", "Ada 的父亲（港务记录员）", "未入册的死者"),
    )
    val nodeWidth = GRAPH_NODE_WIDTH * density
    val nodeHeight = GRAPH_NODE_HEIGHT * density
    val gap = GRAPH_NODE_GAP * density
    val positions = layoutGraph(names, relations, 1100f, 2200f, nodeWidth, nodeHeight, gap)
    assertEveryNodeApart(positions, nodeWidth, nodeHeight, gap)
  }

  @Test
  fun denseEnvironmentGraphKeepsEveryNodeApart() {
    // 环境图：6 个环境 + 12 个出场角色，面板窄到只能排两列
    val density = 3.2f
    val environments = listOf("港务登记处", "Quill 家前厅", "Quill 家厨房", "Marguerite 的甲板", "码头仓库", "账房")
    val cast = (1..12).map { "角色 $it" }
    val names = environments + cast
    val edges = environments.flatMapIndexed { index, environment ->
      cast.filterIndexed { i, _ -> i % environments.size == index }.map { GraphEdge(environment, it) }
    }
    val nodeWidth = GRAPH_NODE_WIDTH * density
    val nodeHeight = GRAPH_NODE_HEIGHT * density
    val gap = GRAPH_NODE_GAP * density
    val positions = layoutGraph(names, edges, 1100f, 2200f, nodeWidth, nodeHeight, gap)
    assertEquals(names.size, positions.size)
    assertEveryNodeApart(positions, nodeWidth, nodeHeight, gap)
  }

  @Test
  fun environmentAndCharacterWithTheSameNameGetSeparateNodes() {
    // 环境与角色同名时靠 ID 前缀区分，否则两个节点会叠在同一个位置
    assertFalse(environmentNodeId("账房") == characterNodeId("账房"))
    // 角色名大小写不同也算同一个人
    assertEquals("ada", canonicalId(canonicalNames(listOf("ada", "Ada")), "ADA"))
    val ids = listOf(environmentNodeId("账房"), characterNodeId("账房"), characterNodeId("Ada"))
    val positions = layoutGraph(ids, listOf(GraphEdge(environmentNodeId("账房"), characterNodeId("账房"))), width, height)
    assertEquals(3, positions.size)
    assertEveryNodeApart(positions, GRAPH_NODE_WIDTH, GRAPH_NODE_HEIGHT, GRAPH_NODE_GAP)
  }

  /** 任意两个节点在横竖任一方向上都要隔开一个节点加间隙，绝不能互相压住 */
  private fun assertEveryNodeApart(
    positions: Map<String, androidx.compose.ui.geometry.Offset>,
    nodeWidth: Float,
    nodeHeight: Float,
    gap: Float,
  ) {
    val list = positions.values.toList()
    val needX = nodeWidth + gap
    val needY = nodeHeight + gap
    for (i in list.indices) {
      for (j in i + 1 until list.size) {
        val dx = kotlin.math.abs(list[i].x - list[j].x)
        val dy = kotlin.math.abs(list[i].y - list[j].y)
        assertTrue("节点 $i 与 $j 压住了：横向差 $dx（需 $needX），纵向差 $dy（需 $needY）", dx >= needX - 1f || dy >= needY - 1f)
      }
    }
  }
}

/** 快捷跳转按「当前轮」定位 */
class RoundRangesTest {

  private fun rows(): List<StoryRow> = buildStoryRows(
    createProject("p", 0).copy(
      messages = listOf(
        StoryMessage("u1", "user", "引导一", createdAt = 1),
        StoryMessage("a1", "assistant", "正文一", createdAt = 2),
        StoryMessage("u2", "user", "引导二", createdAt = 3),
        StoryMessage("a2", "assistant", "正文二", createdAt = 4),
      ),
      dates = listOf(DateRecord("cal|1-1-1", "cal", 1, 1, 1, messageIds = listOf("a1", "a2"))),
    ),
  )

  @Test
  fun eachRoundCoversItsGuideAndReply() {
    val rows = rows()
    val ranges = roundRanges(rows)
    assertEquals(2, ranges.size)
    // 第一轮从它的引导开始，日期分隔线落在这一轮里面
    assertEquals(0, ranges[0].first)
    assertEquals(rows.indexOfFirst { it is StoryRow.Message && it.message.id == "a1" }, ranges[0].last)
    assertEquals(ranges[0].last + 1, ranges[1].first)
    assertEquals(rows.lastIndex, ranges[1].last)
  }

  @Test
  fun noRoundsWhenThereIsNoGuide() {
    val rows = buildStoryRows(
      createProject("p", 0).copy(messages = listOf(StoryMessage("a1", "assistant", "正文", createdAt = 1))),
    )
    assertTrue(roundRanges(rows).isEmpty())
  }

  @Test
  fun aDateBarBelongsToTheRoundItPrecedesAndNeverToBoth() {
    // 第二条日期分隔线紧贴在第二条引导前面：它只属于第二轮
    val rows = buildStoryRows(
      createProject("p", 0).copy(
        messages = listOf(
          StoryMessage("u1", "user", "引导一", createdAt = 1),
          StoryMessage("a1", "assistant", "正文一", createdAt = 2),
          StoryMessage("u2", "user", "引导二", createdAt = 3),
          StoryMessage("a2", "assistant", "正文二", createdAt = 4),
        ),
        dates = listOf(
          DateRecord("cal|1-1-1", "cal", 1, 1, 1, messageIds = listOf("a1")),
          DateRecord("cal|1-1-2", "cal", 1, 1, 2, messageIds = listOf("u2")),
        ),
      ),
    )
    val ranges = roundRanges(rows)
    assertEquals(2, ranges.size)
    val secondBar = rows.indexOfFirst { row ->
      row is StoryRow.DateBar && row.date.key == "cal|1-1-2"
    }
    assertTrue(secondBar > 0)
    // 第一轮止于它的回复，日期分隔线归第二轮
    assertEquals(secondBar - 1, ranges[0].last)
    assertEquals(secondBar, ranges[1].first)
    // 区间两两不重叠
    for (i in 0 until ranges.size - 1) {
      assertTrue(ranges[i].last < ranges[i + 1].first)
    }
  }
}

/** 补全对话框里能勾的类型跟着模块开关走 */
class BackfillTypesTest {

  @Test
  fun bodyAndDiaryOnlyWhenModulesAreOn() {
    val all = backfillTypesOf(createProject("p", 0).copy(options = ProjectOptions(diary = true, body = true)))
    assertTrue(BackfillType.BODY in all)
    assertTrue(BackfillType.DIARY in all)
    val off = backfillTypesOf(createProject("p", 0))
    assertFalse(BackfillType.BODY in off)
    assertFalse(BackfillType.DIARY in off)
    // 人物、关系、环境不依赖任何模块
    assertTrue(BackfillType.CHARACTER in off)
    assertTrue(BackfillType.RELATION in off)
    assertTrue(BackfillType.ENVIRONMENT in off)
  }
}

/** 指定日历、限定日期范围、重填颜色含义表 */
class BackfillSpecTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  private fun withColors(): Project = project().copy(
    calendars = listOf(
      Calendar("c1", "雾港历", "旧说明", 10, 20, listOf(ColorMeaning("#ff0000", "旧的含义"), ColorMeaning("#00ff00", "另一条"))),
    ),
  )

  @Test
  fun specifiedCalendarUsesTheGivenShape() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"calendar":{"name":"潮汐历","description":"模型写的说明","monthsPerYear":12,"daysPerMonth":30,
         "colors":[{"color":"#0000ff","meaning":"涨潮"}]}}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历", "港口用的历法", 10, 36)),
    )
    assertEquals(1, next.calendars.size)
    val calendar = next.calendars.first()
    assertEquals("潮汐历", calendar.name)
    // 用户指定的设定压过模型给的
    assertEquals(10, calendar.monthsPerYear)
    assertEquals(36, calendar.daysPerMonth)
    assertEquals("港口用的历法", calendar.description)
    assertEquals(1, counts.calendars)
    assertEquals(1, counts.colors)
  }

  @Test
  fun modelCannotIntroduceAnotherCalendarWhenOneIsSpecified() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"calendar":{"name":"别的历","monthsPerYear":12,"daysPerMonth":30}}"""),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历")),
    )
    assertEquals(listOf("潮汐历"), next.calendars.map { it.name })
  }

  @Test
  fun refillColorsOverwritesTheSameColorAndKeepsTheRest() {
    val (next, counts) = applyBackfill(
      withColors(),
      state("""{"calendar":{"name":"雾港历","colors":[{"color":"#ff0000","meaning":"新的含义"}]}}"""),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(refillColors = true),
    )
    val colors = next.calendars.first().colors
    assertEquals("新的含义", colors.find { it.color == "#ff0000" }?.meaning)
    // 模型没提到的旧颜色原样留着
    assertEquals("另一条", colors.find { it.color == "#00ff00" }?.meaning)
    assertEquals(2, colors.size)
    assertEquals(1, counts.colors)
  }

  @Test
  fun withoutRefillTheOldMeaningIsKept() {
    val (next, counts) = applyBackfill(
      withColors(),
      state("""{"calendar":{"name":"雾港历","colors":[{"color":"#ff0000","meaning":"新的含义"}]}}"""),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
    )
    val colors = next.calendars.first().colors
    assertEquals("旧的含义", colors.find { it.color == "#ff0000" }?.meaning)
    assertEquals(0, counts.colors)
  }

  @Test
  fun datesOutsideTheRangeAreNotCreated() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"dates":[
          {"calendar":"潮汐历","year":41,"month":1,"day":1},
          {"calendar":"潮汐历","year":41,"month":3,"day":5},
          {"calendar":"潮汐历","year":41,"month":6,"day":9}]}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.DATE),
      spec = BackfillSpec(
        calendar = CalendarSpec("潮汐历", monthsPerYear = 12, daysPerMonth = 30),
        range = DateRange(DatePoint(41, 2, 1), DatePoint(41, 3, 30)),
      ),
    )
    assertEquals(listOf(41 to 3), next.dates.map { it.year to it.month })
    assertEquals(1, counts.dates)
  }

  @Test
  fun datesGoToTheSpecifiedCalendar() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"dates":[{"calendar":"模型乱写的历","year":41,"month":3,"day":5}]}"""),
      now = 10,
      types = setOf(BackfillType.CALENDAR, BackfillType.DATE),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历")),
    )
    assertEquals(1, next.calendars.size)
    assertEquals("潮汐历", next.calendars.first().name)
    assertEquals(next.calendars.first().id, next.dates.first().calendarId)
  }

  @Test
  fun promptTellsTheModelAboutTheCalendarRangeAndRefill() {
    val turns = buildBackfillContext(
      project(),
      setOf(BackfillType.CALENDAR, BackfillType.DATE),
      BackfillSpec(
        calendar = CalendarSpec("潮汐历", "港口用的历法", 10, 36),
        range = DateRange(DatePoint(41, 2, 1), DatePoint(41, 3, 30)),
        refillColors = true,
      ),
    )
    val system = turns.first().content
    assertTrue(system.contains("潮汐历"))
    assertTrue(system.contains("10 个月"))
    assertTrue(system.contains("36 天"))
    assertTrue(system.contains("41-2-1"))
    assertTrue(system.contains("41-3-30"))
    assertTrue(system.contains("颜色含义表"))
  }

  @Test
  fun dateRangeParsingAcceptsBothBounds() {
    assertNull(parseDateRange("", ""))
    assertNull(parseDateRange("乱写", "41-1-1"))
    val range = parseDateRange("41-3-1", "41-1-1")!!
    assertEquals(DatePoint(41, 1, 1), range.from)
    assertEquals(DatePoint(41, 3, 1), range.to)
  }

  @Test
  fun nothingHappensWhenTheCalendarTypeIsNotSelected() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"calendar":{"name":"潮汐历"}}"""),
      now = 10,
      types = setOf(BackfillType.DATE),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历", monthsPerYear = 10, daysPerMonth = 36)),
    )
    // 没勾日历类型，指定日历不生效，也不会凭空多出日历
    assertTrue(next.calendars.isEmpty())
  }

  @Test
  fun outOfRangeMonthsAreDroppedBeforeClamping() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"dates":[{"calendar":"潮汐历","year":41,"month":13,"day":1}]}"""),
      now = 10,
      types = setOf(BackfillType.DATE),
      spec = BackfillSpec(
        calendar = CalendarSpec("潮汐历", monthsPerYear = 10, daysPerMonth = 36),
        range = DateRange(DatePoint(41, 10, 1), DatePoint(41, 10, 30)),
      ),
    )
    // 13 月会被钳制到 10 月，但原始值在范围外，不能建出来
    assertTrue(next.dates.isEmpty())
  }

  @Test
  fun aDateDoesNotWipeAnExistingColourMeaning() {
    val base = withColors()
    val (next, _) = applyBackfill(
      base,
      state("""{"dates":[{"calendar":"雾港历","year":41,"month":3,"day":3,"color":"#ff0000"}]}"""),
      now = 10,
      types = setOf(BackfillType.DATE),
    )
    val colors = next.calendars.first().colors
    assertEquals("旧的含义", colors.find { it.color == "#ff0000" }?.meaning)
  }

  @Test
  fun promptAsksForGenerationWhenACalendarIsSpecified() {
    val turns = buildBackfillContext(
      project(),
      setOf(BackfillType.CALENDAR),
      BackfillSpec(calendar = CalendarSpec("潮汐历", monthsPerYear = 10, daysPerMonth = 36)),
    )
    val system = turns.first().content
    // 点名要日历时是「生成」，不是「从正文里提取」
    assertTrue(system.contains("按我的要求生成"))
    assertTrue(system.contains("按我的设定生成的日历"))
  }
}

/** 模型输出被截断时的兜底解析：保住已经写完整的那些条目 */
class TruncatedStateTest {

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun completeStateBlockIsParsedAsBefore() {
    val parsed = parseState("""{"calendar":{"name":"潮汐历"},"dates":[{"year":41,"month":1,"day":1}]}""")
    assertNotNull(parsed)
    assertEquals("潮汐历", (parsed!!["calendar"] as JsonObject)["name"].toString().trim('"'))
  }

  @Test
  fun truncatedArrayKeepsTheFinishedEntries() {
    // 模型写到一半被 max_tokens 截断：最后一条只写了一半
    val raw = """
      <novel-state>
      {
        "calendar": {"name": "HarborCal", "monthsPerYear": 10, "daysPerMonth": 36},
        "dates": [
          {"calendar": "HarborCal", "year": 41, "month": 1, "day": 1, "note": "第一天"},
          {"calendar": "HarborCal", "year": 41, "month": 1, "day": 3, "note": "第三天"},
          {"calendar": "HarborCal", "year": 41, "month": 1, "day": 9, "labe
    """.trimIndent()
    val parsed = parseState(raw)
    assertNotNull(parsed)
    val dates = (parsed!!["dates"] as JsonArray)
    // 只保住写完的两条，半截的那条不算
    assertEquals(2, dates.size)
    val calendar = parsed["calendar"] as JsonObject
    assertEquals("HarborCal", calendar["name"].toString().trim('"'))
  }

  @Test
  fun truncatedStateStillLandsInTheProject() {
    val raw = """
      {"calendar": {"name": "潮汐历", "monthsPerYear": 10, "daysPerMonth": 36},
       "dates": [
         {"calendar": "潮汐历", "year": 41, "month": 2, "day": 14, "note": "范围内"},
         {"calendar": "潮汐历", "year": 41, "month": 2, "day": 15, "not
    """.trimIndent()
    val (next, counts) = applyBackfill(
      project(),
      parseState(raw)!!,
      now = 10,
      types = setOf(BackfillType.CALENDAR, BackfillType.DATE),
      spec = BackfillSpec(
        calendar = CalendarSpec("潮汐历", monthsPerYear = 10, daysPerMonth = 36),
        range = DateRange(DatePoint(41, 1, 1), DatePoint(41, 6, 30)),
      ),
    )
    assertEquals(1, next.calendars.size)
    assertEquals(10, next.calendars.first().monthsPerYear)
    assertEquals(1, next.dates.size)
    assertEquals(14, next.dates.first().day)
    assertEquals(1, counts.dates)
  }

  @Test
  fun textWithoutJsonStillReturnsNull() {
    assertNull(parseState("模型只写了一段散文，没有状态块"))
    assertNull(parseState(""))
    assertNull(parseState(null))
  }

  @Test
  fun generatingPromptCapsTheDateCount() {
    val turns = buildBackfillContext(
      project(),
      setOf(BackfillType.CALENDAR, BackfillType.DATE),
      BackfillSpec(
        calendar = CalendarSpec("潮汐历", monthsPerYear = 10, daysPerMonth = 36),
        range = DateRange(DatePoint(41, 1, 1), DatePoint(41, 6, 30)),
      ),
    )
    val system = turns.first().content
    // 日期条数有上限，免得输出超出 max_tokens 被截断
    assertTrue(system.contains("日期最多 40 条"))
  }
}

/** 模型供应商：新增、覆盖、删除、切换，以及存进设置再读回来 */
class ProviderTest {

  private fun provider(id: String, name: String, url: String, model: String) =
    Provider(id = id, name = name, baseUrl = url, protocol = ApiProtocol.OPENAI, model = model)

  @Test
  fun upsertAddsThenReplacesInPlace() {
    val local = provider("p1", "本地", "http://localhost:8000/v1", "qwen")
    val list = upsertProvider(emptyList(), local)
    assertEquals(1, list.size)
    val updated = list.first().copy(model = "qwen2")
    val list2 = upsertProvider(list, updated)
    assertEquals(1, list2.size)
    assertEquals("qwen2", list2.first().model)
    assertEquals("本地", list2.first().name)
  }

  @Test
  fun removeAndActivePickTheRightOne() {
    val a = provider("p1", "本地", "http://localhost:8000/v1", "qwen")
    val b = provider("p2", "云端", "https://api.example.com", "chat")
    val list = listOf(a, b)
    assertEquals("本地", activeProvider(list, "p1")?.name)
    assertNull(activeProvider(list, "p3"))
    assertEquals(listOf(b), removeProvider(list, "p1"))
  }

  @Test
  fun providerListSurvivesTheJsonRoundTrip() {
    val list = listOf(
      provider("p1", "本地", "http://localhost:8000/v1", "qwen"),
      Provider(
        id = "p2",
        name = "云端",
        baseUrl = "https://api.example.com",
        protocol = ApiProtocol.ANTHROPIC,
        model = "claude",
      ),
    )
    val json = AppJson.encodeToString(list)
    val back = AppJson.decodeFromString<List<Provider>>(json)
    assertEquals(list, back)
    assertEquals(ApiProtocol.ANTHROPIC, back[1].protocol)
  }
}

/** 世界观：模型可以新增、改写与移除设定条目 */
class WorldviewTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun newEntryIsAdded() {
    val next = applyState(
      project(),
      state("""{"worldview":[{"name":"雾港","content":"常年下雨的港口城"}]}"""),
      "m2",
      10,
    )
    assertEquals(1, next.worldview.size)
    assertEquals("雾港", next.worldview.first().name)
    assertEquals("常年下雨的港口城", next.worldview.first().content)
  }

  @Test
  fun existingEntryIsRewrittenByName() {
    val base = project().copy(worldview = listOf(WorldviewEntry("w1", "雾港", "旧说明", 1)))
    val next = applyState(
      base,
      state("""{"worldview":[{"name":"雾港","content":"新说明"}]}"""),
      "m2",
      10,
    )
    assertEquals(1, next.worldview.size)
    assertEquals("新说明", next.worldview.first().content)
    assertEquals(10, next.worldview.first().updatedAt)
  }

  @Test
  fun entryWithoutContentKeepsTheOldOne() {
    val base = project().copy(worldview = listOf(WorldviewEntry("w1", "雾港", "旧说明", 1)))
    val next = applyState(base, state("""{"worldview":[{"name":"雾港"}]}"""), "m2", 10)
    assertEquals("旧说明", next.worldview.first().content)
  }

  @Test
  fun entryCanBeRemoved() {
    val base = project().copy(worldview = listOf(WorldviewEntry("w1", "雾港", "旧说明", 1)))
    val next = applyState(base, state("""{"worldviewRemove":["雾港"]}"""), "m2", 10)
    assertTrue(next.worldview.isEmpty())
  }

  @Test
  fun systemPromptMentionsTheWorldviewField() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("worldview"))
    assertTrue(prompt.contains("世界观"))
  }

  @Test
  fun backfillOnlyWritesWorldviewWhenThatTypeIsPicked() {
    val (next, counts) = applyBackfill(
      project(),
      state("""{"worldview":[{"name":"雾港","content":"说明"}]}"""),
      now = 10,
      types = setOf(BackfillType.WORLDVIEW),
    )
    assertEquals(1, next.worldview.size)
    assertEquals(1, counts.worldview)

    val (skipped, _) = applyBackfill(
      project(),
      state("""{"worldview":[{"name":"雾港","content":"说明"}]}"""),
      now = 10,
      types = setOf(BackfillType.DATE),
    )
    assertTrue(skipped.worldview.isEmpty())
  }

  @Test
  fun worldviewIsPartOfTheUndoSnapshot() {
    val project = project().copy(worldview = listOf(WorldviewEntry("w1", "雾港", "说明", 1)))
    assertEquals(1, project.snapshotState().worldview.size)
  }
}

/** 工具：查人物位置与状态、查各个日历的日期 */
class ToolTest {

  private fun project(): Project = createProject("p", 0).copy(
    characters = listOf(
      Character("c1", "Ada", "主角", "脸色苍白", listOf(Organ("o1", "右手", "擦伤"))),
    ),
    environments = listOf(Environment("e1", "电报房", "潮湿的房间", listOf("Ada"))),
    relations = listOf(Relation("r1", "Ada", "Tobin", "兄妹", "失散的弟弟")),
    calendars = listOf(
      Calendar("cal1", "雾港历", "港口用的历法", 10, 36, listOf(ColorMeaning("#8a2b2b", "血潮日"))),
    ),
    dates = listOf(
      DateRecord("cal1|41-2-14", "cal1", 41, 2, 14, "第十四天", "#8a2b2b", "刮风"),
      DateRecord("cal1|41-9-3", "cal1", 41, 9, 3, "第三天", null, ""),
    ),
  )

  @Test
  fun specsCoverCharacterAndCalendar() {
    val names = toolSpecs().map { it.name }
    assertTrue(names.contains("get_character_status"))
    assertTrue(names.contains("get_calendar_dates"))
    toolSpecs().forEach { spec ->
      assertTrue(spec.description.isNotBlank())
      assertEquals("object", spec.parameters["type"].toString().trim('"'))
    }
  }

  @Test
  fun characterStatusCarriesLocationStateAndRelations() {
    val result = executeTool(project(), ToolCall("c1", "get_character_status"))
    assertTrue(result.contains("电报房"))
    assertTrue(result.contains("脸色苍白"))
    assertTrue(result.contains("右手"))
    assertTrue(result.contains("兄妹"))
  }

  @Test
  fun characterStatusCanAskForOneCharacterOnly() {
    val other = project().copy(characters = listOf(Character("c2", "Tobin", "弟弟", "在船上", emptyList())))
    val result = executeTool(other, ToolCall("c1", "get_character_status"))
    assertTrue(result.contains("Tobin"))
    val named = executeTool(
      other,
      ToolCall("c1", "get_character_status", jsonOf("name" to "Tobin")),
    )
    assertTrue(named.contains("在船上"))
    // 查一个人时只给这个人；关系里提到的另一个人不算
    assertFalse(named.contains("主角"))
  }

  @Test
  fun calendarDatesListEveryCalendarAndHonourTheRange() {
    val all = executeTool(project(), ToolCall("c1", "get_calendar_dates"))
    assertTrue(all.contains("雾港历"))
    assertTrue(all.contains("第十四天"))
    assertTrue(all.contains("血潮日"))

    val ranged = executeTool(
      project(),
      ToolCall("c1", "get_calendar_dates", jsonOf("from" to "41-1-1", "to" to "41-6-30")),
    )
    assertTrue(ranged.contains("第十四天"))
    assertFalse(ranged.contains("第三天"))
  }

  @Test
  fun unknownToolReturnsAnError() {
    val result = executeTool(project(), ToolCall("c1", "nope"))
    assertTrue(result.contains("error"))
  }

  @Test
  fun worldInfoCoversWorldviewEnvironmentsAndItems() {
    val base = project().copy(
      worldview = listOf(WorldviewEntry("w1", "雾港", "终年下雨的港口", 1)),
      items = listOf(Item("i1", "怀表", "停摆", "来历不明", 1, 1)),
    )
    val all = executeTool(base, ToolCall("c1", "get_world_info"))
    assertTrue(all.contains("雾港"))
    assertTrue(all.contains("终年下雨的港口"))
    assertTrue(all.contains("电报房"))
    assertTrue(all.contains("怀表"))

    // 只查世界观时，环境与道具不跟着回来
    val onlyWorld = executeTool(base, ToolCall("c1", "get_world_info", jsonOf("category" to "worldview")))
    assertTrue(onlyWorld.contains("终年下雨的港口"))
    assertFalse(onlyWorld.contains("怀表"))

    // 关键词只留下命中的那一条
    val filtered = executeTool(base, ToolCall("c1", "get_world_info", jsonOf("keyword" to "怀表")))
    assertTrue(filtered.contains("怀表"))
    assertFalse(filtered.contains("终年下雨的港口"))
  }

  @Test
  fun storyRecordsCoverDiaryBodyAndSummaries() {
    val base = project().copy(
      diary = listOf(DiaryEntry("d1", "m1", "cal1|41-2-14", "第十四天", "潮水退了三块板", 1)),
      bodyRecords = listOf(
        BodyRecord("b1", "m1", "cal1|41-2-14", "右手发冷", listOf(Organ("o1", "右手", "擦伤")), 1),
      ),
      summaries = listOf(Summary("s1", "前情：电报房的夜班", "a0", 1)),
    )
    val all = executeTool(base, ToolCall("c1", "get_story_records"))
    assertTrue(all.contains("潮水退了三块板"))
    assertTrue(all.contains("右手发冷"))
    assertTrue(all.contains("前情：电报房的夜班"))
    // 日记与身体记录带着日期标签回来，模型才知道是哪一天
    assertTrue(all.contains("第十四天"))

    val onlyDiary = executeTool(base, ToolCall("c1", "get_story_records", jsonOf("kind" to "diary")))
    assertTrue(onlyDiary.contains("潮水退了三块板"))
    assertFalse(onlyDiary.contains("右手发冷"))

    val filtered = executeTool(base, ToolCall("c1", "get_story_records", jsonOf("keyword" to "前情")))
    assertTrue(filtered.contains("前情：电报房的夜班"))
    assertFalse(filtered.contains("潮水退了三块板"))
  }

  @Test
  fun theToolsAlsoReportTagsAndCalendarRules() {
    val tagged = project().copy(
      characters = listOf(Character("c1", "Ada", "主角", "脸色苍白", emptyList(), listOf("雾港历", "船长"))),
      calendars = listOf(
        Calendar("cal1", "雾港历", "港口用的历法", 10, 36, emptyList(), CalendarRule(kind = "cycle", everyDays = 7)),
      ),
    )
    assertTrue(executeTool(tagged, ToolCall("c1", "get_character_status")).contains("雾港历"))
    assertTrue(executeTool(tagged, ToolCall("c1", "get_calendar_dates")).contains("每 7 天一次"))
  }

  private fun jsonOf(vararg pairs: Pair<String, String>): JsonObject {
    val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
    pairs.forEach { (key, value) -> map[key] = kotlinx.serialization.json.JsonPrimitive(value) }
    return JsonObject(map)
  }
}

/** 工具调用：请求体怎么写、流式片段怎么拼 */
class ToolCallTest {

  private val config = LlmConfig(
    baseUrl = "http://localhost:8000/v1",
    protocol = ApiProtocol.OPENAI,
    apiKey = null,
    model = "qwen",
  )

  private val specs = toolSpecs()

  @Test
  fun openAiRequestCarriesToolsAndToolTurns() {
    val call = ToolCall("call_1", "get_character_status", JsonObject(emptyMap()))
    val body = openAiBody(
      config,
      listOf(
        ChatTurn("system", "系统提示"),
        ChatTurn("assistant", "", toolCalls = listOf(call)),
        ChatTurn("tool", "{\"characters\":[]}", toolCallId = "call_1"),
      ),
      StreamOptions(maxTokens = 1024),
      specs,
    )
    val tools = body["tools"] as JsonArray
    // 四个现场查询工具都要发给模型，名字与顺序固定
    assertEquals(4, tools.size)
    assertEquals(
      listOf("get_character_status", "get_calendar_dates", "get_world_info", "get_story_records"),
      tools.map { (((it as JsonObject)["function"] as JsonObject)["name"]).toString().trim('"') },
    )
    val messages = body["messages"] as JsonArray
    val assistant = messages[1] as JsonObject
    assertEquals("assistant", assistant["role"].toString().trim('"'))
    assertEquals(1, (assistant["tool_calls"] as JsonArray).size)
    val toolMessage = messages[2] as JsonObject
    assertEquals("tool", toolMessage["role"].toString().trim('"'))
    assertEquals("call_1", toolMessage["tool_call_id"].toString().trim('"'))
  }

  @Test
  fun anthropicRequestUsesToolUseAndToolResultBlocks() {
    val call = ToolCall("toolu_1", "get_calendar_dates", JsonObject(emptyMap()))
    val body = anthropicBody(
      config.copy(protocol = ApiProtocol.ANTHROPIC),
      listOf(
        ChatTurn("system", "系统提示"),
        ChatTurn("assistant", "", toolCalls = listOf(call)),
        ChatTurn("tool", "{\"calendars\":[]}", toolCallId = "toolu_1"),
      ),
      StreamOptions(maxTokens = 1024),
      specs,
    )
    val tools = body["tools"] as JsonArray
    assertEquals(4, tools.size)
    assertEquals(
      listOf("get_character_status", "get_calendar_dates", "get_world_info", "get_story_records"),
      tools.map { (it as JsonObject)["name"].toString().trim('"') },
    )
    val messages = body["messages"] as JsonArray
    val assistant = messages[0] as JsonObject
    val blocks = assistant["content"] as JsonArray
    assertEquals("tool_use", (blocks[0] as JsonObject)["type"].toString().trim('"'))
    val toolMessage = messages[1] as JsonObject
    assertEquals("user", toolMessage["role"].toString().trim('"'))
    val result = (toolMessage["content"] as JsonArray)[0] as JsonObject
    assertEquals("tool_result", result["type"].toString().trim('"'))
    assertEquals("toolu_1", result["tool_use_id"].toString().trim('"'))
  }

  @Test
  fun openAiStreamDeltasAreAssembledIntoOneCall() {
    val collector = ToolCallCollector()
    readOpenAiEvent(
      SseEvent(
        "message",
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"get_character_status","arguments":"{\"name\""}}]}}]}""",
      ),
      onText = {},
      onUsage = {},
      onReasoning = {},
      collector = collector,
    )
    readOpenAiEvent(
      SseEvent(
        "message",
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":":\"Ada\"}"}}]}}]}""",
      ),
      onText = {},
      onUsage = {},
      onReasoning = {},
      collector = collector,
    )
    val calls = collector.build()
    assertEquals(1, calls.size)
    assertEquals("get_character_status", calls.first().name)
    assertEquals("Ada", calls.first().arguments["name"].toString().trim('"'))
  }

  @Test
  fun anthropicToolUseBlocksAreAssembled() {
    val collector = ToolCallCollector()
    readAnthropicEvent(
      SseEvent(
        "content_block_start",
        """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"get_calendar_dates"}}""",
      ),
      onText = {},
      onUsage = {},
      onReasoning = {},
      collector = collector,
    )
    readAnthropicEvent(
      SseEvent(
        "content_block_delta",
        """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"calendar\":\"雾港历\"}"}}""",
      ),
      onText = {},
      onUsage = {},
      onReasoning = {},
      collector = collector,
    )
    val calls = collector.build()
    assertEquals(1, calls.size)
    assertEquals("get_calendar_dates", calls.first().name)
    assertEquals("雾港历", calls.first().arguments["calendar"].toString().trim('"'))
  }

  @Test
  fun wholeResponseAlsoCarriesToolCalls() {
    val payload = AppJson.parseToJsonElement(
      """{"choices":[{"message":{"content":"","tool_calls":[{"id":"call_1","type":"function","function":{"name":"get_character_status","arguments":"{\"name\":\"Ada\"}"}}]}}]}"""
    )
    val events = readWholeResponse(payload)
    val calls = events.filterIsInstance<StreamEvent.ToolCalls>().single().calls
    assertEquals("get_character_status", calls.first().name)
    assertEquals("Ada", calls.first().arguments["name"].toString().trim('"'))
  }
}

/** 项目自带的「输出优化系统提示词」 */
class OutputPromptTest {
  @Test
  fun systemPromptContainsTheProjectOutputPrompt() {
    val project = createProject("p", 0).copy(outputPrompt = "多用短句，不要解释。")
    val prompt = buildSystemPrompt(project)
    assertTrue(prompt.contains("输出优化要求"))
    assertTrue(prompt.contains("多用短句，不要解释。"))
  }

  @Test
  fun emptyOutputPromptAddsNothing() {
    val prompt = buildSystemPrompt(createProject("p", 0))
    assertFalse(prompt.contains("输出优化要求"))
  }
}

/** 多个日历各有用处：指定的那个不再吞掉模型另外报的历法 */
class MultiCalendarTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun theSpecifiedCalendarDoesNotSwallowTheOtherOnes() {
    val (next, counts) = applyBackfill(
      project(),
      state(
        """
        {"calendar":{"name":"潮汐历","monthsPerYear":12,"daysPerMonth":30},
         "calendars":[{"name":"盐潮历","description":"另一种计时","monthsPerYear":10,"daysPerMonth":36}]}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历", "港口用的历法", 12, 30)),
    )
    assertEquals(listOf("潮汐历", "盐潮历"), next.calendars.map { it.name })
    // 指定的日历形状照旧
    assertEquals(12, next.calendars.first().monthsPerYear)
    assertEquals(30, next.calendars.first().daysPerMonth)
    // 另外那个历法按模型给的来，各有各的用处
    val salt = next.calendars.first { it.name == "盐潮历" }
    assertEquals(10, salt.monthsPerYear)
    assertEquals(36, salt.daysPerMonth)
    assertEquals(2, counts.calendars)
  }

  @Test
  fun theSameNameInCalendarsStillRefersToTheSpecifiedOne() {
    val (next, _) = applyBackfill(
      project(),
      state("""{"calendars":[{"name":"潮汐历","description":"模型想改的说明"}]}"""),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(calendar = CalendarSpec("潮汐历", "港口用的历法", 12, 30)),
    )
    assertEquals(1, next.calendars.size)
    // 说明以用户填的为准
    assertEquals("港口用的历法", next.calendars.first().description)
  }

  @Test
  fun theStateBlockCanCreateSeveralCalendars() {
    val next = applyState(
      project(),
      state(
        """
        {"calendars":[{"name":"雾港历","monthsPerYear":10,"daysPerMonth":36},
                     {"name":"潮汐历","monthsPerYear":12,"daysPerMonth":30}]}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    assertEquals(listOf("雾港历", "潮汐历"), next.calendars.map { it.name })
    assertEquals(10, next.calendars.first().monthsPerYear)
  }

  @Test
  fun systemPromptTellsTheModelToUseSeveralCalendars() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("calendars"))
    assertTrue(prompt.contains("多个日历"))
    assertTrue(prompt.contains("不要造出功能重复的日历"))
  }
}

/** 日历的自动更新规则：模型只给计算方式，日期由应用算出来 */
class CalendarRuleTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun cycleRuleGeneratesTheDates() {
    val next = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"潮汐历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"cycle","everyDays":30,"startYear":41,"startMonth":1,"startDay":1,"label":"潮汐日"}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    val calendar = next.calendars.first()
    assertEquals("cycle", calendar.rule?.kind)
    assertEquals(30, calendar.rule?.everyDays)
    // 每 30 天一个，按这个日历自己的月长推：一个日历年里有 12 个
    assertEquals(12, next.dates.size)
    assertEquals(listOf(41 to 1, 41 to 2, 41 to 3), next.dates.take(3).map { it.year to it.month })
    assertTrue(next.dates.all { it.label == "潮汐日" })
  }

  @Test
  fun monthlyRulePicksTheSameDaysEveryMonth() {
    val next = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"潮汐历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"monthly","daysOfMonth":[1,15],"startYear":41,"startMonth":1,"startDay":1}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    assertEquals(24, next.dates.size)
    assertEquals(listOf(1, 15), next.dates.take(2).map { it.day })
    // 跨年时不会把同一天算两遍
    assertEquals(next.dates.size, next.dates.map { it.key }.distinct().size)
  }

  @Test
  fun aNullRuleCancelsTheAutomaticUpdate() {
    val base = project().copy(
      calendars = listOf(
        Calendar(
          "c1",
          "潮汐历",
          "",
          12,
          30,
          emptyList(),
          CalendarRule(kind = "cycle", everyDays = 7, startYear = 41),
        ),
      ),
    )
    val next = applyState(base, state("""{"calendar":{"name":"潮汐历","rule":null}}"""), "m2", 10)
    assertNull(next.calendars.first().rule)
    assertTrue(next.dates.isEmpty())
  }

  @Test
  fun theRuleOnlyFillsTheBlankFields() {
    val base = project().copy(
      calendars = listOf(
        Calendar(
          "c1",
          "潮汐历",
          "",
          12,
          30,
          listOf(ColorMeaning("#ff0000", "旧含义")),
          CalendarRule(kind = "cycle", everyDays = 30, startYear = 41, label = "潮汐日", color = "#00ff00"),
        ),
      ),
      dates = listOf(
        DateRecord("c1|41-1-1", "c1", 41, 1, 1, "第一天", "#ff0000", "手写的备注"),
      ),
    )
    val next = applyState(base, state("""{"calendar":{"name":"潮汐历"}}"""), "m2", 10)
    val first = next.dates.first { it.key == "c1|41-1-1" }
    // 模型写过的字段不动
    assertEquals("第一天", first.label)
    assertEquals("#ff0000", first.colorId)
    assertEquals("手写的备注", first.note)
    // 别的日子按规则补出来
    assertTrue(next.dates.any { it.label == "潮汐日" })
  }

  @Test
  fun ruleDatesStayInsideTheRequestedRange() {
    val (next, _) = applyBackfill(
      project(),
      state(
        """
        {"calendar":{"name":"潮汐历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"cycle","everyDays":10,"startYear":41,"startMonth":1,"startDay":1}}}
        """.trimIndent(),
      ),
      now = 10,
      types = setOf(BackfillType.CALENDAR),
      spec = BackfillSpec(range = DateRange(DatePoint(41, 1, 1), DatePoint(41, 3, 30))),
    )
    assertTrue(next.dates.isNotEmpty())
    assertTrue(next.dates.all { it.year == 41 && it.month in 1..3 })
  }

  @Test
  fun theSystemPromptExplainsTheRule() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("rule"))
    assertTrue(prompt.contains("自动更新"))
    assertTrue(prompt.contains("everyDays"))
  }

  @Test
  fun theRuleIsDescribedInOneLine() {
    val cycle = CalendarRule(kind = "cycle", everyDays = 7, startYear = 41, startMonth = 2, startDay = 3, label = "潮汐日")
    assertTrue(describeRule(cycle).contains("每 7 天一次"))
    assertTrue(describeRule(cycle).contains("潮汐日"))
    val monthly = CalendarRule(kind = "monthly", daysOfMonth = listOf(3, 15))
    assertTrue(describeRule(monthly).contains("3"))
    assertTrue(describeRule(monthly).contains("15"))
  }

  @Test
  fun ruleDatesCanBeCalculatedOnTheirOwn() {
    val calendar = Calendar("c1", "雾港历", "", 10, 36)
    val rule = CalendarRule(kind = "cycle", everyDays = 36, startYear = 41, startMonth = 1, startDay = 1)
    val dates = calendarRuleDates(calendar, rule, null)
    assertEquals(10, dates.size)
    assertEquals(41 to 1, dates.first().year to dates.first().month)
  }

  @Test
  fun probeTellsWhetherTheVirtualDateIsOneOfTheRuleDates() {
    val calendar = Calendar("c1", "雾港历", "", 12, 30)
    val rule = CalendarRule(kind = "cycle", everyDays = 7, startYear = 41, startMonth = 1, startDay = 1)
    // 41-1-1 起每 7 天：41-1-8、41-1-15……41-6-1 不在其中
    val miss = probeRule(calendar, rule, RuleDate(41, 6, 1))
    assertFalse(miss.hit)
    assertEquals(41 to 5 to 28, miss.previous?.year to miss.previous?.month to miss.previous?.day)
    assertEquals(41 to 6 to 5, miss.next?.year to miss.next?.month to miss.next?.day)
    // 41-1-8 正好是规则算出来的日子
    val hit = probeRule(calendar, rule, RuleDate(41, 1, 8))
    assertTrue(hit.hit)
    assertTrue(hit.dates.any { it.month == 1 && it.day == 8 })
  }

  @Test
  fun probeOfAMonthlyRuleLandsOnTheFixedDays() {
    val calendar = Calendar("c1", "雾港历", "", 12, 30)
    val rule = CalendarRule(kind = "monthly", daysOfMonth = listOf(1, 15), startYear = 41, startMonth = 1, startDay = 1)
    val hit = probeRule(calendar, rule, RuleDate(41, 6, 15))
    assertTrue(hit.hit)
    val miss = probeRule(calendar, rule, RuleDate(41, 6, 16))
    assertFalse(miss.hit)
  }

  @Test
  fun probeIsStoredWithItsResultAndDoesNotTouchTheDates() {
    val next = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"雾港历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"cycle","everyDays":7,"startYear":41,"startMonth":1,"startDay":1}},
         "calendarProbe":{"calendar":"雾港历","year":41,"month":6,"day":1}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    val probe = next.probes.single()
    assertEquals("雾港历", probe.calendarName)
    assertEquals(41, probe.year)
    assertEquals(6, probe.month)
    assertTrue(probe.result.contains("41年6月1日"))
    // 试算出来的日子不写进项目的日期表
    assertTrue(next.dates.none { it.month == 6 && it.day == 1 })
  }

  @Test
  fun aNullProbeConfirmsTheCheckAndKeepsTheReport() {
    val base = applyState(
      project(),
      state("""{"calendarProbe":{"calendar":"雾港历","year":41,"month":6,"day":1}}"""),
      "m2",
      10,
    )
    assertEquals(1, base.probes.size)
    val next = applyState(base, state("""{"calendarProbe":null}"""), "m3", 20)
    // 确认之后试算收工，但这份报告留着，界面上还看得见算得对不对
    assertEquals(1, next.probes.size)
    assertTrue(next.probes.first().confirmed)
    assertFalse(next.probes.first().result.isBlank())
  }

  @Test
  fun changingTheRuleReplacesTheDatesItGenerated() {
    val base = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"雾港历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"cycle","everyDays":7,"startYear":41,"startMonth":1,"startDay":1,"label":"潮汐日"}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    assertTrue(base.dates.isNotEmpty())
    assertTrue(base.dates.all { it.auto })
    // 规则一改，之前按旧规则算出来的日子作废
    val next = applyState(
      base,
      state(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":10,"startYear":41,"startMonth":1,"startDay":1,"label":"新潮汐日"}}}
        """.trimIndent(),
      ),
      "m3",
      20,
    )
    assertTrue(next.dates.none { it.label == "潮汐日" })
    assertTrue(next.dates.all { it.label == "新潮汐日" })
  }

  @Test
  fun aColourMeaningCannotBeAHexCode() {
    val next = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"雾港历","colors":[{"color":"#bfe0e8","meaning":"#bfe0e8"}]}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    // 色码只是颜色本身，不能拿来当说明
    assertEquals("", next.calendars.first().colors.first().meaning)
  }

  @Test
  fun aDateWithContentSurvivesARuleChange() {
    // 第一轮：模型给日历写了规则，应用按规则把日期算出来
    val withRule = applyState(
      project(),
      state(
        """
        {"calendar":{"name":"雾港历","monthsPerYear":12,"daysPerMonth":30,
          "rule":{"kind":"cycle","everyDays":7,"startYear":41,"startMonth":1,"startDay":1,"label":"潮汐日"}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    assertTrue(withRule.dates.isNotEmpty())
    // 第二轮：模型在规则算出来的某一天上写备注与底色
    val withNote = applyState(
      withRule,
      state(
        """
        {"date":{"calendar":"雾港历","year":41,"month":1,"day":1,"note":"这一天的备注","color":"#8a2b2b"}}
        """.trimIndent(),
      ),
      "m3",
      20,
    )
    val marked = withNote.dates.first { it.year == 41 && it.month == 1 && it.day == 1 }
    assertEquals("这一天的备注", marked.note)
    assertEquals("#8a2b2b", marked.colorId)
    // 第三轮：规则被改了一个字——那天带着备注，不能消失
    val next = applyState(
      withNote,
      state(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":7,"startYear":41,"startMonth":1,"startDay":1,"label":"潮汐日","description":"改了一点"}}}
        """.trimIndent(),
      ),
      "m4",
      30,
    )
    val kept = next.dates.firstOrNull { it.year == 41 && it.month == 1 && it.day == 1 }
    assertNotNull(kept)
    assertEquals("这一天的备注", kept?.note)
    assertEquals("#8a2b2b", kept?.colorId)
  }

  @Test
  fun legacyRuleDatesWithoutTheAutoFlagAreStillRecomputed() {
    // 老版本生成的规则日期没有 auto 标记：空着、标签又正好是规则给的那句，也算规则算出来的
    val legacy = project().copy(
      calendars = listOf(Calendar("c1", "雾港历", "", 12, 30)),
      dates = listOf(DateRecord("c1|41-1-1", "c1", 41, 1, 1, "潮汐日", null, "")),
    )
    val withRule = applyState(
      legacy,
      state(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":7,"startYear":41,"startMonth":1,"startDay":1,"label":"潮汐日"}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    assertTrue(withRule.dates.first { it.key == "c1|41-1-1" }.auto)
    // 规则一改，老日期按新规则重算
    val next = applyState(
      withRule,
      state(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":10,"startYear":41,"startMonth":1,"startDay":1,"label":"新潮汐日"}}}
        """.trimIndent(),
      ),
      "m3",
      20,
    )
    assertTrue(next.dates.none { it.label == "潮汐日" })
    // 41-1-1 新规则里仍然是潮汐日，但它按新规则重算了一遍，标签也跟着换
    assertEquals("新潮汐日", next.dates.first { it.key == "c1|41-1-1" }.label)
  }

  @Test
  fun aLegacyDateWithContentSurvivesARuleChange() {
    // 老项目：日历已经有规则，那天是规则算出来的，但存的时候没有 auto 标记，还写了备注
    val legacy = project().copy(
      calendars = listOf(
        Calendar(
          "c1", "雾港历", "", 12, 30,
          rule = CalendarRule("cycle", everyDays = 7, startYear = 41, startMonth = 1, startDay = 1, label = "潮汐日"),
        ),
      ),
      dates = listOf(
        DateRecord("c1|41-1-8", "c1", 41, 1, 8, "潮汐日", null, "这一天写了备注"),
        // 更早的规则算出来的、还空着的一天：规则一改就该作废
        DateRecord("c1|41-3-8", "c1", 41, 3, 8, "潮汐日", null, ""),
      ),
    )
    val next = applyState(
      legacy,
      state(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":10,"startYear":41,"startMonth":1,"startDay":1,"label":"新潮汐日"}}}
        """.trimIndent(),
      ),
      "m2",
      10,
    )
    val kept = next.dates.firstOrNull { it.key == "c1|41-1-8" }
    assertNotNull(kept)
    assertEquals("这一天写了备注", kept?.note)
    assertTrue(next.dates.none { it.key == "c1|41-3-8" })
  }

  @Test
  fun theProbeReportListsTheRuleDatesUpToTheVirtualDate() {
    val calendar = Calendar("c1", "Saltjohn Calendar", "", 12, 30)
    val rule = CalendarRule(kind = "cycle", everyDays = 14, startYear = 41, startMonth = 1, startDay = 1, label = "Tide Day")
    val probe = CalendarProbe(id = "p1", calendarName = "Saltjohn Calendar", year = 41, month = 5, day = 6)
    val report = describeProbe(probe, probeRule(calendar, rule, RuleDate(41, 5, 6)), describeRule(rule))
    // 虚拟日期之前最近的一个规则日子、之后最近的一个
    assertTrue(report.contains("41-4-23"))
    assertTrue(report.contains("41-5-7"))
  }

  @Test
  fun theSystemPromptExplainsTheProbe() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("calendarProbe"))
    assertTrue(prompt.contains("虚拟日期"))
  }
}

/** 角色标签：日历名写进 tags，就等于把日历绑到这个角色身上 */
class CharacterTagTest {

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun tagsAreStoredOnTheCharacter() {
    val next = applyState(
      project(),
      state("""{"characters":[{"name":"Ada","tags":["雾港历","船长"]}]}"""),
      "m2",
      10,
    )
    assertEquals(listOf("雾港历", "船长"), next.characters.first().tags)
  }

  @Test
  fun tagsReplaceTheWholeSet() {
    val base = project().copy(characters = listOf(Character("c1", "Ada", tags = listOf("旧标签"))))
    val next = applyState(base, state("""{"characters":[{"name":"Ada","tags":["新标签"]}]}"""), "m2", 10)
    assertEquals(listOf("新标签"), next.characters.first().tags)
  }

  @Test
  fun tagsRemoveDropsOnlyThatOne() {
    val base = project().copy(characters = listOf(Character("c1", "Ada", tags = listOf("雾港历", "船长"))))
    val next = applyState(base, state("""{"characters":[{"name":"Ada","tagsRemove":["船长"]}]}"""), "m2", 10)
    assertEquals(listOf("雾港历"), next.characters.first().tags)
  }

  @Test
  fun aCharacterWithoutTagsKeepsTheOldOnes() {
    val base = project().copy(characters = listOf(Character("c1", "Ada", tags = listOf("雾港历"))))
    val next = applyState(base, state("""{"characters":[{"name":"Ada","summary":"还在"}]}"""), "m2", 10)
    assertEquals(listOf("雾港历"), next.characters.first().tags)
  }

  @Test
  fun theSystemPromptExplainsTheTags() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("tags"))
    assertTrue(prompt.contains("绑到这个人身上"))
  }

  @Test
  fun aTagThatNamesACalendarIsBoundToIt() {
    val calendars = listOf(
      Calendar("c1", "Saltjohn Calendar", "", 12, 30),
      Calendar("c2", "HarborCal", "", 10, 36),
      Calendar("c3", "TideCal", "", 10, 36),
    )
    assertEquals("c1", boundCalendar("Saltjohn", calendars)?.id)
    assertEquals("c1", boundCalendar("saltjohn calendar", calendars)?.id)
    assertEquals("c2", boundCalendar("Harbor", calendars)?.id)
    // 只是普通词，不算命中
    assertNull(boundCalendar("Captain", calendars))
    assertNull(boundCalendar("", calendars))
  }
}

/**
 * 改项目名。
 *
 * 项目列表页里项目并没有打开，内存里没有它：改名必须直接读盘改完再写回去，
 * 以前走的是「改内存里那份」，于是改名被静默丢掉，界面上看着像没反应。
 */
class ProjectRenameTest {
  private fun tempDir(): File {
    val dir = File(System.getProperty("java.io.tmpdir"), "novel-rename-${System.nanoTime()}")
    dir.mkdirs()
    return dir
  }

  @Test
  fun renamingRewritesTheFileOnDisk() {
    val repository = ProjectRepository(tempDir())
    repository.save(createProject("p1", 100).copy(title = "旧名字"))
    val renamed = repository.rename("p1", "新名字")
    assertEquals("新名字", renamed?.title)
    // 重新读盘还是新名字
    assertEquals("新名字", repository.load("p1")?.title)
    assertEquals("新名字", repository.loadSummaries().first().title)
  }

  @Test
  fun renamingTrimsTheName() {
    val repository = ProjectRepository(tempDir())
    repository.save(createProject("p1", 100).copy(title = "旧名字"))
    assertEquals("新名字", repository.rename("p1", "  新名字  ")?.title)
  }

  @Test
  fun renamingKeepsTheRestOfTheProject() {
    val repository = ProjectRepository(tempDir())
    repository.save(
      createProject("p1", 100).copy(
        title = "旧名字",
        messages = listOf(StoryMessage("m1", "assistant", "正文")),
        premise = "设定",
      ),
    )
    val renamed = repository.rename("p1", "新名字")
    assertEquals(1, renamed?.messages?.size)
    assertEquals("正文", renamed?.messages?.first()?.content)
    assertEquals("设定", renamed?.premise)
  }

  @Test
  fun renamingAnUnknownProjectReturnsNull() {
    assertNull(ProjectRepository(tempDir()).rename("没有这个项目", "新名字"))
  }

  @Test
  fun anEmptyNameKeepsTheOldOne() {
    val repository = ProjectRepository(tempDir())
    repository.save(createProject("p1", 100).copy(title = "旧名字"))
    assertEquals("旧名字", repository.rename("p1", "   ")?.title)
    assertEquals("旧名字", repository.load("p1")?.title)
  }
}

/** 结构化输出不合规范时，让模型自己改到对为止 */
class StructuredRepairTest {

  private fun project(): Project = createProject("p", 0).copy(
    messages = listOf(
      StoryMessage("u1", "user", "写开篇", createdAt = 1),
      StoryMessage("m1", "assistant", "正文", createdAt = 2),
    ),
  )

  @Test
  fun aStateThatParsesButIsMalformedStillNeedsRepair() {
    // 光能解析不算合格：字段不合规范也要发回去让模型改
    assertFalse(stateBlockIsAcceptable(null))
    assertTrue(stateBlockIsAcceptable(parseState("""{"calendar":{"name":"潮汐历"}}""")))
    assertFalse(stateBlockIsAcceptable(parseState("""{"date":{"color":"红色"}}""")))
    assertTrue(describeStateProblem("""{"date":{"color":"红色"}}""").contains("底色"))
  }

  @Test
  fun theProblemIsDescribedForTheModel() {
    assertTrue(describeStateProblem(null).contains("没有输出状态块"))
    assertTrue(describeStateProblem("{\"calendar\": ").contains("不是合法的 JSON"))
  }

  @Test
  fun theRepairRequestCarriesTheProseTheBadOutputAndTheReason() {
    val turns = buildStateRepairContext("正文内容", "{\"calendar\":", "这段不是合法的 JSON。")
    val user = turns.last().content
    assertTrue(user.contains("正文内容"))
    assertTrue(user.contains("{\"calendar\":"))
    assertTrue(user.contains("这段不是合法的 JSON。"))
    assertTrue(turns.first().content.contains("只输出一个状态块"))
  }

  @Test
  fun theRepairRequestAlsoWorksWithoutProse() {
    val turns = buildStateRepairContext(null, "乱写", "不是 JSON")
    // 补全任务本来就没有正文
    assertFalse(turns.last().content.contains("本轮正文"))
  }

  @Test
  fun theProbeRequestAsksForAFixedRuleOrAConfirmation() {
    val probe = CalendarProbe(
      id = "p1",
      calendarName = "雾港历",
      monthsPerYear = 12,
      daysPerMonth = 30,
      year = 41,
      month = 6,
      day = 1,
      rule = CalendarRule(kind = "cycle", everyDays = 7),
      result = "试算结果",
    )
    val turns = buildProbeCheckContext(probe, "每 7 天一次")
    val user = turns.last().content
    assertTrue(user.contains("雾港历"))
    assertTrue(user.contains("每 7 天一次"))
    assertTrue(user.contains("试算结果"))
    assertTrue(user.contains("calendarProbe"))
  }

  @Test
  fun applyingOnlyTheCalendarFieldsLeavesTheRestAlone() {
    val base = project().copy(
      characters = listOf(Character("c1", "Ada", tags = listOf("旧标签"))),
      diary = listOf(DiaryEntry("d1", "m1", null, "日记", "内容", 1)),
    )
    val next = applyCalendarOnly(
      base,
      parseState(
        """
        {"calendar":{"name":"雾港历","rule":{"kind":"cycle","everyDays":7}},
         "characters":[{"name":"Bob","tags":["新标签"]}],
         "diary":[{"title":"新日记","content":"x"}]}
        """.trimIndent(),
      )!!,
      10,
    )
    assertEquals("雾港历", next.calendars.first().name)
    assertEquals(7, next.calendars.first().rule?.everyDays)
    // 人物与日记没被动过
    assertEquals(listOf("旧标签"), next.characters.first().tags)
    assertEquals(1, next.diary.size)
  }
}

/** token 用量统计与输出速度 */
class TokenStatsTest {

  @Test
  fun theProjectTokenCountAddsUpEveryRound() {
    val project = createProject("p", 0).copy(
      messages = listOf(
        StoryMessage("m1", "assistant", "正文", usage = Usage(inputTokens = 100, outputTokens = 50)),
        StoryMessage("m2", "assistant", "正文", usage = Usage(inputTokens = 200, outputTokens = 25)),
        StoryMessage("m3", "assistant", "正文"),
      ),
    )
    assertEquals(375, project.tokensUsed())
    assertEquals(375, project.toSummary().tokens)
  }

  @Test
  fun tokenCountsAndSpeedAreFormattedCompactly() {
    assertEquals("999", formatTokens(999))
    assertEquals("1.5k", formatTokens(1500))
    assertEquals("2.0M", formatTokens(2_000_000))
    assertEquals("—", formatSpeed(0))
    assertEquals("42 tok/s", formatSpeed(42))
  }
}

/** 底色缺含义：列出来、问模型要、只填颜色不碰别的 */
class ColorMeaningFillTest {

  private fun project(): Project = createProject("p", 0).copy(
    calendars = listOf(
      Calendar(
        "cal",
        "雾港历",
        "港口用的历法",
        12,
        30,
        listOf(ColorMeaning("#123456", ""), ColorMeaning("#abcdef", "早已写好的含义")),
        CalendarRule(kind = "cycle", everyDays = 7, startYear = 41, label = "潮汐日"),
      ),
    ),
    dates = listOf(
      DateRecord("cal|41-1-1", "cal", 41, 1, 1, "第一天", "#123456", "起了大雾", listOf("m1")),
    ),
    currentDateKey = "cal|41-1-1",
  )

  @Test
  fun onlyColorsWithoutMeaningAreListed() {
    val missing = missingColorMeanings(project())
    assertEquals(1, missing.size)
    assertEquals("#123456", missing.first().color)
    assertEquals("雾港历", missing.first().calendar.name)
    // 用到它的日期当作上下文给模型
    assertEquals(1, missing.first().usedBy.size)
    assertTrue(missing.first().usedBy.first().contains("第一天"))
    // 写好的含义不算缺
    assertTrue(missing.none { it.color == "#abcdef" })
  }

  @Test
  fun onlyEmptyMeaningsAreFilledAndNothingElseMoves() {
    val base = project()
    val next = applyColorMeanings(
      base,
      parseState(
        """
        {"calendar":{"name":"雾港历",
          "rule":{"kind":"monthly","month":3},
          "monthsPerYear":10,
          "colors":[{"color":"#123456","meaning":"大雾弥漫的一天"},
                    {"color":"#abcdef","meaning":"模型乱改的"},
                    {"color":"#ff00ff","meaning":"模型编出来的颜色"},
                    {"color":"#00ff00","meaning":"#00ff00"}]}}
        """.trimIndent(),
      )!!,
      10,
    )
    val colors = next.calendars.first().colors.associateBy { it.color }
    // 空着的被补上了
    assertEquals("大雾弥漫的一天", colors["#123456"]?.meaning)
    // 原来写好的没被动
    assertEquals("早已写好的含义", colors["#abcdef"]?.meaning)
    // 模型编出来的颜色不加
    assertNull(colors["#ff00ff"])
    // 拿色码当说明的，当它没写
    assertNull(colors["#00ff00"])
    // 规则、历法形状、日期都没被顺手动过
    assertEquals(7, next.calendars.first().rule?.everyDays)
    assertEquals(12, next.calendars.first().monthsPerYear)
    assertEquals(1, next.dates.size)
    assertEquals("起了大雾", next.dates.first().note)
  }

  @Test
  fun thePromptAsksForExactlyTheMissingColors() {
    val turns = buildColorMeaningContext(project(), missingColorMeanings(project()))
    val user = turns.last().content
    assertTrue(user.contains("#123456"))
    assertFalse(user.contains("#abcdef"))
    // 明确要求不能拿色码当说明
    assertTrue(user.contains("不要重复色码"))
  }

  @Test
  fun colorsAlreadyAskedAreNotAskedAgain() {
    val base = project()
    // 还没问过的：要问
    val pending = pendingColorMeanings(base, emptySet())
    assertEquals(1, pending.size)
    assertEquals("#123456", pending.first().color)
    // 问过一次、模型就是不肯写的：不再问，免得每轮白烧 token
    val asked = setOf(colorKey(pending.first()))
    assertTrue(pendingColorMeanings(base, asked).isEmpty())
    // 模型自己写上了之后，这个键就不再管用了
    val filled = applyColorMeanings(
      base,
      parseState("""{"calendar":{"name":"雾港历","colors":[{"color":"#123456","meaning":"大雾的一天"}]}}""")!!,
      10,
    )
    assertTrue(pendingColorMeanings(filled, emptySet()).isEmpty())
  }
}
