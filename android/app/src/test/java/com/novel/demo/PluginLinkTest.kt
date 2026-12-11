package com.novel.demo

import com.novel.demo.data.Character
import com.novel.demo.plugin.PluginAsk
import com.novel.demo.plugin.PluginAskEngine
import com.novel.demo.plugin.PluginAskRunner
import com.novel.demo.plugin.PluginAskScopes
import com.novel.demo.plugin.PluginBus
import com.novel.demo.plugin.PluginChannels
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginMessage
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件的新能力：自己问模型、插件之间互相通信。
 *
 * 这里测的是宿主这一侧：
 * - 问出来的问题对不对、答案归一化对不对、问失败了会不会把插件带崩；
 * - 消息能不能送到该送的人手里、有没有越权发消息；
 * - 脚本返回消息的新写法，旧的数组写法还能不能用。
 */
class PluginLinkTest {

  private companion object {
    const val CAL = "cal-1"
    const val DAY_ONE = "$CAL|2026-1-5"
  }

  // ---------------- 小工具 ----------------

  private fun key(day: Int): String = "$CAL|2026-1-$day"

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
      bindings = draft.bindings,
      panels = draft.panels,
      asks = draft.asks,
      channels = draft.channels,
    )
  }

  private fun character(
    id: String = "c1",
    name: String = "林岚",
    tags: List<String> = emptyList(),
  ): Character = Character(
    id = id,
    name = name,
    role = "主角",
    summary = "",
    organs = emptyList(),
    tags = tags,
  )

  private fun characterEntry(
    id: String = "c1",
    name: String = "林岚",
    tags: List<String> = emptyList(),
    organs: List<Map<String, Any?>> = emptyList(),
    summary: String = "",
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

  private fun organStatusOf(entry: PluginEntry, id: String): String? =
    (entry["organs"] as? List<*>)
      ?.mapNotNull { it as? Map<*, *> }
      ?.firstOrNull { it["id"] == id }
      ?.get("status")
      ?.toString()

  private fun fieldOf(status: String, key: String): String? =
    status.split('｜')
      .map { it.trim() }
      .firstOrNull { it.startsWith("$key：") }
      ?.substringAfter("$key：")
      ?.trim()

  /** 跑一遍插件脚本，返回跑完之后的条目 */
  private fun runPlugin(
    spec: PluginSpec,
    entries: List<PluginEntry>,
    round: Int,
    dateKey: String,
    storyText: String = "",
    extra: Map<String, Any?> = emptyMap(),
  ): List<PluginEntry> {
    val ctx = mapOf<String, Any?>(
      "currentDateKey" to dateKey,
      "calendars" to listOf(
        mapOf("id" to CAL, "name" to "主历", "monthsPerYear" to 12, "daysPerMonth" to 30),
      ),
      "storyText" to storyText,
    ) + extra
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, round, context = ctx)
    assertTrue("脚本应当跑通，实际：${outcome.message}", outcome.ok)
    return outcome.entries
  }

  private fun askSpec(
    vararg asks: PluginAsk,
    channels: PluginChannels = PluginChannels(),
  ): PluginSpec = PluginSpec(
    id = "ask",
    name = "会提问的插件",
    language = "js",
    script = "function transform(input) { return input.entries; }",
    targets = listOf(PluginPanels.CHARACTER),
    asks = asks.toList(),
    channels = channels,
  )

  // ---------------- 一、插件问模型 ----------------

  @Test
  fun 没有正文就不问模型() {
    val spec = askSpec(
      PluginAsk(key = "k", question = "{name} 喝水了吗？"),
    )
    val questions = PluginAskEngine.questionsOf(spec, listOf(character()), "")
    assertTrue("没有新情节就不该问模型", questions.isEmpty())
  }

  @Test
  fun 每个被绑定角色问一次且带上名字() {
    val spec = askSpec(
      PluginAsk(key = "k", question = "{name} 这一轮喝水了吗？"),
    )
    val bound = listOf(character(id = "c1", name = "林岚"), character(id = "c2", name = "周野"))
    val questions = PluginAskEngine.questionsOf(spec, bound, "正文里她渴得要命。")
    assertEquals("两个角色就要问两次", 2, questions.size)
    assertEquals("林岚", questions[0].characterName)
    assertTrue("问题里要带上角色名：${questions[0].prompt}", questions[0].prompt.contains("林岚"))
    assertTrue(questions[1].prompt.contains("周野"))
  }

  @Test
  fun 问题数量有上限() {
    val spec = askSpec(
      PluginAsk(key = "a", question = "问题 A"),
      PluginAsk(key = "b", question = "问题 B"),
      PluginAsk(key = "c", question = "问题 C"),
    )
    val bound = listOf(character(id = "c1"), character(id = "c2"), character(id = "c3"))
    val questions = PluginAskEngine.questionsOf(spec, bound, "一段正文。")
    assertTrue(
      "一轮不能问太多：${questions.size}",
      questions.size <= PluginAskEngine.MAX_QUESTIONS_PER_RUN,
    )
  }

  @Test
  fun 没有绑定角色时按项目问一次() {
    val spec = askSpec(
      PluginAsk(key = "k", question = "{name} 喝水了吗？"),
    )
    val questions = PluginAskEngine.questionsOf(spec, emptyList(), "一段正文。")
    assertEquals("没人可问就问一次项目级的", 1, questions.size)
    assertEquals("", questions[0].characterId)
  }

  @Test
  fun 回答归一化到声明的说法里() {
    val ask = PluginAsk(key = "k", question = "问题", choices = listOf("来了月经", "痛经", "没有"))
    assertEquals("来了月经", PluginAskEngine.parseAnswer(ask, "来了月经"))
    assertEquals("痛经", PluginAskEngine.parseAnswer(ask, "痛经"))
    assertEquals("没有", PluginAskEngine.parseAnswer(ask, "没有"))
    // 「没有」里也有个「有」：长的说法要先被认出来
    val short = PluginAsk(key = "k", question = "问题", choices = listOf("有", "没有"))
    assertEquals("没有", PluginAskEngine.parseAnswer(short, "没有"))
    // 没落在任何一个说法上：原样保留，交给脚本自己判断
    assertEquals("她喝了一大口水", PluginAskEngine.parseAnswer(ask, "她喝了一大口水"))
  }

  @Test
  fun 模型答不上来就当没答() = runBlocking {
    val spec = askSpec(PluginAsk(key = "k", question = "问题"))
    val runner = PluginAskRunner { _, _ -> "   " }
    val answers = runner.run(spec, listOf(character()), "一段正文。")
    assertTrue("模型没答就当没答案", answers.isEmpty())
  }

  @Test
  fun 模型调用失败不阻断插件() = runBlocking {
    val spec = askSpec(PluginAsk(key = "k", question = "问题"))
    val runner = PluginAskRunner { _, _ -> throw IllegalStateException("服务不可用") }
    val answers = runner.run(spec, listOf(character()), "一段正文。")
    assertTrue("问不到模型也不能把插件带崩", answers.isEmpty())
  }

  @Test
  fun 取消提问时异常往上抛() = runBlocking {
    val spec = askSpec(PluginAsk(key = "k", question = "问题"))
    val runner = PluginAskRunner { _, _ -> throw CancellationException("用户取消了") }
    var thrown = false
    try {
      runner.run(spec, listOf(character()), "一段正文。")
    } catch (cancellation: CancellationException) {
      thrown = true
    }
    assertTrue("取消要原样传上去", thrown)
  }

  @Test
  fun 答案要带上问的是谁() = runBlocking {
    val spec = askSpec(PluginAsk(key = "k", question = "问题"))
    val runner = PluginAskRunner { _, _ -> "喝了" }
    val answers = runner.run(spec, listOf(character(id = "c9", name = "周野")), "一段正文。")
    assertEquals(1, answers.size)
    assertEquals("k", answers[0].key)
    assertEquals("c9", answers[0].characterId)
    assertEquals("周野", answers[0].characterName)
    assertEquals("喝了", answers[0].value)
  }

  @Test
  fun 问模型只给正文不给项目里的其它东西() {
    val spec = askSpec(PluginAsk(key = "k", question = "问题"))
    val question = PluginAskEngine.questionsOf(spec, listOf(character()), "这一段正文。").first()
    val turns = PluginAskEngine.turnsOf(question, "这一段正文。")
    val text = turns.joinToString("\n") { it.content }
    assertTrue("正文要给模型看：$text", text.contains("这一段正文。"))
    assertFalse("不该把别的东西喂给模型：$text", text.contains("林岚"))
  }

  // ---------------- 二、插件之间通信 ----------------

  private fun linkSpec(
    id: String,
    publish: List<String> = emptyList(),
    subscribe: List<String> = emptyList(),
  ): PluginSpec = PluginSpec(
    id = id,
    name = id,
    language = "js",
    script = "function transform(input) { return input.entries; }",
    targets = listOf(PluginPanels.CHARACTER),
    channels = PluginChannels(publish = publish, subscribe = subscribe),
  )

  @Test
  fun 只能往自己声明发布的通道发消息() {
    val bus = PluginBus()
    val publisher = linkSpec("a", publish = listOf("ch1"))
    val taken = bus.publish(
      publisher,
      listOf(
        PluginMessage(channel = "ch1", text = "该发的"),
        PluginMessage(channel = "ch2", text = "不该发的"),
      ),
    )
    assertEquals("只有声明过的通道算数", 1, taken)
    assertEquals(1, bus.size())
  }

  @Test
  fun 只能收到自己订阅的通道的消息() {
    val bus = PluginBus()
    val publisher = linkSpec("a", publish = listOf("ch1"))
    val subscriber = linkSpec("b", subscribe = listOf("ch1"))
    val stranger = linkSpec("c", subscribe = listOf("ch9"))
    bus.publish(publisher, listOf(PluginMessage(channel = "ch1", text = "喂")))
    assertEquals("订阅的人收得到", 1, bus.messagesFor(subscriber).size)
    assertTrue("没订阅的人收不到", bus.messagesFor(stranger).isEmpty())
  }

  @Test
  fun 消息快照是普通数据() {
    val bus = PluginBus()
    val publisher = linkSpec("a", publish = listOf("ch1"))
    val subscriber = linkSpec("b", subscribe = listOf("ch1"))
    bus.publish(publisher, listOf(PluginMessage(channel = "ch1", text = "喂")))
    val snapshot = bus.snapshotFor(subscriber)
    val list = snapshot["ch1"]
    assertEquals("通道里有一条", 1, list?.size)
    assertEquals("喂", list?.first()?.get("text"))
    assertEquals("a", list?.first()?.get("from"))
  }

  @Test
  fun 发布方排在订阅方前面() {
    val subscriber = linkSpec("b", subscribe = listOf("ch1"))
    val publisher = linkSpec("a", publish = listOf("ch1"))
    val ordered = PluginBus.order(listOf(subscriber, publisher))
    assertEquals("发布方要先跑", listOf("a", "b"), ordered.map { it.id })
  }

  @Test
  fun 没有依赖时按原来的顺序() {
    val one = linkSpec("a")
    val two = linkSpec("b")
    val ordered = PluginBus.order(listOf(one, two))
    assertEquals(listOf("a", "b"), ordered.map { it.id })
  }

  @Test
  fun 依赖成环也不丢插件() {
    val a = linkSpec("a", publish = listOf("ch1"), subscribe = listOf("ch2"))
    val b = linkSpec("b", publish = listOf("ch2"), subscribe = listOf("ch1"))
    val ordered = PluginBus.order(listOf(a, b))
    assertEquals("两个插件都要跑到", 2, ordered.size)
    assertTrue(ordered.map { it.id }.containsAll(listOf("a", "b")))
  }

  // ---------------- 三、引擎：脚本怎么返回 ----------------

  private fun scriptSpec(script: String): PluginSpec = PluginSpec(
    id = "s",
    name = "s",
    language = "js",
    script = script,
    targets = listOf(PluginPanels.CHARACTER),
  )

  @Test
  fun 脚本返回对象时条目与消息都拿到() {
    val spec = scriptSpec(
      "function transform(input) { return { entries: input.entries, messages: [{channel: 'ch1', text: '喂'}] }; }",
    )
    val entries = listOf(characterEntry())
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, 1)
    assertTrue("脚本应当跑通：${outcome.message}", outcome.ok)
    assertEquals(1, outcome.entries.size)
    assertEquals(1, outcome.messages.size)
    assertEquals("ch1", outcome.messages[0].channel)
    assertEquals("喂", outcome.messages[0].text)
  }

  @Test
  fun 脚本返回数组时照旧能用() {
    val spec = scriptSpec("function transform(input) { return input.entries; }")
    val entries = listOf(characterEntry())
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, entries, 1)
    assertTrue("脚本应当跑通：${outcome.message}", outcome.ok)
    assertEquals(1, outcome.entries.size)
    assertTrue("老写法没有消息", outcome.messages.isEmpty())
  }

  @Test
  fun 消息不合法就丢掉() {
    val spec = scriptSpec(
      "function transform(input) { return { entries: input.entries, messages: " +
        "[{text: '没有通道'}, {channel: 'ch1', text: ''}, {channel: 'ch1', text: '好的'}] }; }",
    )
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, listOf(characterEntry()), 1)
    assertTrue(outcome.ok)
    assertEquals("只有完整的消息算数", 1, outcome.messages.size)
    assertEquals("好的", outcome.messages[0].text)
  }

  @Test
  fun 返回的东西不是条目数组就算失败() {
    val spec = scriptSpec("function transform(input) { return { nope: 1 }; }")
    val outcome = PluginEngine.run(spec, PluginPanels.CHARACTER, listOf(characterEntry()), 1)
    assertFalse("没有 entries 就该失败", outcome.ok)
    assertEquals("失败时条目原样退回", 1, outcome.entries.size)
  }

  // ---------------- 四、两个现成插件真的用上了 ----------------

  @Test
  fun 消化系统看模型问答把口渴清零() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}")),
    )
    // 正文里没写喝水，是模型问答告诉插件「她喝了水」
    val after = runPlugin(
      spec,
      listOf(entry),
      1,
      key(5),
      storyText = "她走在路上，什么也没做。",
      extra = mapOf(
        "answers" to listOf(
          mapOf(
            "key" to "digest.drink",
            "value" to "饮水",
            "raw" to "她喝了一大口水",
            "characterId" to "c1",
            "characterName" to "林岚",
          ),
        ),
      ),
    ).first()
    assertTrue(
      "模型问答说她喝了，口渴就该清零",
      organStatusOf(after, "digest-thirst").orEmpty().startsWith("0/100"),
    )
  }

  @Test
  fun 消化系统模型说没喝就不清零() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-hunger", "饥饿", "60/100｜明显饥饿｜日 ${key(5)}")),
    )
    val after = runPlugin(
      spec,
      listOf(entry),
      1,
      key(5),
      storyText = "她走在路上，什么也没做。",
      extra = mapOf(
        "answers" to listOf(
          mapOf(
            "key" to "digest.drink",
            "value" to "没喝",
            "raw" to "她没有喝水",
            "characterId" to "c1",
            "characterName" to "林岚",
          ),
        ),
      ),
    ).first()
    assertFalse(
      "模型说没喝，饥饿不该被清零",
      organStatusOf(after, "digest-hunger").orEmpty().startsWith("0/100"),
    )
  }

  @Test
  fun 消化系统模型复述选项时只认归一化后的那一个() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val entry = characterEntry(
      tags = listOf("消化系统"),
      organs = listOf(
        organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}"),
        organ("digest-hunger", "饥饿", "60/100｜明显饥饿｜日 ${key(5)}"),
      ),
    )
    // 模型把选项复述了一遍：宿主归一化后只认第一个，插件不能照单全收
    val after = runPlugin(
      spec,
      listOf(entry),
      1,
      key(5),
      storyText = "她走在路上，什么也没做。",
      extra = mapOf(
        "answers" to listOf(
          mapOf(
            "key" to "digest.drink",
            "value" to "饮水",
            "raw" to "饮水、进食、排便",
            "characterId" to "c1",
            "characterName" to "林岚",
          ),
        ),
      ),
    ).first()
    assertTrue(
      "口渴该清零",
      organStatusOf(after, "digest-thirst").orEmpty().startsWith("0/100"),
    )
    assertFalse(
      "饥饿不该跟着清零",
      organStatusOf(after, "digest-hunger").orEmpty().startsWith("0/100"),
    )
  }

  @Test
  fun 生理期把模型自建的同名器官收编成一条() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    // 模型自己写的器官：id 不是插件的，名字却是「生殖系统」
    val entry = characterEntry(
      tags = listOf("生理期"),
      organs = listOf(organ("模型自己写的id", "生殖系统", "参数种子：12345")),
    )
    val after = runPlugin(spec, listOf(entry), 1, key(5)).first()
    val organs = (after["organs"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
    assertEquals("同一个器官不能出现两条", 1, organs.size)
    assertEquals("收编之后用插件自己的 id", "cycle-state", organs[0]["id"])
    assertTrue(
      "收编之后参数还在，不会重抽：${organs[0]["status"]}",
      organs[0]["status"].toString().contains("参数种子：12345"),
    )
  }

  @Test
  fun 消化系统把这一轮的事发到通道上() {
    val spec = shippedSpec("/plugins/digest.auralore-plugin.json")
    val entry = characterEntry(
      id = "c1",
      name = "林岚",
      tags = listOf("消化系统"),
      organs = listOf(organ("digest-thirst", "口渴", "60/100｜明显口渴｜日 ${key(5)}")),
    )
    val outcome = PluginEngine.run(
      spec,
      PluginPanels.CHARACTER,
      listOf(entry),
      1,
      context = mapOf(
        "currentDateKey" to key(5),
        "storyText" to "林岚抓起杯子喝了一大口水。",
      ),
    )
    assertTrue(outcome.ok)
    assertTrue("要发出消息：${outcome.messages}", outcome.messages.isNotEmpty())
    val message = outcome.messages.first()
    assertEquals("digest.events", message.channel)
    assertTrue("消息里要说是谁：${message.text}", message.text.contains("林岚"))
    assertTrue("消息里要有事件：${message.text}", message.text.contains("饮水"))
    // 插件声明了发布这个通道，宿主才会收下
    val bus = PluginBus()
    assertEquals(1, bus.publish(spec, outcome.messages))
  }

  @Test
  fun 生理期收到死亡消息就不再推进周期() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val entry = characterEntry(tags = listOf("生理期"))
    val after = runPlugin(
      spec,
      listOf(entry),
      1,
      key(5),
      extra = mapOf(
        "messages" to mapOf(
          "digest.events" to listOf(
            mapOf(
              "channel" to "digest.events",
              "text" to "林岚：死亡（因脱水死亡）",
              "from" to "消化系统",
              "pluginId" to "digest",
            ),
          ),
        ),
      ),
    ).first()
    assertEquals("别的插件说死了，周期就停了", "已死亡", organStatusOf(after, "cycle-state"))
  }

  @Test
  fun 生理期看模型问答按月经期算() {
    val spec = shippedSpec("/plugins/cycle.auralore-plugin.json")
    val entry = characterEntry(tags = listOf("生理期"))
    val after = runPlugin(
      spec,
      listOf(entry),
      1,
      key(5),
      storyText = "这一段正文里什么都没写。",
      extra = mapOf(
        "answers" to listOf(
          mapOf(
            "key" to "cycle.story",
            "value" to "来了月经",
            "raw" to "来了月经",
            "characterId" to "c1",
            "characterName" to "林岚",
          ),
        ),
      ),
    ).first()
    val status = organStatusOf(after, "cycle-state").orEmpty()
    assertEquals("模型说她来了月经，就该是月经期", "月经期", fieldOf(status, "阶段"))
  }

  @Test
  fun 插件文件里的提问与通道都读得出来() {
    val digest = shippedSpec("/plugins/digest.auralore-plugin.json")
    assertTrue("消化系统应当声明了提问", digest.asks.isNotEmpty())
    assertEquals("digest.drink", digest.asks[0].key)
    assertTrue("提问里要带角色名", digest.asks[0].question.contains("{name}"))
    assertEquals(PluginAskScopes.BOUND, digest.asks[0].scope)
    assertTrue("消化系统要发布 digest.events", digest.channels.publish.contains("digest.events"))

    val cycle = shippedSpec("/plugins/cycle.auralore-plugin.json")
    assertTrue("生理期应当声明了提问", cycle.asks.isNotEmpty())
    assertTrue("生理期要订阅 digest.events", cycle.channels.subscribe.contains("digest.events"))
  }
}
