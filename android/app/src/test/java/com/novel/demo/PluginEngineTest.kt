package com.novel.demo

import com.novel.demo.data.BodyState
import com.novel.demo.data.Character
import com.novel.demo.data.DateRecord
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.Relation
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.createProject
import com.novel.demo.data.dateKey
import com.novel.demo.plugin.PanelBridge
import com.novel.demo.plugin.PluginConstraints
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginGuard
import com.novel.demo.plugin.PluginLanguage
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 造一个插件：语言、脚本、面板范围与约束都是给定的 */
private fun plugin(
  name: String = "测试插件",
  language: String = PluginLanguage.JS,
  script: String = "",
  targets: List<String> = listOf(PluginPanels.CHARACTER),
  constraints: PluginConstraints = PluginConstraints(),
): PluginSpec = PluginSpec(
  id = "p1",
  name = name,
  language = language,
  script = script,
  targets = targets,
  constraints = constraints,
)

/** 造一条人物条目 */
private fun characterEntry(
  id: String = "c1",
  name: String = "林岚",
  role: String = "主角",
  summary: String = "疲惫",
): PluginEntry = linkedMapOf<String, Any?>(
  "id" to id,
  "name" to name,
  "role" to role,
  "summary" to summary,
  "organs" to listOf(
    linkedMapOf<String, Any?>("id" to "o1", "name" to "心脏", "status" to "过快"),
  ),
  "tags" to listOf("主角"),
)

private fun characterEntries(): List<PluginEntry> = listOf(characterEntry())

/** 造一条日期条目：id 默认就是「日历id|年-月-日」，也可以故意给一个对不上的 */
private fun dateEntry(
  calendarId: String = "cal",
  year: Int = 1,
  month: Int = 1,
  day: Int = 1,
  id: String = dateKey(calendarId, year, month, day),
  note: String = "醒来",
): PluginEntry = linkedMapOf<String, Any?>(
  "id" to id,
  "calendarId" to calendarId,
  "year" to year,
  "month" to month,
  "day" to day,
  "label" to "主历 ${year}年${month}月${day}日",
  "colorId" to null,
  "note" to note,
  "messageIds" to emptyList<String>(),
  "auto" to false,
)

/** JavaScript 脚本：沙箱、转换与死循环 */
class PluginEngineJsTest {

