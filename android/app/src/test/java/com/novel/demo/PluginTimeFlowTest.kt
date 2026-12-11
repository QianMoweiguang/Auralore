package com.novel.demo

import com.novel.demo.data.Calendar
import com.novel.demo.data.Character
import com.novel.demo.data.DateRecord
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.StoryMessage
import com.novel.demo.data.createProject
import com.novel.demo.novel.applyState
import com.novel.demo.novel.buildSystemPrompt
import com.novel.demo.novel.parseState
import com.novel.demo.plugin.PluginBinding
import com.novel.demo.plugin.PluginBindingTypes
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginPanel
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import kotlinx.serialization.json.JsonObject
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 四个毛病各自的回归测试：
 *
 * 1. 跳过日期之后模型要看得见时间流逝；
 * 2. 模型改人物词条不许覆盖插件写的器官，也不许把插件的绑定标签冲掉；
 * 3. 插件记着的数值要跟着日期往前走，不因为模型改写就重新初始化；
 * 4. 两个插件要照着这一轮正文里的情节微调数值。
 */
class PluginTimeFlowTest {

  private companion object {
    const val CAL = "cal-1"
    const val CYCLE_ORGAN = "cycle-state"
    const val CYCLE_STATUS =
      "周期第12天｜阶段：卵泡期｜激素：雌激素↑｜阴道空间：100｜总分泌物：20/100 占阴道空间｜" +
        "受孕窗口：相对低｜上次月经：$CAL|2026-1-5｜记录于：$CAL|2026-1-5｜周期长度：28｜" +
        "经期天数：5｜黄体期天数：14｜排卵日：14｜分泌系数：黏液1 白带1 经血1 脱落0.2 总量1｜参数种子：1234567"
  }

  private fun key(day: Int): String = "$CAL|2026-1-$day"

