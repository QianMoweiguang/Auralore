package com.novel.demo

import com.novel.demo.data.createProject
import com.novel.demo.novel.buildSystemPrompt
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginGuard
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.parsePluginStatus
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 随包交付的两个插件（生理期追踪、消化系统）在宿主自己的沙箱与约束核对里跑一遍。
 *
 * 这里不测脚本「自己觉得对不对」，而是测宿主看到的结果：
 * 脚本跑得通、宿主不拒绝、绑定的角色被改到、没绑定的角色一个字段都不动。
 */
class ShippedPluginTest {

  private companion object {
    const val CAL = "cal-1"
    const val DAY_ONE = "$CAL|2026-1-5"
    const val DAY_TWO = "$CAL|2026-1-6"
  }

  // ---------------- 公共小工具 ----------------

  private fun specOf(resource: String): PluginSpec {
    val text = javaClass.getResourceAsStream(resource)?.bufferedReader()?.use { it.readText() }
      ?: throw AssumptionViolatedException("插件文件不随本仓发布，跳过：$resource")
    val draft = PluginCodec.parseDraft(text) ?: error("插件文件解析失败：$resource")
    return PluginSpec(
      id = resource,
      name = draft.name,
      description = draft.description,
      language = draft.language,
      script = draft.script,
      targets = draft.targets,
      constraints = draft.constraints,
      hints = draft.hints,
    )
  }

