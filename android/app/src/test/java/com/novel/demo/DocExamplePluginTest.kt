package com.novel.demo

import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginGuard
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 插件制作文档里的示例插件（plugins/示例-疲劳.auralore-plugin.json）。
 *
 * 文档里写的每一句行为，这里都锁一条：
 * 脚本跑得通、宿主不拒绝、绑定的角色被改到、没绑定的角色一个字段都不动，
 * 以及文档里的脚本和插件文件里的脚本一字不差。
 *
 * 文档改了、示例文件没跟上（或反过来），这里就红。
 */
class DocExamplePluginTest {

  private companion object {
    const val CAL = "cal-1"
    const val DAY_ONE = "$CAL|2026-1-5"
    const val DAY_TWO = "$CAL|2026-1-6"
  }

  // ---------------- 公共小工具 ----------------

  private fun specOf(resource: String): PluginSpec {
    val text = javaClass.getResourceAsStream(resource)?.bufferedReader()?.use { it.readText() }
      ?: error("缺少测试资源 $resource")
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
      bindings = draft.bindings,
      panels = draft.panels,
    )
  }

  private fun character(
    id: String = "c1",
    name: String = "林岚",
    tags: List<String> = emptyList(),
    organs: List<Map<String, Any?>> = emptyList(),
  ): PluginEntry = linkedMapOf<String, Any?>(
    "id" to id,
    "name" to name,
    "role" to "主角",
    "summary" to "她今天很累",
    "organs" to organs,
    "tags" to tags,
  )

  private fun organ(id: String, name: String, status: String): Map<String, Any?> = linkedMapOf(
    "id" to id,
    "name" to name,
    "status" to status,
  )

  private fun organsOf(entry: PluginEntry): List<Map<*, *>> =
    (entry["organs"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()

  private fun organStatus(entry: PluginEntry, organId: String): String? =
    organsOf(entry).firstOrNull { it["id"] == organId }?.get("status")?.toString()

  /** 宿主给的绑定名单 */
  private fun bound(vararg entries: PluginEntry): List<Map<String, Any?>> =
    entries.map { entry ->
      mapOf(
        "id" to entry["id"].toString(),
        "name" to entry["name"].toString(),
        "tags" to (entry["tags"] as? List<*>).orEmpty(),
      )
    }

  private fun context(
    currentDateKey: String?,
    characters: List<PluginEntry>,
    bound: List<Map<String, Any?>> = emptyList(),
    storyText: String = "",
  ): Map<String, Any?> = mapOf(
    "currentDateKey" to currentDateKey,
    "calendars" to listOf(
      mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
    ),
    "panels" to mapOf(PluginPanels.CHARACTER to characters),
    "boundCharacters" to bound,
    "storyText" to storyText,
  )

  /** 跑一遍并让宿主核对；脚本跑不通就直接算失败 */
  private fun runOnce(
    spec: PluginSpec,
    entries: List<PluginEntry>,
    round: Int,
    ctx: Map<String, Any?>,
  ): PluginGuard.Verdict {
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return PluginGuard.enforce(spec, PluginPanels.CHARACTER, entries, outcome.entries)
  }

  /** 宿主层面的硬要求：没有条目被删、顶层 id 没变、没有被拒绝的越界改动 */
  private fun assertHostRules(before: List<PluginEntry>, verdict: PluginGuard.Verdict, spec: PluginSpec) {
    assertEquals("宿主不该拒绝示例插件的改动", 0, verdict.rejected)
    assertTrue("不该有删除", before.all { old -> verdict.entries.any { it["id"] == old["id"] } })
    assertTrue(
      "一轮改动不该超过插件自己声明的上限",
      verdict.accepted <= spec.constraints.maxChangesPerRound,
    )
  }

  // ---------------- 文档里写到的行为 ----------------

  @Test
  fun 示例插件_第一次运行就建出疲劳状态() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val entry = character(tags = listOf("疲劳"))
    val verdict = runOnce(spec, listOf(entry), 1, context(DAY_ONE, listOf(entry), bound = bound(entry)))
    assertHostRules(listOf(entry), verdict, spec)

    val updated = verdict.entries.first()
    assertEquals("8/100｜精神饱满｜日 $DAY_ONE", organStatus(updated, "fatigue-state"))
  }

  @Test
  fun 示例插件_没绑定的角色一个字段都不动() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val entry = character(tags = listOf("主角"))
    // 名单里有别人，名单外的人不许碰
    val other = character(id = "c2", name = "周野", tags = listOf("疲劳"))
    val verdict = runOnce(
      spec,
      listOf(entry),
      1,
      context(DAY_ONE, listOf(entry, other), bound = bound(other)),
    )
    assertEquals(0, verdict.accepted)
    assertEquals(entry, verdict.entries.first())
  }

  @Test
  fun 示例插件_没名单时按标签挑人() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val tagged = character(tags = listOf("疲劳"))
    val plain = character(id = "c2", name = "周野", tags = listOf("主角"))
    val verdict = runOnce(spec, listOf(tagged, plain), 1, context(DAY_ONE, listOf(tagged, plain)))
    assertHostRules(listOf(tagged, plain), verdict, spec)

    assertEquals("8/100｜精神饱满｜日 $DAY_ONE", organStatus(verdict.entries.first(), "fatigue-state"))
    assertEquals("没绑定的角色不该有器官", 0, organsOf(verdict.entries[1]).size)
  }

  @Test
  fun 示例插件_过一天涨八点() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val entry = character(tags = listOf("疲劳"))
    val first = runOnce(spec, listOf(entry), 1, context(DAY_ONE, listOf(entry), bound = bound(entry)))
    val second = runOnce(
      spec,
      first.entries,
      2,
      context(DAY_TWO, first.entries, bound = bound(entry)),
    )
    assertHostRules(first.entries, second, spec)

    val status = organStatus(second.entries.first(), "fatigue-state").orEmpty()
    assertTrue("过一天应该涨到 16：$status", status.startsWith("16/100"))
    assertTrue("记账日期要跟着当前日期走：$status", status.endsWith("日 $DAY_TWO"))
  }

  @Test
  fun 示例插件_正文写了睡觉会减三十() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val entry = character(tags = listOf("疲劳"))
    val first = runOnce(spec, listOf(entry), 1, context(DAY_ONE, listOf(entry), bound = bound(entry)))
    val second = runOnce(
      spec,
      first.entries,
      2,
      context(DAY_TWO, first.entries, bound = bound(entry), storyText = "她躺下睡了一觉。"),
    )
    assertHostRules(first.entries, second, spec)

    val status = organStatus(second.entries.first(), "fatigue-state").orEmpty()
    assertTrue("睡一觉应该把疲劳减掉：$status", status.startsWith("0/100"))
  }

  @Test
  fun 示例插件_正文没写睡觉就不减() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val entry = character(tags = listOf("疲劳"))
    val first = runOnce(spec, listOf(entry), 1, context(DAY_ONE, listOf(entry), bound = bound(entry)))
    val second = runOnce(
      spec,
      first.entries,
      2,
      context(DAY_TWO, first.entries, bound = bound(entry), storyText = "她照常赶路，风很大。"),
    )
    val status = organStatus(second.entries.first(), "fatigue-state").orEmpty()
    assertTrue("没睡觉不该减：$status", status.startsWith("16/100"))
  }

  @Test
  fun 文档里的脚本和插件文件一字不差() {
    val spec = specOf("/plugins/fatigue.auralore-plugin.json")
    val doc = docFile()
    val text = doc.readText()
    val start = text.indexOf("<!-- script:start -->")
    val end = text.indexOf("<!-- script:end -->")
    assertTrue("文档里要能找到示例脚本", start >= 0 && end > start)
    val block = text.substring(start, end)
    val fence = block.indexOf("```js\n")
    assertTrue("示例脚本要放在 js 代码块里", fence >= 0)
    val code = block.substring(fence + "```js\n".length).trimEnd()
    assertTrue("代码块要收尾", code.endsWith("```"))
    val fromDoc = code.dropLast(3).trimEnd()
    assertEquals("文档里的脚本和插件文件里的脚本必须一致", fromDoc, spec.script.trimEnd())
  }

  /** 从模块目录往上找 docs/插件制作.md */
  private fun docFile(): File {
    var dir: File? = File("").absoluteFile
    while (dir != null) {
      val candidate = File(dir, "docs/插件制作.md")
      if (candidate.isFile) {
        return candidate
      }
      dir = dir.parentFile
    }
    error("找不到 docs/插件制作.md")
  }
}
