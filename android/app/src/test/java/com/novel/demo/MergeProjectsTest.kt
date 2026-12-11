package com.novel.demo

import com.novel.demo.data.Project
import com.novel.demo.data.mergeProjects
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 云端恢复的合并规则：不删本机数据，只按更新时间取新的那份 */
class MergeProjectsTest {

  private fun project(id: String, updatedAt: Long, title: String = id) =
    Project(id = id, title = title, createdAt = 1, updatedAt = updatedAt)

  @Test
  fun `云端独有的项目加进来`() {
    val outcome = mergeProjects(
      local = listOf(project("a", 10)),
      cloud = listOf(project("a", 10), project("b", 20)),
    )
    assertEquals(1, outcome.added)
    assertEquals(0, outcome.updated)
    assertEquals(1, outcome.skipped)
    assertEquals(listOf("b"), outcome.toSave.map { it.id })
  }

  @Test
  fun `云端更新的项目覆盖本机`() {
    val outcome = mergeProjects(
      local = listOf(project("a", 10, "旧")),
      cloud = listOf(project("a", 30, "新")),
    )
    assertEquals(0, outcome.added)
    assertEquals(1, outcome.updated)
    assertEquals(0, outcome.skipped)
    assertEquals("新", outcome.toSave.single().title)
  }

  @Test
  fun `本机更新的项目保持不动`() {
    val outcome = mergeProjects(
      local = listOf(project("a", 50, "本机")),
      cloud = listOf(project("a", 20, "云端")),
    )
    assertEquals(0, outcome.updated)
    assertEquals(1, outcome.skipped)
    assertTrue(outcome.toSave.isEmpty())
  }

  @Test
  fun `时间相同视为本机已是最新`() {
    val outcome = mergeProjects(
      local = listOf(project("a", 20)),
      cloud = listOf(project("a", 20)),
    )
    assertEquals(1, outcome.skipped)
    assertTrue(outcome.toSave.isEmpty())
  }

  @Test
  fun `本机独有的项目不会被删除`() {
    val local = listOf(project("a", 10), project("only-local", 99))
    val outcome = mergeProjects(local = local, cloud = listOf(project("a", 20)))
    // 只有 a 需要写盘；only-local 压根不在 toSave 里，自然不会被覆盖或删除
    assertEquals(listOf("a"), outcome.toSave.map { it.id })
    assertEquals(1, outcome.updated)
  }

  @Test
  fun `云端为空时什么都不做`() {
    val outcome = mergeProjects(local = listOf(project("a", 10)), cloud = emptyList())
    assertEquals(0, outcome.added)
    assertEquals(0, outcome.updated)
    assertEquals(0, outcome.skipped)
    assertTrue(outcome.toSave.isEmpty())
  }
}
