package com.novel.demo

import com.novel.demo.data.Character
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.novel.buildSystemPrompt
import com.novel.demo.plugin.PluginBinding
import com.novel.demo.plugin.PluginBindings
import com.novel.demo.plugin.PluginBindingTypes
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginGuard
import com.novel.demo.plugin.PluginPanel
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件的绑定与自带面板。
 *
 * 绑定由插件文件声明，宿主照着算：被绑定的角色才归它管，
 * 没绑定的角色，插件改了也要被驳回。
 * 面板显示这个插件在绑定角色身上留下的词条；这些词条也会进系统提示词，
 * 模型续写时看得见它们。
 */
class PluginBindingTest {

  private fun character(
    id: String,
    name: String,
    tags: List<String> = emptyList(),
    organs: List<Organ> = emptyList(),
  ) = Character(id = id, name = name, role = "主角", summary = "", organs = organs, tags = tags)

  private fun project(vararg characters: Character) = Project(
    id = "p",
    title = "测试",
    createdAt = 1,
    updatedAt = 1,
    characters = characters.toList(),
  )

  private fun spec(
    bindings: List<PluginBinding>,
    panels: List<PluginPanel> = emptyList(),
    enabled: Boolean = true,
  ) = PluginSpec(
    id = "p1",
    name = "消化系统",
    script = "function transform(input) { return input.entries; }",
    targets = listOf(PluginPanels.CHARACTER),
    bindings = bindings,
    panels = panels,
    enabled = enabled,
  )