  private fun character(
    id: String = "c1",
    name: String = "林岚",
    summary: String = "",
    tags: List<String> = emptyList(),
    organs: List<Map<String, Any?>> = emptyList(),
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

  private fun dateEntry(
    key: String,
    year: Int,
    month: Int,
    day: Int,
    note: String = "",
    auto: Boolean = false,
  ): PluginEntry = linkedMapOf<String, Any?>(
    "id" to key,
    "calendarId" to CAL,
    "year" to year,
    "month" to month,
    "day" to day,
    "label" to "",
    "colorId" to null,
    "note" to note,
    "messageIds" to emptyList<String>(),
    "auto" to auto,
  )

  private fun context(
    currentDateKey: String?,
    characters: List<PluginEntry>,
    dates: List<PluginEntry> = emptyList(),
  ): Map<String, Any?> = mapOf(
    "currentDateKey" to currentDateKey,
    "calendars" to listOf(
      mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
    ),
    "panels" to mapOf(
      PluginPanels.CHARACTER to characters,
      PluginPanels.DATE to dates,
    ),
  )

  /** 跑一遍并让宿主核对；脚本跑不通就直接算失败 */
  private fun runOnce(
    spec: PluginSpec,
    panel: String,
    entries: List<PluginEntry>,
    round: Int,
    ctx: Map<String, Any?>,
  ): PluginGuard.Verdict {
    val outcome = PluginEngine.run(spec, panel, entries, round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return PluginGuard.enforce(spec, panel, entries, outcome.entries)
  }

  /** 连着跑若干轮，每轮都把上一轮的结果喂回去 */
  private fun runRounds(
    spec: PluginSpec,
    entry: PluginEntry,
    rounds: Int,
    dateKey: String,
  ): PluginEntry {
    var entries = listOf(entry)
    for (round in 1..rounds) {
      val verdict = runOnce(spec, PluginPanels.CHARACTER, entries, round, context(dateKey, entries))
      entries = verdict.entries
    }
    return entries.first()
  }

  private fun organsOf(entry: PluginEntry): List<Map<*, *>> =
    (entry["organs"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()

  private fun organStatus(entry: PluginEntry, organId: String): String? =
    organsOf(entry).firstOrNull { it["id"] == organId }?.get("status")?.toString()

  private fun tagsOf(entry: PluginEntry): List<String> =
    (entry["tags"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()

  /** 宿主层面的硬要求：没有条目被删、顶层 id 没变、没有被拒绝的越界改动 */
  private fun assertHostRules(before: List<PluginEntry>, verdict: PluginGuard.Verdict, spec: PluginSpec) {
    assertEquals("宿主不该拒绝这两个插件的改动", 0, verdict.rejected)
    assertTrue("不该有删除", before.all { old -> verdict.entries.any { it["id"] == old["id"] } })
    assertTrue(
      "一轮改动不该超过插件自己声明的上限",
      verdict.accepted <= spec.constraints.maxChangesPerRound,
    )
  }

  // ---------------- 消化系统 ----------------

  @Test
  fun 消化系统_没绑定的角色一个字段都不动() {
    val spec = specOf("/plugins/digest.auralore-plugin.json")
    val entry = character(tags = listOf("主角"))
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    assertEquals(0, verdict.accepted)
    assertEquals(entry, verdict.entries.first())
  }

  @Test
  fun 消化系统_第一轮就建出四项状态() {
    val spec = specOf("/plugins/digest.auralore-plugin.json")
    val entry = character(tags = listOf("消化系统"))
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    assertHostRules(listOf(entry), verdict, spec)

    val updated = verdict.entries.first()
    val ids = organsOf(updated).map { it["id"] }
    assertTrue(ids.containsAll(listOf("digest-thirst", "digest-hunger", "digest-bladder", "digest-bowel")))
    assertEquals("6/100｜正常｜日 $DAY_ONE", organStatus(updated, "digest-thirst"))
    assertEquals("5/100｜正常", organStatus(updated, "digest-hunger"))
    assertEquals("9/100｜正常", organStatus(updated, "digest-bladder"))
    assertEquals("7/100｜正常", organStatus(updated, "digest-bowel"))
  }

  @Test
  fun 消化系统_尿急到顶会失禁并清零() {
    val spec = specOf("/plugins/digest.auralore-plugin.json")
    val entry = character(tags = listOf("消化系统"))
    val updated = runRounds(spec, entry, rounds = 12, dateKey = DAY_ONE)

    val summary = updated["summary"].toString()
    assertTrue("应当在第 12 轮失禁：$summary", summary.contains("【消化】尿急失禁（第 12 轮）"))
    assertTrue("失禁后尿急清零", organStatus(updated, "digest-bladder").orEmpty().startsWith("0/100"))
    // 还没到饿死渴死的程度
    assertFalse(tagsOf(updated).contains("已死亡"))
  }

  @Test
  fun 消化系统_口渴到顶会死亡且之后不再变化() {
    val spec = specOf("/plugins/digest.auralore-plugin.json")
    val entry = character(summary = "模型写的状态", tags = listOf("消化系统"))
    val dead = runRounds(spec, entry, rounds = 17, dateKey = DAY_ONE)

    assertTrue(tagsOf(dead).contains("已死亡"))
    assertTrue(dead["summary"].toString().contains("【死亡】因脱水死亡"))
    assertTrue("模型写的其它内容要留着", dead["summary"].toString().contains("模型写的状态"))
    assertTrue(organsOf(dead).all { it["status"] == "已死亡" })

    // 死后缓解标签也不管用，条目原样不动
    val after = runOnce(
      spec,
      PluginPanels.CHARACTER,
      listOf(dead),
      18,
      context(DAY_ONE, listOf(dead)),
    )
    assertEquals(0, after.accepted)
  }

  @Test
  fun 消化系统_饮水标签清零口渴并被消费掉() {
    val spec = specOf("/plugins/digest.auralore-plugin.json")
    val entry = character(
      tags = listOf("消化系统", "饮水", "主角"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 $DAY_ONE")),
    )
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 2, context(DAY_ONE, listOf(entry)))
    assertHostRules(listOf(entry), verdict, spec)

    val updated = verdict.entries.first()
    assertTrue(organStatus(updated, "digest-thirst").orEmpty().startsWith("0/100"))
    assertEquals(listOf("消化系统", "主角"), tagsOf(updated))
  }

  // ---------------- 生理期追踪 ----------------

  /** 从状态文本里取「键：值」中的一段；取不到就是 null */
  private fun fieldOf(status: String, key: String): String? =
    status.split('｜')
      .map { it.trim() }
      .firstOrNull { it.startsWith("$key：") }
      ?.substringAfter("$key：")
      ?.trim()

  /** 从状态文本里取「占总分泌物.某成分：a/b」 */
  private fun componentOf(status: String, name: String): Pair<Int, Int>? {
    val raw = fieldOf(status, "占总分泌物.$name") ?: return null
    val parts = raw.substringBefore(' ').split('/')
    val value = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
    val total = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return null
    return value to total
  }

  /** 状态里记的「周期第 N 天」 */
  private fun cycleDay(status: String): Int? =
    status.split('｜')
      .map { it.trim() }
      .firstOrNull { it.startsWith("周期第") }
      ?.removePrefix("周期第")
      ?.removeSuffix("天")
      ?.trim()
      ?.toIntOrNull()

  /** 状态里的总分泌物量 */
  private fun totalOf(status: String): Int? =
    fieldOf(status, "总分泌物")?.substringBefore(' ')?.substringBefore('/')?.trim()?.toIntOrNull()

  /** 测试日历（每月 30 天）里往回推 n 天的日期键 */
  private fun keyBefore(key: String, days: Int): String {
    val parts = key.substringAfter('|').split('-')
    val index = parts[0].toInt() * 12 * 30 + (parts[1].toInt() - 1) * 30 + (parts[2].toInt() - 1) - days
    if (index < 0) return key
    val perYear = 12 * 30
    val year = index / perYear
    val rest = index - year * perYear
    return "$CAL|$year-${rest / 30 + 1}-${rest % 30 + 1}"
  }

  /** 默认那套参数：周期 28 天、经期 5 天、黄体 14 天、系数全 1 */
  private val defaultCoefs = "黏液1 白带1 经血1 脱落0.2 总量1"

  /** 造一条带个体参数的状态 */
  private fun statusWith(
    day: Int,
    length: Int = 28,
    mens: Int = 5,
    luteal: Int = 14,
    coefs: String = defaultCoefs,
    seed: Int = 12345,
    recorded: String = DAY_ONE,
    lastPeriod: String = "$CAL|2026-1-1",
  ): String = "周期第${day}天｜阶段：卵泡期｜激素：雌激素↑ 孕激素↓ FSH↓ LH↑｜" +
    "上次月经：$lastPeriod｜记录于：$recorded｜周期长度：$length｜经期天数：$mens｜" +
    "黄体期天数：$luteal｜分泌系数：$coefs｜参数种子：$seed"

  @Test
  fun 生理期_绑定的角色第一次就记下周期状态() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(summary = "她今天很累", tags = listOf("生理期"))
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    assertHostRules(listOf(entry), verdict, spec)

    val updated = verdict.entries.first()
    val status = organStatus(updated, "cycle-state")
    assertNotNull("应当建出 cycle-state 器官", status)
    val text = status!!
    assertTrue(text.contains("激素："))
    assertTrue(updated["summary"].toString().contains("她今天很累"))

    // 绑定那一刻随机抽到的个体参数，都要落在现实范围里
    val length = fieldOf(text, "周期长度")?.toIntOrNull()
    val mens = fieldOf(text, "经期天数")?.toIntOrNull()
    val luteal = fieldOf(text, "黄体期天数")?.toIntOrNull()
    assertNotNull("要写周期长度：$text", length)
    assertNotNull("要写经期天数：$text", mens)
    assertNotNull("要写黄体期天数：$text", luteal)
    assertTrue("周期长度该在 21–35 天：$text", length!! in 21..35)
    assertTrue("经期该在 3–7 天：$text", mens!! in 3..7)
    // 黄体期抽出来是 13–15 天；只有周期特别短（21–22 天）时才会被压到
    // 「周期长度减 10」（保住排卵日在第 10 天往后）：21 天→11，22 天→12。
    when {
      length!! >= 23 -> assertTrue("黄体期该在 13–15 天：$text", luteal!! in 13..15)
      length == 22 -> assertEquals("22 天的周期黄体期该压到 12 天：$text", 12, luteal)
      else -> assertEquals("21 天的周期黄体期该压到 11 天：$text", 11, luteal)
    }
    assertEquals(
      "排卵日该按周期长度减黄体期算：$text",
      length!! - luteal!!,
      fieldOf(text, "排卵日")?.toIntOrNull(),
    )
    assertTrue("要留一个随机种子：$text", (fieldOf(text, "参数种子")?.toIntOrNull() ?: 0) > 0)
    assertTrue("要写分泌系数：$text", fieldOf(text, "分泌系数").orEmpty().contains("黏液"))

    // 起始日落在周期里；「上次月经」按它往回推，两边要对得上
    val day = cycleDay(text)
    assertNotNull("要写周期第几天：$text", day)
    assertTrue("起始日该落在 1–$length 天：$text", day!! in 1..length!!)
    assertEquals(
      "上次月经要和起始日对得上：$text",
      keyBefore(DAY_ONE, day - 1),
      fieldOf(text, "上次月经"),
    )
    assertTrue(updated["summary"].toString().contains("【生理期】第${day}天·"))

    // 分泌物：总量按阴道空间刻度写，各成分按占总量写
    assertEquals("100", fieldOf(text, "阴道空间"))
    val total = totalOf(text)
    assertNotNull("要写总分泌物：$text", total)
    assertTrue("总分泌物不能超过阴道空间：$text", total!! in 0..100)
    val names = listOf("经血", "脱落物", "黏液", "白带")
    val parts = names.map { componentOf(text, it) }
    parts.forEachIndexed { index, pair ->
      assertNotNull("要写${names[index]}：$text", pair)
      assertTrue("成分不能超过总量：$text", pair!!.first <= pair.second)
    }
    assertEquals("各成分加起来要等于总量：$text", total, parts.sumOf { it!!.first })
    assertEquals("分母要就是总量：$text", total, parts.first()!!.second)
  }

  @Test
  fun 生理期_同一天再跑不推进() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期"))
    val first = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val again = runOnce(
      spec,
      PluginPanels.CHARACTER,
      first.entries,
      2,
      context(DAY_ONE, first.entries),
    )
    assertEquals("同一天不该有改动", 0, again.accepted)
  }

  @Test
  fun 生理期_抽到的参数之后不会重抽() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期"))
    val first = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val status1 = organStatus(first.entries.first(), "cycle-state").orEmpty()
    val second = runOnce(spec, PluginPanels.CHARACTER, first.entries, 2, context(DAY_TWO, first.entries))
    val status2 = organStatus(second.entries.first(), "cycle-state").orEmpty()

    listOf("周期长度", "经期天数", "黄体期天数", "排卵日", "分泌系数", "参数种子").forEach { key ->
      assertEquals("$key 不该重抽", fieldOf(status1, key), fieldOf(status2, key))
    }

    // 但天数要往前走一天
    val day1 = cycleDay(status1)
    val length = fieldOf(status1, "周期长度")?.toIntOrNull()
    assertNotNull(status1)
    assertNotNull(status2)
    assertEquals(
      "第二天要走到下一天",
      if (day1 == length) 1 else day1!! + 1,
      cycleDay(status2),
    )
    assertEquals("记录于要跟着当前日期走", DAY_TWO, fieldOf(status2, "记录于"))
  }

  @Test
  fun 生理期_每个人的参数不一样() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val one = character(id = "c1", name = "林岚", tags = listOf("生理期"))
    val two = character(id = "c2", name = "苏晚", tags = listOf("生理期"))
    val entries = listOf(one, two)
    val verdict = runOnce(spec, PluginPanels.CHARACTER, entries, 1, context(DAY_ONE, entries))
    val s1 = organStatus(verdict.entries[0], "cycle-state").orEmpty()
    val s2 = organStatus(verdict.entries[1], "cycle-state").orEmpty()
    assertNotEquals("两个人的种子不该一样", fieldOf(s1, "参数种子"), fieldOf(s2, "参数种子"))
    assertNotEquals("两个人的分泌系数不该一样", fieldOf(s1, "分泌系数"), fieldOf(s2, "分泌系数"))
    assertNotEquals("两个人记下的周期状态不该一样", s1, s2)
  }

  @Test
  fun 生理期_同一种子永远抽出同一套参数() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    // 只留了种子、没留参数的状态：插件照种子把参数补出来，同一个种子永远补出同一套
    val entry = character(
      tags = listOf("生理期"),
      organs = listOf(organ("cycle-state", "生殖系统", "参数种子：12345")),
    )
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val status = organStatus(verdict.entries.first(), "cycle-state").orEmpty()
    assertEquals("28", fieldOf(status, "周期长度"))
    assertEquals("5", fieldOf(status, "经期天数"))
    assertEquals("13", fieldOf(status, "黄体期天数"))
    assertEquals("15", fieldOf(status, "排卵日"))
    assertEquals("黏液1.06 白带1.1 经血0.94 脱落0.2 总量1.01", fieldOf(status, "分泌系数"))
    // 起始日也由种子定：第 10 天，上次月经就在 9 天前
    assertEquals(10, cycleDay(status))
    assertEquals(keyBefore(DAY_ONE, 9), fieldOf(status, "上次月经"))
    assertEquals("36/100", fieldOf(status, "总分泌物")?.substringBefore(' '))
    assertEquals(21 to 36, componentOf(status, "黏液"))
  }

  @Test
  fun 生理期_标签写的周期长度算数() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期", "周期35"))
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val status = organStatus(verdict.entries.first(), "cycle-state").orEmpty()
    assertEquals("标签写的周期长度要算数", "35", fieldOf(status, "周期长度"))
    val luteal = fieldOf(status, "黄体期天数")?.toIntOrNull()
    assertNotNull(status)
    assertEquals("排卵日要跟着周期长度走", 35 - luteal!!, fieldOf(status, "排卵日")?.toIntOrNull())
  }

