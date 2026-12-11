package com.novel.demo.ui

import com.novel.demo.data.CloudItemRef
import com.novel.demo.data.CloudVersionMeta
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.ProjectSummary

/**
 * 搜索：主页、云端、素材库三处共用一套判断。
 *
 * 规则很简单：字里含有查询词就算命中（不分大小写，前后空白不算）。
 */

/** 查询词规整：去前后空白、转小写；空词表示不过滤 */
internal fun normalizeQuery(query: String): String = query.trim().lowercase()

/** 文本里有没有这个词 */
internal fun matchesText(text: String, query: String): Boolean {
  val q = normalizeQuery(query)
  return q.isEmpty() || text.lowercase().contains(q)
}

/**
 * 项目：标题、摘要，或者里面的人物 / 插件 / 道具 / 环境名字。
 *
 * 「林岚在哪个项目里」这种问题，搜名字比一个个项目翻要快得多。
 */
internal fun matchesProjectQuery(summary: ProjectSummary, query: String): Boolean {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return true
  }
  if (summary.title.lowercase().contains(q) || summary.preview.lowercase().contains(q)) {
    return true
  }
  return summary.searchableNames.any { it.lowercase().contains(q) }
}

/** 命中的是哪些名字（卡片上提示「匹配：…」用，最多几个） */
internal fun matchedNames(summary: ProjectSummary, query: String, limit: Int = 3): List<String> {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return emptyList()
  }
  return summary.searchableNames.filter { it.lowercase().contains(q) }.take(limit)
}

/** 素材库：名字与摘要都算 */
internal fun matchesLibraryQuery(item: LibraryItem, query: String): Boolean {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return true
  }
  return item.name.lowercase().contains(q) || item.summary.lowercase().contains(q)
}

/**
 * 云端条目：项目 / 素材 / 插件 / 背景图都按名字认。
 *
 * 名字空了才退回 id：云端索引里偶尔有条目只有 id，
 * 那时按 id 搜总比什么都搜不到强。
 *
 * 项目条目还要能搜到项目里的人、插件、道具、环境：
 * 搜「林岚」要能找出她在哪个项目里。
 * 名字有两个来源——云端索引里带的（[local] 为空时只有这一份）
 * 与本机这个项目里的人名（[local]）：索引要等下一次有改动的备份才写全，
 * 本机这份一直都在，两边合起来才搜得全。
 */
internal fun matchesCloudItem(
  item: CloudItemRef,
  query: String,
  local: List<String> = emptyList(),
): Boolean {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return true
  }
  if (item.name.ifBlank { item.id }.lowercase().contains(q)) {
    return true
  }
  return cloudNamesOf(item, local).any { it.lowercase().contains(q) }
}

/** 一条云端条目能被搜到的名字：索引里带的 + 本机知道的 */
internal fun cloudNamesOf(item: CloudItemRef, local: List<String>): List<String> =
  (item.names + local).filter { it.isNotBlank() }.distinct()

/** 云端条目里命中的是哪几个名字（卡片上提示「匹配：…」用） */
internal fun matchedCloudNames(
  item: CloudItemRef,
  query: String,
  local: List<String> = emptyList(),
  limit: Int = 3,
): List<String> {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return emptyList()
  }
  return cloudNamesOf(item, local).filter { it.lowercase().contains(q) }.take(limit)
}

/**
 * 云端版本历史：版本没有名字，只能按时间找。
 *
 * 时间按页面上显示的样子比（yyyy-MM-dd HH:mm），所以搜「2026-12」能找到当月的备份。
 */
internal fun matchesCloudVersion(meta: CloudVersionMeta, query: String): Boolean {
  val q = normalizeQuery(query)
  if (q.isEmpty()) {
    return true
  }
  return formatTime(meta.createdAt).lowercase().contains(q)
}

/**
 * 多选：点一下切换某一条的选中状态。
 *
 * 用集合而不是列表，重复点同一个 id 不会选出两条。
 */
internal fun toggleSelected(current: Set<String>, id: String): Set<String> =
  if (id in current) current - id else current + id

/** 多选时该显示哪些：只留选中的，且按原来的顺序 */
internal fun selectedOf(items: List<LibraryItem>, selected: Set<String>): List<LibraryItem> =
  items.filter { it.id in selected }
