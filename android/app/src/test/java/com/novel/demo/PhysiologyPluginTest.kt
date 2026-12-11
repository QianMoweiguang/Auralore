package com.novel.demo

import com.novel.demo.plugin.PluginAskEngine
import com.novel.demo.plugin.PluginBus
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginMessage
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginRun
import com.novel.demo.plugin.PluginRunSources
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.parsePluginStatus
import com.novel.demo.data.AppJson
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「生理系统」插件：五张状态卡、隐藏账本、跨卡联动与时间演化。
 *
 * 测的是插件文件本身带出来的行为：
 * - 第一次运行就建出五张卡与账本，没绑定的角色一个字段都不动；
 * - 周期会自己走一天，旧「生理期追踪」留下的参数接得上；
 * - 异物的名称与量由模型决定，正文里的取出动作能兜底清空；
 * - 滞留、兴奋、摩擦、药物这些联动按规则走；
 * - 处女膜与死亡是不可逆的锁。
 */
class PhysiologyPluginTest {

  private companion object {
    const val CAL = "cal-1"
    const val DAY_ONE = "$CAL|2026-1-5"
    const val DAY_TWO = "$CAL|2026-1-6"
    const val RESOURCE = "/plugins/physiology.auralore-plugin.json"
  }

  // ---------------- 小工具 ----------------

  private fun key(day: Int): String = "$CAL|2026-1-$day"

  private fun spec(): PluginSpec {
    val text = javaClass.getResourceAsStream(RESOURCE)?.bufferedReader()?.use { it.readText() }
      ?: throw AssumptionViolatedException("插件文件不随本仓发布，跳过：$RESOURCE")
    val draft = PluginCodec.parseDraft(text) ?: error("插件文件解析失败")
    return PluginSpec(
      id = "physiology",
      name = draft.name,
      description = draft.description,
      language = draft.language,
      script = draft.script,
      targets = draft.targets,
      constraints = draft.constraints,
      hints = draft.hints,
      bindings = draft.bindings,
      panels = draft.panels,
      asks = draft.asks,
      channels = draft.channels,
    )
  }

  private fun organ(id: String, name: String, status: String): Map<String, Any?> = linkedMapOf(
    "id" to id,
    "name" to name,
    "status" to status,
  )

  private fun entry(
    id: String = "c1",
    name: String = "林岚",
    tags: List<String> = listOf("生理系统"),
    organs: List<Map<String, Any?>> = emptyList(),
    role: String = "主角",
    summary: String = "",
  ): PluginEntry = linkedMapOf<String, Any?>(
    "id" to id,
    "name" to name,
    "role" to role,
    "summary" to summary,
    "organs" to organs,
    "tags" to tags,
  )

  private fun organsOf(entry: PluginEntry): List<Map<String, Any?>> =
    (entry["organs"] as? List<*>)?.mapNotNull { raw ->
      val map = raw as? Map<*, *> ?: return@mapNotNull null
      val out = LinkedHashMap<String, Any?>()
      map.forEach { (key, value) -> out[key.toString()] = value }
      out
    } ?: emptyList()

  private fun statusOf(entry: PluginEntry, id: String): String? =
    organsOf(entry).firstOrNull { it["id"] == id }?.get("status")?.toString()

  private fun fieldOf(status: String, key: String): String? =
    status.split('｜')
      .map { it.trim() }
      .firstOrNull { it.startsWith("$key：") }
      ?.substringAfter("$key：")
      ?.trim()

  /** 卡上某个刻度的数值：字段形如「15/100 轻微」 */
  private fun gaugeOf(status: String, key: String): Int? =
    fieldOf(status, key)?.substringBefore(' ')?.substringBefore('/')?.toIntOrNull()

  private fun bound(vararg entries: PluginEntry): List<Map<String, Any?>> =
    entries.map { mapOf("id" to it["id"], "name" to it["name"]) }

  private fun answer(key: String, value: String, characterId: String = ""): Map<String, Any?> =
    mapOf("key" to key, "value" to value, "characterId" to characterId, "raw" to value)

  private class Run(
    val entries: List<PluginEntry>,
    val messages: List<PluginMessage>,
  )

  /** 跑一遍插件脚本 */
  private fun run(
    spec: PluginSpec,
    entries: List<PluginEntry>,
    round: Int = 1,
    dateKey: String = DAY_ONE,
    storyText: String = "",
    answers: List<Map<String, Any?>> = emptyList(),
    messages: Map<String, List<Map<String, Any?>>> = emptyMap(),
    boundEntries: List<PluginEntry> = entries,
    clockMinutes: Int? = null,
  ): Run {
    val ctx = mapOf<String, Any?>(
      "currentDateKey" to dateKey,
      "calendars" to listOf(
        mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
      ),
      "storyText" to storyText,
      "boundCharacters" to bound(*boundEntries.toTypedArray()),
      "answers" to answers,
      "messages" to messages,
      // 互动里用户拨快拨慢的时刻：插件按它算这一轮到底过了多少小时
      "clockMinutes" to clockMinutes,
    )
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return Run(outcome.entries, outcome.messages)
  }

  // ---------------- 一、插件文件 ----------------

  @Test
  fun 插件文件读得出来并且声明齐全() {
    val spec = spec()
    assertEquals("生理系统", spec.name)
    assertEquals(listOf(PluginPanels.CHARACTER), spec.targets)
    assertTrue("要认「生理系统」标签", spec.bindings.any { it.value == "生理系统" })
    assertTrue("也要认老角色的「生理期」标签", spec.bindings.any { it.value == "生理期" })
    assertEquals("两问：一次问整个项目，一次问每个角色", 2, spec.asks.size)
    assertTrue(spec.asks.any { it.scope == "project" })
    assertTrue(spec.asks.any { it.scope == "bound" })
    assertTrue(spec.channels.publish.contains("phys.events"))
    assertTrue(spec.channels.subscribe.contains("digest.events"))
    val items = spec.panels.flatMap { it.items }
    listOf("phys-cycle", "phys-vagina", "phys-form", "phys-feel", "phys-vulva", "phys-ledger")
      .forEach { assertTrue("面板要声明 $it", items.contains(it)) }
  }

