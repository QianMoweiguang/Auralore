package com.novel.demo.app

import android.content.Context
import com.novel.demo.data.AccountStore
import com.novel.demo.data.AppJson
import com.novel.demo.data.BackupBundleCodec
import com.novel.demo.data.BackupError
import com.novel.demo.data.CloudDelta
import com.novel.demo.data.CloudItemRef
import com.novel.demo.data.CloudManifest
import com.novel.demo.data.CloudState
import com.novel.demo.data.CloudVersionMeta
import com.novel.demo.data.LibraryRepository
import com.novel.demo.data.ProjectRepository
import com.novel.demo.data.SettingsRepository
import com.novel.demo.data.WallpaperStore
import com.novel.demo.data.applyDelta
import com.novel.demo.data.buildDelta
import com.novel.demo.data.changedCountOf
import com.novel.demo.data.digestOf
import com.novel.demo.data.mergeLibrary
import com.novel.demo.data.mergeProjects
import com.novel.demo.data.nextManifest
import com.novel.demo.data.planVersionRemoval
import com.novel.demo.data.refsOf
import com.novel.demo.data.removalWithPluginNames
import com.novel.demo.data.replayDeltas
import com.novel.demo.data.versionIdOf
import com.novel.demo.data.writeBytesAtomically
import com.novel.demo.github.GitHubApi
import com.novel.demo.github.GitHubConfig
import com.novel.demo.github.GitHubException
import com.novel.demo.github.gunzipText
import com.novel.demo.github.gzipText
import com.novel.demo.github.looksGzipped
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次备份的结果 */
data class BackupReport(
  val uploaded: Boolean,
  val at: Long,
  val digest: String,
  val projects: Int,
  val libraryItems: Int,
  val backgrounds: Int,
  val bytes: Long,
  /** 这一次写下的版本号 */
  val versionId: String = "",
  /** 云端现在一共几个版本 */
  val versions: Int = 0,
  /** 这一版改动了多少条 */
  val changed: Int = 0,
)

/** 一次恢复的结果：项目、素材库、背景图、设置各自处理了多少 */
data class RestoreReport(
  val added: Int,
  val updated: Int,
  val skipped: Int,
  val libraryAdded: Int = 0,
  val libraryUpdated: Int = 0,
  val librarySkipped: Int = 0,
  val backgrounds: Int = 0,
  /** 本机已经有、所以没有重写的背景图 */
  val backgroundsKept: Int = 0,
  val settingsApplied: Boolean = false,
  /** 云端只有旧格式的备份（只含项目） */
  val fromLegacy: Boolean = false,
  /** 恢复的是哪一版 */
  val versionId: String = "",
)

/** 云端现在的样子，给「管理云端数据」那一页用 */
data class CloudOverview(
  val versions: List<CloudVersionMeta> = emptyList(),
  val projects: List<CloudItemRef> = emptyList(),
  val library: List<CloudItemRef> = emptyList(),
  val plugins: List<CloudItemRef> = emptyList(),
  val backgrounds: List<CloudItemRef> = emptyList(),
  val currentVersion: String = "",
  val totalBytes: Long = 0,
  /** 云端还没有任何新格式的备份 */
  val empty: Boolean = true,
)

/**
 * 素材区要摆哪些条目。
 *
 * 插件有自己的分区，同一条不该在两处各列一遍。
 * 判据有两条：类别写着 plugin 的，或者名字在插件区里出现过的——
 * 后一条照顾旧的云端索引：那时插件条目标的是 library、插件区还是空的，
 * 这时它仍旧留在素材区里摆着（只列一次，不会两边各列一遍），
 * 但删它照样按名字删，各项目里的那份一起摘掉。
 */
fun libraryItemsOf(overview: CloudOverview): List<CloudItemRef> {
  val pluginNames = overview.plugins.map { it.name.trim() }.filter { it.isNotEmpty() }.toSet()
  return overview.library.filter { item ->
    item.kind != "plugin" && item.name.trim() !in pluginNames
  }
}