  @Test
  fun `按标签绑定只认带这个标签的角色`() {
    val project = project(
      character("c1", "林岚", tags = listOf("消化系统")),
      character("c2", "小满", tags = listOf("主角")),
    )
    val spec = spec(listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")))
    assertEquals(listOf("林岚"), PluginBindings.boundNames(project, spec))
  }

  @Test
  fun `可以按人物名绑定`() {
    val project = project(character("c1", "林岚"), character("c2", "小满"))
    val spec = spec(listOf(PluginBinding(type = PluginBindingTypes.CHARACTER, value = "小满")))
    assertEquals(listOf("小满"), PluginBindings.boundNames(project, spec))
  }

  @Test
  fun `绑定全部时人人都算`() {
    val project = project(character("c1", "林岚"), character("c2", "小满"))
    val spec = spec(listOf(PluginBinding(type = PluginBindingTypes.ALL)))
    assertEquals(listOf("林岚", "小满"), PluginBindings.boundNames(project, spec))
  }

  @Test
  fun `没声明绑定就没人被绑定`() {
    val project = project(character("c1", "林岚", tags = listOf("消化系统")))
    assertTrue(PluginBindings.boundNames(project, spec(emptyList())).isEmpty())
  }

  @Test
  fun `同一个角色只算一次`() {
    val project = project(character("c1", "林岚", tags = listOf("消化系统", "主角")))
    val spec = spec(
      listOf(
        PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统"),
        PluginBinding(type = PluginBindingTypes.CHARACTER, value = "林岚"),
      ),
    )
    assertEquals(listOf("林岚"), PluginBindings.boundNames(project, spec))
  }

  @Test
  fun `面板只显示这个插件自己写的那几项`() {
    val project = project(
      character(
        "c1",
        "林岚",
        tags = listOf("消化系统"),
        organs = listOf(
          Organ(id = "digest-thirst", name = "口渴", status = "30/100｜明显口渴"),
          Organ(id = "cycle-state", name = "生殖系统", status = "周期第3天"),
        ),
      ),
    )
    val spec = spec(
      listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")),
      listOf(
        PluginPanel(
          id = "digestion",
          title = "消化状态",
          fields = listOf("organs"),
          items = listOf("digest-thirst"),
        ),
      ),
    )
    val rows = PluginBindings.panelRows(project, spec, spec.panels.first())
    assertEquals(1, rows.size)
    val organs = rows.first().fields["organs"].orEmpty()
    assertTrue(organs.contains("口渴"))
    assertFalse("别的插件的器官不该混进来", organs.contains("生殖系统"))
  }

  @Test
  fun `面板没声明器官字段时一条器官都不摆`() {
    val project = project(
      character(
        "c1",
        "林岚",
        tags = listOf("消化系统"),
        organs = listOf(Organ(id = "digest-thirst", name = "口渴", status = "30/100｜明显口渴")),
      ),
    )
    val spec = spec(
      listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")),
      listOf(PluginPanel(id = "digestion", title = "消化状态", fields = listOf("summary", "tags"))),
    )
    val row = PluginBindings.panelRows(project, spec, spec.panels.first()).first()
    assertTrue("面板只显示自己声明的字段", row.organs.isEmpty())
    assertFalse(row.fields.containsKey("organs"))
    assertTrue(row.fields.containsKey("tags"))
  }

  @Test
  fun `宿主按绑定拦截：没绑定的角色不许改`() {
    val project = project(
      character("c1", "林岚", tags = listOf("消化系统")),
      character("c2", "小满"),
    )
    val spec = spec(listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")))
    val before = listOf(
      linkedMapOf<String, Any?>("id" to "c1", "name" to "林岚", "summary" to "原样"),
      linkedMapOf<String, Any?>("id" to "c2", "name" to "小满", "summary" to "原样"),
    )
    val after = before.map { entry ->
      LinkedHashMap(entry).apply { this["summary"] = "插件改过了" }
    }
    val verdict = PluginGuard.enforce(
      spec,
      PluginPanels.CHARACTER,
      before,
      after,
      PluginBindings.scopeOf(project, spec),
    )
    assertEquals("只有被绑定的角色能改", 1, verdict.accepted)
    assertTrue(verdict.reasons.any { it.contains("小满") })
    assertEquals("原样", verdict.entries.first { it["id"] == "c2" }["summary"])
  }

  @Test
  fun `没动过的人不算越界`() {
    val project = project(
      character("c1", "林岚", tags = listOf("消化系统")),
      character("c2", "小满"),
    )
    val spec = spec(listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")))
    val before = listOf(
      linkedMapOf<String, Any?>("id" to "c1", "name" to "林岚", "summary" to "原样"),
      linkedMapOf<String, Any?>("id" to "c2", "name" to "小满", "summary" to "原样"),
    )
    // 脚本只动了被绑定的那个，小满原样带回来了
    val after = listOf(
      LinkedHashMap(before[0]).apply { this["summary"] = "插件改过了" },
      before[1],
    )
    val verdict = PluginGuard.enforce(
      spec,
      PluginPanels.CHARACTER,
      before,
      after,
      PluginBindings.scopeOf(project, spec),
    )
    assertEquals("只算改了的那一个", 1, verdict.accepted)
    assertEquals("没碰过的人不该算越界", 0, verdict.rejected)
    assertTrue(verdict.reasons.none { it.contains("小满") })
  }

  @Test
  fun `没声明绑定的插件不受绑定限制`() {
    val project = project(character("c1", "林岚"), character("c2", "小满"))
    val spec = spec(emptyList())
    val before = listOf(
      linkedMapOf<String, Any?>("id" to "c1", "summary" to "原样"),
      linkedMapOf<String, Any?>("id" to "c2", "summary" to "原样"),
    )
    val after = before.map { entry ->
      LinkedHashMap(entry).apply { this["summary"] = "插件改过了" }
    }
    val verdict = PluginGuard.enforce(spec, PluginPanels.CHARACTER, before, after, null)
    assertEquals(2, verdict.accepted)
  }

  @Test
  fun `运行记录能看出这一轮改动了谁`() {
    val project = project(character("c1", "林岚"), character("c2", "小满"))
    val before = listOf(
      linkedMapOf<String, Any?>("id" to "c1", "summary" to "原样"),
      linkedMapOf<String, Any?>("id" to "c2", "summary" to "原样"),
    )
    val after = listOf(
      linkedMapOf<String, Any?>("id" to "c1", "summary" to "改了"),
      linkedMapOf<String, Any?>("id" to "c2", "summary" to "原样"),
    )
    assertEquals(listOf("林岚"), PluginBindings.affectedCharacters(project, before, after))
  }

  @Test
  fun `插件给人物的词条会进系统提示词`() {
    val plugin = spec(
      listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")),
      listOf(
        PluginPanel(
          id = "digestion",
          title = "消化状态",
          fields = listOf("organs"),
          items = listOf("digest-thirst"),
        ),
      ),
    )
    val project = project(
      character(
        "c1",
        "林岚",
        tags = listOf("消化系统"),
        organs = listOf(Organ(id = "digest-thirst", name = "口渴", status = "30/100｜明显口渴")),
      ),
    ).copy(plugins = listOf(plugin))
    val prompt = buildSystemPrompt(project)
    assertTrue(prompt.contains("插件给角色留下的状态"))
    assertTrue(prompt.contains("林岚"))
    assertTrue(prompt.contains("30/100｜明显口渴"))
  }

  @Test
  fun `没打开的插件不进提示词`() {
    val plugin = spec(
      listOf(PluginBinding(type = PluginBindingTypes.TAG, value = "消化系统")),
      listOf(PluginPanel(id = "digestion", title = "消化状态", fields = listOf("organs"))),
      enabled = false,
    )
    val project = project(
      character(
        "c1",
        "林岚",
        tags = listOf("消化系统"),
        organs = listOf(Organ(id = "digest-thirst", name = "口渴", status = "30/100｜明显口渴")),
      ),
    ).copy(plugins = listOf(plugin))
    val prompt = buildSystemPrompt(project)
    assertFalse(prompt.contains("插件给角色留下的状态"))
  }

  @Test
  fun `插件文件里的绑定与面板读得出来也写得回去`() {
    val text = """
      {
        "format": "auralore-plugin",
        "name": "消化系统",
        "script": "function transform(input) { return input.entries; }",
        "bindings": [{"type": "tag", "value": "消化系统"}],
        "panels": [{"id": "digestion", "title": "消化状态", "fields": ["organs"], "items": ["digest-thirst"]}]
      }
    """.trimIndent()
    val draft = PluginCodec.parseDraft(text)
    assertNotNull(draft)
    assertEquals(1, draft!!.bindings.size)
    assertEquals(PluginBindingTypes.TAG, draft.bindings.first().type)
    assertEquals("消化系统", draft.bindings.first().value)
    assertEquals(1, draft.panels.size)
    assertEquals("消化状态", draft.panels.first().title)

    // 写回去再读一遍，绑定与面板不能丢
    val again = PluginCodec.parseDraft(PluginCodec.toText(draft.toSpec()))
    assertNotNull(again)
    assertEquals(draft.bindings, again!!.bindings)
    assertEquals(draft.panels, again.panels)
  }

  @Test
  fun `绑定写成字符串就是按这个标签`() {
    val text = """
      {"name":"测试","script":"function transform(input){return input.entries;}","bindings":["消化系统"]}
    """.trimIndent()
    val draft = PluginCodec.parseDraft(text)
    assertNotNull(draft)
    assertEquals(1, draft!!.bindings.size)
    assertEquals(PluginBindingTypes.TAG, draft.bindings.first().type)
    assertEquals("消化系统", draft.bindings.first().value)
  }
}

/** 草稿转成插件：测试里用 */
private fun PluginCodec.Draft.toSpec(): PluginSpec = PluginSpec(
  id = "p1",
  name = name,
  description = description,
  language = language,
  script = script,
  targets = targets,
  constraints = constraints,
  hints = hints,
  bindings = bindings,
  panels = panels,
)
