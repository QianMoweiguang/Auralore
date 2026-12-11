package com.novel.demo.data

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** 云端备份的格式标记 */
const val CLOUD_FORMAT = "auralore-cloud"

/** 一个条目（项目 / 素材 / 插件 / 背景图）在索引里的样子 */
@Serializable
data class CloudItemRef(
  val id: String,
  val name: String = "",
  /** "project" | "library" | "plugin" | "background" */
  val kind: String = "",
  val updatedAt: Long = 0,
  /** 内容指纹：内容没变就不会重新上传 */
  val digest: String = "",
  val size: Long = 0,
  /**
   * 这一条里面能被搜到的名字。
   *
   * 项目条目放的是项目里的人、插件、道具、环境：
   * 云端搜「林岚」要能找出她在哪个项目里，光看项目标题不够。
   * 老索引里没有这个字段，默认为空——不影响读，只是搜不到里面的成员。
   */
  val names: List<String> = emptyList(),
)

/** 一个备份版本 */
@Serializable
data class CloudVersionMeta(
  val id: String,
  val createdAt: Long = 0,
  /** 这一版改动了多少条 */
  val changed: Int = 0,
  val projects: Int = 0,
  val library: Int = 0,
  val backgrounds: Int = 0,
  val bytes: Long = 0,
  /** 是不是第一版（全量基线） */
  val base: Boolean = false,
  /** 应用完这一版之后整个云端状态的指纹 */
  val digest: String = "",
)

/**
 * 云端索引：现在云端有什么、有哪些版本。
 *
 * 索引本身会被每次备份覆盖（它只是目录），真正的内容在各个版本文件里，
 * 版本文件只写不删，所以历史一直都在。
 *
 * 目录里的四类条目（项目 / 素材库 / 插件 / 背景图）都是按名字列的：
 * 用户认得的是「哪个项目、哪个素材、哪个插件」，不是「哪一天的那一版」。
 * 版本历史另算，单独一区。
 */
@Serializable
data class CloudManifest(
  val format: String = CLOUD_FORMAT,
  /** 当前版本（最新一版） */
  val currentVersion: String = "",
  /** 当前云端内容的指纹 */
  val currentDigest: String = "",
  /** 全部版本，从旧到新 */
  val versions: List<CloudVersionMeta> = emptyList(),
  val projects: List<CloudItemRef> = emptyList(),
  val library: List<CloudItemRef> = emptyList(),
  /** 插件：从各项目与素材库里按名字汇总出来的 */
  val plugins: List<CloudItemRef> = emptyList(),
  val backgrounds: List<CloudItemRef> = emptyList(),
  /** 设置的指纹；没变就不会重新上传 */
  val settingsDigest: String = "",
)

/**
 * 一版备份里装的东西：只有和上一版不一样的部分。
 *
 * 第一版是全量（基线），之后的每一版只带变化的条目与被删掉的条目的 id。
 */
@Serializable
data class CloudDelta(
  val format: String = "$CLOUD_FORMAT-delta",
  val versionId: String = "",
  val createdAt: Long = 0,
  /** 第一版是全量 */
  val base: Boolean = false,
  val projects: List<Project> = emptyList(),
  val library: List<LibraryItem> = emptyList(),
  val settings: SettingsSnapshot? = null,
  val backgrounds: List<BackgroundBlob> = emptyList(),
  val removedProjectIds: List<String> = emptyList(),
  val removedLibraryIds: List<String> = emptyList(),
  /**
   * 被删掉的插件（按名字）。
   *
   * 插件不是独立存的东西：它在项目里，也在素材库里。
   * 所以删一个插件就是把这个名字从所有项目和素材库里摘掉。
   */
  val removedPluginNames: List<String> = emptyList(),
  val removedBackgrounds: List<String> = emptyList(),
)

/** 某一时刻云端的完整内容 */
data class CloudState(
  val projects: List<Project> = emptyList(),
  val library: List<LibraryItem> = emptyList(),
  val settings: SettingsSnapshot? = null,
  val backgrounds: List<BackgroundBlob> = emptyList(),
)

// ---------- 指纹 ----------

/** 内容指纹：只看内容，不看时间 */
private fun sha256Of(text: String): String {
  val md = MessageDigest.getInstance("SHA-256")
  md.update(text.toByteArray(Charsets.UTF_8))
  return md.digest().joinToString("") { "%02x".format(it) }
}