  @Test
  fun 提问条数有上限而且项目级那问先问() {
    val spec = spec()
    val bound = listOf(
      entry(id = "c1", name = "林岚"),
      entry(id = "c2", name = "周野"),
      entry(id = "c3", name = "苏晚"),
      entry(id = "c4", name = "陈默"),
      entry(id = "c5", name = "阿宁"),
    )
    val questions = PluginAskEngine.questionsOf(
      spec,
      bound.map {
        com.novel.demo.data.Character(
          id = it["id"] as String,
          name = it["name"] as String,
          role = "角色",
          summary = "",
          organs = emptyList(),
          tags = listOf("生理系统"),
        )
      },
      "一段正文。",
    )
    assertTrue("一轮不能问太多：${questions.size}", questions.size <= PluginAskEngine.MAX_QUESTIONS_PER_RUN)
    assertEquals("项目级那一问要先问，保证所有人都被问到", "phys.state.all", questions.first().ask.key)
  }

  // ---------------- 二、第一次运行 ----------------

  @Test
  fun 第一次运行就建出五张卡与账本() {
    val spec = spec()
    val after = run(spec, listOf(entry())).entries.first()
    val ids = organsOf(after).map { it["id"] }
    listOf("phys-cycle", "phys-vagina", "phys-form", "phys-feel", "phys-vulva", "phys-ledger")
      .forEach { assertTrue("要建出 $it", ids.contains(it)) }
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("周期卡要有阶段：$cycle", fieldOf(cycle, "阶段") != null)
    assertTrue("周期卡要有周期模式：$cycle", fieldOf(cycle, "周期模式") != null)
  }

  @Test
  fun 没绑定的角色一个字段都不动() {
    val spec = spec()
    val other = entry(id = "c2", name = "周野", tags = listOf("主角"))
    val after = run(spec, listOf(other), boundEntries = listOf(entry())).entries.first()
    assertEquals("没绑定的角色不该有器官", 0, organsOf(after).size)
  }

  @Test
  fun 带生理期标签的老角色也会被管() {
    val spec = spec()
    val old = entry(tags = listOf("生理期"))
    val after = run(spec, listOf(old), boundEntries = listOf(old)).entries.first()
    assertTrue("老标签也要被接管", statusOf(after, "phys-cycle") != null)
  }

  // ---------------- 三、周期 ----------------

  @Test
  fun 第二天周期往前走一天() {
    val spec = spec()
    val first = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries
    val second = run(spec, first, round = 2, dateKey = DAY_TWO).entries
    val ledger = statusOf(second.first(), "phys-ledger").orEmpty()
    assertEquals("记录于要跟着当前日期走", DAY_TWO, fieldOf(ledger, "记录于"))
    val cycle = statusOf(second.first(), "phys-cycle").orEmpty()
    assertTrue("周期卡要跟着日期走：$cycle", cycle.contains("周期第"))
  }

  @Test
  fun 同一天再跑周期不推进() {
    val spec = spec()
    val first = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries
    val again = run(spec, first, round = 2, dateKey = DAY_ONE).entries
    val before = statusOf(first.first(), "phys-cycle").orEmpty()
    val after = statusOf(again.first(), "phys-cycle").orEmpty()
    assertEquals("同一天周期天数不该变", fieldOf(before, "阶段"), fieldOf(after, "阶段"))
  }