  @Test
  fun keepsEntriesAsTheyAre() {
    val spec = plugin(script = "function transform(input) { return input.entries; }")
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertTrue(result.message, result.ok)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun changesField() {
    val spec = plugin(
      script = """
        function transform(input) {
          var out = [];
          for (var i = 0; i < input.entries.length; i++) {
            var entry = input.entries[i];
            entry.summary = entry.summary + "|r" + input.round;
            out.push(entry);
          }
          return out;
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries(), round = 3)
    assertTrue(result.message, result.ok)
    assertEquals(1, result.entries.size)
    assertEquals("疲惫|r3", result.entries[0]["summary"])
    // 嵌套的器官列表也要原样带过去
    val organs = result.entries[0]["organs"] as List<*>
    assertEquals(1, organs.size)
    assertEquals("心脏", (organs[0] as Map<*, *>)["name"])
  }

  @Test
  fun cannotReachJavaOrFiles() {
    val spec = plugin(
      script = """
        function transform(input) {
          var entry = input.entries[0];
          entry.probe = [
            typeof Packages, typeof java, typeof javax, typeof org, typeof com,
            typeof getClass, typeof JavaAdapter, typeof JavaImporter,
            typeof importClass, typeof importPackage, typeof defineClass,
            typeof load, typeof loadWithNewGlobal, typeof readline,
            typeof quit, typeof print,
          ];
          return input.entries;
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertTrue(result.message, result.ok)
    val probe = result.entries[0]["probe"] as List<*>
    assertTrue("probe 不该为空", probe.isNotEmpty())
    probe.forEach { value ->
      assertEquals("全局不该存在", "undefined", value)
    }
  }

  @Test
  fun failsWhenScriptTouchesJava() {
    val spec = plugin(
      script = """
        function transform(input) {
          return java.lang.System.getProperty("user.home");
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    // 失败时原样返回调用方传进来的条目
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun failsWhenScriptReadsFile() {
    val spec = plugin(
      script = """
        function transform(input) {
          var file = new java.io.File("/etc/passwd");
          return input.entries;
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun stopsInfiniteLoopByInstructionBudget() {
    val spec = plugin(
      script = """
        function transform(input) {
          var count = 0;
          while (true) { count = count + 1; }
          return input.entries;
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(
      spec,
      PluginPanels.CHARACTER,
      characterEntries(),
      instructionBudget = 20_000,
      timeoutMs = 5_000,
    )
    assertFalse(result.message, result.ok)
    assertEquals("脚本超出指令预算", result.message)
    // 失败时绝不能把脚本改坏的数据交出去
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun rejectsUnknownLanguage() {
    val spec = plugin(language = "python", script = "print(1)")
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    assertTrue(result.message.contains("python"))
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun stopsWhenTimeoutIsReached() {
    // 预算给得很宽，靠工作线程的超时兜底
    val spec = plugin(
      script = """
        function transform(input) {
          var count = 0;
          while (true) { count = count + 1; }
          return input.entries;
        }
      """.trimIndent(),
    )
    val result = PluginEngine.run(
      spec,
      PluginPanels.CHARACTER,
      characterEntries(),
      instructionBudget = 2_000_000_000,
      timeoutMs = 100,
    )
    assertFalse(result.message, result.ok)
    assertEquals("脚本运行超时", result.message)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun failsWhenTransformIsMissing() {
    val spec = plugin(script = "var x = 1;")
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    assertTrue(result.message.contains("transform"))
  }
}

/** Lua 脚本：沙箱、转换与死循环 */
class PluginEngineLuaTest {

  @Test
  fun keepsEntriesAsTheyAre() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = "function transform(input) return input.entries end",
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertTrue(result.message, result.ok)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun changesField() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local out = {}
          for i, entry in ipairs(input.entries) do
            entry.summary = entry.summary .. "|r" .. tostring(input.round)
            out[#out + 1] = entry
          end
          return out
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries(), round = 3)
    assertTrue(result.message, result.ok)
    assertEquals(1, result.entries.size)
    assertEquals("疲惫|r3", result.entries[0]["summary"])
    val organs = result.entries[0]["organs"] as List<*>
    assertEquals("心脏", (organs[0] as Map<*, *>)["name"])
  }

  @Test
  fun cannotUseIoOrOs() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local entry = input.entries[1]
          entry.probe = {
            type(io), type(os), type(package), type(require), type(module),
            type(print), type(load), type(loadfile), type(loadstring), type(dofile),
            type(luajava),
          }
          return input.entries
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertTrue(result.message, result.ok)
    val probe = result.entries[0]["probe"] as List<*>
    assertTrue("probe 不该为空", probe.isNotEmpty())
    probe.forEach { value ->
      assertEquals("全局不该存在", "nil", value)
    }
  }

  @Test
  fun failsWhenScriptReadsFile() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local file = io.open("/etc/passwd")
          return input.entries
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun failsWhenScriptUsesOs() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local stamp = os.time()
          return input.entries
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(spec, PluginPanels.CHARACTER, characterEntries())
    assertFalse(result.message, result.ok)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun stopsInfiniteLoopByInstructionBudget() {
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local count = 0
          while true do count = count + 1 end
          return input.entries
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(
      spec,
      PluginPanels.CHARACTER,
      characterEntries(),
      instructionBudget = 20_000,
      timeoutMs = 5_000,
    )
    assertFalse(result.message, result.ok)
    assertEquals("脚本超出指令预算", result.message)
    assertEquals(characterEntries(), result.entries)
  }

  @Test
  fun stopsWhenTimeoutIsReached() {
    // 预算给得很宽，靠工作线程的超时兜底
    val spec = plugin(
      language = PluginLanguage.LUA,
      script = """
        function transform(input)
          local count = 0
          while true do count = count + 1 end
          return input.entries
        end
      """.trimIndent(),
    )
    val result = PluginEngine.run(
      spec,
      PluginPanels.CHARACTER,
      characterEntries(),
      instructionBudget = 2_000_000_000,
      timeoutMs = 100,
    )
    assertFalse(result.message, result.ok)
    assertEquals("脚本运行超时", result.message)
    assertEquals(characterEntries(), result.entries)
  }
}

/** 宿主侧的约束核对 */
class PluginGuardTest {

  private fun guard(
    name: String = "测试插件",
    targets: List<String> = listOf(PluginPanels.CHARACTER),
    constraints: PluginConstraints = PluginConstraints(),
  ): PluginSpec = plugin(name = name, targets = targets, constraints = constraints)

  @Test
  fun rejectsPanelOutsideTargets() {
    val spec = guard(targets = listOf(PluginPanels.ITEM))
    val before = characterEntries()
    val after = listOf(characterEntry(summary = "开心"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    assertEquals(before, verdict.entries)
    assertEquals(0, verdict.accepted)
    assertTrue(verdict.rejected > 0)
    assertTrue(verdict.reasons.any { it.contains("character") })
  }

  @Test
  fun restoresForbiddenField() {
    val spec = guard(constraints = PluginConstraints(editableFields = listOf("summary")))
    val before = characterEntries()
    val after = listOf(characterEntry(role = "女侠", summary = "开心"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    // summary 可改
    assertEquals("开心", verdict.entries[0]["summary"])
    // role 不可改，保留改动前的值
    assertEquals("主角", verdict.entries[0]["role"])
    assertTrue(verdict.reasons.any { it.contains("summary") || it.contains("role") })
    assertTrue(verdict.reasons.any { it.contains("不允许改动字段") })
  }

  @Test
  fun keepsAllFieldsWhenEditableFieldsIsEmpty() {
    val spec = guard(constraints = PluginConstraints(editableFields = emptyList()))
    val before = characterEntries()
    val after = listOf(characterEntry(role = "女侠", summary = "开心"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    assertEquals("女侠", verdict.entries[0]["role"])
    assertEquals("开心", verdict.entries[0]["summary"])
    assertEquals(1, verdict.accepted)
  }

  @Test
  fun putsBackEntryWhenDeleteNotAllowed() {
    val spec = guard(constraints = PluginConstraints(allowDelete = false))
    val before = listOf(characterEntry(id = "c1"), characterEntry(id = "c2", name = "沈砚"))
    val after = listOf(characterEntry(id = "c1"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    assertEquals(2, verdict.entries.size)
    assertEquals("c2", verdict.entries[1]["id"])
    assertTrue(verdict.reasons.any { it.contains("不允许删除") })
  }

  @Test
  fun acceptsDeleteWhenAllowed() {
    val spec = guard(constraints = PluginConstraints(allowDelete = true))
    val before = listOf(characterEntry(id = "c1"), characterEntry(id = "c2", name = "沈砚"))
    val after = listOf(characterEntry(id = "c1"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    assertEquals(1, verdict.entries.size)
    assertEquals("c1", verdict.entries[0]["id"])
    assertEquals(1, verdict.accepted)
    assertEquals(0, verdict.rejected)
  }

  @Test
  fun respectsAllowCreate() {
    val before = characterEntries()
    val after = before + listOf(characterEntry(id = "c2", name = "沈砚"))

    val refused = PluginGuard.enforce(
      guard(constraints = PluginConstraints(allowCreate = false)),
      PluginPanels.CHARACTER,
      before,
      after,
    )
    assertEquals(1, refused.entries.size)
    assertTrue(refused.reasons.any { it.contains("不允许新增") })

    val allowed = PluginGuard.enforce(
      guard(constraints = PluginConstraints(allowCreate = true)),
      PluginPanels.CHARACTER,
      before,
      after,
    )
    assertEquals(2, allowed.entries.size)
    assertEquals("c2", allowed.entries[1]["id"])
    assertEquals(1, allowed.accepted)
  }

  @Test
  fun rejectsNewEntryWithoutId() {
    val before = characterEntries()
    val after = before + listOf(linkedMapOf<String, Any?>("name" to "没有身份的人"))
    val verdict = PluginGuard.enforce(
      guard(constraints = PluginConstraints(allowCreate = true)),
      PluginPanels.CHARACTER,
      before,
      after,
    )
    assertEquals(1, verdict.entries.size)
    assertTrue(verdict.reasons.any { it.contains("id") })
  }

  @Test
  fun rejectsChangesOverLimitFromTheBack() {
    val spec = guard(constraints = PluginConstraints(maxChangesPerRound = 1, editableFields = listOf("summary")))
    val before = listOf(
      characterEntry(id = "c1"),
      characterEntry(id = "c2", name = "沈砚"),
      characterEntry(id = "c3", name = "林安"),
    )
    val after = before.map { entry ->
      linkedMapOf<String, Any?>(
        "id" to entry["id"],
        "name" to entry["name"],
        "role" to entry["role"],
        "summary" to "改了",
      )
    }
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    // 只有第一条的改动生效，后面的按 before 的顺序从后往前被拒
    assertEquals("改了", verdict.entries[0]["summary"])
    assertEquals("疲惫", verdict.entries[1]["summary"])
    assertEquals("疲惫", verdict.entries[2]["summary"])
    assertEquals(1, verdict.accepted)
    assertTrue(verdict.rejected >= 1)
  }

  @Test
  fun keepsEntryWhenIdChanged() {
    // 改了 id 等于删掉旧的、加上新的，两个都不允许
    val spec = guard(constraints = PluginConstraints(allowCreate = false, allowDelete = false))
    val before = characterEntries()
    val after = listOf(characterEntry(id = "c9"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after)
    assertEquals(before, verdict.entries)
    assertTrue(verdict.reasons.any { it.contains("不允许删除") })
    assertTrue(verdict.reasons.any { it.contains("不允许新增") })
  }

  @Test
  fun dropsFieldsThePanelDoesNotHaveFromNewEntry() {
    val spec = guard(constraints = PluginConstraints(allowCreate = true))
    val before = characterEntries()
    val sneaky = linkedMapOf<String, Any?>(
      "id" to "c2",
      "name" to "沈砚",
      "role" to "配角",
      "summary" to "新来的",
      "organs" to emptyList<Map<String, Any?>>(),
      "tags" to listOf("配角"),
      // 人物面板没有这个字段，脚本不能靠新增条目把它塞进来
      "isAdmin" to true,
    )
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, before + listOf(sneaky))
    assertEquals(2, verdict.entries.size)
    val created = verdict.entries[1]
    assertEquals("沈砚", created["name"])
    assertFalse(created.containsKey("isAdmin"))
    // 条目本身照收，只是多出来的字段被丢掉
    assertEquals(1, verdict.accepted)
    assertTrue(verdict.rejected >= 1)
    assertTrue(verdict.reasons.any { it.contains("没有的字段") })
  }

  @Test
  fun keepsNewDateEntryWhoseKeyMatches() {
    val spec = guard(
      targets = listOf(PluginPanels.DATE),
      constraints = PluginConstraints(allowCreate = true, maxChangesPerRound = 5),
    )
    val before = listOf(dateEntry(day = 1))
    val after = before + listOf(dateEntry(day = 2, note = "明天要出门"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.DATE, before, after)
    assertEquals(2, verdict.entries.size)
    assertEquals(dateKey("cal", 1, 1, 2), verdict.entries[1]["id"])
    assertEquals("明天要出门", verdict.entries[1]["note"])
    assertEquals(1, verdict.accepted)
    assertEquals(0, verdict.rejected)
  }

  @Test
  fun rejectsNewDateEntryWhoseKeyDoesNotMatchItsFields() {
    val spec = guard(
      targets = listOf(PluginPanels.DATE),
      constraints = PluginConstraints(allowCreate = true, maxChangesPerRound = 5),
    )
    val before = listOf(dateEntry(day = 1))
    // id 说的是 5 号，字段里写的却是 6 号
    val after = before + listOf(dateEntry(day = 6, id = dateKey("cal", 1, 1, 5)))
    val verdict = PluginGuard.enforce(spec, PluginPanels.DATE, before, after)
    assertEquals(before, verdict.entries)
    assertEquals(0, verdict.accepted)
    assertTrue(verdict.rejected >= 1)
    assertTrue(verdict.reasons.any { it.contains("对不上") })
  }

  @Test
  fun rejectsNewDateEntryWithoutCoordinates() {
    val spec = guard(
      targets = listOf(PluginPanels.DATE),
      constraints = PluginConstraints(allowCreate = true, maxChangesPerRound = 5),
    )
    val before = listOf(dateEntry(day = 1))
    val after = before + listOf(
      linkedMapOf<String, Any?>("id" to dateKey("cal", 1, 1, 5), "note" to "没有年月日的日期"),
    )
    val verdict = PluginGuard.enforce(spec, PluginPanels.DATE, before, after)
    assertEquals(before, verdict.entries)
    assertEquals(0, verdict.accepted)
    assertTrue(verdict.reasons.any { it.contains("对不上") })
  }

  @Test
  fun acceptsNoteChangeOnExistingDateEntry() {
    val spec = guard(
      targets = listOf(PluginPanels.DATE),
      constraints = PluginConstraints(editableFields = listOf("note")),
    )
    val before = listOf(dateEntry(day = 1, note = "醒来"))
    val after = listOf(dateEntry(day = 1, note = "醒来，然后出门"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.DATE, before, after)
    assertEquals("醒来，然后出门", verdict.entries[0]["note"])
    assertEquals(1, verdict.accepted)
    assertEquals(0, verdict.rejected)
  }

  @Test
  fun restoresExistingDateEntryWhenCoordinatesAreChanged() {
    val spec = guard(
      targets = listOf(PluginPanels.DATE),
      constraints = PluginConstraints(editableFields = listOf("note", "month", "day")),
    )
    val before = listOf(dateEntry(day = 1, note = "醒来"))
    // id 没变，脚本却把日子挪到了 9 号：日历会画错格子，整条还原
    val after = listOf(dateEntry(day = 9, id = dateKey("cal", 1, 1, 1), note = "改过的"))
    val verdict = PluginGuard.enforce(spec, PluginPanels.DATE, before, after)
    assertEquals(before, verdict.entries)
    assertEquals(0, verdict.accepted)
    assertTrue(verdict.rejected >= 1)
    assertTrue(verdict.reasons.any { it.contains("对不上") })
  }
}

/** 面板数据与条目之间的桥 */
class PanelBridgeTest {

  private fun project(): Project = createProject("p", 0).copy(
    body = BodyState("虚弱", listOf(Organ("o1", "心脏", "过快"))),
    diary = listOf(DiaryEntry("d1", "m1", "cal|1-1-1", "第一日", "日记正文", 1001)),
    items = listOf(Item("i1", "怀表", "停摆", "来历不明", 1001, 1002)),
    dates = listOf(
      DateRecord(dateKey("cal", 1, 1, 1), "cal", 1, 1, 1, "主历 1年1月1日", "#e5484d", "醒来", listOf("m1"), false),
    ),
    currentDateKey = dateKey("cal", 1, 1, 1),
    characters = listOf(
      Character("c1", "林岚", "主角", "疲惫", listOf(Organ("o1", "心脏", "过快")), listOf("主角", "海港")),
    ),
    relations = listOf(Relation("r1", "林岚", "沈砚", "宿敌", "互相看不顺眼")),
    environments = listOf(Environment("e1", "码头", "雾气很重", listOf("林岚", "沈砚"))),
    worldview = listOf(WorldviewEntry("w1", "雾港", "常年有雾", 1003)),
  )

  @Test
  fun characterPanelRoundTrips() {
    val project = project()
    val entries = PanelBridge.entriesOf(project, PluginPanels.CHARACTER)
    assertEquals(1, entries.size)
    assertEquals("c1", entries[0]["id"])
    assertEquals("林岚", entries[0]["name"])
    assertEquals("疲惫", entries[0]["summary"])
    val organs = entries[0]["organs"] as List<*>
    assertEquals("心脏", (organs[0] as Map<*, *>)["name"])

    val back = PanelBridge.withEntries(project, PluginPanels.CHARACTER, entries, 2000L)
    assertEquals(entries, PanelBridge.entriesOf(back, PluginPanels.CHARACTER))
  }

  @Test
  fun everyPanelRoundTrips() {
    val project = project()
    PluginPanels.ALL.forEach { panel ->
      val entries = PanelBridge.entriesOf(project, panel)
      val back = PanelBridge.withEntries(project, panel, entries, 2000L)
      assertEquals("面板 $panel 往返不一致", entries, PanelBridge.entriesOf(back, panel))
    }
  }

  @Test
  fun datePanelUsesKeyAsId() {
    val project = project()
    val entries = PanelBridge.entriesOf(project, PluginPanels.DATE)
    assertEquals(1, entries.size)
    assertEquals(dateKey("cal", 1, 1, 1), entries[0]["id"])
  }

  @Test
  fun bodyPanelTakesOrgans() {
    val project = project()
    val entries = PanelBridge.entriesOf(project, PluginPanels.BODY)
    assertEquals(1, entries.size)
    assertEquals("o1", entries[0]["id"])
    assertEquals("心脏", entries[0]["name"])
  }

  @Test
  fun unknownPanelIsLeftAlone() {
    val project = project()
    assertEquals(emptyList<PluginEntry>(), PanelBridge.entriesOf(project, "不存在的面板"))
    assertEquals(project, PanelBridge.withEntries(project, "不存在的面板", emptyList(), 2000L))
  }

  @Test
  fun writesChangedEntriesBack() {
    val project = project()
    val entries = PanelBridge.entriesOf(project, PluginPanels.CHARACTER)
    val changed = entries.map { entry ->
      linkedMapOf<String, Any?>(
        "id" to entry["id"],
        "name" to entry["name"],
        "role" to entry["role"],
        "summary" to "精神不错",
      )
    }
    val back = PanelBridge.withEntries(project, PluginPanels.CHARACTER, changed, 2000L)
    assertEquals("精神不错", back.characters.first().summary)
    assertEquals(2000L, back.updatedAt)
  }
}
