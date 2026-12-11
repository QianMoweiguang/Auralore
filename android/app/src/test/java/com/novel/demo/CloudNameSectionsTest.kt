package com.novel.demo

import com.novel.demo.app.CloudOverview
import com.novel.demo.app.libraryItemsOf
import com.novel.demo.data.CloudDelta
import com.novel.demo.data.CloudItemRef
import com.novel.demo.data.CloudState
import com.novel.demo.data.CloudVersionMeta
import com.novel.demo.data.Character
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.data.applyDelta
import com.novel.demo.data.changedCountOf
import com.novel.demo.data.digestOf
import com.novel.demo.data.mergeDeltas
import com.novel.demo.data.pluginRefsOf
import com.novel.demo.data.refsOf
import com.novel.demo.data.removalWithPluginNames
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.ui.cloudSummaryOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端管理页改成按名字分区之后，索引与增删的规矩。
 *
 * 用户认的是名字——项目叫什么、素材叫什么、插件叫什么，
 * 而不是「这是几月几号备份的」。所以索引按名字分区，
 * 插件也按名字删（它在项目里，也在素材库里，删名字就是两边都摘掉）。
 */
class CloudNameSectionsTest {

  private fun plugin(id: String, name: String) = PluginSpec(id = id, name = name)

  private fun project(
    id: String,
    title: String,
    plugins: List<PluginSpec> = emptyList(),
    updatedAt: Long = 1,
  ) = Project(id = id, title = title, createdAt = 1, updatedAt = updatedAt, plugins = plugins)

  private fun pluginItem(id: String, name: String) = LibraryItem(
    id = id,
    kind = LibraryKind.PLUGIN,
    name = name,
    createdAt = 1,
    updatedAt = 1,
    plugin = plugin(id, name),
  )

  private fun state(
    projects: List<Project> = emptyList(),
    library: List<LibraryItem> = emptyList(),
  ) = CloudState(projects = projects, library = library)

  @Test
  fun `索引分成项目素材插件背景四区`() {
    val current = state(
      projects = listOf(project("p1", "甲项目")),
      library = listOf(
        pluginItem("l1", "乙插件"),
        LibraryItem(id = "l2", kind = LibraryKind.ENVIRONMENT, name = "丙环境"),
      ),
    )
    val refs = refsOf(current)
    assertEquals(listOf("甲项目"), refs.projects.map { it.name })
    // 素材区按名字列出，插件那条标出类别，好让管理页把它归到插件区
    assertEquals(listOf("丙环境", "乙插件"), refs.library.map { it.name }.sorted())
    assertEquals("plugin", refs.library.single { it.name == "乙插件" }.kind)
    assertEquals("library", refs.library.single { it.name == "丙环境" }.kind)
    // 插件自己那一区按名字汇总
    assertEquals(listOf("乙插件"), refs.plugins.map { it.name })
    assertEquals("plugin", refs.plugins.single().kind)
  }

  @Test
  fun `项目条目带上里面的人名道具名环境名`() {
    val current = state(
      projects = listOf(
        Project(
          id = "p1",
          title = "甲项目",
          createdAt = 1,
          updatedAt = 1,
          characters = listOf(Character(id = "c1", name = "林岚")),
          environments = listOf(Environment(id = "e1", name = "诊疗室")),
          items = listOf(Item(id = "i1", name = "止痛药")),
        )
      ),
    )
    val ref = refsOf(current).projects.single()
    assertTrue("项目条目要带着里面的人名", ref.names.contains("林岚"))
    assertTrue("项目条目要带着里面的道具名", ref.names.contains("止痛药"))
    assertTrue("项目条目要带着里面的环境名", ref.names.contains("诊疗室"))
  }

  @Test
  fun `各区按名字排不按日期`() {
    val current = state(
      projects = listOf(
        // 甲项目更新得晚、乙项目更新得早：按日期排甲在前，按名字排乙在前
        project("p1", "甲项目", updatedAt = 99),
        project("p2", "乙项目", updatedAt = 1),
      ),
    )
    val byName = refsOf(current).projects.map { it.name }
    val byDate = refsOf(current).projects.sortedByDescending { it.updatedAt }.map { it.name }
    assertNotEquals("按日期排的顺序不一样，这一区看的确实是名字", byName, byDate)
    assertEquals(listOf("乙项目", "甲项目"), byName)
  }