fun digestOf(project: Project): String =
  sha256Of(AppJson.encodeToString(Project.serializer(), project))

fun digestOf(item: LibraryItem): String =
  sha256Of(AppJson.encodeToString(LibraryItem.serializer(), item))

fun digestOf(blob: BackgroundBlob): String = sha256Of(blob.base64)

fun digestOf(settings: SettingsSnapshot?): String =
  sha256Of(settings?.let { AppJson.encodeToString(SettingsSnapshot.serializer(), it) } ?: "")

/** 整个状态的指纹：任何一个条目变了都会变 */
fun digestOf(state: CloudState): String {
  val md = MessageDigest.getInstance("SHA-256")
  fun feed(text: String) {
    md.update(text.toByteArray(Charsets.UTF_8))
    md.update(0)
  }
  state.projects.sortedBy { it.id }.forEach { feed(digestOf(it)) }
  state.library.sortedBy { it.id }.forEach { feed(digestOf(it)) }
  state.backgrounds.sortedBy { it.name }.forEach { feed(digestOf(it)) }
  feed(digestOf(state.settings))
  return md.digest().joinToString("") { "%02x".format(it) }
}

/** 一版增量的指纹：用来核对写上去的和读回来的是不是同一份 */
fun digestOf(delta: CloudDelta): String {
  val md = MessageDigest.getInstance("SHA-256")
  fun feed(text: String) {
    md.update(text.toByteArray(Charsets.UTF_8))
    md.update(0)
  }
  feed(AppJson.encodeToString(ListSerializer(Project.serializer()), delta.projects))
  feed(AppJson.encodeToString(ListSerializer(LibraryItem.serializer()), delta.library))
  feed(delta.settings?.let { AppJson.encodeToString(SettingsSnapshot.serializer(), it) } ?: "")
  feed(AppJson.encodeToString(ListSerializer(BackgroundBlob.serializer()), delta.backgrounds))
  feed(delta.removedProjectIds.sorted().joinToString(","))
  feed(delta.removedLibraryIds.sorted().joinToString(","))
  feed(delta.removedPluginNames.sorted().joinToString(","))
  feed(delta.removedBackgrounds.sorted().joinToString(","))
  return md.digest().joinToString("") { "%02x".format(it) }
}

// ---------- 增量与回放 ----------

/**
 * 算出这一版要装什么：只装和上一版不一样的部分。
 *
 * 没有上一版（第一次备份）时，这一版是全量基线。
 */
fun buildDelta(
  previous: CloudManifest?,
  state: CloudState,
  versionId: String,
  createdAt: Long,
): CloudDelta {
  if (previous == null) {
    return CloudDelta(
      versionId = versionId,
      createdAt = createdAt,
      base = true,
      projects = state.projects,
      library = state.library,
      settings = state.settings,
      backgrounds = state.backgrounds,
    )
  }
  val oldProjects = previous.projects.associateBy { it.id }
  val oldLibrary = previous.library.associateBy { it.id }
  val oldBackgrounds = previous.backgrounds.associateBy { it.id }
  val changedProjects = state.projects.filter { oldProjects[it.id]?.digest != digestOf(it) }
  val changedLibrary = state.library.filter { oldLibrary[it.id]?.digest != digestOf(it) }
  val changedBackgrounds = state.backgrounds.filter { oldBackgrounds[it.name]?.digest != digestOf(it) }
  val removedProjects = oldProjects.keys.filter { id -> state.projects.none { it.id == id } }
  val removedLibrary = oldLibrary.keys.filter { id -> state.library.none { it.id == id } }
  val removedBackgrounds = oldBackgrounds.keys.filter { name -> state.backgrounds.none { it.name == name } }
  val settingsChanged = previous.settingsDigest != digestOf(state.settings)
  return CloudDelta(
    versionId = versionId,
    createdAt = createdAt,
    base = false,
    projects = changedProjects,
    library = changedLibrary,
    settings = if (settingsChanged) state.settings else null,
    backgrounds = changedBackgrounds,
    removedProjectIds = removedProjects,
    removedLibraryIds = removedLibrary,
    removedBackgrounds = removedBackgrounds,
  )
}

