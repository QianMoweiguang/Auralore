package com.novel.demo

import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginCodec.DraftFailure
import com.novel.demo.plugin.PluginCodec.DraftResult
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.PluginUpdate
import org.junit.AssumptionViolatedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件导入：读得出就读得出，读不出要说清楚是哪一类问题。
 *
 * 用户报告「插件导入失败」时，最没用的就是一句「不是插件文件」：
 * 这里逐类钉住，界面上才能给出能照着做的提示。
 */
class PluginImportTest {

  private fun resource(name: String): String =
    javaClass.getResourceAsStream(name)?.bufferedReader()?.use { it.readText() }
      ?: throw AssumptionViolatedException("插件文件不随本仓发布，跳过：$name")

  private fun failureOf(raw: String): DraftFailure {
    val result = PluginCodec.readDraft(raw)
    assertTrue("应当读不出来：$raw", result is DraftResult.Failed)
    return (result as DraftResult.Failed).reason
  }

  @Test
  fun `随包交付的两个插件文件都读得出来`() {
    listOf("/plugins/digest.auralore-plugin.json", "/plugins/cycle.auralore-plugin.json").forEach { path ->
      val result = PluginCodec.readDraft(resource(path))
      assertTrue("$path 应当读得出来，实际：$result", result is DraftResult.Ok)
      val draft = (result as DraftResult.Ok).draft
      assertTrue(draft.name.isNotBlank())
      assertTrue(draft.script.isNotBlank())
      assertTrue(draft.targets.isNotEmpty())
    }
  }

  @Test
  fun `开头带 BOM 的文件照样读得出来`() {
    // 不少编辑器与聊天软件会在文件开头留一个 BOM
    val text = resource("/plugins/digest.auralore-plugin.json")
    assertTrue(PluginCodec.readDraft("\uFEFF$text") is DraftResult.Ok)
  }

  @Test
  fun `模型带围栏写回来的插件读得出来`() {
    val raw = "好的，这是插件：\n```json\n{\"name\":\"测试\",\"script\":\"function transform(i){return i.entries;}\"}\n```\n"
    assertTrue(PluginCodec.readDraft(raw) is DraftResult.Ok)
  }

  @Test
  fun `空文件与空白文件是空`() {
    assertEquals(DraftFailure.EMPTY, failureOf(""))
    assertEquals(DraftFailure.EMPTY, failureOf("   \n\t "))
  }

  @Test
  fun `根本不是 JSON 的文件说清楚不是 JSON`() {
    assertEquals(DraftFailure.NOT_JSON, failureOf("你好，这是一段说明文字"))
    assertEquals(DraftFailure.NOT_JSON, failureOf("PK\u0003\u0004 压缩包"))
  }

  @Test
  fun `别的格式的 JSON 会被点名`() {
    val result = PluginCodec.readDraft("""{"format":"auralore-library","items":[]}""")
    assertTrue(result is DraftResult.Failed)
    assertEquals(DraftFailure.WRONG_FORMAT, (result as DraftResult.Failed).reason)
    assertEquals("auralore-library", result.detail)
  }

  @Test
  fun `是 JSON 但缺字段时说的是缺字段`() {
    assertEquals(DraftFailure.MISSING_FIELDS, failureOf("""{"name":"只有名字"}"""))
    assertEquals(DraftFailure.MISSING_FIELDS, failureOf("""{"script":"function transform(i){return i.entries;}"}"""))
    assertEquals(DraftFailure.MISSING_FIELDS, failureOf("""{"name":"","script":"  "}"""))
  }

  @Test
  fun `本应用导出的项目文件会被认出是别的格式`() {
    // 用户很容易把「导出项目」的 JSON 当成插件文件挑进来
    val result = PluginCodec.readDraft("""{"format":"novel-demo-projects","version":1,"projects":[]}""")
    assertTrue(result is DraftResult.Failed)
    assertEquals(DraftFailure.WRONG_FORMAT, (result as DraftResult.Failed).reason)
    assertEquals("novel-demo-projects", result.detail)
  }

  @Test
  fun `二进制内容判为不是文本`() {
    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x00, 0x1A, 0x0A)
    assertNull(PluginCodec.decodeText(png))
    assertNull(PluginCodec.decodeText(byteArrayOf(0x1F, 0x8B.toByte(), 0x00, 0x00)))
  }

  @Test
  fun `正常文本原样解出来且去掉 BOM`() {
    val text = "{\"name\":\"插件\"}"
    assertEquals(text, PluginCodec.decodeText(text.toByteArray(Charsets.UTF_8)))
    assertEquals(text, PluginCodec.decodeText(("\uFEFF$text").toByteArray(Charsets.UTF_8)))
    assertEquals("", PluginCodec.decodeText(ByteArray(0)))
  }

  @Test
  fun `没有 format 标记的插件文件也认`() {
    val result = PluginCodec.readDraft("""{"name":"手写插件","script":"function transform(i){return i.entries;}"}""")
    assertTrue(result is DraftResult.Ok)
    assertEquals("手写插件", (result as DraftResult.Ok).draft.name)
  }

  @Test
  fun `parseDraft 与 readDraft 结论一致`() {
    val ok = resource("/plugins/cycle.auralore-plugin.json")
    assertEquals(PluginCodec.readDraft(ok), DraftResult.Ok(PluginCodec.parseDraft(ok)!!))
    assertNull(PluginCodec.parseDraft("这不是插件"))
  }

  @Test
  fun `同名插件导入时是就地替换而不是多一个`() {
    val old = PluginSpec(
      id = "old-id",
      name = "生理期追踪",
      script = "旧的脚本",
      enabled = true,
      createdAt = 100,
      version = 3,
    )
    val fresh = PluginSpec(id = "new-id", name = "生理期追踪", script = "新的脚本")
    val merged = PluginUpdate.merge(listOf(old), fresh)
    assertTrue("同名应当是替换", merged.replaced)
    assertEquals(1, merged.plugins.size)
    // id、启用状态、创建时间、版本号都留着：换的是内容，不是这个插件本身
    assertEquals("old-id", merged.plugins.first().id)
    assertTrue(merged.plugins.first().enabled)
    assertEquals(100L, merged.plugins.first().createdAt)
    assertEquals(3, merged.plugins.first().version)
    assertEquals("新的脚本", merged.plugins.first().script)
  }

  @Test
  fun `不同名的插件是新增一个且默认不启用`() {
    val old = PluginSpec(id = "old-id", name = "消化系统", script = "脚本", enabled = true)
    val fresh = PluginSpec(id = "new-id", name = "生理期追踪", script = "脚本")
    val merged = PluginUpdate.merge(listOf(old), fresh)
    assertFalse("不同名应当是新增", merged.replaced)
    assertEquals(2, merged.plugins.size)
    assertEquals("new-id", merged.plugins[1].id)
    assertFalse(merged.plugins[1].enabled)
  }
}