  @Test
  fun `同名的插件只列一次`() {
    val current = state(
      projects = listOf(
        project("p1", "甲项目", listOf(plugin("x1", "生理系统"))),
        project("p2", "乙项目", listOf(plugin("x2", "生理系统"))),
      ),
      library = listOf(pluginItem("l1", "生理系统")),
    )
    assertEquals(1, pluginRefsOf(current).size)
    assertEquals("生理系统", pluginRefsOf(current).single().name)
  }

  @Test
  fun `插件在素材清单里标出类别但不重复列`() {
    val current = state(
      projects = listOf(project("p1", "甲项目", listOf(plugin("x1", "生理系统")))),
      library = listOf(pluginItem("l1", "生理系统")),
    )
    val refs = refsOf(current)
    // 素材清单照样收着插件：这一份是算增量时的比对基准，少一条就检测不到删除
    assertEquals(1, refs.library.size)
    assertEquals("plugin", refs.library.single().kind)
    // 但插件自己那一区按名字只列一次
    assertEquals(listOf("生理系统"), refs.plugins.map { it.name })
  }

  @Test
  fun `素材区留着的还是别的东西`() {
    val current = state(
      library = listOf(
        pluginItem("l1", "生理系统"),
        LibraryItem(id = "l2", kind = LibraryKind.ENVIRONMENT, name = "旧码头"),
      ),
    )
    val refs = refsOf(current)
    assertEquals(2, refs.library.size)
    assertEquals("library", refs.library.single { it.name == "旧码头" }.kind)
  }

  @Test
  fun `删插件就是从项目与素材库里把这个名字摘掉`() {
    val before = state(
      projects = listOf(
        project("p1", "甲项目", listOf(plugin("x1", "生理系统"), plugin("x2", "消化系统"))),
      ),
      library = listOf(pluginItem("l1", "生理系统"), pluginItem("l2", "消化系统")),
    )
    val delta = CloudDelta(versionId = "v2", removedPluginNames = listOf("生理系统"))
    val after = applyDelta(before, delta)
    // 项目里只剩消化系统
    assertEquals(listOf("消化系统"), after.projects.single().plugins.map { it.name })
    // 素材库里也只剩消化系统
    assertEquals(listOf("消化系统"), after.library.map { it.name })
  }

  @Test
  fun `删别的插件不影响这个名字`() {
    val before = state(
      projects = listOf(project("p1", "甲项目", listOf(plugin("x1", "生理系统"), plugin("x2", "消化系统")))),
    )
    val delta = CloudDelta(versionId = "v2", removedPluginNames = listOf("消化系统"))
    val after = applyDelta(before, delta)
    assertEquals(listOf("生理系统"), after.projects.single().plugins.map { it.name })
  }

  @Test
  fun `删过又加回来的插件以加回来为准`() {
    val first = CloudDelta(versionId = "v1", removedPluginNames = listOf("生理系统"))
    val second = CloudDelta(
      versionId = "v2",
      projects = listOf(project("p1", "甲项目", listOf(plugin("x1", "生理系统")))),
    )
    val merged = mergeDeltas(first, second)
    assertTrue("又加回来了就不该再删", merged.removedPluginNames.isEmpty())
  }

  @Test
  fun `删插件也算一次改动`() {
    val delta = CloudDelta(versionId = "v2", removedPluginNames = listOf("生理系统"))
    assertEquals(1, changedCountOf(delta))
  }

  @Test
  fun `删插件的增量进了指纹`() {
    val plain = CloudDelta(versionId = "v2")
    val withRemoval = CloudDelta(versionId = "v2", removedPluginNames = listOf("生理系统"))
    assertNotEquals("删插件的增量与不删的增量指纹要不同", digestOf(plain), digestOf(withRemoval))
  }

  // ---------------- 旧云端索引 ----------------

  private fun ref(id: String, name: String, kind: String) = CloudItemRef(id = id, name = name, kind = kind)

  private fun overview(
    library: List<CloudItemRef> = emptyList(),
    plugins: List<CloudItemRef> = emptyList(),
  ) = CloudOverview(library = library, plugins = plugins)