/** 把一版增量应用到当前状态上 */
fun applyDelta(state: CloudState, delta: CloudDelta): CloudState {
  val projects = state.projects.associateBy { it.id }.toMutableMap()
  delta.projects.forEach { projects[it.id] = it }
  delta.removedProjectIds.forEach { projects.remove(it) }
  val library = state.library.associateBy { it.id }.toMutableMap()
  delta.library.forEach { library[it.id] = it }
  delta.removedLibraryIds.forEach { library.remove(it) }
  val backgrounds = state.backgrounds.associateBy { it.name }.toMutableMap()
  delta.backgrounds.forEach { backgrounds[it.name] = it }
  delta.removedBackgrounds.forEach { backgrounds.remove(it) }
  // 插件按名字删：从项目与素材库里把这个名字的插件摘掉
  // 名字前后有没有空格不重要：索引里存的是去掉空格的，删的时候按名字找回来
  val removedPlugins = delta.removedPluginNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
  val projectsWithoutPlugins = if (removedPlugins.isEmpty()) {
    projects.values.toList()
  } else {
    projects.values.map { project ->
      if (project.plugins.none { it.name.trim() in removedPlugins }) {
        project
      } else {
        project.copy(plugins = project.plugins.filterNot { it.name.trim() in removedPlugins })
      }
    }
  }
  val libraryWithoutPlugins = if (removedPlugins.isEmpty()) {
    library.values.toList()
  } else {
    library.values.filterNot { item ->
      item.kind == LibraryKind.PLUGIN && item.name.trim() in removedPlugins
    }
  }
  return CloudState(
    projects = projectsWithoutPlugins,
    library = libraryWithoutPlugins,
    settings = delta.settings ?: state.settings,
    backgrounds = backgrounds.values.toList(),
  )
}

/** 把一串增量按顺序回放，得到某一时刻的完整状态 */
fun replayDeltas(deltas: List<CloudDelta>): CloudState =
  deltas.fold(CloudState()) { state, delta -> applyDelta(state, delta) }

/**
 * 删素材条目时先看看它是不是插件：是的话就按名字一起删。
 *
 * 插件在各个项目里，也在素材库里。按 id 删只摘得掉素材库这一份，
 * 各项目里的那份还留着——名字才是它的身份。
 *
 * 旧的云端索引里插件条目标的是 library，界面上它就摆在素材区里，
 * 删它传过来的就是素材条目的 id，所以这里要把它认回来。
 */
fun removalWithPluginNames(state: CloudState, delta: CloudDelta): CloudDelta {
  val pluginItems = state.library.filter { it.kind == LibraryKind.PLUGIN && it.id in delta.removedLibraryIds }
  if (pluginItems.isEmpty()) return delta
  val names = pluginItems.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
  if (names.isEmpty()) return delta
  return delta.copy(
    // 按名字删已经把素材库这一份摘掉了，id 就别再留一份：
    // 不然同一次删除会被数成两条改动
    removedLibraryIds = delta.removedLibraryIds - pluginItems.map { it.id }.toSet(),
    removedPluginNames = (delta.removedPluginNames + names).distinct(),
  )
}

/**
 * 删掉中间某一版时用：把它的改动并进下一版。
 *
 * 这样版本历史少了一格，但内容一点不丢——回放出来的状态和删之前一样。
 */
fun mergeDeltas(first: CloudDelta, second: CloudDelta): CloudDelta {
  val secondProjectIds = second.projects.map { it.id }.toSet()
  val secondLibraryIds = second.library.map { it.id }.toSet()
  val secondBackgroundNames = second.backgrounds.map { it.name }.toSet()
  // 第二版又把这个插件带回来了：以后者为准，不用再删
  // 名字前后有没有空格不算两回事：索引里存的是去掉空格的
  val secondPluginNames = (
    second.projects.flatMap { project -> project.plugins.map { it.name.trim() } } +
      second.library.filter { it.kind == LibraryKind.PLUGIN }.map { it.name.trim() }
    ).filter { it.isNotEmpty() }.toSet()
  return CloudDelta(
    versionId = second.versionId,
    createdAt = second.createdAt,
    base = second.base,
    projects = first.projects.filter { it.id !in secondProjectIds } + second.projects,
    library = first.library.filter { it.id !in secondLibraryIds } + second.library,
    settings = second.settings ?: first.settings,
    backgrounds = first.backgrounds.filter { it.name !in secondBackgroundNames } + second.backgrounds,
    // 删过、后来又被加回来的，以「加回来」为准
    removedProjectIds = (first.removedProjectIds + second.removedProjectIds).distinct().filter { it !in secondProjectIds },
    removedLibraryIds = (first.removedLibraryIds + second.removedLibraryIds).distinct().filter { it !in secondLibraryIds },
    removedPluginNames = (first.removedPluginNames + second.removedPluginNames)
      .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
      .filter { it !in secondPluginNames },
    removedBackgrounds = (first.removedBackgrounds + second.removedBackgrounds).distinct().filter { it !in secondBackgroundNames },
  )
}

