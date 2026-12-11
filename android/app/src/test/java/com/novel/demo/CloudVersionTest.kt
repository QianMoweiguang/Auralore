package com.novel.demo

import com.novel.demo.data.CloudDelta
import com.novel.demo.data.CloudManifest
import com.novel.demo.data.CloudState
import com.novel.demo.data.CloudVersionMeta
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.data.SettingsSnapshot
import com.novel.demo.data.buildDelta
import com.novel.demo.data.digestOf
import com.novel.demo.data.mergeDeltas
import com.novel.demo.data.nextManifest
import com.novel.demo.data.planVersionRemoval
import com.novel.demo.data.replayDeltas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端备份改成版本链之后的规矩。
 *
 * 每一版只装变化的部分，旧版本一直留着；
 * 把链回放一遍，得到的还是原来那个状态；删掉中间一版，内容一点不能少。
 */
class CloudVersionTest {

  private fun project(id: String, title: String = id, updatedAt: Long = 1) =
    Project(id = id, title = title, createdAt = 1, updatedAt = updatedAt)

  private fun item(id: String, name: String = id, updatedAt: Long = 1) = LibraryItem(
    id = id,
    kind = LibraryKind.PLUGIN,
    name = name,
    createdAt = 1,
    updatedAt = updatedAt,
  )

  private fun state(
    projects: List<Project> = emptyList(),
    library: List<LibraryItem> = emptyList(),
    settings: SettingsSnapshot? = SettingsSnapshot(model = "m"),
    backgrounds: List<com.novel.demo.data.BackgroundBlob> = emptyList(),
  ) = CloudState(projects, library, settings, backgrounds)

  private fun metaOf(state: CloudState, id: String, base: Boolean, changed: Int) = CloudVersionMeta(
    id = id,
    createdAt = 1,
    changed = changed,
    projects = state.projects.size,
    library = state.library.size,
    backgrounds = state.backgrounds.size,
    bytes = 100,
    base = base,
    digest = digestOf(state),
  )

  @Test
  fun `第一版是全量`() {
    val first = state(projects = listOf(project("a"), project("b")), library = listOf(item("l1")))
    val delta = buildDelta(null, first, "v1", 1)
    assertTrue(delta.base)
    assertEquals(2, delta.projects.size)
    assertEquals(1, delta.library.size)
  }

  @Test
  fun `第二版只装变化的部分`() {
    val first = state(projects = listOf(project("a"), project("b")))
    val manifest = nextManifest(null, first, metaOf(first, "v1", true, 2))
    val second = state(projects = listOf(project("a", "改了", updatedAt = 2), project("b")))
    val delta = buildDelta(manifest, second, "v2", 2)
    assertTrue(!delta.base)
    // b 没变，就不该再传一遍
    assertEquals(1, delta.projects.size)
    assertEquals("a", delta.projects.single().id)
    // 设置没变，也不用再传
    assertEquals(null, delta.settings)
  }

  @Test
  fun `删掉的条目会记下来`() {
    val first = state(projects = listOf(project("a"), project("b")))
    val manifest = nextManifest(null, first, metaOf(first, "v1", true, 2))
    val second = state(projects = listOf(project("a")))
    val delta = buildDelta(manifest, second, "v2", 2)
    assertEquals(listOf("b"), delta.removedProjectIds)
    assertTrue(delta.projects.isEmpty())
  }

  @Test
  fun `回放整条链得到的还是原来那个状态`() {
    val first = state(projects = listOf(project("a"), project("b")), library = listOf(item("l1")))
    val second = state(projects = listOf(project("a", "改了", updatedAt = 2)), library = listOf(item("l1"), item("l2")))
    // 第三版只改了项目，素材库原样带着，链回放之后不该把它弄丢
    val third = state(
      projects = listOf(project("a", "又改了", updatedAt = 3)),
      library = listOf(item("l1"), item("l2")),
    )
    val d1 = buildDelta(null, first, "v1", 1)
    val manifest1 = nextManifest(null, first, metaOf(first, "v1", true, 3))
    val d2 = buildDelta(manifest1, second, "v2", 2)
    val manifest2 = nextManifest(manifest1, second, metaOf(second, "v2", false, 2))
    val d3 = buildDelta(manifest2, third, "v3", 3)
    val replayed = replayDeltas(listOf(d1, d2, d3))
    assertEquals(digestOf(third), digestOf(replayed))
    assertEquals(1, replayed.projects.size)
    assertEquals("又改了", replayed.projects.single().title)
    assertEquals(2, replayed.library.size)
  }

