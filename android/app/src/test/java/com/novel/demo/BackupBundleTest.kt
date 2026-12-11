package com.novel.demo

import com.novel.demo.data.BackupBundle
import com.novel.demo.data.BackupBundleCodec
import com.novel.demo.data.BackupError
import com.novel.demo.data.BackgroundBlob
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.data.ProviderSnapshot
import com.novel.demo.data.SettingsSnapshot
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端备份包：项目（含插件）、素材库、设置、背景图都在一个文件里。
 *
 * 这里盯的是三件事：写出去再读回来一点不变、内容没变时指纹不变、密钥永远不在包里。
 */
class BackupBundleTest {

  private fun plugin(name: String) = PluginSpec(
    id = "pl-$name",
    name = name,
    script = "function transform(input) { return input.entries; }",
    targets = listOf(PluginPanels.CHARACTER, PluginPanels.DATE),
    hints = listOf("角色喝了水就加上「饮水」标签"),
    enabled = true,
  )

  private fun bundle(exportedAt: Long = 1_000L) = BackupBundle(
    exportedAt = exportedAt,
    projects = listOf(
      Project(
        id = "p1",
        title = "测试项目",
        createdAt = 10,
        updatedAt = 20,
        plugins = listOf(plugin("消化系统")),
      ),
    ),
    library = listOf(
      LibraryItem(
        id = "l1",
        kind = LibraryKind.PLUGIN,
        name = "生理期追踪",
        createdAt = 5,
        updatedAt = 6,
        plugin = plugin("生理期追踪"),
      ),
    ),
    settings = SettingsSnapshot(
      baseUrl = "http://localhost:8000/v1",
      model = "local-model",
      locale = "zh-CN",
      theme = "dark",
      providers = listOf(
        ProviderSnapshot(id = "p-a", name = "本地", baseUrl = "http://localhost:8000/v1", model = "m"),
      ),
      activeProviderId = "p-a",
      homeBackground = "bg.jpg",
    ),
    backgrounds = listOf(BackupBundleCodec.blobOf("bg.jpg", byteArrayOf(1, 2, 3, 4))),
  )

  @Test
  fun `写出去再读回来一点不变`() {
    val original = bundle()
    val parsed = BackupBundleCodec.parse(BackupBundleCodec.serialize(original))
    assertEquals(original, parsed)
    // 项目里的插件与素材库里的插件都在
    assertEquals("消化系统", parsed.projects.single().plugins.single().name)
    assertEquals("生理期追踪", parsed.library.single().plugin?.name)
    assertEquals("bg.jpg", parsed.settings?.homeBackground)
    assertEquals(4, BackupBundleCodec.bytesOf(parsed.backgrounds.single()).size)
  }

  @Test
  fun `导出时间不参与指纹`() {
    // 自动备份靠指纹判断「内容有没有变」：只改时间不该被判成有变化
    assertEquals(BackupBundleCodec.digestOf(bundle(1_000L)), BackupBundleCodec.digestOf(bundle(9_999L)))
  }

  @Test
  fun `内容变了指纹就变`() {
    val base = BackupBundleCodec.digestOf(bundle())
    val changedProject = bundle().let { it.copy(projects = it.projects.map { p -> p.copy(title = "改名") }) }
    val changedLibrary = bundle().let { it.copy(library = emptyList()) }
    val changedSettings = bundle().let { it.copy(settings = it.settings?.copy(theme = "light")) }
    val changedBackground = bundle().let { it.copy(backgrounds = emptyList()) }
    listOf(changedProject, changedLibrary, changedSettings, changedBackground).forEach { variant ->
      assertNotEquals(base, BackupBundleCodec.digestOf(variant))
    }
  }

  @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
  @Test
  fun `密钥字段根本不存在`() {
    // 备份落在仓库里，哪怕是私有仓库，也不该再多一份密钥的副本
    // （useApiKey 只是「要不要带鉴权头」的开关，不是密钥本身）
    val forbidden = setOf("apikey", "key", "secret", "token", "password")
    fun fieldsOf(descriptor: kotlinx.serialization.descriptors.SerialDescriptor): List<String> =
      (0 until descriptor.elementsCount).map { descriptor.getElementName(it).lowercase() }
    assertFalse(fieldsOf(SettingsSnapshot.serializer().descriptor).any { it in forbidden })
    assertFalse(fieldsOf(ProviderSnapshot.serializer().descriptor).any { it in forbidden })
    assertFalse(BackupBundleCodec.serialize(bundle()).contains("apiKey"))
  }

  @Test
  fun `背景图能原样解回来`() {
    val bytes = ByteArray(256) { (it % 251).toByte() }
    val blob = BackupBundleCodec.blobOf("wall-1.jpg", bytes)
    assertTrue(blob.base64.isNotEmpty())
    assertTrue(bytes.contentEquals(BackupBundleCodec.bytesOf(blob)))
  }

  @Test
  fun `背景图文件名不能带路径也不能是隐藏文件`() {
    listOf("../escape.jpg", "dir/inner.jpg", ".hidden.jpg", "中文.jpg", "a\\b.jpg", "").forEach { name ->
      val failed = runCatching { BackupBundleCodec.blobOf(name, byteArrayOf(1)) }.exceptionOrNull()
      assertTrue("$name 应当被拒绝", failed is BackupError)
      assertFalse(BackupBundleCodec.isSafeName(name))
    }
    assertTrue(BackupBundleCodec.isSafeName("a1_b-2.jpg"))
  }

  @Test
  fun `背景图解不出来的备份不会被接受`() {
    val broken = bundle().copy(backgrounds = listOf(BackgroundBlob("bg.jpg", "这不是 base64")))
    val failed = runCatching { BackupBundleCodec.bytesOf(broken.backgrounds.single()) }.exceptionOrNull()
    assertTrue(failed is BackupError)
    val escaping = bundle().copy(backgrounds = listOf(BackgroundBlob("../x.jpg", "AQID")))
    assertTrue(runCatching { BackupBundleCodec.bytesOf(escaping.backgrounds.single()) }.exceptionOrNull() is BackupError)
  }

  @Test
  fun `单张背景图超过上限时如实报错`() {
    val tooBig = ByteArray((BackupBundleCodec.MAX_BACKGROUND_BYTES + 1).toInt())
    assertTrue(runCatching { BackupBundleCodec.blobOf("big.jpg", tooBig) }.exceptionOrNull() is BackupError)
  }

  @Test
  fun `不是自己的文件一律拒绝`() {
    listOf(
      "",
      "这不是 JSON",
      """{"format":"auralore-library","items":[]}""",
      """[1,2,3]""",
    ).forEach { text ->
      assertTrue("应当拒绝：$text", runCatching { BackupBundleCodec.parse(text) }.exceptionOrNull() is BackupError)
    }
  }

  @Test
  fun `来自更新版本的备份不会被硬读`() {
    val future = """{"format":"auralore-backup","version":99,"projects":[]}"""
    assertTrue(runCatching { BackupBundleCodec.parse(future) }.exceptionOrNull() is BackupError)
    // 当前版本与更早的版本照常读
    val older = """{"format":"auralore-backup","version":1,"projects":[]}"""
    assertEquals(0, BackupBundleCodec.parse(older).projects.size)
  }
}