/** 这一版改动了多少条 */
fun changedCountOf(delta: CloudDelta): Int =
  delta.projects.size + delta.library.size + delta.backgrounds.size +
    delta.removedProjectIds.size + delta.removedLibraryIds.size +
    delta.removedPluginNames.size + delta.removedBackgrounds.size +
    (if (delta.settings != null) 1 else 0)

/** 索引里的条目清单 */
data class CloudRefs(
  val projects: List<CloudItemRef> = emptyList(),
  val library: List<CloudItemRef> = emptyList(),
  val plugins: List<CloudItemRef> = emptyList(),
  val backgrounds: List<CloudItemRef> = emptyList(),
)

/** 按当前状态重建索引里的条目清单 */
fun refsOf(state: CloudState): CloudRefs {
  val projects = state.projects.map {
    // 名字带上项目里的人、插件、道具、环境：云端搜名字要能搜到项目里面的成员
    CloudItemRef(
      id = it.id,
      name = it.title,
      kind = "project",
      updatedAt = it.updatedAt,
      digest = digestOf(it),
      names = it.searchableNamesOf(),
    )
  }
  // 素材区照样收着插件：这一份清单是算增量时的比对基准，
  // 少了哪一条都算不出来。插件只是标出类别，让管理页把它归到插件那一区去。
  val library = state.library.map {
    CloudItemRef(
      id = it.id,
      name = it.name,
      kind = if (it.kind == LibraryKind.PLUGIN) "plugin" else "library",
      updatedAt = it.updatedAt,
      digest = digestOf(it),
    )
  }
  val backgrounds = state.backgrounds.map {
    CloudItemRef(id = it.name, name = it.name, kind = "background", digest = digestOf(it))
  }
  return CloudRefs(
    projects = projects.sortedBy { it.name },
    library = library.sortedBy { it.name },
    plugins = pluginRefsOf(state),
    backgrounds = backgrounds.sortedBy { it.name },
  )
}

/**
 * 插件清单：各项目里的插件与素材库里的插件，按名字汇总成一区。
 *
 * 插件不是独立存的东西——它在项目里，也在素材库里，
 * 所以这里只是从状态里把它挑出来，让管理页能按名字列出、按名字删掉。
 * 同名的插件只列一次：用户认的是名字，不是它在哪一份副本里。
 */
fun pluginRefsOf(state: CloudState): List<CloudItemRef> {
  val byName = LinkedHashMap<String, CloudItemRef>()
  state.projects.forEach { project ->
    project.plugins.forEach { plugin ->
      val name = plugin.name.trim()
      if (name.isNotEmpty() && !byName.containsKey(name)) {
        byName[name] = CloudItemRef(
          id = plugin.id,
          name = name,
          kind = "plugin",
          updatedAt = plugin.updatedAt,
        )
      }
    }
  }
  state.library.filter { it.kind == LibraryKind.PLUGIN }.forEach { item ->
    val name = item.name.trim()
    if (name.isNotEmpty() && !byName.containsKey(name)) {
      byName[name] = CloudItemRef(
        id = item.plugin?.id ?: item.id,
        name = name,
        kind = "plugin",
        updatedAt = item.updatedAt,
      )
    }
  }
  return byName.values.sortedBy { it.name }
}