  @Test
  fun `恢复到中间某一版就是回放到那一版`() {
    val first = state(projects = listOf(project("a", "第一版")))
    val second = state(projects = listOf(project("a", "第二版")))
    val d1 = buildDelta(null, first, "v1", 1)
    val manifest1 = nextManifest(null, first, metaOf(first, "v1", true, 1))
    val d2 = buildDelta(manifest1, second, "v2", 2)
    val older = replayDeltas(listOf(d1))
    assertEquals("第一版", older.projects.single().title)
    assertNotEquals(digestOf(first), digestOf(second))
  }

  @Test
  fun `删掉中间一版内容也不丢`() {
    val first = state(projects = listOf(project("a")))
    val second = state(projects = listOf(project("a"), project("b")))
    val third = state(projects = listOf(project("a"), project("b"), project("c")))
    val d1 = buildDelta(null, first, "v1", 1)
    val manifest1 = nextManifest(null, first, metaOf(first, "v1", true, 1))
    val d2 = buildDelta(manifest1, second, "v2", 2)
    val manifest2 = nextManifest(manifest1, second, metaOf(second, "v2", false, 1))
    val d3 = buildDelta(manifest2, third, "v3", 3)

    // 删掉中间那版：把它的改动并进下一版
    val merged = mergeDeltas(d2, d3)
    val replayed = replayDeltas(listOf(d1, merged))
    assertEquals("删掉中间一版之后，内容必须一模一样", digestOf(third), digestOf(replayed))
    assertEquals(3, replayed.projects.size)
  }

  @Test
  fun `删过又加回来的条目以加回来为准`() {
    val first = state(projects = listOf(project("a"), project("b")))
    val second = state(projects = listOf(project("a")))
    val third = state(projects = listOf(project("a"), project("b")))
    val d1 = buildDelta(null, first, "v1", 1)
    val d2 = buildDelta(
      nextManifest(null, first, metaOf(first, "v1", true, 2)),
      second,
      "v2",
      2,
    )
    val d3 = buildDelta(
      nextManifest(null, second, metaOf(second, "v2", false, 1)),
      third,
      "v3",
      3,
    )
    val merged = mergeDeltas(d2, d3)
    assertTrue(merged.removedProjectIds.isEmpty())
    // 删过又加回来的，以加回来的为准：基线一版 + 并过的一版，回放出两个项目
    val replayed = replayDeltas(listOf(d1, merged))
    assertEquals(2, replayed.projects.size)
    assertEquals(listOf("a", "b"), replayed.projects.map { it.id }.sorted())
  }

  @Test
  fun `内容没变时指纹不变`() {
    val first = state(projects = listOf(project("a")))
    val same = state(projects = listOf(project("a")))
    assertEquals(digestOf(first), digestOf(same))
    val changed = state(projects = listOf(project("a", "改了")))
    assertNotEquals(digestOf(first), digestOf(changed))
  }

  @Test
  fun `索引里记着现在有什么`() {
    val current = state(projects = listOf(project("a", "甲")), library = listOf(item("l1", "乙")))
    val manifest = nextManifest(null, current, metaOf(current, "v1", true, 2))
    assertEquals("v1", manifest.currentVersion)
    assertEquals(1, manifest.projects.size)
    assertEquals("甲", manifest.projects.single().name)
    assertEquals(1, manifest.library.size)
    assertEquals(digestOf(current), manifest.currentDigest)
  }