  /** 宿主用的插件声明：面板 items 说明哪些器官归插件管 */
  private fun cycleSpec(script: String = ""): PluginSpec = PluginSpec(
    id = "cycle",
    name = "生理期追踪",
    language = "js",
    script = script,
    targets = listOf(PluginPanels.CHARACTER, PluginPanels.DATE),
    bindings = listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "生理期")),
    panels = listOf(
      PluginPanel(
        id = "cycle",
        title = "生理周期",
        fields = listOf("organs", "summary"),
        items = listOf(CYCLE_ORGAN),
      ),
    ),
    enabled = true,
  )

  private fun project(
    day: Int = 5,
    tags: List<String> = listOf("生理期"),
    organStatus: String = CYCLE_STATUS,
    plugin: PluginSpec = cycleSpec(),
    messages: List<StoryMessage> = listOf(
      StoryMessage(id = "m1", role = "assistant", content = "上一轮正文", status = "done"),
    ),
  ): Project = createProject("p", 0).copy(
    calendars = listOf(Calendar(id = CAL, name = "主历", monthsPerYear = 12, daysPerMonth = 30)),
    dates = listOf(
      // 上一轮正文写在这天
      DateRecord(
        key = key(5),
        calendarId = CAL,
        year = 2026,
        month = 1,
        day = 5,
        label = "1月5日",
        messageIds = listOf("m1"),
      ),
      // 当前日期：跳到这天之后还没有正文
      DateRecord(
        key = key(day),
        calendarId = CAL,
        year = 2026,
        month = 1,
        day = day,
        label = "1月${day}日",
        messageIds = emptyList(),
      ),
    ).distinctBy { it.key },
    currentDateKey = key(day),
    characters = listOf(
      Character(
        id = "c1",
        name = "林岚",
        role = "主角",
        summary = "旧状态",
        organs = listOf(Organ(id = CYCLE_ORGAN, name = "生殖系统", status = organStatus)),
        tags = tags,
      ),
    ),
    plugins = listOf(plugin),
    messages = messages,
  )

  private fun state(json: String): JsonObject = parseState(json)!!

  private fun hostOrganStatus(project: Project, id: String): String? =
    project.characters.firstOrNull { it.id == "c1" }?.organs?.firstOrNull { it.id == id }?.status

  // ---------------- 修2：模型不许覆盖插件的词条 ----------------

  @Test
  fun 模型改人物词条不会覆盖插件写的器官() {
    val after = applyState(
      project(),
      state(
        """{"characters":[{"name":"林岚","summary":"模型重写的状态",
        "organs":[{"name":"生殖系统","status":"模型自己瞎写的"}]}]}""",
      ),
      messageId = "m2",
      now = 2,
    )
    assertEquals("插件的器官状态不能被模型改写", CYCLE_STATUS, hostOrganStatus(after, CYCLE_ORGAN))
    assertEquals("总体状态还是模型说了算", "模型重写的状态", after.characters.first().summary)
  }

  @Test
  fun 模型删不掉插件自己的器官() {
    val after = applyState(
      project(),
      state("""{"characters":[{"name":"林岚","remove":["生殖系统"]}]}"""),
      messageId = "m2",
      now = 2,
    )
    assertEquals("插件的器官不许被删", CYCLE_STATUS, hostOrganStatus(after, CYCLE_ORGAN))
  }

  @Test
  fun 模型整组替换标签也不会把插件解绑() {
    val after = applyState(
      project(),
      state("""{"characters":[{"name":"林岚","tags":["学生","队里最强"]}]}"""),
      messageId = "m2",
      now = 2,
    )
    val tags = after.characters.first().tags
    assertTrue("绑定标签要留着：$tags", tags.contains("生理期"))
    assertTrue("模型写的标签也要留着：$tags", tags.contains("学生"))
  }

  @Test
  fun 模型删绑定标签也会被拦下来() {
    val after = applyState(
      project(),
      state("""{"characters":[{"name":"林岚","tagsRemove":["生理期"]}]}"""),
      messageId = "m2",
      now = 2,
    )
    assertTrue(
      "绑定标签不许被删：${after.characters.first().tags}",
      after.characters.first().tags.contains("生理期"),
    )
  }

  @Test
  fun 没绑定插件的角色照常可以改() {
    val after = applyState(
      project(tags = listOf("学生")),
      state(
        """{"characters":[{"name":"林岚","tags":["学生"],
        "organs":[{"name":"生殖系统","status":"模型自己写的"}]}]}""",
      ),
      messageId = "m2",
      now = 2,
    )
    assertEquals("没绑定的角色，模型照常能改", "模型自己写的", hostOrganStatus(after, CYCLE_ORGAN))
  }

  @Test
  fun 没启用插件的时候不拦着模型() {
    val after = applyState(
      project(plugin = cycleSpec().copy(enabled = false)),
      state("""{"characters":[{"name":"林岚","tags":["学生"]}]}"""),
      messageId = "m2",
      now = 2,
    )
    assertFalse("插件没启用就不算插件的东西", after.characters.first().tags.contains("生理期"))
  }

  // ---------------- 修1：跳过的时间要让模型看得见 ----------------

  @Test
  fun 跳过几天之后提示词里写明过了几天() {
    val prompt = buildSystemPrompt(project(day = 8))
    assertTrue("提示词里要写明时间流逝", prompt.contains("时间流逝：上一轮正文写于"))
    assertTrue("要写明空掉了几天", prompt.contains("空掉了 3 天"))
    assertTrue("要写明上一轮正文写在哪一天", prompt.contains("1月5日"))
    assertTrue("要写明今天是哪一天", prompt.contains("1月8日"))
  }

  @Test
  fun 同一天续写不会出现时间流逝() {
    assertFalse(
      "同一天不该出现时间流逝",
      buildSystemPrompt(project(day = 5)).contains("上一轮正文写于"),
    )
  }

  @Test
  fun 还没写过正文时不会出现时间流逝() {
    val prompt = buildSystemPrompt(project(day = 5, messages = emptyList()))
    assertFalse("没有正文就没有上一轮", prompt.contains("上一轮正文写于"))
  }

  // ---------------- 修3：数值跟着日期走，不被覆盖后重置 ----------------

  @Test
  fun 模型覆盖词条之后插件不会重新初始化() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val first = runPlugin(spec, listOf(characterEntry()), 1, key(5), "").first()
    val status1 = organStatusOf(first, CYCLE_ORGAN).orEmpty()
    val day1 = dayOf(status1)
    val seed1 = fieldOf(status1, "参数种子")

    // 模型这一轮把角色的器官与标签都重写了一遍
    val merged = applyState(
      project(organStatus = status1),
      state(
        """{"characters":[{"name":"林岚","tags":["学生"],
        "organs":[{"name":"生殖系统","status":"模型瞎写的"}]}]}""",
      ),
      messageId = "m2",
      now = 2,
    )
    assertEquals("模型改写之后插件的器官还在", status1, hostOrganStatus(merged, CYCLE_ORGAN))

    val after = runPlugin(
      spec,
      listOf(characterEntry(status = hostOrganStatus(merged, CYCLE_ORGAN).orEmpty())),
      2,
      key(5),
      "",
    ).first()
    val status2 = organStatusOf(after, CYCLE_ORGAN).orEmpty()
    assertEquals("周期天数不能因为模型改写就重来", day1, dayOf(status2))
    assertEquals("随机种子也要留着", seed1, fieldOf(status2, "参数种子"))
  }

  @Test
  fun 换日之后周期天数跟着推进() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val first = runPlugin(spec, listOf(characterEntry()), 1, key(5), "").first()
    val day5 = dayOf(organStatusOf(first, CYCLE_ORGAN).orEmpty())

    val later = runPlugin(
      spec,
      listOf(characterEntry(status = organStatusOf(first, CYCLE_ORGAN).orEmpty())),
      2,
      key(8),
      "",
    ).first()
    val day8 = dayOf(organStatusOf(later, CYCLE_ORGAN).orEmpty())

    assertNotEquals("换日之后周期天数要往前走", day5, day8)
    // 起始日是插件随机抽的：抽到接近周期末尾时，这 3 天会跨过末尾绕回第 1 天
    val length = fieldOf(organStatusOf(first, CYCLE_ORGAN).orEmpty(), "周期长度")?.toIntOrNull() ?: 28
    val expected = ((day5 ?: 1) - 1 + 3) % length + 1
    assertEquals("过了 3 天就往前推 3 天", expected, day8)
  }

  // ---------------- 修4：插件照着这一轮的情节微调 ----------------

  @Test
  fun 消化系统看正文里的喝水把口渴清零() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}")),
    )
    val after = runPlugin(spec, listOf(entry), 1, key(5), "林岚口渴得厉害，抓起桌上的杯子喝了一大口水。").first()
    assertTrue(
      "正文里写了喝水，口渴就该清零",
      organStatusOf(after, "digest-thirst").orEmpty().startsWith("0/100"),
    )
  }

  @Test
  fun 消化系统不把别人的事算到自己头上() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val lin = characterEntry(
      id = "c1",
      name = "林岚",
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}")),
    )
    val zhou = characterEntry(
      id = "c2",
      name = "周野",
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}")),
    )
    val after = runPlugin(spec, listOf(lin, zhou), 1, key(5), "周野喝了一大口水，然后把杯子推给林岚。")
    val linAfter = after.first { it["id"] == "c1" }
    val zhouAfter = after.first { it["id"] == "c2" }
    assertFalse(
      "别人的喝水不算到自己头上",
      organStatusOf(linAfter, "digest-thirst").orEmpty().startsWith("0/100"),
    )
    assertTrue(
      "喝水的那个人要清零",
      organStatusOf(zhouAfter, "digest-thirst").orEmpty().startsWith("0/100"),
    )
  }

  @Test
  fun 生理期看正文里的例假当天进入月经期() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val after = runPlugin(
      spec,
      listOf(characterEntry(status = CYCLE_STATUS)),
      1,
      key(5),
      "林岚发现自己的例假提前来了，卫生巾上已经渗出了经血。",
    ).first()
    val status = organStatusOf(after, CYCLE_ORGAN).orEmpty()
    assertEquals("剧情说她来了月经，就该是月经期", "月经期", fieldOf(status, "阶段"))
    assertEquals("月经期从第 1 天算起", 1, dayOf(status))
  }

  @Test
  fun 生理期不因为随口一句经期就重置() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val after = runPlugin(
      spec,
      listOf(characterEntry(status = CYCLE_STATUS)),
      1,
      key(5),
      "林岚的经期一向不准，她自己也很苦恼。",
    ).first()
    val status = organStatusOf(after, CYCLE_ORGAN).orEmpty()
    assertEquals("随口一提不该把周期按回第 1 天", 12, dayOf(status))
  }

  @Test
  fun 生理期正文里写了痛经就记进标记段() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val after = runPlugin(
      spec,
      listOf(characterEntry(status = CYCLE_STATUS)),
      1,
      key(5),
      "林岚痛经发作，只能抱着肚子缩在床上。",
    ).first()
    assertTrue("痛经要写进标记段，模型才看得见", after["summary"].toString().contains("痛经"))
  }

  // ---------------- 小工具 ----------------

  private fun shippedSpec(resource: String): PluginSpec {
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

  private fun characterEntry(
    id: String = "c1",
    name: String = "林岚",
    tags: List<String> = listOf("生理期"),
    status: String = "",
    organs: List<Map<String, Any?>> = emptyList(),
  ): PluginEntry {
    val all = if (organs.isEmpty()) {
      listOf(organ(CYCLE_ORGAN, "生殖系统", status))
    } else {
      organs
    }
    return linkedMapOf<String, Any?>(
      "id" to id,
      "name" to name,
      "role" to "主角",
      "summary" to "",
      "organs" to all,
      "tags" to tags,
    )
  }

  private fun organ(id: String, name: String, status: String): Map<String, Any?> = linkedMapOf(
    "id" to id,
    "name" to name,
    "status" to status,
  )

  /** 跑一遍插件脚本，返回跑完之后的条目 */
  private fun runPlugin(
    spec: PluginSpec,
    entries: List<PluginEntry>,
    round: Int,
    dateKey: String,
    storyText: String,
  ): List<PluginEntry> {
    val ctx = mapOf<String, Any?>(
      "currentDateKey" to dateKey,
      "calendars" to listOf(
        mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
      ),
      "storyText" to storyText,
    )
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return outcome.entries
  }

  /** 从状态文本里取「键：值」中的一段 */
  private fun fieldOf(status: String, key: String): String? =
    status.split('｜')
      .map { it.trim() }
      .firstOrNull { it.startsWith("$key：") }
      ?.substringAfter("$key：")
      ?.trim()

  /** 周期第几天：状态文本开头是「周期第12天」，不是「键：值」 */
  private fun dayOf(status: String): Int? =
    Regex("周期第([0-9]+)天").find(status)?.groupValues?.get(1)?.toIntOrNull()

  private fun organStatusOf(entry: PluginEntry, id: String): String? =
    (entry["organs"] as? List<*>)
      ?.mapNotNull { it as? Map<*, *> }
      ?.firstOrNull { it["id"] == id }
      ?.get("status")
      ?.toString()
}
