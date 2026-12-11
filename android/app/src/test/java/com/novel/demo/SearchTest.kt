package com.novel.demo

import com.novel.demo.data.CloudItemRef
import com.novel.demo.data.CloudVersionMeta
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.ProjectSummary
import com.novel.demo.ui.matchedCloudNames
import com.novel.demo.ui.matchedNames
import com.novel.demo.ui.matchesCloudItem
import com.novel.demo.ui.matchesCloudVersion
import com.novel.demo.ui.matchesLibraryQuery
import com.novel.demo.ui.matchesProjectQuery
import com.novel.demo.ui.normalizeQuery
import com.novel.demo.ui.selectedOf
import com.novel.demo.ui.toggleSelected
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 搜索与多选：主页、云端、素材库三处的判断。
 *
 * 规则只有一条：字里含有查询词就算命中（不分大小写，前后空白不算）。
 * 主页还能搜到项目里的人、插件、道具、环境——
 * 「林岚在哪个项目里」这种问题，搜名字比一个个项目翻快得多。
 */
class SearchTest {

  private fun summary(
    title: String = "验证-生理系统",
    preview: String = "",
    names: List<String> = emptyList(),
  ) = ProjectSummary(
    id = "p1",
    title = title,
    createdAt = 0L,
    updatedAt = 0L,
    preview = preview,
    searchableNames = names,
  )

  @Test
  fun `查询词去掉前后空白并转成小写`() {
    assertEquals("林岚", normalizeQuery("  林岚  "))
    assertEquals("lin lan", normalizeQuery("Lin Lan"))
    assertEquals("", normalizeQuery("   "))
  }

  @Test
  fun `空查询词什么都算命中`() {
    assertTrue(matchesProjectQuery(summary(), ""))
    assertTrue(matchesProjectQuery(summary(), "   "))
    assertTrue(matchesLibraryQuery(LibraryItem(id = "l1", kind = LibraryKind.CHARACTER, name = "林岚"), ""))
    assertTrue(matchesCloudItem(CloudItemRef(id = "c1", name = "林岚"), ""))
  }

  @Test
  fun `标题命中`() {
    assertTrue(matchesProjectQuery(summary(title = "验证-生理系统"), "生理"))
    assertTrue(matchesProjectQuery(summary(title = "验证-生理系统"), "生理系统"))
    assertFalse(matchesProjectQuery(summary(title = "验证-生理系统"), "林岚"))
  }

  @Test
  fun `摘要命中`() {
    assertTrue(matchesProjectQuery(summary(preview = "月历与身体状态"), "月历"))
    assertFalse(matchesProjectQuery(summary(preview = "月历与身体状态"), "天气"))
  }

  @Test
  fun `项目里的人名插件名道具名环境名都算命中`() {
    val project = summary(names = listOf("林岚", "生理系统", "止痛药", "诊疗室"))
    assertTrue(matchesProjectQuery(project, "林岚"))
    assertTrue(matchesProjectQuery(project, "生理"))
    assertTrue(matchesProjectQuery(project, "止痛"))
    assertTrue(matchesProjectQuery(project, "诊疗"))
    assertFalse(matchesProjectQuery(project, "不存在的名字"))
  }

  @Test
  fun `英文大小写不算`() {
    val project = summary(names = listOf("LinLan"))
    assertTrue(matchesProjectQuery(project, "linlan"))
    assertTrue(matchesProjectQuery(project, "LINLAN"))
    assertFalse(matchesProjectQuery(project, "lin lan"))
  }

  @Test
  fun `卡片上提示命中的是哪几个名字`() {
    val project = summary(names = listOf("林岚", "林岚的日记", "老林"))
    assertEquals(listOf("林岚", "林岚的日记", "老林"), matchedNames(project, "林"))
    // 最多提示三个
    assertEquals(listOf("林岚", "林岚的日记", "老林"), matchedNames(project, "林", limit = 3))
    assertEquals(listOf("林岚"), matchedNames(project, "林岚", limit = 1))
    assertTrue(matchedNames(project, "").isEmpty())
  }

  @Test
  fun `素材按名字与摘要找`() {
    val item = LibraryItem(id = "l1", kind = LibraryKind.CHARACTER, name = "林岚", summary = "诊疗室的护士")
    assertTrue(matchesLibraryQuery(item, "林岚"))
    assertTrue(matchesLibraryQuery(item, "护士"))
    assertFalse(matchesLibraryQuery(item, "药剂师"))
  }

  @Test
  fun `云端条目按名字找`() {
    assertTrue(matchesCloudItem(CloudItemRef(id = "c1", name = "验证-生理系统"), "生理"))
    assertFalse(matchesCloudItem(CloudItemRef(id = "c1", name = "验证-生理系统"), "林岚"))
  }

  @Test
  fun `云端条目名字空了才按 id 找`() {
    assertTrue(matchesCloudItem(CloudItemRef(id = "abc123", name = ""), "abc"))
    assertFalse(matchesCloudItem(CloudItemRef(id = "abc123", name = "林岚"), "abc"))
  }

  @Test
  fun `云端按项目里的人名也能找到那个项目`() {
    val ref = CloudItemRef(id = "p1", name = "验证-生理系统", names = listOf("林岚", "止痛药"))
    assertTrue(matchesCloudItem(ref, "林岚"))
    assertTrue(matchesCloudItem(ref, "止痛"))
    assertFalse(matchesCloudItem(ref, "不存在的人"))
    assertEquals(listOf("林岚"), matchedCloudNames(ref, "林"))
    assertTrue(matchedCloudNames(ref, "").isEmpty())
  }

  @Test
  fun `云端搜名字也认本机这个项目里的人名`() {
    // 索引里的名字要等下一次有改动的备份才写全，本机这份一直都在
    val ref = CloudItemRef(id = "p1", name = "验证-生理系统")
    assertFalse("只有索引没有本机时搜不到人名", matchesCloudItem(ref, "林岚"))
    assertTrue(matchesCloudItem(ref, "林岚", listOf("林岚", "止痛药")))
    assertEquals(listOf("林岚"), matchedCloudNames(ref, "林", listOf("林岚")))
  }

  @Test
  fun `版本历史按时间找`() {
    val stamp = 1_767_000_000_000L
    val meta = CloudVersionMeta(id = "v1", createdAt = stamp)
    val shown = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(stamp))
    assertTrue(matchesCloudVersion(meta, shown))
    assertTrue(matchesCloudVersion(meta, shown.substring(0, 7)))
    assertFalse(matchesCloudVersion(meta, "没有这一天"))
  }

  @Test
  fun `多选点上一下切换选中状态`() {
    val once = toggleSelected(emptySet(), "l1")
    assertEquals(setOf("l1"), once)
    val twice = toggleSelected(once, "l1")
    assertTrue(twice.isEmpty())
    val both = toggleSelected(twice, "l2")
    assertEquals(setOf("l2"), both)
  }

  @Test
  fun `多选只留选中的那些且保持原顺序`() {
    val items = listOf(
      LibraryItem(id = "l1", kind = LibraryKind.CHARACTER, name = "一"),
      LibraryItem(id = "l2", kind = LibraryKind.CHARACTER, name = "二"),
      LibraryItem(id = "l3", kind = LibraryKind.CHARACTER, name = "三"),
    )
    assertEquals(listOf("l1", "l3"), selectedOf(items, setOf("l3", "l1")).map { it.id })
    assertTrue(selectedOf(items, emptySet()).isEmpty())
  }
}
