package com.novel.demo

import com.novel.demo.data.ApiProtocol
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Provider
import com.novel.demo.data.ProviderSnapshot
import com.novel.demo.data.mergeLibrary
import com.novel.demo.data.mergeProvidersKeepingKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 恢复时的合并规则：素材库与供应商都不删本机已有的东西 */
class MergeLibraryTest {

  private fun item(id: String, updatedAt: Long, name: String = id) = LibraryItem(
    id = id,
    kind = LibraryKind.CHARACTER,
    name = name,
    createdAt = 1,
    updatedAt = updatedAt,
  )

  @Test
  fun `云端独有的素材加进来`() {
    val outcome = mergeLibrary(local = listOf(item("a", 10)), cloud = listOf(item("a", 10), item("b", 20)))
    assertEquals(1, outcome.added)
    assertEquals(1, outcome.skipped)
    assertEquals(listOf("a", "b"), outcome.toSave.map { it.id })
  }

  @Test
  fun `云端更新的素材覆盖本机`() {
    val outcome = mergeLibrary(local = listOf(item("a", 10, "旧")), cloud = listOf(item("a", 30, "新")))
    assertEquals(1, outcome.updated)
    assertEquals("新", outcome.toSave.single().name)
  }

  @Test
  fun `本机更新的素材保持不动`() {
    val outcome = mergeLibrary(local = listOf(item("a", 50, "本机")), cloud = listOf(item("a", 20, "云端")))
    assertEquals(1, outcome.skipped)
    assertEquals("本机", outcome.toSave.single().name)
  }

  @Test
  fun `本机独有的素材不会被删除`() {
    val local = listOf(item("a", 10), item("only-local", 99))
    val outcome = mergeLibrary(local = local, cloud = listOf(item("a", 20)))
    assertEquals(1, outcome.updated)
    assertEquals(listOf("a", "only-local"), outcome.toSave.map { it.id })
  }

  @Test
  fun `云端为空时素材库原样不动`() {
    val local = listOf(item("a", 10))
    val outcome = mergeLibrary(local = local, cloud = emptyList())
    assertEquals(0, outcome.added + outcome.updated + outcome.skipped)
    assertEquals(local, outcome.toSave)
  }

  // ---------- 供应商 ----------

  private fun provider(id: String, name: String, key: String?) = Provider(
    id = id,
    name = name,
    baseUrl = "http://localhost:8000/v1",
    protocol = ApiProtocol.OPENAI,
    model = "m",
    apiKey = key,
  )

  private fun snapshot(id: String, name: String, baseUrl: String = "https://api.example.com") =
    ProviderSnapshot(id = id, name = name, baseUrl = baseUrl, protocol = "anthropic", model = "cloud")

  @Test
  fun `同一家供应商沿用本机密钥并换成备份里的地址`() {
    val merged = mergeProvidersKeepingKeys(
      local = listOf(provider("p1", "本地", "sk-local")),
      cloud = listOf(snapshot("p1", "云端改过的名字")),
    )
    assertEquals(1, merged.size)
    assertEquals("云端改过的名字", merged.single().name)
    assertEquals("https://api.example.com", merged.single().baseUrl)
    assertEquals(ApiProtocol.ANTHROPIC, merged.single().protocol)
    assertEquals("sk-local", merged.single().apiKey)
  }

  @Test
  fun `备份里新出现的供应商密钥为空`() {
    val merged = mergeProvidersKeepingKeys(local = emptyList(), cloud = listOf(snapshot("p2", "新")))
    assertNull(merged.single().apiKey)
  }

  @Test
  fun `本机独有的供应商不会被恢复删掉`() {
    val merged = mergeProvidersKeepingKeys(
      local = listOf(provider("p1", "共有", "sk-1"), provider("only-local", "本机独有", "sk-2")),
      cloud = listOf(snapshot("p1", "共有")),
    )
    assertEquals(listOf("p1", "only-local"), merged.map { it.id })
    assertEquals("sk-2", merged.last().apiKey)
    assertTrue(merged.none { it.apiKey == null })
  }
}
