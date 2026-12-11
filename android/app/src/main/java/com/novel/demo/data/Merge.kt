package com.novel.demo.data

/**
 * 云端恢复的合并结果。
 *
 * [toSave] 是真正要写进本机的项目；[skipped] 是本机版本更新、因而被跳过的项目数量。
 */
data class MergeOutcome(
  val toSave: List<Project>,
  val added: Int,
  val updated: Int,
  val skipped: Int,
)

/**
 * 把云端备份合并进本机项目。
 *
 * 规则：
 * - 云端有、本机没有的：加进来；
 * - 两边都有的：取 [Project.updatedAt] 较新的那份；
 * - 本机更新或一样新的：保持不动。
 *
 * 任何情况下都不会删掉本机已有的项目，所以恢复不会造成数据丢失。
 */
fun mergeProjects(local: List<Project>, cloud: List<Project>): MergeOutcome {
  val mine = local.associateBy { it.id }
  val toSave = mutableListOf<Project>()
  var added = 0
  var updated = 0
  var skipped = 0
  for (project in cloud) {
    val current = mine[project.id]
    when {
      current == null -> {
        toSave += project
        added++
      }
      project.updatedAt > current.updatedAt -> {
        toSave += project
        updated++
      }
      else -> skipped++
    }
  }
  return MergeOutcome(toSave = toSave, added = added, updated = updated, skipped = skipped)
}

/**
 * 素材库合并的结果。
 *
 * [toSave] 是要写进本机的素材库内容；[added] / [updated] / [skipped] 是云端条目里
 * 新增、覆盖、因为本机更新而跳过的数量。
 */
data class LibraryMergeOutcome(
  val toSave: List<LibraryItem>,
  val added: Int,
  val updated: Int,
  val skipped: Int,
)

/**
 * 把云端素材库合并进本机素材库。
 *
 * 规则与项目一致：云端有、本机没有的加进来；两边都有的取 [LibraryItem.updatedAt] 较新的那份；
 * 本机更新或一样新的保持不动。任何情况下都不会删掉本机已有的条目。
 */
fun mergeLibrary(local: List<LibraryItem>, cloud: List<LibraryItem>): LibraryMergeOutcome {
  val mine = local.associateBy { it.id }
  val result = local.toMutableList()
  var added = 0
  var updated = 0
  var skipped = 0
  for (item in cloud) {
    val index = result.indexOfFirst { it.id == item.id }
    if (index < 0) {
      result += item
      added++
      continue
    }
    if (item.updatedAt > result[index].updatedAt) {
      result[index] = item
      updated++
    } else {
      skipped++
    }
  }
  return LibraryMergeOutcome(toSave = result, added = added, updated = updated, skipped = skipped)
}