/** 备份之后更新索引：加上新版本，并把当前清单换成最新状态 */
fun nextManifest(
  previous: CloudManifest?,
  state: CloudState,
  meta: CloudVersionMeta,
): CloudManifest {
  val refs = refsOf(state)
  return CloudManifest(
    currentVersion = meta.id,
    currentDigest = meta.digest,
    versions = (previous?.versions ?: emptyList()) + meta,
    projects = refs.projects,
    library = refs.library,
    plugins = refs.plugins,
    backgrounds = refs.backgrounds,
    settingsDigest = digestOf(state.settings),
  )
}

/** 版本 id：时间 + 内容指纹短码，肉眼能分清是哪一次 */
fun versionIdOf(createdAt: Long, digest: String): String {
  val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.getDefault())
    .format(java.util.Date(createdAt))
  return "$stamp-${digest.take(8)}"
}

// ---------- 删版本 ----------

/**
 * 删掉某一版之后，版本链该怎么走。
 *
 * 删最新一版：链少一格，云端内容回到上一版的状态。
 * 删中间一版：把它的改动并进下一版，**另存为一个新版本**——
 * 已经写好的版本文件一个都不覆盖，备份只追加、不改写历史。
 */
data class VersionRemoval(
  /** 要从链上拿掉的版本号（删中间一版时是它和它的下一版） */
  val removedIds: List<String>,
  /** 合并出来的新版本；删最新一版时为 null */
  val mergedMeta: CloudVersionMeta? = null,
  /** 合并出来的新版本装的东西；删最新一版时为 null */
  val mergedDelta: CloudDelta? = null,
  /** 剩下的版本链，顺序不变 */
  val remainingVersions: List<CloudVersionMeta> = emptyList(),
  /** 剩下的版本链各自装的东西，和 [remainingVersions] 一一对应 */
  val remainingDeltas: List<CloudDelta> = emptyList(),
)

/**
 * 算出删掉某一版之后的版本链。
 *
 * 删中间一版时会把它的改动并进下一版，另存为新版本：
 * 这样内容一点不丢，而旧版本文件不用改写。
 *
 * @param versions 版本链，从旧到新
 * @param deltas 每一版装的东西，和 [versions] 一一对应
 * @param versionId 要删的那一版
 * @param now 新版本的时间戳
 */
fun planVersionRemoval(
  versions: List<CloudVersionMeta>,
  deltas: List<CloudDelta>,
  versionId: String,
  now: Long,
): VersionRemoval {
  val index = versions.indexOfFirst { it.id == versionId }
  require(index >= 0) { "云端没有这一版备份" }
  require(!versions[index].base) { "第一版是全部内容的底稿，删了后面的版本就接不上了" }
  require(deltas.size == versions.size) { "版本与版本内容对不上" }

  if (index == versions.lastIndex) {
    // 删最新一版：链少一格，内容回到上一版的状态
    return VersionRemoval(
      removedIds = listOf(versionId),
      remainingVersions = versions.filter { it.id != versionId },
      remainingDeltas = deltas.filter { it.versionId != versionId },
    )
  }

  // 删中间一版：把它的改动并进下一版，另存为新版本
  val merged = mergeDeltas(deltas[index], deltas[index + 1])
  val prefix = deltas.take(index).fold(CloudState()) { state, delta -> applyDelta(state, delta) }
  val stateAtMerged = applyDelta(prefix, merged)
  val digest = digestOf(stateAtMerged)
  val newId = versionIdOf(now, digest)
  val meta = CloudVersionMeta(
    id = newId,
    createdAt = now,
    changed = changedCountOf(merged),
    projects = stateAtMerged.projects.size,
    library = stateAtMerged.library.size,
    backgrounds = stateAtMerged.backgrounds.size,
    // 字节数由调用方写完文件后回填
    bytes = 0,
    base = false,
    digest = digest,
  )
  val mergedDelta = merged.copy(versionId = newId, createdAt = now)
  val remainingVersions = versions.toMutableList()
  val remainingDeltas = deltas.toMutableList()
  remainingVersions.removeAt(index)
  remainingDeltas.removeAt(index)
  remainingVersions.removeAt(index)
  remainingDeltas.removeAt(index)
  remainingVersions.add(index, meta)
  remainingDeltas.add(index, mergedDelta)
  return VersionRemoval(
    removedIds = listOf(versions[index].id, versions[index + 1].id),
    mergedMeta = meta,
    mergedDelta = mergedDelta,
    remainingVersions = remainingVersions,
    remainingDeltas = remainingDeltas,
  )
}
