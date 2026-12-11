package com.novel.demo

import com.novel.demo.data.AppJson
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.data.SetupStage
import com.novel.demo.novel.applyCreatedPieces
import com.novel.demo.novel.applyCreatedPlugins
import com.novel.demo.novel.buildCreateContext
import com.novel.demo.plugin.PluginSource
import com.novel.demo.plugin.PluginSpec
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 新项目引导：四步的顺序与闸门，以及「AI 写什么就落什么」。
 *
 * 用户要的是：新建项目先和 AI 把人物 / 环境 / 世界观 / 插件讨论完，全部由 AI 写入，
 * 讨论完一个就当场写一个，四步都走完才能进入创作。
 */
class GuidedSetupTest {

  private fun state(text: String): JsonObject = AppJson.parseToJsonElement(text) as JsonObject

  private fun project() = Project(id = "p1", title = "测试", createdAt = 1, updatedAt = 1)

  // ---------- 步骤与闸门 ----------

  @Test
  fun `四步的顺序固定并且最后走到完成`() {
    assertEquals(
      listOf(SetupStage.CHARACTER, SetupStage.ENVIRONMENT, SetupStage.WORLDVIEW, SetupStage.PLUGIN),
      SetupStage.ORDER,
    )
    assertEquals(SetupStage.ENVIRONMENT, SetupStage.next(SetupStage.CHARACTER))
    assertEquals(SetupStage.WORLDVIEW, SetupStage.next(SetupStage.ENVIRONMENT))
    assertEquals(SetupStage.PLUGIN, SetupStage.next(SetupStage.WORLDVIEW))
    assertEquals(SetupStage.DONE, SetupStage.next(SetupStage.PLUGIN))
  }

  @Test
  fun `每一步对应素材库里的哪一类`() {
    assertEquals(LibraryKind.CHARACTER, SetupStage.kindOf(SetupStage.CHARACTER))
    assertEquals(LibraryKind.ENVIRONMENT, SetupStage.kindOf(SetupStage.ENVIRONMENT))
    assertEquals(LibraryKind.BACKGROUND, SetupStage.kindOf(SetupStage.WORLDVIEW))
    assertEquals(LibraryKind.PLUGIN, SetupStage.kindOf(SetupStage.PLUGIN))
    assertEquals(1, SetupStage.positionOf(SetupStage.CHARACTER))
    assertEquals(4, SetupStage.positionOf(SetupStage.PLUGIN))
  }

  @Test
  fun `只有四步算引导中`() {
    assertTrue(SetupStage.isGuided(SetupStage.CHARACTER))
    assertTrue(SetupStage.isGuided(SetupStage.PLUGIN))
    assertFalse(SetupStage.isGuided(SetupStage.DONE))
    assertFalse(SetupStage.isGuided("不知道是什么"))
  }

  @Test
  fun `以前存下来的项目不会被新流程拦住`() {
    // 旧数据里没有这个字段，读出来就是「引导已完成」
    val legacy = AppJson.decodeFromString(
      Project.serializer(),
      """{"id":"old","title":"老项目","createdAt":1,"updatedAt":2}""",
    )
    assertEquals(SetupStage.DONE, legacy.setupStage)
    assertFalse(SetupStage.isGuided(legacy.setupStage))
    // 新项目从人物这一步开始
    val fresh = project().copy(setupStage = SetupStage.CHARACTER)
    val again = AppJson.decodeFromString(Project.serializer(), AppJson.encodeToString(Project.serializer(), fresh))
    assertEquals(SetupStage.CHARACTER, again.setupStage)
  }

  // ---------- 逐个落库 ----------

  @Test
  fun `讨论完一个人物就写一个人物`() {
    val (next, touched) = applyCreatedPieces(
      project(),
      state("""{"characters":[{"name":"林岚","role":"主角","summary":"在城里长大的医生"}]}"""),
      now = 100,
      only = LibraryKind.CHARACTER,
    )
    assertEquals(listOf("林岚"), touched)
    assertEquals(1, next.characters.size)
    assertEquals("林岚", next.characters.single().name)
    assertEquals("在城里长大的医生", next.characters.single().summary)
    // 讨论完一个场景就写一个场景：两轮各写各的
    val (third, more) = applyCreatedPieces(
      next,
      state("""{"environments":[{"name":"旧码头","description":"夜里起雾"}]}"""),
      now = 200,
      only = LibraryKind.ENVIRONMENT,
    )
    assertEquals(listOf("旧码头"), more)
    assertEquals(1, third.characters.size)
    assertEquals(1, third.environments.size)
  }

  @Test
  fun `这一步只认自己这一类`() {
    // 模型在人物这一步顺手多写了世界观与环境：都该挡掉
    val (next, touched) = applyCreatedPieces(
      project(),
      state(
        """{"characters":[{"name":"林岚"}],"worldview":[{"name":"多出来的设定"}],"environments":[{"name":"多出来的场景"}]}""",
      ),
      now = 100,
      only = LibraryKind.CHARACTER,
    )
    assertEquals(listOf("林岚"), touched)
    assertEquals(1, next.characters.size)
    assertTrue(next.worldview.isEmpty())
    assertTrue(next.environments.isEmpty())
  }