  @Test
  fun `一版改动了几条数得清`() {
    val delta = CloudDelta(
      versionId = "v2",
      projects = listOf(project("a")),
      removedProjectIds = listOf("b"),
      settings = SettingsSnapshot(model = "m"),
    )
    assertEquals(3, com.novel.demo.data.changedCountOf(delta))
  }

  // ---------- 删版本 ----------

  /** 四版链：a → a,b → a,b,c → a（改了）,b,c */
  private fun fourVersions(): Pair<List<CloudVersionMeta>, List<com.novel.demo.data.CloudDelta>> {
    val s1 = state(projects = listOf(project("a")))
    val s2 = state(projects = listOf(project("a"), project("b")))
    val s3 = state(projects = listOf(project("a"), project("b"), project("c")))
    val s4 = state(projects = listOf(project("a", "改了", updatedAt = 4), project("b"), project("c")))
    val d1 = buildDelta(null, s1, "v1", 1)
    val m1 = nextManifest(null, s1, metaOf(s1, "v1", true, 1))
    val d2 = buildDelta(m1, s2, "v2", 2)
    val m2 = nextManifest(m1, s2, metaOf(s2, "v2", false, 1))
    val d3 = buildDelta(m2, s3, "v3", 3)
    val m3 = nextManifest(m2, s3, metaOf(s3, "v3", false, 1))
    val d4 = buildDelta(m3, s4, "v4", 4)
    val versions = listOf(
      metaOf(s1, "v1", true, 1),
      metaOf(s2, "v2", false, 1),
      metaOf(s3, "v3", false, 1),
      metaOf(s4, "v4", false, 1),
    )
    return versions to listOf(d1, d2, d3, d4)
  }

  @Test
  fun `删中间一版会另存一个新版本，旧版本文件一个都不覆盖`() {
    val (versions, deltas) = fourVersions()
    val plan = planVersionRemoval(versions, deltas, "v2", 100)
    // 被删的是这一版和它的下一版（下一版的内容要并进新版本）
    assertEquals(listOf("v2", "v3"), plan.removedIds)
    // 合并出来的是一个新版本号，不是覆盖原来的 v3
    val merged = plan.mergedMeta
    assertTrue(merged != null)
    assertTrue(merged!!.id != "v3" && merged.id != "v2")
    assertEquals(listOf("v1", merged.id, "v4"), plan.remainingVersions.map { it.id })
    // 内容一点不丢
    val replayed = replayDeltas(plan.remainingDeltas)
    assertEquals(digestOf(state(projects = listOf(project("a", "改了", updatedAt = 4), project("b"), project("c")))), digestOf(replayed))
    assertEquals(3, replayed.projects.size)
  }

  @Test
  fun `删最新一版内容回到上一版`() {
    val (versions, deltas) = fourVersions()
    val plan = planVersionRemoval(versions, deltas, "v4", 100)
    assertEquals(listOf("v4"), plan.removedIds)
    assertEquals(null, plan.mergedMeta)
    val replayed = replayDeltas(plan.remainingDeltas)
    // 删掉最新一版 = 撤销这次备份，内容回到第三版时的样子
    assertEquals(3, replayed.projects.size)
    assertEquals(
      digestOf(state(projects = listOf(project("a"), project("b"), project("c")))),
      digestOf(replayed),
    )
  }

  @Test(expected = IllegalArgumentException::class)
  fun `第一版是底稿不能删`() {
    val (versions, deltas) = fourVersions()
    planVersionRemoval(versions, deltas, "v1", 100)
  }

  @Test
  fun `素材库条目被删掉之后回放看得出来`() {
    val first = state(library = listOf(item("l1"), item("l2")))
    val d1 = buildDelta(null, first, "v1", 1)
    val manifest = nextManifest(null, first, metaOf(first, "v1", true, 2))
    val second = state(library = listOf(item("l1")))
    val d2 = buildDelta(manifest, second, "v2", 2)
    assertEquals(listOf("l2"), d2.removedLibraryIds)
    val replayed = replayDeltas(listOf(d1, d2))
    assertEquals(1, replayed.library.size)
    assertEquals("l1", replayed.library.single().id)
  }
}
