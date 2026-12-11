package com.novel.demo

import com.novel.demo.data.LibraryKind
import com.novel.demo.data.libraryItemOf
import com.novel.demo.data.pluginSpecOf
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginSource
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件文件也能直接进素材库。
 *
 * 之前只有项目的插件页认插件文件，素材库里点导入会直接报「不是素材库文件」——
 * 拿着插件文件的人多半就是在这一步卡住的。
 */
class PluginToLibraryTest {

  private fun draftOf(resource: String): PluginCodec.Draft {
    val text = javaClass.getResourceAsStream(resource)?.bufferedReader()?.use { it.readText() }
      ?: throw AssumptionViolatedException("插件文件不随本仓发布，跳过：$resource")
    val result = PluginCodec.readDraft(text)
    assertTrue("应当读得出来：$resource", result is PluginCodec.DraftResult.Ok)
    return (result as PluginCodec.DraftResult.Ok).draft
  }

  @Test
  fun `插件文件变成素材库里的一条`() {
    val draft = draftOf("/plugins/digest.auralore-plugin.json")
    val spec = pluginSpecOf(draft, now = 1_000L)
    assertEquals("消化系统", spec.name)
    assertEquals(PluginSource.IMPORTED, spec.source)
    assertFalse("外部导入的插件默认不启用", spec.enabled)

    val item = libraryItemOf(spec, "外部导入", 1_000L)
    assertEquals(LibraryKind.PLUGIN, item.kind)
    assertEquals("消化系统", item.name)
    assertNotNull(item.plugin)
    assertEquals(spec.id, item.plugin?.id)
  }

  @Test
  fun `插件草稿里的提示与约束都带过去`() {
    val draft = draftOf("/plugins/cycle.auralore-plugin.json")
    val spec = pluginSpecOf(draft, now = 1_000L)
    assertEquals(draft.hints, spec.hints)
    assertEquals(draft.targets, spec.targets)
    assertEquals(draft.constraints, spec.constraints)
    assertTrue(draft.hints.isNotEmpty())
  }

  @Test
  fun `每个插件都有自己的新id`() {
    val draft = draftOf("/plugins/digest.auralore-plugin.json")
    val first = pluginSpecOf(draft, now = 1_000L)
    val second = pluginSpecOf(draft, now = 2_000L)
    assertTrue(first.id != second.id)
    assertEquals(1_000L, first.createdAt)
    assertEquals(2_000L, second.updatedAt)
  }
}