  @Test
  fun `同名条目再写一次就是改写`() {
    val first = applyCreatedPieces(
      project(),
      state("""{"characters":[{"name":"林岚","summary":"初稿"}]}"""),
      now = 100,
      only = LibraryKind.CHARACTER,
    ).first
    val (second, touched) = applyCreatedPieces(
      first,
      state("""{"characters":[{"name":"林岚","summary":"改过的设定"}]}"""),
      now = 200,
      only = LibraryKind.CHARACTER,
    )
    assertEquals(listOf("林岚"), touched)
    assertEquals(1, second.characters.size)
    assertEquals("改过的设定", second.characters.single().summary)
    // 改写不能换 id
    assertEquals(first.characters.single().id, second.characters.single().id)
  }

  // ---------- 插件这一步 ----------

  private val pluginJson = """
    {"plugins":[{"name":"饮水提醒","description":"口渴到顶就提醒","language":"js",
    "targets":["character"],"hints":["角色喝了水就加上「饮水」标签"],
    "script":"function transform(input) { return input.entries; }"}]}
  """.trimIndent()

  @Test
  fun `讨论完一个插件就写一个插件且默认不启用`() {
    val (next, touched) = applyCreatedPlugins(project(), state(pluginJson), now = 100)
    assertEquals(listOf("饮水提醒"), touched)
    val spec = next.plugins.single()
    assertEquals("饮水提醒", spec.name)
    assertEquals(PluginSource.AGENT, spec.source)
    assertFalse("新写的插件要用户自己打开", spec.enabled)
    assertEquals(listOf("character"), spec.targets)
    assertEquals(listOf("角色喝了水就加上「饮水」标签"), spec.hints)
  }

  @Test
  fun `同名插件再写一次就是改写`() {
    val first = applyCreatedPlugins(project(), state(pluginJson), now = 100).first
    val second = applyCreatedPlugins(
      first,
      state("""{"plugins":[{"name":"饮水提醒","script":"function transform(input) { return input.entries.slice(0,1); }"}]}"""),
      now = 200,
    ).first
    assertEquals(1, second.plugins.size)
    assertEquals(first.plugins.single().id, second.plugins.single().id)
    assertTrue(second.plugins.single().script.contains("slice"))
  }

  @Test
  fun `用户导入的插件被模型改写时要先审批`() {
    val imported = project().copy(
      plugins = listOf(
        PluginSpec(
          id = "imp",
          name = "饮水提醒",
          script = "function transform(input) { return input.entries; }",
          source = PluginSource.IMPORTED,
        ),
      ),
    )
    val (next, touched) = applyCreatedPlugins(
      imported,
      state("""{"plugins":[{"name":"饮水提醒","script":"function transform(input) { return []; }"}]}"""),
      now = 100,
    )
    assertEquals(listOf("饮水提醒"), touched)
    val spec = next.plugins.single()
    assertEquals("脚本不能直接被换掉", "function transform(input) { return input.entries; }", spec.script)
    assertNotNull("应当存成待审版本", spec.pendingRevision)
    assertTrue(spec.pendingRevision!!.script.contains("return []"))
  }

  @Test
  fun `写不成插件的条目直接忽略`() {
    val (next, touched) = applyCreatedPlugins(
      project(),
      state("""{"plugins":[{"name":"只有名字"},{"name":"缺脚本","script":"  "}]}"""),
      now = 100,
    )
    assertTrue(touched.isEmpty())
    assertTrue(next.plugins.isEmpty())
    assertNull(next.plugins.firstOrNull())
  }

  // ---------- 提示词 ----------

  @Test
  fun `插件这一步的提示词交代了脚本约定`() {
    val system = buildCreateContext(project(), LibraryKind.PLUGIN, emptyList()).first().content
    assertTrue(system.contains("plugins"))
    assertTrue(system.contains("transform(input)"))
    assertTrue(system.contains("只能写 plugins 这一个字段"))
    // 不能再落到「环境」那一套上去
    assertFalse(system.contains("只能写 environments 这一个字段"))
  }

  @Test
  fun `引导时提示词说明这是四步里的第几步`() {
    val guided = buildCreateContext(project(), LibraryKind.CHARACTER, emptyList(), guided = true).first().content
    assertTrue(guided.contains("人物 → 环境 → 世界观 → 插件"))
    assertTrue(guided.contains("每讨论定一个就当场写一个"))
    val plain = buildCreateContext(project(), LibraryKind.CHARACTER, emptyList()).first().content
    assertFalse(plain.contains("这是新项目的设定引导"))
  }

  @Test
  fun `三步的提示词各写各的字段`() {
    val character = buildCreateContext(project(), LibraryKind.CHARACTER, emptyList()).first().content
    val environment = buildCreateContext(project(), LibraryKind.ENVIRONMENT, emptyList()).first().content
    val worldview = buildCreateContext(project(), LibraryKind.BACKGROUND, emptyList()).first().content
    assertTrue(character.contains("只能写 characters 这一个字段"))
    assertTrue(environment.contains("只能写 environments 这一个字段"))
    assertTrue(worldview.contains("只能写 worldview 这一个字段"))
  }
}