  @Test
  fun `新索引里插件不在素材区再列一遍`() {
    val items = libraryItemsOf(
      overview(
        library = listOf(ref("l1", "生理系统", "plugin"), ref("l2", "旧码头", "library")),
        plugins = listOf(ref("x1", "生理系统", "plugin")),
      )
    )
    assertEquals(listOf("旧码头"), items.map { it.name })
  }

  @Test
  fun `旧索引里插件还标着素材也只列一次`() {
    // 旧的云端索引：插件条目标的是 library，插件区还是空的。
    // 认不出它是不是插件，就还留在素材区里摆着——只列一次，不会两处各列一遍。
    val items = libraryItemsOf(
      overview(library = listOf(ref("l1", "生理系统", "library"), ref("l2", "旧码头", "library")))
    )
    assertEquals(listOf("生理系统", "旧码头"), items.map { it.name })
  }

  @Test
  fun `删素材条目时它若是插件就按名字删`() {
    val before = state(
      projects = listOf(project("p1", "甲项目", listOf(plugin("x1", "生理系统")))),
      library = listOf(
        pluginItem("l1", "生理系统"),
        LibraryItem(id = "l2", kind = LibraryKind.ENVIRONMENT, name = "旧码头"),
      ),
    )
    // 旧索引里插件摆在素材区，删它传过来的是素材条目的 id
    val effective = removalWithPluginNames(before, CloudDelta(versionId = "v2", removedLibraryIds = listOf("l1")))
    assertEquals(listOf("生理系统"), effective.removedPluginNames)
    assertEquals("一次删除只算一条改动", 1, changedCountOf(effective))
    val after = applyDelta(before, effective)
    assertEquals("各项目里的那份也要摘掉", emptyList<String>(), after.projects.single().plugins.map { it.name })
    assertEquals("素材库里也要摘掉", listOf("旧码头"), after.library.map { it.name })
  }

  @Test
  fun `删插件时名字前后有空格也算同一个名字`() {
    val before = state(
      projects = listOf(project("p1", "甲项目", listOf(plugin("x1", " 生理系统 ")))),
      library = listOf(pluginItem("l1", " 生理系统 ")),
    )
    val delta = CloudDelta(versionId = "v2", removedPluginNames = listOf("生理系统"))
    val after = applyDelta(before, delta)
    assertEquals("项目里也要摘掉", emptyList<String>(), after.projects.single().plugins.map { it.name })
    assertEquals("素材库里也要摘掉", emptyList<String>(), after.library.map { it.name })
  }

  @Test
  fun `删素材条目时它不是插件就照旧按id删`() {
    val before = state(library = listOf(LibraryItem(id = "l2", kind = LibraryKind.ENVIRONMENT, name = "旧码头")))
    val effective = removalWithPluginNames(before, CloudDelta(versionId = "v2", removedLibraryIds = listOf("l2")))
    assertTrue("不是插件就别按名字删", effective.removedPluginNames.isEmpty())
    assertEquals(emptyList<String>(), applyDelta(before, effective).library.map { it.name })
  }

  @Test
  fun `云端摘要不留没换掉的占位符`() {
    val o = CloudOverview(
      versions = listOf(CloudVersionMeta(id = "v1"), CloudVersionMeta(id = "v2")),
      projects = listOf(ref("p1", "甲项目", "project")),
      library = listOf(ref("l1", "生理系统", "plugin"), ref("l2", "旧码头", "library")),
      plugins = listOf(ref("x1", "生理系统", "plugin")),
      backgrounds = listOf(ref("b1", "壁纸", "background")),
      totalBytes = 2048,
    )
    val text = cloudSummaryOf(
      "%1\$d 个版本 · %2\$d 个项目 · %3\$d 条素材库内容 · %4\$d 个插件 · %5\$d 张背景图 · 共 %6\$s",
      o,
    )
    assertFalse("不能有没换掉的占位符：$text", text.contains("%"))
    assertTrue("版本数：$text", text.contains("2 个版本"))
    assertTrue("项目数：$text", text.contains("1 个项目"))
    assertTrue("插件不算素材：$text", text.contains("1 条素材库内容"))
    assertTrue("插件数：$text", text.contains("1 个插件"))
    assertTrue("背景图数：$text", text.contains("1 张背景图"))
    assertTrue("总大小：$text", text.contains("2 KB"))
  }
}