/**
 * 云端备份的全部逻辑：打包、增量上传、校验、恢复、云端数据管理。
 *
 * 云端的样子是一个版本链：
 * - `auralore/manifest.json.gz` 是索引，记着现在有什么、有哪些版本；
 * - `auralore/versions/<版本号>.json.gz` 一版一个文件，只装这一版变化的部分。
 *
 * 备份只新增版本、不覆盖旧版本，所以历史一直都在；
 * 第一版是全量基线，之后每一版只带真正改动过的条目。
 *
 * 密钥从来不进备份；恢复时沿用本机已有的密钥。
 *
 * 界面（[AccountViewModel]）与后台定时任务（[BackupJobService]）都走这里，两边行为一致。
 */
class CloudBackup(
  context: Context,
  private val store: AccountStore = AccountStore(context),
  private val api: GitHubApi = GitHubApi(),
) {

  private val appContext = context.applicationContext
  private val projects = ProjectRepository(appContext)
  private val library = LibraryRepository(appContext)
  private val settings = SettingsRepository(appContext)

  // ---------- 本机状态 ----------

  /** 本机现在的全部内容 */
  fun currentState(): CloudState {
    val projectList = projects.loadAll().sortedBy { it.createdAt }
    val items = library.load()
    // 界面改设置走的是它自己那一份设置对象；这里先把磁盘上的最新值读进来
    settings.reload()
    val blobs = WallpaperStore.dir(appContext).listFiles()
      ?.filter { it.isFile }
      ?.sortedBy { it.name }
      ?.map { file -> BackupBundleCodec.blobOf(file.name, file.readBytes()) }
      ?: emptyList()
    return CloudState(
      projects = projectList,
      library = items,
      settings = settings.snapshot(),
      backgrounds = blobs,
    )
  }

  // ---------- 备份 ----------

  /**
   * 备份一次。
   *
   * [force] 为 false 时先看内容指纹：和云端现在的一模一样就不重复上传，
   * 免得每次打开应用都在仓库里多一个「没有变化」的提交。
   */
  suspend fun backup(force: Boolean): BackupReport = gate.withLock { upload(force) }

  private suspend fun upload(force: Boolean): BackupReport {
    val token = freshToken()
    val owner = store.user?.login ?: throw GitHubException("未登录")
    val now = System.currentTimeMillis()
    val state = withContext(Dispatchers.IO) { currentState() }
    val digest = digestOf(state)
    val manifest = readManifest(token, owner)
    if (!force && manifest != null && manifest.currentDigest == digest) {
      return BackupReport(
        uploaded = false,
        at = now,
        digest = digest,
        projects = state.projects.size,
        libraryItems = state.library.size,
        backgrounds = state.backgrounds.size,
        bytes = 0,
        versionId = manifest.currentVersion,
        versions = manifest.versions.size,
      )
    }
    // 每次写之前都重新确认仓库仍然是私有的：仓库建好之后被改成公开的话，
    // 宁可这次备份失败，也不能把用户的数据继续往里写
    api.ensureRepo(token, owner, GitHubConfig.DATA_REPO)
    store.markRepoReady()

    // 版本号要用内容算，所以先把增量算出来再定编号
    val versionId = versionIdOf(now, digest)
    val delta = buildDelta(manifest, state, versionId, now)
    // 和上一版一模一样：这次没有新东西，不写新版本，只把当前版本报给用户
    if (!delta.base && changedCountOf(delta) == 0) {
      return BackupReport(
        uploaded = false,
        at = now,
        digest = digest,
        projects = state.projects.size,
        libraryItems = state.library.size,
        backgrounds = state.backgrounds.size,
        bytes = 0,
        versionId = manifest?.currentVersion.orEmpty(),
        versions = manifest?.versions?.size ?: 0,
      )
    }
    val body = withContext(Dispatchers.IO) { gzipText(AppJson.encodeToString(CloudDelta.serializer(), delta)) }
    if (body.size > MAX_BUNDLE_BYTES) {
      throw BackupError("备份有 ${body.size / 1024 / 1024} MB，超过上限，备份未完成")
    }
    val meta = CloudVersionMeta(
      id = versionId,
      createdAt = now,
      changed = changedCountOf(delta),
      projects = state.projects.size,
      library = state.library.size,
      backgrounds = state.backgrounds.size,
      bytes = body.size.toLong(),
      base = delta.base,
      digest = digest,
    )
    val newManifest = nextManifest(manifest, state, meta)

    // 版本文件只写不删：旧版本一直留在仓库里
    writeVersion(token, owner, versionId, body)
    writeManifest(token, owner, newManifest)

    // 写完再读回来核对：确认仓库里那份和本地算出来的一致，才算备份成功
    val written = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.versionPath(versionId))
      ?: throw GitHubException("备份写入后读不回来")
    val readBack = parseDelta(decode(written.bytes))
    if (digestOf(readBack) != digestOf(delta)) {
      throw GitHubException("备份校验失败：仓库里的内容和本机不一致")
    }
    val manifestBack = readManifest(token, owner) ?: throw GitHubException("备份索引写入后读不回来")
    if (manifestBack.currentVersion != versionId) {
      throw GitHubException("备份索引校验失败：云端当前版本对不上")
    }
    // 旧格式的单文件备份已经被版本链取代，留着只会让人误会
    listOf(GitHubConfig.BACKUP_PATH, GitHubConfig.LEGACY_BACKUP_PATH, GitHubConfig.BUNDLE_PATH).forEach { path ->
      runCatching {
        val stale = api.readFile(token, owner, GitHubConfig.DATA_REPO, path) ?: return@runCatching
        api.deleteFile(
          token = token,
          owner = owner,
          repo = GitHubConfig.DATA_REPO,
          path = path,
          sha = stale.sha,
          message = "清理旧格式的备份（已由版本链取代）",
        )
      }
    }
    if (store.user?.login == owner) {
      store.markBackedUp(now, digest, owner)
    }
    return BackupReport(
      uploaded = true,
      at = now,
      digest = digest,
      projects = state.projects.size,
      libraryItems = state.library.size,
      backgrounds = state.backgrounds.size,
      bytes = body.size.toLong(),
      versionId = versionId,
      versions = newManifest.versions.size,
      changed = meta.changed,
    )
  }

  /** 自动备份：没登录、开关关着就什么都不做；内容没变也不会重复上传 */
  suspend fun autoBackup(): BackupReport? {
    if (!store.loggedIn || !store.autoBackupEnabled) {
      return null
    }
    return gate.withLock {
      if (!store.loggedIn || !store.autoBackupEnabled) {
        return@withLock null
      }
      upload(force = false)
    }
  }

  // ---------- 恢复 ----------

  /**
   * 从云端恢复（恢复到最新的一版）。
   *
   * 合并一律不删本机已有的东西：项目与素材库按更新时间取新的，背景图只补不删。
   */
  suspend fun restore(): RestoreReport = gate.withLock { downloadAndMerge(null) }

  /** 恢复到指定的某一版 */
  suspend fun restoreVersion(versionId: String): RestoreReport = gate.withLock { downloadAndMerge(versionId) }

  private suspend fun downloadAndMerge(versionId: String?): RestoreReport {
    val token = freshToken()
    val owner = store.user?.login ?: throw GitHubException("未登录")
    val manifest = readManifest(token, owner)
    if (manifest != null && manifest.versions.isNotEmpty()) {
      val state = readState(token, owner, manifest, versionId)
      return withContext(Dispatchers.IO) { applyState(state, versionId ?: manifest.currentVersion) }
    }
    // 还没有新格式的备份：退回旧格式（只含项目）
    val legacyText = readLegacyText(token, owner) ?: throw GitHubException("云端还没有备份")
    return withContext(Dispatchers.IO) {
      val cloud = projects.parseBackup(legacyText)
      val merged = mergeProjects(projects.loadAll(), cloud)
      projects.saveAll(merged.toSave)
      RestoreReport(
        added = merged.added,
        updated = merged.updated,
        skipped = merged.skipped,
        fromLegacy = true,
      )
    }
  }

  /** 把云端某一时刻的完整状态合并进本机 */
  private fun applyState(state: CloudState, versionId: String): RestoreReport {
    val merged = mergeProjects(projects.loadAll(), state.projects)
    projects.saveAll(merged.toSave)
    val libraryMerged = mergeLibrary(library.load(), state.library)
    if (libraryMerged.added + libraryMerged.updated > 0) {
      library.save(libraryMerged.toSave)
    }
    var written = 0
    var kept = 0
    state.backgrounds.forEach { blob ->
      val bytes = BackupBundleCodec.bytesOf(blob)
      val target = File(WallpaperStore.dir(appContext), blob.name)
      if (target.exists()) {
        kept++
      } else {
        writeBytesAtomically(target, bytes)
        written++
      }
    }
    val settingsApplied = state.settings?.let { snapshot ->
      settings.applySnapshot(snapshot)
      true
    } ?: false
    return RestoreReport(
      added = merged.added,
      updated = merged.updated,
      skipped = merged.skipped,
      libraryAdded = libraryMerged.added,
      libraryUpdated = libraryMerged.updated,
      librarySkipped = libraryMerged.skipped,
      backgrounds = written,
      backgroundsKept = kept,
      settingsApplied = settingsApplied,
      versionId = versionId,
    )
  }

  /** 读出云端某一时刻的完整状态：把版本链依次回放 */
  private suspend fun readState(
    token: String,
    owner: String,
    manifest: CloudManifest,
    versionId: String?,
  ): CloudState {
    val wanted = if (versionId == null) {
      manifest.versions.map { it.id }
    } else {
      val index = manifest.versions.indexOfFirst { it.id == versionId }
      if (index < 0) throw GitHubException("云端没有这一版备份")
      manifest.versions.take(index + 1).map { it.id }
    }
    val deltas = wanted.map { id ->
      val file = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.versionPath(id))
        ?: throw GitHubException("云端这一版备份读不出来（$id）")
      parseDelta(decode(file.bytes))
    }
    return replayDeltas(deltas)
  }

  // ---------- 云端数据管理 ----------

  /** 云端现在有什么 */
  suspend fun loadOverview(): CloudOverview = gate.withLock {
    android.util.Log.d(TAG, "loadOverview：拿到锁")
    val token = freshToken()
    val owner = store.user?.login ?: throw GitHubException("未登录")
    val manifest = readManifest(token, owner)
    android.util.Log.d(TAG, "loadOverview：索引 ${manifest?.versions?.size ?: -1} 版")
    if (manifest == null || manifest.versions.isEmpty()) {
      return@withLock CloudOverview(empty = true)
    }
    CloudOverview(
      versions = manifest.versions.sortedByDescending { it.createdAt },
      projects = manifest.projects,
      library = manifest.library,
      plugins = manifest.plugins,
      backgrounds = manifest.backgrounds,
      currentVersion = manifest.currentVersion,
      totalBytes = manifest.versions.sumOf { it.bytes },
      empty = false,
    )
  }

  /**
   * 删掉某一版备份。
   *
   * 删的是最新一版：内容回到上一版的状态。
   * 删的是中间某一版：把它的改动并进下一版，另存为一个新版本——
   * 内容一点不丢，已经写好的版本文件也一个都不用覆盖。
   * 第一版是基线，删了历史就不完整了，不让删。
   */
  suspend fun deleteVersion(versionId: String): CloudOverview = gate.withLock {
    val token = freshToken()
    val owner = store.user?.login ?: throw GitHubException("未登录")
    val manifest = readManifest(token, owner) ?: throw GitHubException("云端还没有备份")
    val versions = manifest.versions
    val deltas = versions.map { meta -> parseDelta(decode(readVersionBytes(token, owner, meta.id))) }
    val plan = planVersionRemoval(versions, deltas, versionId, System.currentTimeMillis())

    // 合并出来的新版本另存为新文件：已有的版本文件一个都不改写
    var mergedBytes = 0L
    plan.mergedDelta?.let { delta ->
      val body = gzipText(AppJson.encodeToString(CloudDelta.serializer(), delta))
      writeVersion(token, owner, delta.versionId, body)
      mergedBytes = body.size.toLong()
    }

    // 删掉被移除的版本文件（只有用户明确删版本时才会动版本文件）
    plan.removedIds.forEach { id ->
      val file = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.versionPath(id))
        ?: return@forEach
      api.deleteFile(
        token = token,
        owner = owner,
        repo = GitHubConfig.DATA_REPO,
        path = GitHubConfig.versionPath(id),
        sha = file.sha,
        message = "删除这一版备份",
      )
    }

    // 重新回放一遍剩下的链，重建索引
    val state = replayDeltas(plan.remainingDeltas)
    val digest = digestOf(state)
    val refs = refsOf(state)
    val lastId = plan.remainingVersions.lastOrNull()?.id.orEmpty()
    val updated = manifest.copy(
      currentVersion = lastId,
      currentDigest = digest,
      versions = plan.remainingVersions.map { meta ->
        var next = meta
        if (meta.id == lastId) next = next.copy(digest = digest)
        if (meta.id == plan.mergedMeta?.id) next = next.copy(bytes = mergedBytes)
        next
      },
      projects = refs.projects,
      library = refs.library,
      plugins = refs.plugins,
      backgrounds = refs.backgrounds,
      settingsDigest = digestOf(state.settings),
    )
    writeManifest(token, owner, updated)
    loadOverviewLocked(token, owner)
  }

  /**
   * 从云端删掉某一条内容（项目 / 素材 / 插件 / 背景图）。
   *
   * 这一步本身也算一版：写下「删掉了什么」，云端的当前状态里就没有它了。
   * 历史版本里仍然留着它，恢复到旧的一版它还会回来。
   */
  suspend fun deleteItem(kind: String, id: String): CloudOverview = gate.withLock {
    val now = System.currentTimeMillis()
    // 插件按名字认：它在各项目里，也在素材库里，id 各不相同，名字才是它的身份
    val delta = when (kind) {
      "project" -> CloudDelta(versionId = "", createdAt = now, removedProjectIds = listOf(id))
      "library" -> CloudDelta(versionId = "", createdAt = now, removedLibraryIds = listOf(id))
      "plugin" -> CloudDelta(versionId = "", createdAt = now, removedPluginNames = listOf(id))
      else -> CloudDelta(versionId = "", createdAt = now, removedBackgrounds = listOf(id))
    }
    writeRemoval(delta)
  }

  /**
   * 从云端删掉某个插件（按名字）。
   *
   * 插件不是独立存的东西：它在各项目里，也在素材库里。
   * 所以删一个名字，就是把这个名字的插件从所有项目和素材库里摘掉。
   */
  suspend fun deletePlugin(name: String): CloudOverview = gate.withLock {
    val now = System.currentTimeMillis()
    writeRemoval(CloudDelta(versionId = "", createdAt = now, removedPluginNames = listOf(name)))
  }

  /** 把「删掉了什么」写成新的一版 */
  private suspend fun writeRemoval(delta: CloudDelta): CloudOverview {
    val token = freshToken()
    val owner = store.user?.login ?: throw GitHubException("未登录")
    val manifest = readManifest(token, owner) ?: throw GitHubException("云端还没有备份")
    val state = readState(token, owner, manifest, null)
    val now = delta.createdAt
    // 删素材条目时先看看它是不是插件：插件在各项目里也在素材库里，
    // 按 id 删只摘得掉素材库这一份，名字才是它的身份。
    // 旧的云端索引里插件条目标的是 library，界面上它就摆在素材区里。
    val effective = removalWithPluginNames(state, delta)
    val nextState = applyDelta(state, effective)
    val digest = digestOf(nextState)
    val versionId = versionIdOf(now, digest)
    val version = effective.copy(versionId = versionId)
    val body = gzipText(AppJson.encodeToString(CloudDelta.serializer(), version))
    writeVersion(token, owner, versionId, body)
    val meta = CloudVersionMeta(
      id = versionId,
      createdAt = now,
      changed = changedCountOf(version),
      projects = nextState.projects.size,
      library = nextState.library.size,
      backgrounds = nextState.backgrounds.size,
      bytes = body.size.toLong(),
      base = false,
      digest = digest,
    )
    writeManifest(token, owner, nextManifest(manifest, nextState, meta))
    return loadOverviewLocked(token, owner)
  }

  private suspend fun loadOverviewLocked(token: String, owner: String): CloudOverview {
    val manifest = readManifest(token, owner)
    if (manifest == null || manifest.versions.isEmpty()) {
      return CloudOverview(empty = true)
    }
    return CloudOverview(
      versions = manifest.versions.sortedByDescending { it.createdAt },
      projects = manifest.projects,
      library = manifest.library,
      plugins = manifest.plugins,
      backgrounds = manifest.backgrounds,
      currentVersion = manifest.currentVersion,
      totalBytes = manifest.versions.sumOf { it.bytes },
      empty = false,
    )
  }

  // ---------- 云端文件读写 ----------

  private suspend fun readManifest(token: String, owner: String): CloudManifest? {
    val file = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.MANIFEST_PATH)
    if (file == null) {
      android.util.Log.w(TAG, "云端没有索引文件：${GitHubConfig.MANIFEST_PATH}")
      return null
    }
    val root = runCatching {
      AppJson.decodeFromString(CloudManifest.serializer(), decode(file.bytes))
    }.getOrElse { failure ->
      android.util.Log.w(TAG, "云端索引读不出来", failure)
      null
    }
    if (root == null) {
      android.util.Log.w(TAG, "云端索引是空的：${file.bytes.size} 字节")
    }
    return root
  }

  private suspend fun writeManifest(token: String, owner: String, manifest: CloudManifest) {
    val body = gzipText(AppJson.encodeToString(CloudManifest.serializer(), manifest))
    writeCloudFile(token, owner, GitHubConfig.MANIFEST_PATH, body, "Auralore 备份索引")
  }

  private suspend fun writeVersion(token: String, owner: String, versionId: String, body: ByteArray) {
    writeCloudFile(token, owner, GitHubConfig.versionPath(versionId), body, "Auralore 备份 $versionId")
  }

  /** 写一个云端文件：已存在就带上当前版本号重写，别的设备刚写过就重取一次再写 */
  private suspend fun writeCloudFile(token: String, owner: String, path: String, body: ByteArray, message: String) {
    val existing = api.readFile(token, owner, GitHubConfig.DATA_REPO, path)
    try {
      api.writeFile(
        token = token,
        owner = owner,
        repo = GitHubConfig.DATA_REPO,
        path = path,
        bytes = body,
        message = message,
        sha = existing?.sha,
      )
    } catch (conflict: GitHubException) {
      val latest = api.readFile(token, owner, GitHubConfig.DATA_REPO, path)
      api.writeFile(
        token = token,
        owner = owner,
        repo = GitHubConfig.DATA_REPO,
        path = path,
        bytes = body,
        message = message,
        sha = latest?.sha,
      )
    }
  }

  private suspend fun readVersionBytes(token: String, owner: String, versionId: String): ByteArray {
    val file = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.versionPath(versionId))
      ?: throw GitHubException("这一版备份已经不在云端了")
    return file.bytes
  }

  /** 旧格式的备份（只有项目）：还没有版本链的老仓库里读它 */
  private suspend fun readLegacyText(token: String, owner: String): String? {
    val compressed = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.BACKUP_PATH)
    if (compressed != null) {
      return decode(compressed.bytes)
    }
    val legacy = api.readFile(token, owner, GitHubConfig.DATA_REPO, GitHubConfig.LEGACY_BACKUP_PATH)
      ?: return null
    return decode(legacy.bytes)
  }

  private fun parseDelta(text: String): CloudDelta =
    runCatching { AppJson.decodeFromString(CloudDelta.serializer(), text) }
      .getOrElse { throw BackupError("云端这一版备份读不出来") }

  private fun decode(bytes: ByteArray): String =
    if (looksGzipped(bytes)) gunzipText(bytes) else String(bytes, Charsets.UTF_8)

  // ---------- 令牌 ----------

  /** 拿一个当前可用的访问令牌；快过期时先用刷新令牌换新的 */
  suspend fun freshToken(): String {
    val current = store.accessToken ?: throw GitHubException("未登录")
    val expiresAt = store.expiresAt
    val stale = expiresAt > 0 && System.currentTimeMillis() > expiresAt - REFRESH_MARGIN_MS
    if (!stale) {
      return current
    }
    val refresh = store.refreshToken ?: run {
      store.clear()
      throw GitHubException("登录已过期，请重新登录")
    }
    return try {
      val grant = api.refreshToken(refresh)
      store.saveGrant(grant)
      grant.accessToken
    } catch (failure: Exception) {
      store.clear()
      throw GitHubException("登录已过期，请重新登录")
    }
  }

  private companion object {
    /** 日志用的标记 */
    const val TAG = "CloudBackup"

    /**
     * 全进程同一把锁：界面上的手动操作、自动备份与后台定时任务不会同时读写云端，
     * 也就不会互相覆盖刚写上去的备份。
     */
    val gate = Mutex()

    /** 令牌还剩不到这么久就提前续期，避免请求发出后刚好过期 */
    const val REFRESH_MARGIN_MS = 5 * 60 * 1000L

    /** 单次备份的上限：超过就不上传并如实报错 */
    const val MAX_BUNDLE_BYTES = 60L * 1024 * 1024
  }
}
