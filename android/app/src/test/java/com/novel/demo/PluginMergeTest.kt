package com.novel.demo

import com.novel.demo.data.Calendar
import com.novel.demo.data.Character
import com.novel.demo.data.DateRecord
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.createProject
import com.novel.demo.plugin.PanelBridge
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.PluginCodec
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件跑的时候项目又被改过（模型刚写完一轮）：插件这一轮的改动要补到最新项目上，
 * 而且只能补插件自己动过的地方——别人刚写的东西不能被抹掉。
 */
class PluginMergeTest {

  private companion object {
    const val CAL = "cal-1"
    const val DAY_ONE = "$CAL|2026-1-5"
    const val DAY_TWO = "$CAL|2026-1-6"
  }

  private fun characterEntry(
    id: String = "c1",
    name: String = "林岚",
    summary: String = "旧状态",
    organs: List<Map<String, Any?>> = emptyList(),
    tags: List<String> = listOf("消化系统"),
  ): PluginEntry = linkedMapOf<String, Any?>(
    "id" to id,
    "name" to name,
    "role" to "主角",
    "summary" to summary,
    "organs" to organs,
    "tags" to tags,
  )

  private fun organ(id: String, name: String, status: String): Map<String, Any?> = linkedMapOf(
    "id" to id,
    "name" to name,
    "status" to status,
  )

  private fun dateEntry(key: String, note: String): PluginEntry {
    val day = if (key.endsWith("5")) 5 else 6
    return linkedMapOf<String, Any?>(
      "id" to key,
      "calendarId" to CAL,
      "year" to 2026,
      "month" to 1,
      "day" to day,
      "label" to "",
      "colorId" to null,
      "note" to note,
      "messageIds" to emptyList<String>(),
      "auto" to false,
    )
  }

  private fun project(
    characters: List<Character> = listOf(
      Character(
        id = "c1",
        name = "林岚",
        role = "主角",
        summary = "旧状态",
        organs = listOf(Organ("digest-thirst", "口渴", "60/100｜明显口渴")),
        tags = listOf("消化系统", "饮水"),
      ),
    ),
    dates: List<DateRecord> = listOf(
      DateRecord(key = DAY_ONE, calendarId = CAL, year = 2026, month = 1, day = 5, label = "1月5日", note = "旧备注"),
    ),
  ): Project = createProject("p", 0).copy(
    calendars = listOf(Calendar(id = CAL, name = "主历", monthsPerYear = 12, daysPerMonth = 30)),
    characters = characters,
    dates = dates,
    currentDateKey = DAY_ONE,
  )

