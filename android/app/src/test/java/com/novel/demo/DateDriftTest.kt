package com.novel.demo

import com.novel.demo.data.Calendar
import com.novel.demo.data.DateRecord
import com.novel.demo.data.Project
import com.novel.demo.data.StoryMessage
import com.novel.demo.novel.buildRewriteContext
import com.novel.demo.novel.buildRewriteRepairContext
import com.novel.demo.novel.buildSystemPrompt
import com.novel.demo.novel.detectDateDrift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文自己把时间推开的识别，以及提示词与重写要求里的时间约束。
 *
 * 模型常常不打招呼就把剧情写进下一天，日历却还停在原来那天，
 * 正文和日历就对不上。应用要认出这种写法，并把那段拉回当前日期。
 */
class DateDriftTest {

  private fun project(content: String = "第二天清晨，港口的雾还没散。") = Project(
    id = "p",
    title = "测试",
    createdAt = 1,
    updatedAt = 1,
    messages = listOf(
      StoryMessage(id = "m1", role = "user", content = "接着写"),
      StoryMessage(id = "m2", role = "assistant", content = content),
    ),
    calendars = listOf(Calendar(id = "cal", name = "主历")),
    dates = listOf(
      DateRecord(
        key = "cal|1-1-1",
        calendarId = "cal",
        year = 1,
        month = 1,
        day = 1,
        label = "主历 1年1月1日",
      ),
    ),
    currentDateKey = "cal|1-1-1",
  )

  @Test
  fun `段首的第二天算漂移`() {
    val text = "第二天清晨，港口的雾还没散。\n他站在栏杆边。"
    val drift = detectDateDrift(text)
    assertNotNull(drift)
    assertEquals("第二天", drift!!.marker)
    assertEquals(1, drift.days)
    assertEquals(0, drift.start)
    assertEquals(text.length, drift.end)
  }

  @Test
  fun `句中的第二天不算漂移`() {
    assertNull(detectDateDrift("他们约好第二天再见，谁也没再提这件事。"))
  }

  @Test
  fun `引号里的第二天不算漂移`() {
    assertNull(detectDateDrift("他笑了笑，说：「第二天见。」然后把门关上。"))
  }

  @Test
  fun `引号后面接着跳天仍然算漂移`() {
    val drift = detectDateDrift("他说：「走吧。」\n第二天清晨，船来了。")
    assertNotNull(drift)
    assertEquals("第二天", drift!!.marker)
  }

  @Test
  fun `多处跳天取最早的那一处`() {
    val text = "第二天，海面很静。\n\n翌日，雾散了。"
    val drift = detectDateDrift(text)
    assertNotNull(drift)
    assertEquals("第二天", drift!!.marker)
    assertEquals(0, drift.start)
  }

  @Test
  fun `次日和翌日都算漂移`() {
    assertEquals("次日", detectDateDrift("次日清晨，港口起了雾。")?.marker)
    assertEquals("翌日", detectDateDrift("翌日，港口起了雾。")?.marker)
  }

  @Test
  fun `第三天算跳了两天`() {
    val drift = detectDateDrift("第三天，门外的船还没有回来。")
    assertNotNull(drift)
    assertEquals(2, drift!!.days)
  }

  @Test
  fun `没有时间词不算漂移`() {
    assertNull(detectDateDrift("雾还没散，他站在栏杆边，看着远处的灯。"))
  }

  @Test
  fun `漂移的起点是命中那一行的开头`() {
    val text = "雾还没散。\n第二天清晨，港口的门开了。"
    val drift = detectDateDrift(text)
    assertNotNull(drift)
    assertEquals(text.indexOf("第二天"), drift!!.start)
  }

  @Test
  fun `重写提示词里带上当前日期并强调时间`() {
    val proj = project()
    val message = proj.messages[1]
    val turns = buildRewriteContext(proj, message, 0, message.content.length, "把时间拉回今天")
    val prompt = turns.joinToString("\n") { it.content }
    assertTrue(prompt.contains("主历 1年1月1日"))
    assertTrue(prompt.contains("当前日期"))
    assertTrue(prompt.contains("不要写「第二天」「次日」"))
  }

  @Test
  fun `系统提示词要求正文停在当前日期`() {
    val prompt = buildSystemPrompt(project())
    assertTrue(prompt.contains("正文必须发生在当前日期上"))
    assertTrue(prompt.contains("dateAdvice"))
  }

  @Test
  fun `修格式的追问也带着时间要求`() {
    val turns = buildRewriteRepairContext(
      fragment = "第二天清晨，雾没有散。",
      bad = "",
      problem = "上一次返回的内容不是可直接替换的片段",
      repairNote = "片段里的时间必须和当前日期「主历 1年1月1日」对得上。",
    )
    val prompt = turns.joinToString("\n") { it.content }
    assertTrue(prompt.contains("主历 1年1月1日"))
    assertTrue(prompt.contains("对得上"))
  }
}