  @Test
  fun 接得上旧插件留下的周期参数() {
    val spec = spec()
    // 旧插件留下的那套参数。
    // 上次月经要按它自己的约定来：记录于往前推 (周期第N天 - 1) 天 = 2026-1-4 往前 8 天。
    // 写个对不上的锚点（比如 2026-1-1）那份样本本身就自相矛盾，
    // 插件接手后按锚点与天数对齐的规矩重算锚点，是对的。
    val legacy = organ(
      "cycle-state",
      "生殖系统",
      "周期第9天｜阶段：卵泡期｜上次月经：$CAL|2025-12-26｜记录于：$CAL|2026-1-4｜" +
        "周期长度：35｜经期天数：6｜黄体期天数：14｜排卵日：21｜参数种子：12345",
    )
    val old = entry(tags = listOf("生理期"), organs = listOf(legacy))
    val after = run(spec, listOf(old), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("周期长度要接上", "35", fieldOf(ledger, "周期长度"))
    assertEquals("经期天数要接上", "6", fieldOf(ledger, "经期天数"))
    assertEquals("排卵日要接上", "21", fieldOf(ledger, "排卵日"))
    assertEquals("种子要接上", "12345", fieldOf(ledger, "种子"))
    // 接手后按新日期重算：今天 2026-1-5 是第 10 天，锚点就是 9 天前
    assertEquals("上次月经要接上并对齐", "$CAL|2025-12-26", fieldOf(ledger, "上次月经"))
    assertEquals("周期第几天也要接上", "10", fieldOf(ledger, "周期第N天"))
  }

  @Test
  fun 旧插件留下的锚点不自洽时要被纠正() {
    val spec = spec()
    // 旧插件留下的记录自相矛盾：第 9 天、记录于 2026-1-4，锚点却写着 2026-1-1
    val legacy = organ(
      "cycle-state",
      "生殖系统",
      "周期第9天｜阶段：卵泡期｜上次月经：$CAL|2026-1-1｜记录于：$CAL|2026-1-4｜" +
        "周期长度：35｜经期天数：6｜黄体期天数：14｜排卵日：21｜参数种子：12345",
    )
    val old = entry(tags = listOf("生理期"), organs = listOf(legacy))
    val after = run(spec, listOf(old), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    // 锚点要跟天数对齐：今天 2026-1-5 是第 10 天，上次月经就是 9 天前
    assertEquals("锚点要按天数重算", "$CAL|2025-12-26", fieldOf(ledger, "上次月经"))
    assertEquals("周期第几天也要接上", "10", fieldOf(ledger, "周期第N天"))
    // 参数照接不误
    assertEquals("周期长度要接上", "35", fieldOf(ledger, "周期长度"))
  }

  @Test
  fun 妊娠模式下周期不走() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "周期模式：妊娠第8周", "c1"))
    val first = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE, answers = answers).entries
    val second = run(spec, first, round = 2, dateKey = DAY_TWO).entries
    val cycle = statusOf(second.first(), "phys-cycle").orEmpty()
    assertTrue("妊娠要写在周期模式里：$cycle", fieldOf(cycle, "周期模式").orEmpty().contains("妊娠"))
    assertEquals("妊娠时受孕窗口锁成已妊娠", "已妊娠", fieldOf(cycle, "受孕窗口"))
  }

  // ---------------- 四、模型问答与异物 ----------------

  @Test
  fun 模型给的固体异物名称与量都记上() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "固体异物：遗留棉条 35", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("量要照模型说的记", 35, gaugeOf(vagina, "固体异物"))
    assertTrue("名字也要记：$vagina", fieldOf(vagina, "固体异物").orEmpty().contains("棉条"))
  }

  @Test
  fun 模型给的液体异物名称与量都记上() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "液体异物：精液 60", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals(60, gaugeOf(vagina, "液体异物"))
    assertTrue(fieldOf(vagina, "液体异物").orEmpty().contains("精液"))
  }

  @Test
  fun 模型说没有但正文写着还在里面就不清空() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "固体异物：无", "c1"))
    val withObject = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))),
    )
    val after = run(spec, withObject, answers = answers, storyText = "林岚把棉条还留在里面。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("东西还在就不该清空：$vagina", gaugeOf(vagina, "固体异物") != 0)
  }

  @Test
  fun 模型说没有正文也没写就清空() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "固体异物：无", "c1"))
    val withObject = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))),
    )
    val after = run(spec, withObject, answers = answers, storyText = "林岚坐在床边。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("模型说没有就该清空", 0, gaugeOf(vagina, "固体异物"))
  }

  @Test
  fun 正文写了取出就清空固体异物() {
    val spec = spec()
    val withObject = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))),
    )
    val after = run(spec, withObject, storyText = "林岚伸手取出了那根棉条。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("取出以后不该还有东西", 0, gaugeOf(vagina, "固体异物"))
  }

  @Test
  fun 否定句不会误判成取出() {
    val spec = spec()
    val withObject = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))),
    )
    val after = run(spec, withObject, storyText = "林岚还没取出那根棉条。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("还没取出就不该清空：$vagina", gaugeOf(vagina, "固体异物") != 0)
  }

  @Test
  fun 模型说的快感与痛感都记上() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "快感：75 持续高潮后余韵\n痛感：30 隐痛", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val feel = statusOf(after, "phys-feel").orEmpty()
    assertEquals(75, gaugeOf(feel, "快感"))
    assertEquals(30, gaugeOf(feel, "痛感"))
    assertTrue("说明文字也要留着：$feel", fieldOf(feel, "快感").orEmpty().contains("余韵"))
  }

  @Test
  fun 项目级那一问按角色名分配() {
    val spec = spec()
    val one = entry(id = "c1", name = "林岚")
    val two = entry(id = "c2", name = "周野")
    val answers = listOf(
      answer("phys.state.all", "林岚 快感：60 明显\n周野 快感：20 隐约"),
    )
    val after = run(spec, listOf(one, two), answers = answers).entries
    assertEquals("林岚的快感要照答案记", 60, gaugeOf(statusOf(after[0], "phys-feel").orEmpty(), "快感"))
    assertEquals("周野的快感也要照答案记", 20, gaugeOf(statusOf(after[1], "phys-feel").orEmpty(), "快感"))
  }

  // ---------------- 五、正文事件 ----------------

  @Test
  fun 正文写了来了月经就回到第一天() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚来了月经，卫生巾湿透了。").entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("周期要回到月经期：$cycle", cycle.contains("周期第1天"))
    assertEquals("阶段要是月经期", "月经期", fieldOf(cycle, "阶段"))
  }

  @Test
  fun 正文写了排尿就清掉残留尿液() {
    val spec = spec()
    val withUrine = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：0/100 无｜残留尿液：40/100 少量"))),
    )
    val after = run(spec, withUrine, storyText = "林岚去了趟厕所小便。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("排尿以后不该还有残留", 0, gaugeOf(vagina, "残留尿液"))
  }

  @Test
  fun 正文写了灌洗就把里面的东西冲干净() {
    val spec = spec()
    val full = listOf(
      entry(
        organs = listOf(
          organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：60/100 精液｜药物残留：50/100 催情膏｜白带：40/100 稀薄"),
        ),
      ),
    )
    val after = run(spec, full, storyText = "林岚用温水灌洗了阴道。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("灌洗以后液体要清掉", 0, gaugeOf(vagina, "液体异物"))
    assertEquals("灌洗以后药也要清掉", 0, gaugeOf(vagina, "药物残留"))
    assertEquals("白带压到最低", 0, gaugeOf(vagina, "白带"))
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertEquals("灌洗状态要记下来", "刚灌洗", fieldOf(cycle, "灌洗状态"))
  }

  @Test
  fun 正文写了棉棒采样就留下痕迹() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚去做妇科检查，医生用棉棒取了样。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("要留下采样痕迹：$vagina", fieldOf(vagina, "采样痕迹").orEmpty().contains("棉棒"))
  }

  @Test
  fun 正文写了塞春药就按强度定档() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚被塞进一根强效催情媚药栓。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    val drug = gaugeOf(vagina, "药物残留")
    assertNotNull("要记下药物残留：$vagina", drug)
    assertTrue("强效药要落在高档：$drug", drug!! >= 80)
  }

  @Test
  fun 正文写了把药洗掉就清零() {
    val spec = spec()
    val drugged = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：0/100 无｜药物残留：70/100 催情膏"))),
    )
    val after = run(spec, drugged, storyText = "林岚把药洗掉，又冲干净了。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("洗掉以后不该还有药", 0, gaugeOf(vagina, "药物残留"))
  }

  // ---------------- 六、跨卡联动 ----------------

  @Test
  fun 固体异物滞留久了刺激与痛感自己涨() {
    val spec = spec()
    val stuck = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜刺激：0/100 无"))),
    )
    // 滞留按小时算：一轮一小时，塞够八小时才开始上刺激与痛感
    var entries = stuck
    repeat(12) { index ->
      val after = run(spec, entries, round = index + 1, storyText = "林岚把棉条忘了，棉条还留在里面。").entries
      entries = after
    }
    val vagina = statusOf(entries.first(), "phys-vagina").orEmpty()
    assertTrue("滞留久了要有刺激：$vagina", (gaugeOf(vagina, "刺激") ?: 0) > 0)
    val feel = statusOf(entries.first(), "phys-feel").orEmpty()
    assertTrue("滞留久了要有痛感：$feel", (gaugeOf(feel, "痛感") ?: 0) > 0)
  }

  @Test
  fun 快感到高位长度临时变长运动状态跟着走() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "快感：85 剧烈", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val form = statusOf(after, "phys-form").orEmpty()
    val length = fieldOf(form, "长度")?.removeSuffix("cm")?.toDoubleOrNull()
    assertNotNull("长度要记着：$form", length)
    assertTrue("兴奋时长度要在基线之上：$form", length!! > 7.0)
    assertTrue("运动状态要跟着走：$form", fieldOf(form, "运动状态") != "静止")
  }

  @Test
  fun 内裤太紧又潮湿摩擦闷热会涨并传到刺激() {
    val spec = spec()
    val tight = listOf(
      entry(
        organs = listOf(
          organ("phys-vulva", "阴道口", "防护用品：50/100 日用卫生巾｜内裤松紧：90/100 紧绷勒痕｜外阴潮湿：70/100 湿黏｜摩擦闷热：0/100 舒适"),
          organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：0/100 无｜刺激：0/100 无"),
        ),
      ),
    )
    // 摩擦闷热按小时攒：紧缚加潮湿，一轮顶两小时
    var entries = tight
    repeat(12) { index ->
      entries = run(spec, entries, round = index + 1, storyText = "林岚穿着紧绷的内裤走动了一下午。").entries
    }
    val vulva = statusOf(entries.first(), "phys-vulva").orEmpty()
    val friction = gaugeOf(vulva, "摩擦闷热") ?: 0
    assertTrue("摩擦闷热要涨：$vulva", friction > 0)
    val vagina = statusOf(entries.first(), "phys-vagina").orEmpty()
    assertTrue("闷热要传到刺激：$vagina", (gaugeOf(vagina, "刺激") ?: 0) > 0)
  }

  @Test
  fun 药物会自己散掉() {
    val spec = spec()
    val drugged = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：0/100 无｜药物残留：60/100 催情膏"))),
    )
    val after = run(spec, drugged, round = 1, dateKey = DAY_ONE).entries.first()
    val drug = gaugeOf(statusOf(after, "phys-vagina").orEmpty(), "药物残留")
    assertNotNull(drug)
    assertTrue("药要自己散一点：$drug", drug!! < 60)
  }

  @Test
  fun 病变不会自己好() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "妇科病变：霉菌性", "c1"))
    val first = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE, answers = answers).entries
    val second = run(spec, first, round = 2, dateKey = DAY_ONE).entries
    val cycle = statusOf(second.first(), "phys-cycle").orEmpty()
    assertTrue("病变要记下来：$cycle", fieldOf(cycle, "妇科病变").orEmpty().contains("霉菌"))
    val feel = statusOf(second.first(), "phys-feel").orEmpty()
    assertTrue("病变不适还在：$feel", (gaugeOf(feel, "病变不适") ?: 0) > 0)
  }

  // ---------------- 七、锁与通道 ----------------

  @Test
  fun 处女膜完全破裂之后锁住模型再说完整也不改() {
    val spec = spec()
    val first = run(
      spec,
      listOf(entry()),
      answers = listOf(answer("phys.state", "处女膜状态：完全破裂", "c1")),
    ).entries
    val form = statusOf(first.first(), "phys-form").orEmpty()
    assertEquals("完全破裂", fieldOf(form, "处女膜"))
    val second = run(
      spec,
      first,
      round = 2,
      answers = listOf(answer("phys.state", "处女膜状态：完整", "c1")),
    ).entries
    val form2 = statusOf(second.first(), "phys-form").orEmpty()
    assertEquals("锁住之后模型说了也不算", "完全破裂", fieldOf(form2, "处女膜"))
  }

  @Test
  fun 收到死亡消息就冻结() {
    val spec = spec()
    val messages: Map<String, List<Map<String, Any?>>> = mapOf(
      "digest.events" to listOf<Map<String, Any?>>(
        linkedMapOf("channel" to "digest.events", "text" to "林岚：死亡（饿死）"),
      ),
    )
    val after = run(spec, listOf(entry()), messages = messages).entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("别的插件说死了就标已死亡：$cycle", cycle.contains("已死亡"))
    val again = run(spec, listOf(after), round = 2, messages = messages).entries.first()
    assertEquals("死了之后不再变", cycle, statusOf(again, "phys-cycle"))
  }

  @Test
  fun 正文里写了死了就冻结而且数值留着() {
    val spec = spec()
    val first = run(spec, listOf(entry()), storyText = "林岚今天来了月经。").entries
    val after = run(spec, first, round = 2, storyText = "林岚死了。").entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("周期卡要标已死亡：$cycle", cycle.contains("已死亡"))
    assertTrue("死前的数要留着，不能抹掉：$cycle", cycle.contains("周期第"))
    val again = run(spec, listOf(after), round = 3, storyText = "林岚死了。").entries.first()
    assertEquals("死了之后不再变", cycle, statusOf(again, "phys-cycle"))
  }

  @Test
  fun 角色名和正文里的写法不一样时正文照样算数() {
    val spec = spec()
    val english = entry(id = "c1", name = "Lin Lan")
    val after = run(spec, listOf(english), storyText = "医生用棉棒给林岚取了宫颈刮片。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("名字对不上也不能把正文丢了：$vagina", fieldOf(vagina, "采样痕迹").orEmpty().contains("棉棒"))
  }

  @Test
  fun 正文写了换了新卫生巾就重置饱和度与佩戴时长() {
    val spec = spec()
    val wearing = listOf(
      entry(
        organs = listOf(
          organ("phys-vulva", "阴道口", "防护用品：70/100 日用卫生巾｜内裤松紧：45/100 合身"),
          organ("phys-ledger", "生理账本", "佩戴时长：4"),
        ),
      ),
    )
    val after = run(spec, wearing, storyText = "林岚换了新卫生巾。").entries.first()
    val vulva = statusOf(after, "phys-vulva").orEmpty()
    assertEquals("新卫生巾是刚换的：$vulva", 5, gaugeOf(vulva, "防护用品"))
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("佩戴时长要归零", "0", fieldOf(ledger, "佩戴时长"))
  }

  @Test
  fun 正文写了脱下内裤就清松紧与护垫() {
    val spec = spec()
    val wearing = listOf(
      entry(
        organs = listOf(
          organ("phys-vulva", "阴道口", "防护用品：40/100 日用卫生巾｜内裤松紧：60/100 合身"),
          organ("phys-ledger", "生理账本", "用品类型：日用卫生巾｜佩戴时长：3"),
        ),
      ),
    )
    val after = run(spec, wearing, storyText = "林岚脱下内裤。").entries.first()
    val vulva = statusOf(after, "phys-vulva").orEmpty()
    assertEquals("脱了内裤就没有松紧了：$vulva", 0, gaugeOf(vulva, "内裤松紧"))
    assertEquals("护垫挂不住，一起清掉：$vulva", 0, gaugeOf(vulva, "防护用品"))
  }

  @Test
  fun 正文写了顶到宫颈口只是触到不算进子宫() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚被顶到了宫颈口，子宫深处一阵酸胀。").entries.first()
    val form = statusOf(after, "phys-form").orEmpty()
    assertEquals("触到宫颈口：$form", "宫颈口", fieldOf(form, "深度极限"))
    assertEquals("宫颈被顶开：$form", "被顶开", fieldOf(form, "宫颈口状态"))
    val feel = statusOf(after, "phys-feel").orEmpty()
    assertTrue("子宫压迫感要涨：$feel", (gaugeOf(feel, "子宫压迫感") ?: 0) > 0)
  }

  @Test
  fun 正文写了顶进子宫才算进到子宫下段() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚被顶进了子宫，宫颈口被撑开。").entries.first()
    val form = statusOf(after, "phys-form").orEmpty()
    assertEquals("真的进去了：$form", "已进入子宫下段", fieldOf(form, "深度极限"))
    assertEquals("宫颈被插着：$form", "被插入", fieldOf(form, "宫颈口状态"))
    assertTrue("子宫腔里要记着东西：$form", fieldOf(form, "子宫腔内异物") != "无")
  }

  @Test
  fun 模型说未写就当没有不能当成有值() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "液体异物：未写", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("未写就是没有：$vagina", 0, gaugeOf(vagina, "液体异物"))
  }

  @Test
  fun 模型的解释不会把卡片撑成一长串() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "固体异物：棉条 加厚棉柔 被挤得更贴", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    val name = fieldOf(vagina, "固体异物").orEmpty()
    assertTrue("名字要短：$name", name.length <= 14)
  }

  @Test
  fun 模型把喝下去的水写进液体异物要丢掉() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "液体异物：饮冷水三口 40", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("喝的水不算体内异物：$vagina", 0, gaugeOf(vagina, "液体异物"))
    assertTrue("名字也不该留下：$vagina", !fieldOf(vagina, "液体异物").orEmpty().contains("冷水"))
  }

  @Test
  fun 模型把穿在外面的卫生巾写进固体异物要丢掉() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "固体异物：换新卫生巾 30", "c1"))
    val after = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("卫生巾不在体内：$vagina", 0, gaugeOf(vagina, "固体异物"))
  }

  @Test
  fun 卡上早就写着的脏数据读回来时要洗掉() {
    val spec = spec()
    val dirty = listOf(
      entry(
        organs = listOf(
          organ(
            "phys-vagina",
            "阴道环境",
            "固体异物：30/100 换新卫生巾｜液体异物：40/100 饮冷水三口｜滞留时间：1小时",
          ),
        ),
      ),
    )
    val after = run(spec, dirty).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("旧卡上的脏固体要洗掉：$vagina", 0, gaugeOf(vagina, "固体异物"))
    assertEquals("旧卡上的脏液体要洗掉：$vagina", 0, gaugeOf(vagina, "液体异物"))
  }

  @Test
  fun 账本里最近清洗只留日期不塞日历id() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚用温水灌洗了阴道。").entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("只留日期标签：$ledger", "2026-1-5", fieldOf(ledger, "最近清洗"))
    assertTrue("最近清洗不该带日历id：$ledger", !fieldOf(ledger, "最近清洗").orEmpty().contains("cal-1"))
  }

  @Test
  fun 派生层的字段由插件自己算模型说了也要正文写到才算() {
    val spec = spec()
    val answers = listOf(answer("phys.state", "气味：香水味", "c1"))
    val withoutStory = run(spec, listOf(entry()), answers = answers).entries.first()
    val vagina = statusOf(withoutStory, "phys-vagina").orEmpty()
    assertTrue("正文没写气味，模型说了也不认：$vagina", fieldOf(vagina, "气味") == null)
    val withStory = run(
      spec,
      listOf(entry()),
      answers = answers,
      storyText = "林岚身上有一股香水味。",
    ).entries.first()
    val vagina2 = statusOf(withStory, "phys-vagina").orEmpty()
    assertEquals("正文写到了就认模型的：$vagina2", "香水味", fieldOf(vagina2, "气味"))
  }

  @Test
  fun 平时为空的极端字段不占地方出了事才出现() {
    val spec = spec()
    val after = run(spec, listOf(entry())).entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("没采样就不该显示采样痕迹：$vagina", fieldOf(vagina, "采样痕迹") == null)
    assertTrue("没尿道异物就不该显示：$vagina", fieldOf(vagina, "尿道异物") == null)
    val sampled = run(spec, listOf(after), round = 2, storyText = "医生用棉棒给林岚取了样。").entries.first()
    val vagina2 = statusOf(sampled, "phys-vagina").orEmpty()
    assertTrue("采了样就要显示：$vagina2", fieldOf(vagina2, "采样痕迹") != null)
  }

  @Test
  fun 没有液体就不显示液体的粘度与温度() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "医生用棉棒给林岚取了样。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("液体是 0，粘度不该上卡：$vagina", fieldOf(vagina, "液体粘度") == null)
    assertTrue("液体是 0，温度不该上卡：$vagina", fieldOf(vagina, "液体温度") == null)
    val withLiquid = run(
      spec,
      listOf(entry(organs = listOf(organ("phys-vagina", "阴道环境", "液体异物：60/100 灌入液｜液体粘度：稀薄｜液体温度：热")))),
      storyText = "医生往林岚阴道里灌了温热的药水。",
    ).entries.first()
    val vagina2 = statusOf(withLiquid, "phys-vagina").orEmpty()
    assertTrue("有液体就该写粘度：$vagina2", fieldOf(vagina2, "液体粘度") == "稀薄")
    assertTrue("有液体就该写温度：$vagina2", fieldOf(vagina2, "液体温度") != null)
  }

  @Test
  fun 棉棒采样本身不会让微生态失衡() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "医生用棉棒给林岚取了样。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertTrue("采样只留痕不改菌群：$vagina", fieldOf(vagina, "微生态") == null)
    val sick = run(
      spec,
      listOf(entry(organs = listOf(organ("phys-cycle", "生殖周期", "阶段：卵泡期｜妇科病变：霉菌性")))),
      round = 2,
    ).entries.first()
    val vagina2 = statusOf(sick, "phys-vagina").orEmpty()
    assertEquals("真有病变才失衡：$vagina2", "菌群失衡", fieldOf(vagina2, "微生态"))
  }

  @Test
  fun 新字段会出现在卡上() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚的黏膜被擦伤了，器具一直撑着不放开。").entries.first()
    val vagina = statusOf(after, "phys-vagina").orEmpty()
    assertEquals("黏膜完整度：$vagina", "擦伤", fieldOf(vagina, "黏膜完整度"))
    val form = statusOf(after, "phys-form").orEmpty()
    assertEquals("固定扩张：$form", "是", fieldOf(form, "固定扩张"))
    assertTrue("宫颈撑开要记着：$form", fieldOf(form, "宫颈撑开") != null)
  }

  @Test
  fun 避孕节育状态跟着正文走还影响周期模式() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚今天开始口服短效避孕药。").entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertEquals("避孕节育：$cycle", "口服短效避孕药", fieldOf(cycle, "避孕节育"))
    assertEquals("周期模式：$cycle", "药物抑制", fieldOf(cycle, "周期模式"))
  }

  @Test
  fun 沾附物能写出混合的样子() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚的大腿上挂着血精混合的浊液。").entries.first()
    val vulva = statusOf(after, "phys-vulva").orEmpty()
    assertEquals("沾附物：$vulva", "血精混合", fieldOf(vulva, "沾附物"))
  }

  @Test
  fun 外衣与阴毛会加摩擦() {
    val spec = spec()
    var entries = listOf(
      entry(
        organs = listOf(
          organ("phys-vulva", "阴道口", "内裤松紧：80/100 偏紧｜摩擦闷热：0/100 舒适"),
        ),
      ),
    )
    repeat(6) { index ->
      entries = run(spec, entries, round = index + 1, storyText = "林岚穿着紧身牛仔裤。").entries
    }
    val vulva = statusOf(entries.first(), "phys-vulva").orEmpty()
    assertEquals("外衣压迫：$vulva", "紧身牛仔裤", fieldOf(vulva, "外衣压迫"))
    assertTrue("摩擦要更闷：$vulva", (gaugeOf(vulva, "摩擦闷热") ?: 0) > 0)
  }

  @Test
  fun 经血突然涌出来会记瞬时量() {
    val spec = spec()
    val after = run(spec, listOf(entry()), storyText = "林岚的月经突然大量涌出来。").entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("经血要有量：$cycle", (gaugeOf(cycle, "经血") ?: 0) > 0)
    assertTrue("瞬时量要记着：$cycle", (gaugeOf(cycle, "经血瞬时") ?: 0) > 0)
  }

  @Test
  fun 收到排尿消息就清掉残留尿液() {
    val spec = spec()
    val withUrine = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：0/100 无｜液体异物：0/100 无｜残留尿液：50/100 少量"))),
    )
    val messages: Map<String, List<Map<String, Any?>>> = mapOf(
      "digest.events" to listOf<Map<String, Any?>>(
        linkedMapOf("channel" to "digest.events", "text" to "林岚：饮水、排尿"),
      ),
    )
    val after = run(spec, withUrine, messages = messages).entries.first()
    assertEquals("排尿消息要清掉残留", 0, gaugeOf(statusOf(after, "phys-vagina").orEmpty(), "残留尿液"))
  }

  @Test
  fun 要紧的变化会发到自己的通道上() {
    val spec = spec()
    val run = run(
      spec,
      listOf(entry()),
      answers = listOf(answer("phys.state", "固体异物：遗留棉条 40", "c1")),
    )
    assertTrue("要发消息：${run.messages}", run.messages.isNotEmpty())
    val text = run.messages.first().text
    assertTrue("消息里要写清楚：$text", text.contains("固体异物"))
    val bus = PluginBus()
    assertEquals(1, bus.publish(spec, run.messages))
  }

  @Test
  fun 五张卡在面板上排得出来() {
    val spec = spec()
    val after = run(spec, listOf(entry())).entries.first()
    listOf("phys-cycle", "phys-vagina", "phys-form", "phys-feel", "phys-vulva").forEach { id ->
      val status = statusOf(after, id).orEmpty()
      val parsed = parsePluginStatus(status)
      assertTrue(
        "$id 要能拆出内容：$status",
        parsed.pairs.isNotEmpty() || parsed.gauges.isNotEmpty() || parsed.text.isNotEmpty(),
      )
    }
    val cycle = parsePluginStatus(statusOf(after, "phys-cycle").orEmpty())
    assertTrue("激素影响要画成小进度条", cycle.gauges.any { it.key == "激素影响" })
    assertTrue("阶段要是一行键值对", cycle.pairs.any { it.first == "阶段" })
    val vagina = parsePluginStatus(statusOf(after, "phys-vagina").orEmpty())
    assertTrue("白带要画成小进度条", vagina.gauges.any { it.key == "白带" })
  }

  @Test
  fun 数值没大变就不发消息() {
    val spec = spec()
    val first = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries
    val again = run(spec, first, round = 2, dateKey = DAY_ONE)
    assertTrue("没有变化就不该刷屏：${again.messages}", again.messages.isEmpty())
  }

  // ---------------- 九、一轮处理得过来几个 ----------------

  /** 三个角色都带着棉条，正文里三个人都取了 */
  private fun threeWithTampon(): List<PluginEntry> {
    val cards = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))
    return listOf(
      entry(id = "c1", name = "林岚", organs = cards),
      entry(id = "c2", name = "周野", organs = cards),
      entry(id = "c3", name = "苏晚", organs = cards),
    )
  }

  @Test
  fun 一轮最多处理两个角色排不上的这轮不动她的卡() {
    val spec = spec()
    val story = "林岚取出了棉条。周野取出了棉条。苏晚取出了棉条。"
    val after = run(spec, threeWithTampon(), storyText = story).entries
    assertEquals("先处理的要清空", 0, gaugeOf(statusOf(after[0], "phys-vagina").orEmpty(), "固体异物"))
    assertEquals("先处理的要清空", 0, gaugeOf(statusOf(after[1], "phys-vagina").orEmpty(), "固体异物"))
    assertEquals(
      "排不上的这轮不动她的卡",
      40,
      gaugeOf(statusOf(after[2], "phys-vagina").orEmpty(), "固体异物"),
    )
  }

  @Test
  fun 排不上的角色下一轮就轮到她() {
    val spec = spec()
    val story = "林岚取出了棉条。周野取出了棉条。苏晚取出了棉条。"
    val second = run(spec, threeWithTampon(), round = 2, storyText = story).entries
    assertEquals(
      "这轮轮到周野",
      0,
      gaugeOf(statusOf(second[1], "phys-vagina").orEmpty(), "固体异物"),
    )
    assertEquals(
      "这轮轮到苏晚",
      0,
      gaugeOf(statusOf(second[2], "phys-vagina").orEmpty(), "固体异物"),
    )
    assertEquals(
      "林岚这轮排上了",
      40,
      gaugeOf(statusOf(second[0], "phys-vagina").orEmpty(), "固体异物"),
    )
  }

  @Test
  fun 正文里常驻的角色不会把等着的饿死() {
    val spec = spec()
    val cards = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：0/100 无"))
    val one = entry(id = "c1", name = "林岚", organs = cards)
    val two = entry(id = "c2", name = "周野", organs = cards)
    val three = entry(id = "c3", name = "苏晚", organs = cards)
    /* 苏晚这轮没出场，另外两个一直出场 */
    val story = "林岚取出了棉条。周野取出了棉条。"
    val after = run(spec, listOf(one, two, three), storyText = story).entries
    assertTrue(
      "正文里没出场的那位也得轮到：${after[2]}",
      statusOf(after[2], "phys-vagina") != null,
    )
  }

  // ---------------- 十、按真实时长算 ----------------

  /** 账本里的滞留小时数 */
  private fun retainHours(ledger: String): Double? =
    fieldOf(ledger, "固体滞留")?.toDoubleOrNull()

  @Test
  fun 宿主给了时刻就按时刻算过了多久() {
    val spec = spec()
    var entries = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条"))),
    )
    // 09:00 先记一次
    entries = run(spec, entries, round = 1, clockMinutes = 9 * 60).entries
    val first = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    assertNotNull("账本里要记滞留小时：${statusOf(entries.first(), "phys-ledger")}", first)
    // 14:00 又过了一轮：真实过了 5 小时，不能再按「一轮一小时」算
    entries = run(spec, entries, round = 2, clockMinutes = 14 * 60).entries
    val second = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    assertNotNull(second)
    assertTrue(
      "五小时该涨五小时左右：$first -> $second",
      second!! - first!! in 4.0..6.0,
    )
  }

  @Test
  fun 时刻被拨回也不能算出负的小时数() {
    val spec = spec()
    var entries = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条"))),
    )
    entries = run(spec, entries, round = 1, clockMinutes = 14 * 60).entries
    val before = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    // 时刻被拨回 08:00：时间倒流，但滞留不会倒退
    entries = run(spec, entries, round = 2, clockMinutes = 8 * 60).entries
    val after = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    assertNotNull(after)
    assertTrue("滞留不该变负：$after", after!! >= 0.0)
    assertTrue("滞留不该倒退：$before -> $after", after >= before!!)
  }

  @Test
  fun 换日期时滞留按整天算() {
    val spec = spec()
    var entries = listOf(
      entry(organs = listOf(organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条"))),
    )
    entries = run(spec, entries, round = 1, dateKey = DAY_ONE).entries
    val first = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    // 三天后：一天 24 小时，不能只按轮数算
    entries = run(spec, entries, round = 2, dateKey = "$CAL|2026-1-8").entries
    val after = retainHours(statusOf(entries.first(), "phys-ledger").orEmpty())
    assertNotNull(after)
    assertTrue(
      "跳三天该涨七十几个小时：$first -> $after",
      after!! - first!! > 60.0,
    )
  }

  @Test
  fun 卡上与账本都不出现负数() {
    val spec = spec()
    var entries = listOf(
      entry(
        organs = listOf(
          organ("phys-vagina", "阴道环境", "固体异物：40/100 棉条｜液体异物：30/100 精液"),
        ),
      ),
    )
    // 拨回时刻 + 往后推日期都来一遍，各种演化都走一遍
    val marks = listOf(
      1 to (8 * 60),
      2 to (14 * 60),
      3 to (7 * 60),
      4 to null,
    )
    marks.forEach { (round, clock) ->
      val dateKey = "$CAL|2026-1-${4 + round}"
      entries = run(spec, entries, round = round, dateKey = dateKey, clockMinutes = clock).entries
    }
    entries.first().let { entry ->
      organsOf(entry).forEach { organ ->
        val status = organ["status"].toString()
        val negative = Regex("""-?\d+/""").findAll(status).map { it.value }.filter { it.startsWith("-") }.toList()
        assertTrue("${organ["name"]} 不该有负数：$status", negative.isEmpty())
        // 账本里的数值字段也一样
        if (organ["id"] == "phys-ledger") {
          status.split('｜').forEach { part ->
            val text = part.substringAfter('：', "")
            if (text.startsWith("-")) {
              assertTrue("账本里不该有负数：$part", false)
            }
          }
        }
      }
    }
  }

  // ---------------- 十一、初潮与年龄 ----------------

  @Test
  fun 年纪太小就不该来月经() {
    val spec = spec()
    val after = run(spec, listOf(entry(summary = "她今年八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertEquals("八岁不该有月经", "未初潮", fieldOf(cycle, "阶段"))
    assertEquals("经血要归零", 0, gaugeOf(cycle, "经血"))
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("账本里要记下年龄", "8", fieldOf(ledger, "年龄"))
    assertEquals("账本里要记未初潮", "1", fieldOf(ledger, "未初潮"))
  }

  @Test
  fun 成年角色会抽一个初潮日期() {
    val spec = spec()
    val after = run(spec, listOf(entry(summary = "她今年二十八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("年龄要记上", "28", fieldOf(ledger, "年龄"))
    assertEquals("成年了就不是未初潮", "0", fieldOf(ledger, "未初潮"))
    val date = fieldOf(ledger, "初潮日期")
    assertNotNull("要写初潮日期：$ledger", date)
    assertTrue("初潮日期要像个日期：$date", date!!.contains('-'))
    val cycle = statusOf(after, "phys-cycle").orEmpty()
    assertTrue("成年角色不该是未初潮：$cycle", fieldOf(cycle, "阶段") != "未初潮")
  }

  @Test
  fun 同一个角色每次抽到的初潮日期都一样() {
    val spec = spec()
    val first = run(spec, listOf(entry(summary = "她今年二十八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val second = run(spec, listOf(entry(summary = "她今年二十八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    assertEquals(
      "初潮日期要稳定",
      fieldOf(statusOf(first, "phys-ledger").orEmpty(), "初潮日期"),
      fieldOf(statusOf(second, "phys-ledger").orEmpty(), "初潮日期"),
    )
  }

  @Test
  fun 没写年龄也按成年女性处理() {
    val spec = spec()
    val after = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("不知道年龄就是 0", "0", fieldOf(ledger, "年龄"))
    assertEquals("不知道年龄也按已经来过几年处理", "0", fieldOf(ledger, "未初潮"))
  }

  @Test
  fun 九岁还没到初潮的年纪() {
    val spec = spec()
    val after = run(spec, listOf(entry(summary = "她今年九岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    assertEquals("九岁的年纪要记上", "9", fieldOf(ledger, "年龄"))
    // 抽到的初潮年龄在正常区间里，但那一天还没到，所以还没来过月经
    val drawn = fieldOf(ledger, "初潮年龄")?.toIntOrNull()
    assertNotNull("要抽一个初潮年龄：$ledger", drawn)
    assertTrue("初潮年龄该落在十一到十五之间：$drawn", drawn in 11..15)
    assertEquals("初潮日还没到", "1", fieldOf(ledger, "未初潮"))
    assertEquals("还没初潮", "未初潮", fieldOf(statusOf(after, "phys-cycle").orEmpty(), "阶段"))
    // 初潮日定在今年之后
    val year = yearOf(fieldOf(ledger, "初潮日期").orEmpty())
    assertTrue("初潮日该在今年之后：${fieldOf(ledger, "初潮日期")}", (year ?: 0) > 2026)
  }

  @Test
  fun 成年角色的初潮年龄落在正常区间里() {
    val spec = spec()
    val after = run(spec, listOf(entry(summary = "她今年二十八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val ledger = statusOf(after, "phys-ledger").orEmpty()
    val drawn = fieldOf(ledger, "初潮年龄")?.toIntOrNull()
    assertNotNull("要抽一个初潮年龄：$ledger", drawn)
    assertTrue("初潮年龄该落在十一到十五之间：$drawn", drawn in 11..15)
    assertEquals("成年了就是已经来过月经", "0", fieldOf(ledger, "未初潮"))
    // 初潮那一年比今年早：她早就来过月经了
    val year = yearOf(fieldOf(ledger, "初潮日期").orEmpty())
    assertTrue("初潮日该在今年之前：${fieldOf(ledger, "初潮日期")}", (year ?: 9999) < 2026)
  }

  /** 日历里的日期键是「cal-1|2026-1-5」，只取年份那一份 */
  private fun yearOf(dateKey: String): Int? =
    dateKey.substringAfter('|').substringBefore('-').toIntOrNull()

  // ---------------- 十二、生理日历 ----------------

  @Test
  fun 生理日历往后写了一个月() {
    val spec = spec()
    val after = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries.first()
    val calendar = statusOf(after, "phys-calendar").orEmpty()
    assertTrue("要写出日历：$calendar", calendar.isNotEmpty())
    val days = calendar.split('｜')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
    assertEquals("一个月三十天", 30, days.size)
    days.forEach { day ->
      assertTrue("每一行都要是「日期：状态」：$day", day.contains("："))
      assertTrue("日期要像日期：$day", Regex("""\d{1,4}-\d{1,2}-\d{1,2}""").containsMatchIn(day))
    }
  }

  @Test
  fun 生理日历里的状态都是认得的那些() {
    val spec = spec()
    val after = run(spec, listOf(entry()), round = 1, dateKey = DAY_ONE).entries.first()
    val calendar = statusOf(after, "phys-calendar").orEmpty()
    val states = calendar.split('｜')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .map { it.substringAfter("：") }
      .toSet()
    val allowed = setOf("经期", "易孕期", "排卵日", "卵泡期", "黄体期", "未初潮")
    states.forEach { state ->
      assertTrue("不认识的状态「$state」", state in allowed)
    }
  }

  @Test
  fun 未初潮的角色日历上写的是未初潮() {
    val spec = spec()
    val after = run(spec, listOf(entry(summary = "她今年八岁")), round = 1, dateKey = DAY_ONE).entries.first()
    val calendar = statusOf(after, "phys-calendar").orEmpty()
    assertTrue("日历上要写未初潮：$calendar", calendar.contains("未初潮"))
  }

  @Test
  fun 插件声明了生理日历这个面板() {
    val spec = spec()
    val calendar = spec.panels.firstOrNull { it.id == "calendar" }
    assertNotNull("插件要声明 calendar 面板：${spec.panels.map { it.id }}", calendar)
    assertEquals("生理日历", calendar!!.title)
  }

  // ---------------- 十三、运行日志的来源 ----------------

  @Test
  fun 运行来源的取值只有正文与互动两种() {
    assertEquals("story", PluginRunSources.STORY)
    assertEquals("interactive", PluginRunSources.INTERACTIVE)
  }

  @Test
  fun 运行记录默认算正文轮触发() {
    val run = PluginRun(pluginId = "p1", pluginName = "生理系统", panel = "character")
    assertEquals("没有来源字段的旧记录要落到正文轮", PluginRunSources.STORY, run.source)
  }

  @Test
  fun 旧运行记录没有来源字段时反序列化也落到正文轮() {
    // 旧记录里根本没有 source 这个键：反序列化时必须落到默认值 story，
    // 不然升级之后旧日志会显示成「没有来源」
    val legacy = """{"pluginId":"p1","pluginName":"生理系统","panel":"character","ok":true,"changed":1,"at":1}"""
    val run = AppJson.decodeFromString(PluginRun.serializer(), legacy)
    assertEquals(PluginRunSources.STORY, run.source)
  }
}