  @Test
  fun 插件改过的器官会补到最新项目上() {
    val before = listOf(characterEntry(organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴"))))
    val after = listOf(characterEntry(organs = listOf(organ("digest-thirst", "口渴", "0/100｜正常"))))

    val merged = PanelBridge.mergeWrite(
      project(),
      PanelBridge.PanelWrite(PluginPanels.CHARACTER, before, after),
      now = 100,
    )
    assertEquals("0/100｜正常", merged.characters.first().organs.first().status)
  }

  @Test
  fun 模型同时写的器官不会被插件的旧数据抹掉() {
    // 插件跑的时候，模型给同一个人多写了一条器官（心跳）
    val latest = project(
      characters = listOf(
        Character(
          id = "c1",
          name = "林岚",
          role = "主角",
          summary = "旧状态",
          organs = listOf(
            Organ("digest-thirst", "口渴", "60/100｜明显口渴"),
            Organ("heart", "心跳", "很快"),
          ),
          tags = listOf("消化系统", "饮水"),
        ),
      ),
    )
    val before = listOf(characterEntry(organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴"))))
    val after = listOf(characterEntry(organs = listOf(organ("digest-thirst", "口渴", "0/100｜正常"))))

    val merged = PanelBridge.mergeWrite(
      latest,
      PanelBridge.PanelWrite(PluginPanels.CHARACTER, before, after),
      now = 100,
    )
    val organs = merged.characters.first().organs
    assertEquals("插件改过的口渴要跟上", "0/100｜正常", organs.first { it.id == "digest-thirst" }.status)
    assertTrue("模型同时写的器官要留着", organs.any { it.id == "heart" && it.status == "很快" })
  }

  @Test
  fun 模型同时改过的总体描述不会被抹掉() {
    val latest = project(
      characters = listOf(
        Character(
          id = "c1",
          name = "林岚",
          role = "主角",
          summary = "模型刚写的总体状态",
          organs = listOf(Organ("digest-thirst", "口渴", "60/100｜明显口渴")),
          tags = listOf("消化系统", "饮水"),
        ),
      ),
    )
    val before = listOf(characterEntry(summary = "旧状态"))
    val after = listOf(characterEntry(summary = "【消化】第3轮 饮水"))

    val merged = PanelBridge.mergeWrite(
      latest,
      PanelBridge.PanelWrite(PluginPanels.CHARACTER, before, after),
      now = 100,
    )
    assertEquals("别人同时改过的总体描述不抢", "模型刚写的总体状态", merged.characters.first().summary)
  }

  @Test
  fun 插件消费掉的标签会真的去掉() {
    val before = listOf(characterEntry(tags = listOf("消化系统", "饮水")))
    val after = listOf(characterEntry(tags = listOf("消化系统")))

    val merged = PanelBridge.mergeWrite(
      project(),
      PanelBridge.PanelWrite(PluginPanels.CHARACTER, before, after),
      now = 100,
    )
    assertEquals(listOf("消化系统"), merged.characters.first().tags)
    // 插件消费掉「饮水」：最新项目里的标签要去掉这一个
    val latest = project(
      characters = listOf(
        Character(
          id = "c1",
          name = "林岚",
          role = "主角",
          summary = "旧状态",
          organs = listOf(Organ("digest-thirst", "口渴", "60/100｜明显口渴")),
          tags = listOf("消化系统", "饮水", "学生"),
        ),
      ),
    )
    val merged2 = PanelBridge.mergeWrite(
      latest,
      PanelBridge.PanelWrite(PluginPanels.CHARACTER, before, after),
      now = 100,
    )
    assertTrue("插件消费掉的标签要去掉：${merged2.characters.first().tags}", !merged2.characters.first().tags.contains("饮水"))
    assertTrue("别的标签要留着", merged2.characters.first().tags.contains("学生"))
  }

  @Test
  fun 插件新建的日期会补进来() {
    val before = listOf(dateEntry(DAY_ONE, "旧备注"))
    val after = listOf(dateEntry(DAY_ONE, "【生理期】第1天"), dateEntry(DAY_TWO, "【生理期】第2天"))

    val merged = PanelBridge.mergeWrite(
      project(),
      PanelBridge.PanelWrite(PluginPanels.DATE, before, after),
      now = 100,
    )
    assertEquals(2, merged.dates.size)
    assertEquals("插件写的备注要跟上", "【生理期】第1天", merged.dates.first { it.key == DAY_ONE }.note)
    assertTrue("插件新建的日期要补上", merged.dates.any { it.key == DAY_TWO })
  }

  @Test
  fun 模型同时改过的日期备注不会被抹掉() {
    val latest = project(
      dates = listOf(
        DateRecord(key = DAY_ONE, calendarId = CAL, year = 2026, month = 1, day = 5, label = "1月5日", note = "模型写的备注"),
      ),
    )
    val before = listOf(dateEntry(DAY_ONE, "旧备注"))
    val after = listOf(dateEntry(DAY_ONE, "【生理期】第1天"))

    val merged = PanelBridge.mergeWrite(
      latest,
      PanelBridge.PanelWrite(PluginPanels.DATE, before, after),
      now = 100,
    )
    assertEquals("模型同时改过的备注不抢", "模型写的备注", merged.dates.first().note)
  }

  // ---------------- 数值推进的节奏 ----------------

  @Test
  fun 消化系统过一天只推进一次() {
    val spec = shippedSpec()
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "")),
    )
    // 第一轮：初始化
    val first = runOnce(spec, entry, 1, DAY_ONE)
    assertEquals("6/100｜正常｜日 $DAY_ONE", statusOf(first, "digest-thirst"))

    // 第二天：只推进一次
    val second = runOnce(spec, first, 2, DAY_TWO)
    val status = statusOf(second, "digest-thirst").orEmpty()
    assertTrue("过一天要往前走：$status", status.startsWith("18/100"))
    assertTrue("记录日期要更新：$status", status.endsWith("日 $DAY_TWO"))
  }

  @Test
  fun 消化系统同一天再来一轮只推进一次() {
    val spec = shippedSpec()
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "")),
    )
    val first = runOnce(spec, entry, 1, DAY_ONE)
    val second = runOnce(spec, first, 2, DAY_ONE)
    assertTrue(
      "同一天再跑一次只加一次：${statusOf(second, "digest-thirst")}",
      statusOf(second, "digest-thirst").orEmpty().startsWith("12/100"),
    )
  }

  // ---------------- 小工具 ----------------

  private fun shippedSpec(): PluginSpec {
    val text = javaClass.getResourceAsStream("/plugins/digest.auralore-plugin.json")?.bufferedReader()?.use { it.readText() }
      ?: throw AssumptionViolatedException("插件文件不随本仓发布，跳过：digest.auralore-plugin.json")
    val draft = PluginCodec.parseDraft(text) ?: error("插件文件解析失败")
    return PluginSpec(
      id = "digest",
      name = draft.name,
      language = draft.language,
      script = draft.script,
      targets = draft.targets,
      constraints = draft.constraints,
    )
  }

  private fun runOnce(spec: PluginSpec, entry: PluginEntry, round: Int, dateKey: String): PluginEntry {
    val ctx = mapOf<String, Any?>(
      "currentDateKey" to dateKey,
      "calendars" to listOf(
        mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
      ),
    )
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, listOf(entry), round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return outcome.entries.first()
  }

  private fun statusOf(entry: PluginEntry, id: String): String? =
    (entry["organs"] as? List<*>)
      ?.mapNotNull { it as? Map<*, *> }
      ?.firstOrNull { it["id"] == id }
      ?.get("status")
      ?.toString()
}