  @Test
  fun 生理期_第二天推进到下一天() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期"))
    val first = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val second = runOnce(
      spec,
      PluginPanels.CHARACTER,
      first.entries,
      2,
      context(DAY_TWO, first.entries),
    )
    assertHostRules(first.entries, second, spec)
    val status1 = organStatus(first.entries.first(), "cycle-state").orEmpty()
    val status = organStatus(second.entries.first(), "cycle-state").orEmpty()
    val length = fieldOf(status1, "周期长度")?.toIntOrNull()
    val day1 = cycleDay(status1)
    assertNotNull(status1)
    assertNotNull(status)
    assertEquals(
      "第二天要走到下一天",
      if (day1 == length) 1 else day1!! + 1,
      cycleDay(status),
    )
    assertTrue(status.contains("记录于：$DAY_TWO"))
  }

  @Test
  fun 生理期_排卵日按周期长度算不是固定第十四天() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(
      tags = listOf("生理期"),
      organs = listOf(
        organ(
          "cycle-state",
          "生殖系统",
          statusWith(day = 20, length = 35, recorded = "$CAL|2026-1-20"),
        ),
      ),
    )
    val verdict = runOnce(
      spec,
      PluginPanels.CHARACTER,
      listOf(entry),
      2,
      context("$CAL|2026-1-21", listOf(entry)),
    )
    val status = organStatus(verdict.entries.first(), "cycle-state").orEmpty()
    assertEquals("35 天周期的排卵日是第 21 天", "周期第21天", status.substringBefore('｜'))
    assertEquals("排卵日", fieldOf(status, "阶段"))
    assertEquals("21", fieldOf(status, "排卵日"))
    assertEquals("易孕期", fieldOf(status, "受孕窗口"))
  }

  @Test
  fun 生理期_易孕窗口跟着排卵日走() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")

    fun windowAt(day: Int): String {
      val entry = character(
        tags = listOf("生理期"),
        organs = listOf(
          organ(
            "cycle-state",
            "生殖系统",
            statusWith(day = day, recorded = "$CAL|2026-1-$day"),
          ),
        ),
      )
      val verdict = runOnce(
        spec,
        PluginPanels.CHARACTER,
        listOf(entry),
        day,
        context("$CAL|2026-1-$day", listOf(entry)),
      )
      return fieldOf(organStatus(verdict.entries.first(), "cycle-state").orEmpty(), "受孕窗口").orEmpty()
    }

    // 排卵在第 14 天：前 5 天进窗口，排卵后 1 天出窗口
    assertEquals("排卵前 5 天就该进易孕窗口", "易孕期", windowAt(9))
    assertEquals("排卵当天在窗口里", "易孕期", windowAt(14))
    assertEquals("排卵后 1 天还在窗口里", "易孕期", windowAt(15))
    assertEquals("窗口前一天还算相对低", "相对低", windowAt(8))
    assertEquals("窗口后一天回到相对低", "相对低", windowAt(16))
  }

  @Test
  fun 生理期_阶段按每个人的参数算() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")

    fun phaseAt(day: Int, mens: Int): String {
      val entry = character(
        tags = listOf("生理期"),
        organs = listOf(
          organ(
            "cycle-state",
            "生殖系统",
            statusWith(day = day, mens = mens, recorded = "$CAL|2026-1-$day"),
          ),
        ),
      )
      val verdict = runOnce(
        spec,
        PluginPanels.CHARACTER,
        listOf(entry),
        day,
        context("$CAL|2026-1-$day", listOf(entry)),
      )
      return fieldOf(organStatus(verdict.entries.first(), "cycle-state").orEmpty(), "阶段").orEmpty()
    }

    assertEquals("经期第 5 天还在经期", "月经期", phaseAt(5, mens = 5))
    assertEquals("经期第 6 天进入卵泡期", "卵泡期", phaseAt(6, mens = 5))
    assertEquals("经期只有 3 天的人第 4 天就在卵泡期", "卵泡期", phaseAt(4, mens = 3))
    assertEquals("经期只有 3 天的人第 3 天还在经期", "月经期", phaseAt(3, mens = 3))
  }

  @Test
  fun 生理期_默认那套参数算出来的数和以前一样() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")

    fun statusOn(day: Int): String {
      val entry = character(
        tags = listOf("生理期"),
        organs = listOf(
          organ(
            "cycle-state",
            "生殖系统",
            statusWith(day = day, recorded = "$CAL|2026-1-$day"),
          ),
        ),
      )
      val verdict = runOnce(
        spec,
        PluginPanels.CHARACTER,
        listOf(entry),
        day,
        context("$CAL|2026-1-$day", listOf(entry)),
      )
      return organStatus(verdict.entries.first(), "cycle-state").orEmpty()
    }

    // 经期第 1 天
    val first = statusOn(1)
    assertEquals("89/100", fieldOf(first, "总分泌物")?.substringBefore(' '))
    assertEquals(60 to 89, componentOf(first, "经血"))
    assertEquals(12 to 89, componentOf(first, "脱落物"))
    assertEquals(7 to 89, componentOf(first, "黏液"))
    assertEquals(10 to 89, componentOf(first, "白带"))

    // 卵泡期最后一天
    val follicular = statusOn(13)
    assertEquals("46/100", fieldOf(follicular, "总分泌物")?.substringBefore(' '))
    assertEquals(29 to 46, componentOf(follicular, "黏液"))

    // 排卵日黏液占大头
    val ovulation = statusOn(14)
    assertEquals("59/100", fieldOf(ovulation, "总分泌物")?.substringBefore(' '))
    assertEquals(45 to 59, componentOf(ovulation, "黏液"))
    assertEquals(0 to 59, componentOf(ovulation, "经血"))
    assertEquals(14 to 59, componentOf(ovulation, "白带"))
  }

  @Test
  fun 生理期_整个周期的分泌物都装得下且成分加起来等于总量() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(
      tags = listOf("生理期"),
      organs = listOf(organ("cycle-state", "生殖系统", statusWith(day = 1, recorded = "$CAL|2026-1-1"))),
    )
    var entries = listOf(entry)
    for (day in 1..28) {
      val dateKey = "$CAL|2026-1-$day"
      val verdict = runOnce(spec, PluginPanels.CHARACTER, entries, day, context(dateKey, entries))
      entries = verdict.entries
      val status = organStatus(entries.first(), "cycle-state").orEmpty()

      val total = fieldOf(status, "总分泌物")?.substringBefore(' ')?.substringBefore('/')?.trim()?.toIntOrNull()
      assertNotNull("第 $day 天要写出总分泌物：$status", total)
      assertTrue("第 $day 天的总分泌物不能超过阴道空间：$status", total!! in 0..100)

      val components = listOf("经血", "脱落物", "黏液", "白带").map { componentOf(status, it) }
      components.forEachIndexed { index, pair ->
        assertNotNull("第 $day 天的${listOf("经血", "脱落物", "黏液", "白带")[index]}要写出来：$status", pair)
        assertTrue("第 $day 天的成分不能超过总量：$status", pair!!.first <= pair.second)
      }
      val sum = components.sumOf { it!!.first }
      assertEquals("第 $day 天的各成分加起来要等于总量：$status", total, sum)
      assertEquals("第 $day 天成分的分母要就是总量：$status", total, components.first()!!.second)

      // 界面上显示的百分比也要加起来正好 100%
      val parsed = parsePluginStatus(status)
      assertEquals("第 $day 天的成分百分比加起来要正好 100%：$status", 100, parsed.components.sumOf { it.percent })
    }
  }

  @Test
  fun 生理期_随机抽到的参数下整个周期也装得下() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期"))
    var entries = listOf(entry)
    for (day in 1..40) {
      val dateKey = "$CAL|2026-1-$day"
      val verdict = runOnce(spec, PluginPanels.CHARACTER, entries, day, context(dateKey, entries))
      entries = verdict.entries
      val status = organStatus(entries.first(), "cycle-state").orEmpty()
      val total = totalOf(status)
      assertNotNull("第 $day 天要写出总分泌物：$status", total)
      assertTrue("第 $day 天的总分泌物不能超过阴道空间：$status", total!! in 0..100)
      val components = listOf("经血", "脱落物", "黏液", "白带").map { componentOf(status, it) }
      components.forEachIndexed { index, pair ->
        assertNotNull("第 $day 天的成分要写出来：$status", pair)
        assertTrue("第 $day 天的成分不能超过总量：$status", pair!!.first <= pair.second)
      }
      assertEquals("第 $day 天的各成分加起来要等于总量：$status", total, components.sumOf { it!!.first })
      // 阶段和天数要自洽：月经期不超过经期天数，排卵日只有一个
      val day1 = cycleDay(status)
      val phase = fieldOf(status, "阶段")
      val mens = fieldOf(status, "经期天数")?.toIntOrNull()
      val ovu = fieldOf(status, "排卵日")?.toIntOrNull()
      assertNotNull(status)
      assertNotNull(mens)
      assertNotNull(ovu)
      if (phase == "月经期") {
        assertTrue("第 $day 天在经期，天数不能超过经期天数：$status", day1!! <= mens!!)
      }
      if (phase == "排卵日") {
        assertEquals("排卵日就是那个日子：$status", ovu, day1)
      }
      assertTrue("经期天数不能超过周期长度：$status", mens!! < fieldOf(status, "周期长度")!!.toInt())
    }
  }

  @Test
  fun 生理期_旧格式的记录会在同一天被补成新格式() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(
      tags = listOf("生理期"),
      organs = listOf(
        organ(
          "cycle-state",
          "生殖系统",
          "周期第1天｜阶段：月经期｜激素：雌激素低 孕激素低 FSH↑ LH↓｜分泌物：血性分泌物｜安全期：否｜" +
            "上次月经：$DAY_ONE｜记录于：$DAY_ONE｜周期长度：28",
        ),
      ),
    )
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 2, context(DAY_ONE, listOf(entry)))
    val status = organStatus(verdict.entries.first(), "cycle-state").orEmpty()
    assertTrue("旧记录要补成新格式：$status", status.contains("阴道空间：100"))
    assertTrue(status.contains("总分泌物："))
    assertTrue(status.contains("占总分泌物.经血："))
    // 原来记着的天数和周期长度要留着，只把缺的参数补上
    assertEquals("原来记着的天数要留着", 1, cycleDay(status))
    assertEquals("原来记着的周期长度要留着", "28", fieldOf(status, "周期长度"))
    assertTrue("要补上随机种子：$status", (fieldOf(status, "参数种子")?.toIntOrNull() ?: 0) > 0)
    assertTrue("要补上经期天数：$status", (fieldOf(status, "经期天数")?.toIntOrNull() ?: 0) > 0)
    assertTrue("要补上黄体期天数：$status", (fieldOf(status, "黄体期天数")?.toIntOrNull() ?: 0) > 0)
    assertTrue("要补上分泌系数：$status", fieldOf(status, "分泌系数").orEmpty().contains("黏液"))
  }

  @Test
  fun 生理期_没绑定的角色不动() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("主角"))
    val verdict = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    assertEquals(0, verdict.accepted)
    assertEquals(entry, verdict.entries.first())
  }

  @Test
  fun 生理期_日程补出未来三十天且不丢当前日期() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val bound = character(
      tags = listOf("生理期"),
      organs = listOf(
        organ(
          "cycle-state",
          "生殖系统",
          statusWith(day = 1, recorded = DAY_ONE),
        ),
      ),
    )
    val today = dateEntry(DAY_ONE, 2026, 1, 5, note = "模型写的备注")
    val verdict = runOnce(
      spec,
      PluginPanels.DATE,
      listOf(today),
      1,
      context(DAY_ONE, listOf(bound), listOf(today)),
    )
    assertHostRules(listOf(today), verdict, spec)

    val entries = verdict.entries
    assertEquals("应当是今天起 30 天", 30, entries.size)
    assertEquals("id 不能重复", entries.size, entries.map { it["id"] }.distinct().size)
    assertTrue("id 不能为空", entries.all { it["id"]?.toString()?.isNotBlank() == true })
    assertTrue("当前日期必须还在", entries.any { it["id"] == DAY_ONE })

    val todayAfter = entries.first { it["id"] == DAY_ONE }
    assertTrue("别人的备注要留着", todayAfter["note"].toString().contains("模型写的备注"))
    assertTrue("今天也要写上阶段", todayAfter["note"].toString().contains("【生理期】第1天·月经期"))

    val created = entries.filter { it["id"] != DAY_ONE }
    assertEquals(29, created.size)
    created.forEach { entry ->
      assertEquals(
        "新建的日期条目字段要齐全",
        setOf("id", "calendarId", "year", "month", "day", "label", "colorId", "note", "messageIds", "auto"),
        entry.keys,
      )
      assertEquals(CAL, entry["calendarId"])
      assertTrue("新建的条目要带阶段", entry["note"].toString().contains("【生理期】"))
      assertEquals(true, entry["auto"])
      assertTrue((entry["messageIds"] as? List<*>)?.isEmpty() == true)
    }
    // 第 14 天落在 1 月 18 日：排卵日
    val ovulation = entries.first { it["id"] == "$CAL|2026-1-18" }
    assertTrue(ovulation["note"].toString().contains("排卵日"))
  }

  @Test
  fun 生理期_日程里的阶段和她当天的状态对得上() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val entry = character(tags = listOf("生理期"))
    // 先让角色面板抽好参数、写好状态
    val first = runOnce(spec, PluginPanels.CHARACTER, listOf(entry), 1, context(DAY_ONE, listOf(entry)))
    val updated = first.entries.first()
    val status = organStatus(updated, "cycle-state").orEmpty()
    val day = cycleDay(status)
    val phase = fieldOf(status, "阶段")
    assertNotNull(status)
    assertNotNull(day)

    // 再让日程面板写今天：阶段要和她状态里的一样
    val today = dateEntry(DAY_ONE, 2026, 1, 5)
    val verdict = runOnce(
      spec,
      PluginPanels.DATE,
      listOf(today),
      1,
      context(DAY_ONE, listOf(updated), listOf(today)),
    )
    val note = verdict.entries.first { it["id"] == DAY_ONE }["note"].toString()
    assertTrue("日程要照着她当天的状态写：$note", note.contains("第${day}天·$phase"))
  }

  @Test
  fun 生理期_日程再跑一遍也不会超出预算() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val bound = character(
      tags = listOf("生理期"),
      organs = listOf(organ("cycle-state", "生殖系统", statusWith(day = 1, recorded = DAY_ONE))),
    )
    val today = dateEntry(DAY_ONE, 2026, 1, 5)
    // 第一轮：把未来 30 天的日程写出来
    val first = runOnce(spec, PluginPanels.DATE, listOf(today), 1, context(DAY_ONE, listOf(bound)))
    val entries = first.entries
    assertEquals(30, entries.size)

    // 第二轮：30 条都在了，脚本要在指令预算内跑完
    val second = runOnce(spec, PluginPanels.DATE, entries, 2, context(DAY_ONE, listOf(bound), entries))
    assertEquals("日程还是 30 天", 30, second.entries.size)
    assertEquals(0, second.rejected)
  }

  @Test
  fun 生理期_大项目里跑日程也不会超出预算() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val bound = character(
      id = "c1",
      name = "林岚",
      tags = listOf("生理期"),
      organs = listOf(organ("cycle-state", "生殖系统", statusWith(day = 1, recorded = DAY_ONE))),
    )
    // 二十几个角色、四五十条日期：宿主把面板快照转成脚本对象也要算进指令预算
    val people = (1..23).map { character(id = "x$it", name = "路人$it", tags = listOf("主角")) }
    val dates = (1..45).map { index ->
      val month = ((index - 1) / 30) + 1
      val day = ((index - 1) % 30) + 1
      dateEntry("$CAL|2026-$month-$day", 2026, month, day, note = "【生理期】林岚·第${index}天·黄体期")
    }
    val entries = people + dates
    val verdict = runOnce(
      spec,
      PluginPanels.DATE,
      entries,
      1,
      context(DAY_ONE, listOf(bound) + people, entries),
    )
    assertEquals(0, verdict.rejected)
    assertEquals("一条都不能少", 68, verdict.entries.size)
  }

  @Test
  fun 生理期_没有绑定角色时日程不动() {
    val spec = specOf("/plugins/cycle.auralore-plugin.json")
    val unbound = character(tags = listOf("主角"))
    val today = dateEntry(DAY_ONE, 2026, 1, 5)
    val verdict = runOnce(
      spec,
      PluginPanels.DATE,
      listOf(today),
      1,
      context(DAY_ONE, listOf(unbound), listOf(today)),
    )
    assertEquals(0, verdict.accepted)
    assertEquals(1, verdict.entries.size)
  }

  @Test
  fun 两个插件都告诉模型该怎么配合() {
    val digest = specOf("/plugins/digest.auralore-plugin.json")
    val cycle = specOf("/plugins/cycle.auralore-plugin.json")
    // 缓解全靠模型在状态块里打标签，插件自己没法让模型去写
    assertTrue("消化系统要说出四个缓解标签", digest.hints.any { hint ->
      listOf("饮水", "进食", "排尿", "排便").all { hint.contains(it) }
    })
    assertTrue("消化系统要说明绑定方式", digest.hints.any { it.contains("消化系统") })
    assertTrue("生理期要说明绑定方式", cycle.hints.any { it.contains("生理期") })
    // 导出再读回来，提示不能丢
    listOf(digest, cycle).forEach { spec ->
      val again = PluginCodec.parseDraft(PluginCodec.toText(spec)) ?: error("导出后读不回来：${spec.name}")
      assertEquals(spec.hints, again.hints)
    }
  }
}

/** 插件的创作提示：只有用户打开的插件才会进系统提示词 */
class PluginHintPromptTest {

  private fun plugin(enabled: Boolean) = PluginSpec(
    id = "p1",
    name = "消化系统",
    targets = listOf(PluginPanels.CHARACTER),
    hints = listOf("角色喝了水，就给这个角色加上「饮水」标签"),
    enabled = enabled,
  )

  @Test
  fun enabledPluginHintsReachTheSystemPrompt() {
    val project = createProject("p", 0).copy(plugins = listOf(plugin(enabled = true)))
    val prompt = buildSystemPrompt(project)
    assertTrue(prompt.contains("已启用插件的创作提示"))
    assertTrue(prompt.contains("消化系统"))
    assertTrue(prompt.contains("饮水"))
    // 提示是插件自己写的，不是宿主的要求，注入时要说明
    assertTrue(prompt.contains("不是宿主的要求"))
  }

  @Test
  fun disabledPluginSaysNothing() {
    val project = createProject("p", 0).copy(plugins = listOf(plugin(enabled = false)))
    val prompt = buildSystemPrompt(project)
    assertFalse(prompt.contains("已启用插件的创作提示"))
    assertFalse(prompt.contains("饮水"))
  }

  @Test
  fun hintsAreCappedWhenImported() {
    val many = (1..20).joinToString(",") { "\"提示$it\"" }
    val long = "长".repeat(500)
    val draft = PluginCodec.parseDraft(
      """{"name":"测试","script":"function transform(input){return input.entries;}","hints":[$many,"$long"]}""",
    )
    assertNotNull(draft)
    assertEquals(8, draft!!.hints.size)
    assertTrue(draft.hints.all { it.length <= 200 })
  }
}
