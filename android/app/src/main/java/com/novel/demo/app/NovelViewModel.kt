package com.novel.demo.app

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.novel.demo.data.BackupError
import com.novel.demo.data.Calendar
import com.novel.demo.data.Character
import com.novel.demo.data.DateAdvice
import com.novel.demo.data.DateAdviceKind
import com.novel.demo.data.DateRecord
import com.novel.demo.data.dateKey
import com.novel.demo.data.DiaryEntry
import com.novel.demo.data.InteractiveReaction
import com.novel.demo.data.InteractiveSession
import com.novel.demo.data.InteractiveTurn
import com.novel.demo.data.DiscussionMessage
import com.novel.demo.data.DiscussionSession
import com.novel.demo.data.Environment
import com.novel.demo.data.Item
import com.novel.demo.data.LibraryItem
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.LibraryRepository
import com.novel.demo.data.libraryItemOf
import com.novel.demo.data.pluginSpecOf
import com.novel.demo.data.withLibraryItem
import com.novel.demo.data.LlmCallLog
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.ProjectRepository
import com.novel.demo.data.ProjectSummary
import com.novel.demo.data.Relation
import com.novel.demo.data.SettingsRepository
import com.novel.demo.data.SetupStage
import com.novel.demo.data.StoryMessage
import com.novel.demo.data.StoryState
import com.novel.demo.data.ToolTrace
import com.novel.demo.data.UndoSnapshot
import com.novel.demo.data.Usage
import com.novel.demo.data.WallpaperStore
import com.novel.demo.data.WorldviewEntry
import com.novel.demo.data.createId
import com.novel.demo.data.createProject
import com.novel.demo.data.copyable
import com.novel.demo.data.roundCount
import com.novel.demo.data.snapshotState
import com.novel.demo.data.toSummary
import com.novel.demo.llm.ChatTurn
import com.novel.demo.llm.LlmClient
import com.novel.demo.llm.LlmConfig
import com.novel.demo.llm.LlmErrorKind
import com.novel.demo.llm.LlmException
import com.novel.demo.llm.ModelInfo
import com.novel.demo.llm.StreamOptions
import com.novel.demo.llm.ToolCall
import com.novel.demo.llm.ToolSpec
import com.novel.demo.llm.isRetryable
import com.novel.demo.novel.BackfillSpec
import com.novel.demo.novel.BackfillType
import com.novel.demo.novel.DayState
import com.novel.demo.novel.RuleDate
import com.novel.demo.novel.applyBackfill
import com.novel.demo.novel.applyCalendarOnly
import com.novel.demo.novel.applyColorMeanings
import com.novel.demo.novel.applyCreatedPieces
import com.novel.demo.novel.applyCreatedPlugins
import com.novel.demo.novel.applyDateSkip
import com.novel.demo.novel.applySkippedDiaries
import com.novel.demo.novel.applyState
import com.novel.demo.novel.buildBackfillContext
import com.novel.demo.novel.buildColorMeaningContext
import com.novel.demo.novel.buildContext
import com.novel.demo.novel.buildCreateContext
import com.novel.demo.novel.buildPluginAuthorContext
import com.novel.demo.novel.buildDiscussionFinalizeTurns
import com.novel.demo.novel.buildDiscussionTurns
import com.novel.demo.novel.discussionFor
import com.novel.demo.novel.InteractiveMode
import com.novel.demo.novel.InteractiveScene
import com.novel.demo.novel.buildTransitionTurns
import com.novel.demo.novel.buildProbeCheckContext
import com.novel.demo.novel.buildRewriteContext
import com.novel.demo.novel.buildRewriteRepairContext
import com.novel.demo.novel.buildSkippedDiaryContext
import com.novel.demo.novel.buildStateRepairContext
import com.novel.demo.novel.cleanRewrite
import com.novel.demo.novel.colorKey
import com.novel.demo.novel.contextLimitOf
import com.novel.demo.novel.currentCalendarOf
import com.novel.demo.novel.dateIndexOf
import com.novel.demo.novel.describeRewriteProblem
import com.novel.demo.novel.describeStateIssues
import com.novel.demo.novel.describeStateProblem
import com.novel.demo.novel.describeToolCall
import com.novel.demo.novel.detectDateDrift
import com.novel.demo.novel.diffStateChanges
import com.novel.demo.novel.executeToolWithTrace
import com.novel.demo.novel.missingColorMeanings
import com.novel.demo.novel.needsCompression
import com.novel.demo.novel.nextDateOf
import com.novel.demo.novel.parseState
import com.novel.demo.novel.pendingColorMeanings
import com.novel.demo.novel.planCompression
import com.novel.demo.novel.previewDateSkip
import com.novel.demo.novel.probeRuleText
import com.novel.demo.novel.splitState
import com.novel.demo.novel.stateBlockIsAcceptable
import com.novel.demo.novel.summarizeRounds
import com.novel.demo.novel.toolSpecs
import com.novel.demo.novel.withSummary
import com.novel.demo.plugin.PanelBridge
import com.novel.demo.plugin.PluginAskRunner
import com.novel.demo.plugin.PluginAnswer
import com.novel.demo.plugin.PluginBus
import com.novel.demo.plugin.PluginCodec
import com.novel.demo.plugin.PluginEngine
import com.novel.demo.plugin.PluginEntry
import com.novel.demo.plugin.PluginGuard
import com.novel.demo.plugin.PluginImportFile
import com.novel.demo.plugin.PluginBindings
import com.novel.demo.plugin.PluginMessage
import com.novel.demo.plugin.PluginPanels
import com.novel.demo.plugin.PluginRevision
import com.novel.demo.plugin.PluginRun
import com.novel.demo.plugin.PluginRunSources
import com.novel.demo.plugin.PluginSource
import com.novel.demo.plugin.PluginSpec
import com.novel.demo.plugin.PluginUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** 实时输出预览里显示的尾部字符数：一屏两三行，放得下 */
private const val LIVE_TAIL = 56

/** 预览思考缓冲区保留的字符数 */
private const val LIVE_BUFFER = 512

/** 消息持久化保留的思考过程上限，防止极端超长思考撑大项目文件 */
private const val MAX_STORED_REASONING = 12_000

/** 项目内保留的大模型调用记录条数上限 */
private const val MAX_CALL_LOGS = 30

/** 项目内保留的插件运行记录条数上限 */
private const val MAX_PLUGIN_RUNS = 50

/** 交给插件的正文最多这么多字：剧情的关键信息都在前头，尾巴太长也没用 */
private const val STORY_TEXT_LIMIT = 4000

/** 一天多少分钟：互动页的时刻只在当天之内 */
private const val MINUTES_PER_DAY = 1440

/** 一轮输出出错时自动重试的次数（不含第一次） */
private const val MAX_RETRIES = 2

/** 两次重试之间的等待，给服务端一点喘息 */
private const val RETRY_DELAY_MS = 1500L

/** 一轮里模型最多能连续调用几轮工具 */
private const val MAX_TOOL_ROUNDS = 4

/** 规则核对请求最多等多久：模型再忙也不能让界面一直停在「正在核对」 */
private const val PROBE_TIMEOUT_MS = 180_000L

/** 结构化修正请求最多等多久 */
private const val REPAIR_TIMEOUT_MS = 180_000L

/** 一次带工具续写的结果汇总 */
private data class TurnStreamResult(
  val raw: String,
  /** 累加所有工具轮次的总输入/输出 token */
  val totalUsage: Usage?,
  /** 最后一次请求的实际输入 token（代表当前完整上下文水位） */
  val lastPromptTokens: Int?,
  val toolTraces: List<ToolTrace>,
  val reasoning: String,
)

/**
 * 项目状态与生成流程：
 * 发送 / 停止 / 重新生成 / 删除最后一轮 / 压缩 / 补全 / 重写 / 手动面板编辑 / 调用监控 / 导入导出。
 */
class NovelViewModel(application: Application) : AndroidViewModel(application) {

  private val repository = ProjectRepository(application)
  private val libraryRepository = LibraryRepository(application)
  private val client = LlmClient()

  val settings = SettingsRepository(application)

  /** 项目列表元数据，按更新时间降序 */
  var projects by mutableStateOf<List<ProjectSummary>>(emptyList())
    private set

  /** 当前打开的项目；null 表示项目列表页 */
  var activeProject by mutableStateOf<Project?>(null)
    private set

  var ready by mutableStateOf(false)
    private set

  var storageError by mutableStateOf(false)
    private set

  /** 正在生成正文 */
  var streaming by mutableStateOf(false)
    private set

  /** 正在压缩上下文 */
  var compressing by mutableStateOf(false)
    private set

  /** 正在按已有正文补全结构化数据 */
  var backfilling by mutableStateOf(false)
    private set

  /** 自动重试时的提示，例如「出错了，正在自动重试（1/2）」；不在重试时为空 */
  var retryHint by mutableStateOf("")
    private set

  /** 模型正在调用工具查询项目数据时的提示 */
  var toolHint by mutableStateOf("")
    private set

  /** 模型正在修正结构化输出 / 核对日历规则 / 补齐底色含义时的提示 */
  var repairHint by mutableStateOf("")
    private set

  /** 这个服务不接受 tools 参数：本次运行里不再发工具 */
  private var toolsUnsupported = false

  /** 已经问过、模型就是不肯写含义的底色：不再每轮追问（按项目分开记） */
  private val askedColorMeanings = mutableMapOf<String, MutableSet<String>>()

  /** 一次性提示文字，界面展示后调用 [clearNotice] */
  var notice by mutableStateOf<String?>(null)
    private set

  private val summaries = mutableMapOf<String, ProjectSummary>()
  private val saveJobs = mutableMapOf<String, Job>()

  /**
   * 落盘统一走单线程：多次保存按发起的先后顺序执行，旧快照不会盖掉新快照，
   * 也不会出现两次保存同时改名同一个文件的情况。
   */
  private val saveDispatcher = Dispatchers.IO.limitedParallelism(1)
  private var streamJob: Job? = null
  private var backfillJob: Job? = null
  private var streamingId: String? = null
  private var streamingProject: Project? = null

  init {
    loadList()
    loadLibrary()
  }

  private fun loadList() {
    viewModelScope.launch {
      val loaded = withContext(Dispatchers.IO) {
        runCatching { repository.loadSummaries() }.getOrElse {
          storageError = true
          emptyList()
        }
      }
      summaries.clear()
      loaded.forEach { summaries[it.id] = it }
      refreshList()
      ready = true
    }
  }

  private fun refreshList() {
    projects = summaries.values.sortedByDescending { it.updatedAt }
  }

  /**
   * 从磁盘重新读一遍项目列表与当前打开的项目。
   *
   * 云端恢复是直接写盘完成的，写完必须回到这里刷新内存里的列表；
   * 正在生成时不覆盖当前项目，避免把流式状态冲掉。
   */
  fun reloadFromDisk() {
    loadList()
    val openId = activeProject?.id ?: return
    viewModelScope.launch {
      val fresh = withContext(Dispatchers.IO) { repository.load(openId) }
      if (fresh != null && !streaming && activeProject?.id == openId) {
        activeProject = fresh
      }
    }
  }

  fun clearNotice() {
    notice = null
  }

  fun showNotice(message: String) {
    notice = message
  }

  fun retrySave() {
    storageError = false
    activeProject?.let { persistNow(it) }
    streamingProject?.let { persistNow(it) }
  }

  private fun persistNow(project: Project) {
    saveJobs.remove(project.id)?.cancel()
    viewModelScope.launch(saveDispatcher) {
      runCatching { repository.save(project) }
        .onSuccess { storageError = false }
        .onFailure { storageError = true }
    }
  }

  /**
   * 等所有排队中的落盘写完。
   *
   * 两类保存都要等：防抖排队的（先等它们自己跑完）与已经排进单线程的
   * （在同一个单线程上插一个空任务，排在它前面的写就都落盘了）。
   * 备份前调用，备份包读到的才是最新的一版。
   */
  suspend fun flushSaves() {
    saveJobs.values.toList().forEach { job -> runCatching { job.join() } }
    withContext(saveDispatcher) { }
  }

  private fun scheduleSave(project: Project) {
    saveJobs.remove(project.id)?.cancel()
    saveJobs[project.id] = viewModelScope.launch {
      delay(400)
      saveJobs.remove(project.id)
      withContext(saveDispatcher) {
        runCatching { repository.save(project) }
          .onSuccess { storageError = false }
          .onFailure { storageError = true }
      }
    }
  }

  /** 更新指定项目；生成中的项目即使不在前台也会继续更新并落盘 */
  private fun updateProject(id: String, update: (Project) -> Project): Project? {
    val current = when {
      streamingId == id -> streamingProject
      activeProject?.id == id -> activeProject
      else -> null
    } ?: return null
    val next = update(current)
    if (next === current) {
      return current
    }
    if (streamingId == id) {
      streamingProject = next
    }
    if (activeProject?.id == id) {
      activeProject = next
    }
    summaries[id] = next.toSummary()
    refreshList()
    scheduleSave(next)
    return next
  }

  private fun updateMessage(projectId: String, messageId: String, update: (StoryMessage) -> StoryMessage) {
    updateProject(projectId) { project ->
      project.copy(messages = project.messages.map { if (it.id == messageId) update(it) else it })
    }
  }

  /** 记录一次大模型调用日志；辅助调用（非正文消息本身）的 token 同步累加进 [Project.auxiliaryTokens] */
  private fun recordCallLog(
    projectId: String,
    kind: String,
    model: String,
    usage: Usage?,
    elapsedMs: Long,
    note: String = "",
    countAsAuxiliary: Boolean = true,
  ) {
    val inTok = usage?.inputTokens ?: 0
    val outTok = usage?.outputTokens ?: 0
    val speed = if (outTok > 0 && elapsedMs > 0) (outTok * 1000L / elapsedMs).toInt() else (usage?.tokensPerSecond ?: 0)
    val logEntry = LlmCallLog(
      id = createId(),
      kind = kind,
      model = model,
      inputTokens = inTok,
      outputTokens = outTok,
      elapsedMs = elapsedMs,
      tokensPerSecond = speed,
      note = note,
      createdAt = System.currentTimeMillis(),
    )
    updateProject(projectId) { proj ->
      val addedAux = if (countAsAuxiliary) inTok + outTok else 0
      proj.copy(
        auxiliaryTokens = proj.auxiliaryTokens + addedAux,
        contextLimit = usage?.contextLimit ?: proj.contextLimit,
        callLogs = (proj.callLogs + logEntry).takeLast(MAX_CALL_LOGS),
      )
    }
  }

  // ---------- 项目管理 ----------

  /** 新建项目并打开：先进设定引导，四步讨论完才能开始创作 */
  fun createProject() {
    val now = System.currentTimeMillis()
    val project = createProject(createId(), now).copy(setupStage = SetupStage.CHARACTER)
    summaries[project.id] = project.toSummary()
    refreshList()
    activeProject = project
    persistNow(project)
  }

  fun openProject(id: String) {
    if (streamingId == id && streamingProject != null) {
      activeProject = streamingProject
      return
    }
    val cached = activeProject?.takeIf { it.id == id }
    if (cached != null) {
      return
    }
    viewModelScope.launch {
      val loaded = withContext(Dispatchers.IO) { repository.load(id) }
      if (loaded == null) {
        summaries.remove(id)
        refreshList()
        showNotice("项目已不存在")
        return@launch
      }
      activeProject = loaded
    }
  }

  /** 回到项目列表 */
  fun closeProject() {
    activeProject = null
  }

  /** 复制一个项目 */
  fun duplicateProject(id: String, suffix: String = " 副本") {
    val now = System.currentTimeMillis()
    val inMemory = when {
      streamingId == id -> streamingProject
      activeProject?.id == id -> activeProject
      else -> null
    }
    if (inMemory != null) {
      val baseTitle = inMemory.title.ifBlank { "未命名项目" }
      val copy = inMemory.copy(
        id = createId(),
        title = baseTitle + suffix,
        createdAt = now,
        updatedAt = now,
      )
      summaries[copy.id] = copy.toSummary()
      refreshList()
      persistNow(copy)
      showNotice("已复制项目：${copy.title}")
      return
    }
    viewModelScope.launch {
      val targetSummary = summaries[id]
      val baseTitle = targetSummary?.title?.ifBlank { "未命名项目" } ?: "未命名项目"
      val copied = withContext(saveDispatcher) {
        runCatching { repository.duplicate(id, baseTitle + suffix, now) }.getOrNull()
      }
      if (copied == null) {
        showNotice("项目已不存在")
        return@launch
      }
      summaries[copied.id] = copied.toSummary()
      refreshList()
      showNotice("已复制项目：${copied.title}")
    }
  }

  /**
   * 改项目名。
   *
   * 项目列表页里项目并没有打开，内存里没有它，改名要直接读盘改完再写回去；
   * 正打开着或正在生成的项目则改内存里的那一份。
   */
  fun renameProject(id: String, title: String) {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) {
      showNotice("项目名不能为空")
      return
    }
    val updated = updateProject(id) { it.copy(title = trimmed) }
    if (updated != null) {
      persistNow(updated)
      return
    }
    viewModelScope.launch {
      val renamed = withContext(Dispatchers.IO) {
        runCatching { repository.rename(id, trimmed) }.getOrNull()
      }
      if (renamed == null) {
        showNotice("项目已不存在")
        return@launch
      }
      summaries[id] = renamed.toSummary()
      refreshList()
    }
  }

  fun removeProject(id: String) {
    if (streamingId == id) {
      stopStream()
    }
    saveJobs.remove(id)?.cancel()
    summaries.remove(id)
    askedColorMeanings.remove(id)
    guidedSessions.remove(id)
    if (guidedSession?.projectId == id) {
      guidedSession = null
    }
    refreshList()
    if (activeProject?.id == id) {
      activeProject = null
    }
    viewModelScope.launch(saveDispatcher) { repository.delete(id) }
  }

  // ---------- 素材库 ----------

  /** 素材库内容，按更新时间降序 */
  var library by mutableStateOf<List<LibraryItem>>(emptyList())
    private set

  private fun loadLibrary() {
    viewModelScope.launch {
      library = withContext(Dispatchers.IO) {
        runCatching { libraryRepository.load() }
          .getOrDefault(emptyList())
          .sortedByDescending { it.updatedAt }
      }
    }
  }

  fun reloadLibrary() {
    loadLibrary()
  }

  private fun persistLibrary(items: List<LibraryItem>) {
    library = items.sortedByDescending { it.updatedAt }
    viewModelScope.launch(saveDispatcher) {
      runCatching { libraryRepository.save(items) }
        .onFailure { storageError = true }
    }
  }

  /** 把一条内容收进素材库；同名的同类内容只保留最新的一条 */
  fun addToLibrary(item: LibraryItem) {
    val now = System.currentTimeMillis()
    val stamped = item.copy(
      createdAt = if (item.createdAt == 0L) now else item.createdAt,
      updatedAt = now,
    )
    val rest = library.filterNot { it.kind == stamped.kind && it.name == stamped.name }
    persistLibrary(listOf(stamped) + rest)
  }

  fun removeFromLibrary(id: String) {
    persistLibrary(library.filterNot { it.id == id })
  }

  fun updateLibraryItem(item: LibraryItem) {
    val now = System.currentTimeMillis()
    persistLibrary(library.map { if (it.id == item.id) item.copy(updatedAt = now) else it })
  }

  /** 导出整个素材库，供用户存到别处 */
  fun exportLibrary(): String = libraryRepository.exportText(library, System.currentTimeMillis())

  /**
   * 导入素材库文件；返回新加进来的条数（同名的按导入的那份覆盖）。
   *
   * 插件文件也能直接导进来：插件本来就是素材库里的一类，
   * 免得用户拿到一个插件文件还要先建个项目才能用。
   */
  fun importLibrary(text: String): Int {
    val plugin = (PluginCodec.readDraft(text) as? PluginCodec.DraftResult.Ok)?.draft
    if (plugin != null) {
      val now = System.currentTimeMillis()
      val spec = pluginSpecOf(plugin, now)
      addToLibrary(libraryItemOf(spec, "外部导入", now))
      return 1
    }
    val incoming = libraryRepository.parse(text)
    if (incoming.isEmpty()) {
      return 0
    }
    val keys = incoming.map { it.kind to it.name }.toSet()
    val kept = library.filterNot { (it.kind to it.name) in keys }
    persistLibrary(incoming + kept)
    return incoming.size
  }

  /** 把素材库的一条复制进指定项目：复制副本，之后两边互不影响 */
  fun copyLibraryItemToProject(itemId: String, projectId: String) {
    val item = library.firstOrNull { it.id == itemId } ?: return
    if (!item.copyable()) {
      showNotice("「${item.name}」内容不全，复制不了")
      return
    }
    val now = System.currentTimeMillis()
    val updated = updateProject(projectId) { it.withLibraryItem(item, now) }
    if (updated != null) {
      // 项目就在前台：直接写盘，写成了再报成功
      viewModelScope.launch {
        if (!saveNow(updated)) {
          storageError = true
          showNotice("复制没成功：项目没能写进磁盘")
          return@launch
        }
        summaries[projectId] = updated.toSummary()
        refreshList()
        showNotice("已复制到项目：${item.name}")
      }
      return
    }
    viewModelScope.launch {
      val loaded = withContext(Dispatchers.IO) { repository.load(projectId) }
      if (loaded == null) {
        showNotice("复制没成功：找不到这个项目")
        return@launch
      }
      val next = loaded.withLibraryItem(item, now)
      if (!saveNow(next)) {
        storageError = true
        showNotice("复制没成功：项目没能写进磁盘")
        return@launch
      }
      summaries[projectId] = next.toSummary()
      refreshList()
      showNotice("已复制到项目：${item.name}")
    }
  }

  /**
   * 把素材库的多条一次复制进指定项目；返回真正复制进去的条数。
   *
   * 和单条复制一个规矩：复制副本、换新 id，两边互不相干。
   * 项目不在前台时从仓库里读出来再写回去，不会把当前内存里的那份冲掉。
   *
   * 写盘失败就不报「已复制」：报成功却没存上，用户回头找不到那些素材。
   */
  fun copyLibraryItemsToProject(itemIds: List<String>, projectId: String): Int {
    val picked = itemIds.mapNotNull { id -> library.firstOrNull { it.id == id } }
    // 内容缺了的条目复制不进去（只剩名字、没有正文），别把它们算进「已复制 N 条」
    val items = picked.filter { it.copyable() }
    if (items.isEmpty()) {
      showNotice("没有可复制的素材")
      return 0
    }
    val skipped = picked.size - items.size
    val now = System.currentTimeMillis()
    val updated = updateProject(projectId) { project ->
      items.fold(project) { acc, item -> acc.withLibraryItem(item, now) }
    }
    if (updated != null) {
      // 项目就在前台：直接写盘，写成了再报成功
      viewModelScope.launch {
        if (!saveNow(updated)) {
          storageError = true
          showNotice("复制没成功：项目没能写进磁盘")
          return@launch
        }
        summaries[projectId] = updated.toSummary()
        refreshList()
        showNotice(copyNotice(items.size, skipped))
      }
      return items.size
    }
    viewModelScope.launch {
      val loaded = withContext(Dispatchers.IO) { repository.load(projectId) }
      if (loaded == null) {
        showNotice("复制没成功：找不到这个项目")
        return@launch
      }
      val next = items.fold(loaded) { acc, item -> acc.withLibraryItem(item, now) }
      if (!saveNow(next)) {
        storageError = true
        showNotice("复制没成功：项目没能写进磁盘")
        return@launch
      }
      summaries[projectId] = next.toSummary()
      refreshList()
      showNotice(copyNotice(items.size, skipped))
    }
    return items.size
  }

  /** 立刻把项目写进磁盘；写成了才返回 true（取消排队里的旧写入，免得它把新内容盖回去） */
  private suspend fun saveNow(project: Project): Boolean {
    saveJobs.remove(project.id)?.cancel()
    val ok = withContext(saveDispatcher) { runCatching { repository.save(project) }.isSuccess }
    if (ok) {
      storageError = false
    }
    return ok
  }

  /** 复制了几条、有几条内容不全没复制 */
  private fun copyNotice(copied: Int, skipped: Int): String =
    if (skipped > 0) {
      "已复制 $copied 条到项目（另有 $skipped 条内容不全，没复制）"
    } else {
      "已复制 $copied 条到项目"
    }

  /** 把项目里的一条人物 / 背景 / 环境 / 插件收进素材库 */
  fun saveProjectPieceToLibrary(projectId: String, kind: LibraryKind, pieceId: String) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    val now = System.currentTimeMillis()
    val origin = project.title.ifBlank { "未命名项目" }
    val item = when (kind) {
      LibraryKind.CHARACTER ->
        project.characters.firstOrNull { it.id == pieceId }?.let { libraryItemOf(it, origin, now) }
      LibraryKind.BACKGROUND ->
        project.worldview.firstOrNull { it.id == pieceId }?.let { libraryItemOf(it, origin, now) }
      LibraryKind.ENVIRONMENT ->
        project.environments.firstOrNull { it.id == pieceId }?.let { libraryItemOf(it, origin, now) }
      LibraryKind.PLUGIN ->
        project.plugins.firstOrNull { it.id == pieceId }?.let { libraryItemOf(it, origin, now) }
    } ?: return
    addToLibrary(item)
    showNotice("已存入素材库：${item.name}")
  }

  fun setOption(id: String, key: String, value: Boolean) {
    updateProject(id) { project ->
      val options = when (key) {
        "diary" -> project.options.copy(diary = value)
        "body" -> project.options.copy(body = value)
        else -> project.options
      }
      project.copy(options = options, updatedAt = System.currentTimeMillis())
    }
  }

  fun setPremise(id: String, premise: String) {
    updateProject(id) { it.copy(premise = premise, lastInputTokens = null, updatedAt = System.currentTimeMillis()) }
  }

  /** 设置本项目的「输出优化系统提示词」：续写正文时追加到系统提示词里 */
  fun setOutputPrompt(id: String, prompt: String) {
    updateProject(id) { it.copy(outputPrompt = prompt, lastInputTokens = null, updatedAt = System.currentTimeMillis()) }
  }

  /** 手动直接编辑某条引导或回复正文（助手消息保留一次撤销备份） */
  fun editMessageContent(projectId: String, messageId: String, newContent: String) {
    val trimmed = newContent.trim()
    if (trimmed.isEmpty() || streaming || rewriting) return
    updateMessage(projectId, messageId) { msg ->
      if (msg.content == trimmed) return@updateMessage msg
      val backup = if (msg.role == "assistant") (msg.rewriteBackup ?: msg.content) else null
      msg.copy(content = trimmed, rewriteBackup = backup)
    }
    updateProject(projectId) { it.copy(lastInputTokens = null, updatedAt = System.currentTimeMillis()) }
      ?.let { persistNow(it) }
  }

  // ---------- 面板结构化数据手动维护 ----------

  fun saveCharacterManual(
    projectId: String,
    characterId: String?,
    name: String,
    role: String,
    summary: String,
    tagsText: String,
    organs: List<Organ>,
  ) {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return
    val tags = tagsText.split(',', '，', '、', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      val updated = if (characterId == null) {
        proj.characters + Character(
          id = createId(),
          name = cleanName,
          role = role.trim(),
          summary = summary.trim(),
          organs = organs,
          tags = tags,
        )
      } else {
        proj.characters.map { ch ->
          if (ch.id == characterId) {
            ch.copy(name = cleanName, role = role.trim(), summary = summary.trim(), organs = organs, tags = tags)
          } else {
            ch
          }
        }
      }
      proj.copy(characters = updated, lastInputTokens = null, updatedAt = now)
    }?.let { persistNow(it) }
  }

  fun deleteCharacterManual(projectId: String, characterId: String) {
    updateProject(projectId) { proj ->
      proj.copy(
        characters = proj.characters.filterNot { it.id == characterId },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  // ---------- 拓扑图：手动连线、断线、改关系描述 ----------

  /** 手动连线：两个人物之间新建一条关系；同一对人物、同一关系名不重复建 */
  fun addRelationManual(projectId: String, from: String, to: String, label: String, description: String) {
    val cleanFrom = from.trim()
    val cleanTo = to.trim()
    if (cleanFrom.isEmpty() || cleanTo.isEmpty() || cleanFrom.equals(cleanTo, ignoreCase = true)) return
    val cleanLabel = label.trim()
    val cleanDescription = description.trim()
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      val duplicated = proj.relations.any { relation ->
        relation.from.equals(cleanFrom, ignoreCase = true) &&
          relation.to.equals(cleanTo, ignoreCase = true) &&
          relation.label == cleanLabel
      }
      if (duplicated) {
        proj
      } else {
        proj.copy(
          relations = proj.relations + Relation(
            id = createId(),
            from = cleanFrom,
            to = cleanTo,
            label = cleanLabel,
            description = cleanDescription,
          ),
          lastInputTokens = null,
          updatedAt = now,
        )
      }
    }?.let { persistNow(it) }
  }

  /** 手动断线：删掉这一条关系，别的关系不动 */
  fun removeRelationManual(projectId: String, relationId: String) {
    updateProject(projectId) { proj ->
      proj.copy(
        relations = proj.relations.filterNot { it.id == relationId },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  /** 改关系名与关系说明：只动这条线，两端的人物名不变 */
  fun updateRelationManual(projectId: String, relationId: String, label: String, description: String) {
    val cleanLabel = label.trim()
    val cleanDescription = description.trim()
    updateProject(projectId) { proj ->
      proj.copy(
        relations = proj.relations.map { relation ->
          if (relation.id == relationId) {
            relation.copy(label = cleanLabel, description = cleanDescription)
          } else {
            relation
          }
        },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  /** 环境图连线 / 断线：把某个角色加进或移出某个环境的出场名单 */
  fun setEnvironmentCast(projectId: String, environmentName: String, characterName: String, present: Boolean) {
    val cleanEnvironment = environmentName.trim()
    val cleanCharacter = characterName.trim()
    if (cleanEnvironment.isEmpty() || cleanCharacter.isEmpty()) return
    updateProject(projectId) { proj ->
      val updated = proj.environments.map { environment ->
        if (environment.name.trim() != cleanEnvironment) {
          environment
        } else {
          val others = environment.characters.filterNot { it.trim().equals(cleanCharacter, ignoreCase = true) }
          environment.copy(characters = if (present) others + cleanCharacter else others)
        }
      }
      proj.copy(environments = updated, lastInputTokens = null, updatedAt = System.currentTimeMillis())
    }?.let { persistNow(it) }
  }

  /** 环境图的「改描述」改的是环境说明本身 */
  fun updateEnvironmentDescription(projectId: String, environmentId: String, description: String) {
    val cleanDescription = description.trim()
    updateProject(projectId) { proj ->
      proj.copy(
        environments = proj.environments.map { environment ->
          if (environment.id == environmentId) environment.copy(description = cleanDescription) else environment
        },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  fun saveItemManual(projectId: String, itemId: String?, name: String, status: String, description: String) {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      val updated = if (itemId == null) {
        proj.items + Item(createId(), cleanName, status.trim(), description.trim(), now, now)
      } else {
        proj.items.map { item ->
          if (item.id == itemId) {
            item.copy(name = cleanName, status = status.trim(), description = description.trim(), updatedAt = now)
          } else {
            item
          }
        }
      }
      proj.copy(items = updated, lastInputTokens = null, updatedAt = now)
    }?.let { persistNow(it) }
  }

  fun deleteItemManual(projectId: String, itemId: String) {
    updateProject(projectId) { proj ->
      proj.copy(
        items = proj.items.filterNot { it.id == itemId },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  fun saveWorldviewManual(projectId: String, entryId: String?, name: String, content: String) {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      val updated = if (entryId == null) {
        proj.worldview + WorldviewEntry(createId(), cleanName, content.trim(), now)
      } else {
        proj.worldview.map { entry ->
          if (entry.id == entryId) entry.copy(name = cleanName, content = content.trim(), updatedAt = now) else entry
        }
      }
      proj.copy(worldview = updated, lastInputTokens = null, updatedAt = now)
    }?.let { persistNow(it) }
  }

  fun deleteWorldviewManual(projectId: String, entryId: String) {
    updateProject(projectId) { proj ->
      proj.copy(
        worldview = proj.worldview.filterNot { it.id == entryId },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  fun saveDiaryManual(projectId: String, entryId: String?, title: String, content: String) {
    val cleanContent = content.trim()
    if (cleanContent.isEmpty()) return
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      val updated = if (entryId == null) {
        val lastMsgId = proj.messages.lastOrNull { it.role == "assistant" }?.id.orEmpty()
        proj.diary + DiaryEntry(
          id = createId(),
          messageId = lastMsgId,
          dateKey = proj.currentDateKey,
          title = title.trim(),
          content = cleanContent,
          createdAt = now,
        )
      } else {
        proj.diary.map { entry ->
          if (entry.id == entryId) entry.copy(title = title.trim(), content = cleanContent) else entry
        }
      }
      proj.copy(diary = updated, lastInputTokens = null, updatedAt = now)
    }?.let { persistNow(it) }
  }

  fun deleteDiaryManual(projectId: String, entryId: String) {
    updateProject(projectId) { proj ->
      proj.copy(
        diary = proj.diary.filterNot { it.id == entryId },
        lastInputTokens = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  fun updateDateRecordManual(projectId: String, dateKey: String, label: String, note: String, setAsCurrent: Boolean) {
    val now = System.currentTimeMillis()
    val previousKey = activeProject?.takeIf { it.id == projectId }?.currentDateKey
    val updated = updateProject(projectId) { proj ->
      val updatedDates = proj.dates.map { record ->
        if (record.key == dateKey) {
          record.copy(
            label = label.trim().ifEmpty { record.label },
            note = note.trim(),
            auto = if (note.trim().isNotEmpty()) false else record.auto,
          )
        } else {
          record
        }
      }
      proj.copy(
        dates = updatedDates,
        currentDateKey = if (setAsCurrent) dateKey else proj.currentDateKey,
        lastInputTokens = null,
        updatedAt = now,
      )
    } ?: return
    persistNow(updated)
    // 「设为当前日期」也是换日期：挪到以后的日子，剧情就断在两个时间点中间，
    // 跟「进入下一天」一样要补一段过渡段，这条入口以前是漏的
    if (!setAsCurrent || previousKey == null || previousKey == dateKey) {
      return
    }
    val calendar = updated.calendars.find { cal -> dateKey.startsWith("${cal.id}|") } ?: return
    val from = updated.dates.find { it.key == previousKey && it.calendarId == calendar.id } ?: return
    val to = updated.dates.find { it.key == dateKey && it.calendarId == calendar.id } ?: return
    if (dateIndexOf(calendar, RuleDate(to.year, to.month, to.day)) <=
      dateIndexOf(calendar, RuleDate(from.year, from.month, from.day))
    ) {
      return
    }
    schedulePluginRun(projectId)
    requestDayTransition(projectId, calendar, previousKey, dateKey, 0, null)
  }

  fun updateColorMeaningManual(projectId: String, calendarId: String, color: String, meaning: String) {
    val now = System.currentTimeMillis()
    askedColorMeanings[projectId]?.remove("$calendarId|$color")
    updateProject(projectId) { proj ->
      val updatedCals = proj.calendars.map { cal ->
        if (cal.id == calendarId) {
          cal.copy(
            colors = cal.colors.map { cm ->
              if (cm.color.equals(color, ignoreCase = true)) cm.copy(meaning = meaning.trim()) else cm
            },
          )
        } else {
          cal
        }
      }
      proj.copy(calendars = updatedCals, lastInputTokens = null, updatedAt = now)
    }?.let { persistNow(it) }
  }

  // ---------- 背景图 ----------

  /** 换主页背景图；传 null 就是清掉 */
  fun setHomeBackground(uri: Uri?) {
    val context = getApplication<Application>()
    if (uri == null) {
      val old = settings.homeBackground
      settings.updateHomeBackground(null)
      WallpaperStore.remove(context, old)
      return
    }
    viewModelScope.launch {
      val name = withContext(Dispatchers.IO) { WallpaperStore.import(context, uri) }
      if (name == null) {
        showNotice("这张图片读不出来")
        return@launch
      }
      val old = settings.homeBackground
      settings.updateHomeBackground(name)
      withContext(Dispatchers.IO) { WallpaperStore.remove(context, old) }
      showNotice("已更换主页背景图")
    }
  }

  /** 换这个项目自己的背景图；传 null 就是清掉（清掉后跟着主页那套走） */
  fun setProjectBackground(projectId: String, uri: Uri?) {
    val context = getApplication<Application>()
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (uri == null) {
      val old = project.backgroundImage
      updateProject(projectId) { it.copy(backgroundImage = null, updatedAt = System.currentTimeMillis()) }
        ?.let { persistNow(it) }
      WallpaperStore.remove(context, old)
      return
    }
    viewModelScope.launch {
      val name = withContext(Dispatchers.IO) { WallpaperStore.import(context, uri) }
      if (name == null) {
        showNotice("这张图片读不出来")
        return@launch
      }
      val old = project.backgroundImage
      updateProject(projectId) { it.copy(backgroundImage = name, updatedAt = System.currentTimeMillis()) }
        ?.let { persistNow(it) }
      withContext(Dispatchers.IO) { WallpaperStore.remove(context, old) }
      showNotice("已更换项目背景图")
    }
  }

  // ---------- 插件：沙箱执行 + 宿主约束 + 模型改写审批 ----------

  /** 正在跑插件或正在让模型写插件 */
  var pluginBusy by mutableStateOf(false)
    private set

  /** 当前这一轮插件任务：生成正文前要等它跑完，模型才能看到插件写下的词条 */
  private var pluginJob: Job? = null

  /** 这一轮正文写完后要补跑的插件：项目 id 与这一轮的正文 */
  private var pendingPluginRun: Pair<String, String>? = null

  /**
   * 一轮正文之后跑一遍启用的插件。
   *
   * [storyText] 是这一轮新写的正文：插件靠它按本轮的情节微调数值。
   * 没有新正文的时候（比如日期刚挪过去）传空串，插件就只按日期推进。
   */
  private fun schedulePluginRun(projectId: String, storyText: String = "") {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (project.plugins.none { it.enabled }) {
      return
    }
    runPlugins(projectId, null, storyText)
  }

  /** 用户手动跑一次：只跑一个插件，或者跑全部启用的插件 */
  fun runPluginNow(projectId: String, pluginId: String? = null) {
    // 手动跑不帶正文：不然上一轮的剧情会被再算一遍
    runPlugins(projectId, pluginId, "")
  }

  private fun runPlugins(projectId: String, onlyPluginId: String?, storyText: String) {
    if (pluginBusy || streaming || backfilling) {
      return
    }
    val snapshot = activeProject?.takeIf { it.id == projectId } ?: return
    val enabled = snapshot.plugins.filter { it.enabled && (onlyPluginId == null || it.id == onlyPluginId) }
    if (enabled.isEmpty()) {
      showNotice("没有启用的插件")
      return
    }
    // 往通道发消息的插件先跑，订阅的后跑：订阅方才收得到上游这一轮的消息
    val specs = PluginBus.order(enabled)
    pluginBusy = true
    pluginJob = viewModelScope.launch {
      try {
        val round = snapshot.roundCount()
        val now = System.currentTimeMillis()
        val runs = mutableListOf<PluginRun>()
        // 插件真的改过的面板：项目中途被人动过时，用它们把改动补回最新项目
        val writes = mutableListOf<PanelBridge.PanelWrite>()
        // 插件之间的消息总线：一轮里插件按依赖顺序跑，消息顺着通道传下去
        val bus = PluginBus()
        // 插件问模型：用项目当前的模型配置，答案原样交给脚本
        val askRunner = PluginAskRunner { question, turns ->
          val config = currentConfig()
          val started = System.currentTimeMillis()
          val (text, usage) = client.complete(
            config,
            turns,
            StreamOptions(maxTokens = question.ask.maxTokens),
          )
          recordCallLog(
            projectId = projectId,
            kind = "plugin.ask",
            model = config.model,
            usage = usage,
            elapsedMs = System.currentTimeMillis() - started,
            note = "插件提问：${question.ask.key}",
          )
          text
        }
        var working = snapshot
        specs.forEach { spec ->
          // 绑定范围：插件声明它管哪些人，宿主照着算，越界的改动会被驳回
          val bound = PluginBindings.boundCharacters(working, spec)
          val scope = PluginBindings.scopeOf(working, spec)
          val boundNames = bound.map { it.name }.filter { it.isNotBlank() }
          // 插件自己声明了问题、用户又打开了「模型问答」，才真的去问模型：
          // 问来的答案让插件能照着本轮情节自己更新状态，不靠大模型记得写
          val answers = if (spec.askEnabled && spec.asks.isNotEmpty() && storyText.isNotBlank()) {
            askRunner.run(spec, bound, storyText)
          } else {
            emptyList()
          }
          // 这个插件收到的消息：上游插件这一轮发来的
          val inbox = bus.snapshotFor(spec)
          // 这个插件发出的消息：跑完它自己所有的面板之后再发出去
          val outMessages = mutableListOf<PluginMessage>()
          val specRuns = mutableListOf<PluginRun>()
          spec.targets.filter { it in PluginPanels.ALL }.forEach { panel ->
            val before = PanelBridge.entriesOf(working, panel)
            val outcome = withContext(Dispatchers.Default) {
              PluginEngine.run(
                spec,
                panel,
                before,
                round,
                context = pluginContextOf(working, spec, storyText, answers, inbox),
              )
            }
            if (!outcome.ok) {
              specRuns += PluginRun(
                pluginId = spec.id,
                pluginName = spec.name,
                panel = panel,
                ok = false,
                message = outcome.message,
                changed = 0,
                elapsedMs = outcome.elapsedMs,
                at = now,
                boundCharacters = boundNames,
                source = PluginRunSources.STORY,
              )
              return@forEach
            }
            val verdict = PluginGuard.enforce(spec, panel, before, outcome.entries, scope)
            if (verdict.accepted == 0) {
              specRuns += PluginRun(
                pluginId = spec.id,
                pluginName = spec.name,
                panel = panel,
                ok = verdict.rejected == 0,
                message = if (verdict.rejected == 0) "没有改动" else verdict.reasons.joinToString("；"),
                changed = 0,
                elapsedMs = outcome.elapsedMs,
                at = now,
                boundCharacters = boundNames,
                source = PluginRunSources.STORY,
              )
              return@forEach
            }
            // 这一轮实际改动了哪些角色：和改动前逐条比对出来
            val affected = if (panel == PluginPanels.CHARACTER) {
              PluginBindings.affectedCharacters(working, before, verdict.entries)
            } else {
              emptyList()
            }
            val next = PanelBridge.withEntries(working, panel, verdict.entries, now)
            // 日期只有用户能改：插件把当前日期弄丢了，这一轮整个作废
            if (panel == PluginPanels.DATE && working.currentDateKey != null && next.currentDateKey == null) {
              specRuns += PluginRun(
                pluginId = spec.id,
                pluginName = spec.name,
                panel = panel,
                ok = false,
                message = "插件不能动当前日期",
                changed = 0,
                elapsedMs = outcome.elapsedMs,
                at = now,
                boundCharacters = boundNames,
                source = PluginRunSources.STORY,
              )
              return@forEach
            }
            working = next
            // 这一轮插件改动了哪几条：逐条和改动前比出来
            val changed = verdict.entries.filter { entry ->
              val id = entry["id"]?.toString().orEmpty()
              before.firstOrNull { it["id"]?.toString() == id } != entry
            }
            if (changed.isNotEmpty()) {
              writes += PanelBridge.PanelWrite(panel, before, verdict.entries)
            }
            // 消息要等改动真的生效了才发出去：没被采纳的话，它说的那些事不算数
            outMessages += outcome.messages
            specRuns += PluginRun(
              pluginId = spec.id,
              pluginName = spec.name,
              panel = panel,
              ok = true,
              message = verdict.reasons.joinToString("；"),
              changed = verdict.accepted,
              elapsedMs = outcome.elapsedMs,
              at = now,
              boundCharacters = boundNames,
              affectedCharacters = affected,
              source = PluginRunSources.STORY,
            )
          }
          // 发消息：只往这个插件声明发布的通道发
          val published = bus.publish(spec, outMessages)
          // 运行日志里写明这一轮问了模型几次、发了多少消息
          val notes = mutableListOf<String>()
          if (answers.isNotEmpty()) {
            notes += "问了模型 ${answers.size} 次"
          }
          if (published > 0) {
            notes += "发出消息 $published 条"
          }
          if (inbox.isNotEmpty()) {
            notes += "收到消息 ${inbox.values.sumOf { it.size }} 条"
          }
          if (notes.isNotEmpty()) {
            val note = notes.joinToString("；")
            specRuns.indices.forEach { index ->
              val run = specRuns[index]
              val message = if (run.message.isBlank()) note else "${run.message}；$note"
              specRuns[index] = run.copy(message = message)
            }
          }
          runs += specRuns
        }
        updateProject(projectId) { entry ->
          // 跑插件期间项目又变了（模型刚写完一轮）：把插件改过的那几条补到最新项目上，
          // 而不是整份丢弃——丢弃的话这一轮算出来的数值就白改了
          val base = if (entry.updatedAt == snapshot.updatedAt) {
            working
          } else {
            writes.fold(entry) { acc, write -> PanelBridge.mergeWrite(acc, write, now) }
          }
          base.copy(
            pluginRuns = (entry.pluginRuns + runs).takeLast(MAX_PLUGIN_RUNS),
            // 插件问模型的调用日志与 token 计数：一并保住，别被这份快照覆盖掉
            callLogs = entry.callLogs,
            auxiliaryTokens = entry.auxiliaryTokens,
            contextLimit = entry.contextLimit,
          )
        }?.let { persistNow(it) }
      } finally {
        pluginBusy = false
      }
    }
  }

  /**
   * 插件的只读上下文：当前日期、日历形状，这一轮新写的正文，
   * 以及它声明要改的其它面板的快照。
   *
   * 脚本只能写它这一轮正在改的那个面板，别的面板只读——这样宿主的约束核对才站得住。
   * [storyText] 是本轮正文：插件靠它按剧情微调数值（谁喝了水、谁来了月经）。
   * [answers] 是插件问过模型之后拿到的答案；[messages] 是别的插件这一轮发来的消息。
   * [extra] 是这一轮特有的只读信息：互动里的时刻（当天的第几分钟）就靠它传给插件，
   * 插件才知道跳过的那几个小时是真的过去了。
   */
  private fun pluginContextOf(
    project: Project,
    spec: PluginSpec,
    storyText: String = "",
    answers: List<PluginAnswer> = emptyList(),
    messages: Map<String, List<Map<String, Any?>>> = emptyMap(),
    extra: Map<String, Any?> = emptyMap(),
  ): Map<String, Any?> = mapOf(
    "currentDateKey" to project.currentDateKey,
    "calendars" to project.calendars.map { calendar ->
      mapOf(
        "id" to calendar.id,
        "name" to calendar.name,
        "monthsPerYear" to calendar.monthsPerYear,
        "daysPerMonth" to calendar.daysPerMonth,
      )
    },
    "panels" to spec.targets
      .filter { it in PluginPanels.ALL }
      .associateWith { panel -> PanelBridge.entriesOf(project, panel) },
    // 被绑定的角色：插件以这份名单为准，名单为空说明它没声明绑定
    "boundCharacters" to PluginBindings.boundCharacters(project, spec).map { character ->
      mapOf(
        "id" to character.id,
        "name" to character.name,
        "tags" to character.tags,
      )
    },
    // 本轮正文：插件按剧情微调数值时读它
    "storyText" to storyText.takeLast(STORY_TEXT_LIMIT),
    // 模型问答的结果：脚本按 ask 的 key 取
    "answers" to answers.map { answer ->
      mapOf(
        "key" to answer.key,
        "value" to answer.value,
        "raw" to answer.raw,
        "characterId" to answer.characterId,
        "characterName" to answer.characterName,
      )
    },
    // 别的插件这一轮发来的消息：按通道名分组
    "messages" to messages,
  ) + extra

  fun setPluginEnabled(projectId: String, pluginId: String, enabled: Boolean) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      proj.copy(
        plugins = proj.plugins.map { if (it.id == pluginId) it.copy(enabled = enabled, updatedAt = now) else it },
        updatedAt = now,
      )
    }?.let { persistNow(it) }
  }

  /**
   * 打开或关掉「模型问答」。
   *
   * 插件声明了问题才有得问；这个开关决定它到底会不会真的去问模型：
   * 问模型要花用户自己的额度，正文也会发给服务商，所以默认关着，由用户自己打开。
   */
  fun setPluginAskEnabled(projectId: String, pluginId: String, enabled: Boolean) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      proj.copy(
        plugins = proj.plugins.map {
          if (it.id == pluginId) it.copy(askEnabled = enabled, updatedAt = now) else it
        },
        updatedAt = now,
      )
    }?.let { persistNow(it) }
  }

  fun removePlugin(projectId: String, pluginId: String) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      proj.copy(plugins = proj.plugins.filterNot { it.id == pluginId }, updatedAt = now)
    }?.let { persistNow(it) }
  }

  /** 从外部导入一个插件文件；文件内容读不出来时把原因说清楚 */
  fun importPluginFile(projectId: String, file: PluginImportFile): Boolean {
    val text = file.text
    if (text == null) {
      val reason = file.readError?.let { "：$it" }.orEmpty()
      showNotice("读不到「${file.name}」的内容$reason；换个文件管理器再选一次，或先把文件存到手机本地")
      return false
    }
    return importPluginText(projectId, text, file.name)
  }

  /** 从外部导入一个插件文件；导入的插件默认不启用，由用户自己打开 */
  fun importPluginText(projectId: String, text: String, fileName: String = ""): Boolean {
    val label = fileName.takeIf { it.isNotBlank() }?.let { "「$it」" } ?: "这个文件"
    val draft = when (val result = PluginCodec.readDraft(text)) {
      is PluginCodec.DraftResult.Ok -> result.draft
      is PluginCodec.DraftResult.Failed -> {
        showNotice(describeDraftFailure(label, result))
        return false
      }
    }
    val project = activeProject?.takeIf { it.id == projectId }
    if (project == null) {
      // 以前这里会悄悄什么都不做却照样提示成功，插件其实没进项目
      showNotice("没有找到要导入的项目，插件没有导入")
      return false
    }
    val sameName = project.plugins.firstOrNull { it.name == draft.name }
    if (sameName != null) {
      // 项目里已经有同名插件：换掉它还是两个都留着，让用户自己定
      pluginImportConflict = PluginImportConflict(
        projectId = projectId,
        fileName = fileName,
        pluginName = draft.name,
        existing = sameName,
        draft = draft,
      )
      return true
    }
    applyPluginImport(projectId, pluginSpecOf(draft, System.currentTimeMillis()), replace = false)
    return true
  }

  /** 导入同名插件时的待决问题 */
  data class PluginImportConflict(
    val projectId: String,
    val fileName: String,
    val pluginName: String,
    /** 项目里已有的那个插件 */
    val existing: PluginSpec,
    /** 这次导入的文件读出来的插件 */
    val draft: PluginCodec.Draft,
  )

  /** 项目里已有同名插件，等用户说一声怎么办 */
  var pluginImportConflict by mutableStateOf<PluginImportConflict?>(null)
    private set

  /** 用户对「同名插件」的回答 */
  enum class PluginImportChoice {
    /** 用文件里的内容替换掉原来那个 */
    REPLACE,

    /** 两个都留着 */
    KEEP_BOTH,

    /** 算了，不导入 */
    CANCEL,
  }

  /** 处理同名插件的待决问题 */
  fun resolvePluginImportConflict(choice: PluginImportChoice) {
    val conflict = pluginImportConflict ?: return
    pluginImportConflict = null
    if (choice == PluginImportChoice.CANCEL) {
      showNotice("没有导入插件「${conflict.pluginName}」")
      return
    }
    val spec = pluginSpecOf(conflict.draft, System.currentTimeMillis())
    applyPluginImport(conflict.projectId, spec, replace = choice == PluginImportChoice.REPLACE)
  }

  /** 把插件放进项目：替换同名的那一个，还是直接加进来 */
  private fun applyPluginImport(projectId: String, spec: PluginSpec, replace: Boolean) {
    val now = System.currentTimeMillis()
    val project = activeProject?.takeIf { it.id == projectId }
    if (project == null) {
      showNotice("没有找到要导入的项目，插件没有导入")
      return
    }
    val merged = if (replace) {
      PluginUpdate.merge(project.plugins, spec)
    } else {
      PluginUpdate.Merged(plugins = project.plugins + spec, replaced = false)
    }
    val updated = updateProject(projectId) { proj ->
      proj.copy(plugins = merged.plugins, updatedAt = now)
    }
    if (updated == null) {
      showNotice("没有找到要导入的项目，插件没有导入")
      return
    }
    persistNow(updated)
    showNotice(
      if (merged.replaced) {
        "已更新项目里的插件「${spec.name}」，启用状态不变"
      } else {
        "已导入插件「${spec.name}」，默认不启用"
      },
    )
  }

  /** 没读出插件草稿时给用户看的一句话：说清楚是哪一类问题 */
  private fun describeDraftFailure(label: String, failure: PluginCodec.DraftResult.Failed): String =
    when (failure.reason) {
      PluginCodec.DraftFailure.EMPTY -> "$label 是空的"
      PluginCodec.DraftFailure.NOT_JSON ->
        "$label 里没有 JSON；插件文件是 .json 文本，是不是选错了文件？"
      PluginCodec.DraftFailure.WRONG_FORMAT ->
        "$label 是别的格式（format=${failure.detail}），不是 Auralore 的插件文件"
      PluginCodec.DraftFailure.MISSING_FIELDS ->
        "$label 是 JSON，但里面没有插件需要的 name 与 script，不是插件文件"
    }

  /**
   * 让模型写一个插件，或者改写一个已有的插件。
   *
   * 改写「用户从外部导入的插件」时不会直接生效，而是存成待审版本，要用户点头。
   */
  fun askAgentForPlugin(projectId: String, pluginId: String?, instruction: String) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (streaming || backfilling || pluginBusy || skippingDiaries) {
      showNotice("正在生成中，等这一轮结束再试")
      return
    }
    val clean = instruction.trim()
    if (clean.isEmpty()) {
      return
    }
    val existing = pluginId?.let { id -> project.plugins.find { it.id == id } }
    val config = currentConfig()
    pluginBusy = true
    viewModelScope.launch {
      var raw = ""
      try {
        val source = updateProject(projectId) { it } ?: return@launch
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        streamWithRetry(
          config = config,
          turns = buildPluginAuthorContext(source, existing, clean),
          options = StreamOptions(maxTokens = 4096),
          onAttempt = { raw = "" },
          onText = { delta -> raw += delta },
          onUsage = { usage = it },
        )
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = projectId,
          kind = "plugin",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = if (existing == null) "让模型写插件" else "让模型改写插件「${existing.name}」",
        )
        val draft = PluginCodec.parseDraft(raw)
        if (draft == null) {
          showNotice("模型没有给出可用的插件")
          return@launch
        }
        val now = System.currentTimeMillis()
        if (existing == null) {
          val spec = PluginSpec(
            id = createId(),
            name = draft.name,
            version = 1,
            description = draft.description,
            language = draft.language,
            script = draft.script,
            targets = draft.targets,
            constraints = draft.constraints,
            hints = draft.hints,
            bindings = draft.bindings,
            panels = draft.panels,
            asks = draft.asks,
            channels = draft.channels,
            source = PluginSource.AGENT,
            enabled = false,
            createdAt = now,
            updatedAt = now,
          )
          updateProject(projectId) { it.copy(plugins = it.plugins + spec, updatedAt = now) }
          showNotice("模型写好了插件「${spec.name}」，默认不启用，你看过脚本再打开")
        } else if (existing.source == PluginSource.IMPORTED) {
          // 外部导入的插件：模型改写必须等用户同意
          val revision = PluginRevision(
            script = draft.script,
            description = draft.description,
            targets = draft.targets,
            constraints = draft.constraints,
            bindings = draft.bindings,
            panels = draft.panels,
            asks = draft.asks,
            channels = draft.channels,
            proposedBy = PluginSource.AGENT,
            note = draft.note,
            createdAt = now,
          )
          updateProject(projectId) { entry ->
            entry.copy(
              plugins = entry.plugins.map { if (it.id == existing.id) it.copy(pendingRevision = revision) else it },
              updatedAt = now,
            )
          }
          showNotice("模型改写了外部导入的插件「${existing.name}」，等你同意后才会生效")
        } else {
          updateProject(projectId) { entry ->
            entry.copy(
              plugins = entry.plugins.map {
                if (it.id == existing.id) {
                  it.copy(
                    script = draft.script,
                    description = draft.description.ifBlank { it.description },
                    targets = draft.targets,
                    constraints = draft.constraints,
                    hints = draft.hints,
                    bindings = draft.bindings,
                    panels = draft.panels,
                    asks = draft.asks,
                    channels = draft.channels,
                    version = it.version + 1,
                    updatedAt = now,
                  )
                } else {
                  it
                }
              },
              updatedAt = now,
            )
          }
          showNotice("模型改好了插件「${existing.name}」")
        }
      } catch (cancellation: CancellationException) {
        showNotice("已停止")
      } catch (error: Throwable) {
        showNotice("写插件失败：${errorMessage(error)}")
      } finally {
        pluginBusy = false
        updateProject(projectId) { it }?.let { persistNow(it) }
      }
    }
  }

  /** 用户同意模型对外部导入插件的改写 */
  fun approvePluginRevision(projectId: String, pluginId: String) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      proj.copy(
        plugins = proj.plugins.map { spec ->
          val revision = spec.pendingRevision ?: return@map spec
          if (spec.id != pluginId) {
            spec
          } else {
            spec.copy(
              script = revision.script,
              description = revision.description.ifBlank { spec.description },
              targets = revision.targets,
              constraints = revision.constraints,
              bindings = revision.bindings,
              panels = revision.panels,
              asks = revision.asks,
              channels = revision.channels,
              version = spec.version + 1,
              pendingRevision = null,
              updatedAt = now,
            )
          }
        },
        updatedAt = now,
      )
    }?.let { persistNow(it) }
    showNotice("已同意，插件改写生效")
  }

  /** 用户拒绝模型对外部导入插件的改写：脚本与权限原封不动 */
  fun rejectPluginRevision(projectId: String, pluginId: String) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { proj ->
      proj.copy(
        plugins = proj.plugins.map { if (it.id == pluginId) it.copy(pendingRevision = null) else it },
        updatedAt = now,
      )
    }?.let { persistNow(it) }
    showNotice("已拒绝，插件保持原样")
  }

  // ---------- 创建页：和模型讨论着建人物 / 背景 / 环境 ----------

  var createSession by mutableStateOf<CreateSession?>(null)
    private set

  /** 打开创建页 */
  fun startCreate(projectId: String, kind: LibraryKind) {
    if (streaming || backfilling || skippingDiaries) {
      showNotice("正在生成中，等这一轮结束再开始")
      return
    }
    createSession = CreateSession(projectId, kind)
  }

  fun closeCreate() {
    createSession = null
  }

  /**
   * 创建页里发一句话。
   *
   * 模型这一轮确认下来的条目当场落库，并同时收进素材库——不攒到最后。
   */
  fun sendCreate(text: String) {
    val session = createSession ?: return
    runCreateRound(session, text, guided = false)
  }

  /**
   * 和模型讨论一轮，模型确认下来的条目当场落库。
   *
   * 创建页与新项目引导共用这一套；[guided] 只影响提示词里要不要交代「这是引导的第几步」。
   */
  private fun runCreateRound(session: CreateSession, text: String, guided: Boolean) {
    val clean = text.trim()
    if (clean.isEmpty() || session.streaming) {
      return
    }
    val userMessage = CreateMessage(id = createId(), role = "user", content = clean)
    val assistant = CreateMessage(id = createId(), role = "assistant", content = "", status = "streaming")
    session.messages = session.messages + userMessage + assistant
    session.streaming = true
    session.live = ""
    val config = currentConfig()
    viewModelScope.launch {
      var raw = ""
      try {
        val project = currentProjectOf(session.projectId) ?: return@launch
        val history = session.messages
          .dropLast(1)
          .filter { it.content.isNotBlank() }
          .map { it.role to it.content }
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        streamWithRetry(
          config = config,
          turns = buildCreateContext(project, session.kind, history, guided),
          options = StreamOptions(maxTokens = 4096),
          onAttempt = { raw = "" },
          onText = { delta ->
            raw += delta
            session.live = splitState(raw).first
          },
          onUsage = { usage = it },
        )
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = session.projectId,
          kind = "create",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = "创建页讨论（${session.kind.name}）",
        )
        val (visible, json) = splitState(raw)
        val state = parseState(json)
        var created: List<String> = emptyList()
        if (state != null) {
          val current = currentProjectOf(session.projectId) ?: return@launch
          val now = System.currentTimeMillis()
          // 只认这一步自己的那一类：提示词只让模型写一个字段，多写的按类别挡掉
          val (next, touched) = if (session.kind == LibraryKind.PLUGIN) {
            applyCreatedPlugins(current, state, now)
          } else {
            applyCreatedPieces(current, state, now, only = session.kind)
          }
          if (touched.isNotEmpty()) {
            // 就算这一轮还没结束用户就把引导页关掉了，确认下来的条目也照样落库
            saveCreated(session.projectId, next)
            created = touched
            session.created = session.created + touched.filter { it !in session.created }
            addCreatedToLibrary(next, session.kind, touched, now)
          }
        }
        session.messages = session.messages.map { message ->
          if (message.id == assistant.id) {
            message.copy(content = visible, created = created, status = "done")
          } else {
            message
          }
        }
      } catch (cancellation: CancellationException) {
        session.messages = session.messages.map { message ->
          if (message.id == assistant.id) message.copy(content = splitState(raw).first, status = "stopped") else message
        }
      } catch (error: Throwable) {
        session.messages = session.messages.map { message ->
          if (message.id == assistant.id) {
            message.copy(content = splitState(raw).first, status = "error", error = errorMessage(error))
          } else {
            message
          }
        }
      } finally {
        session.streaming = false
        session.live = ""
        updateProject(session.projectId) { it }?.let { persistNow(it) }
      }
    }
  }

  // ---------- 新项目引导：人物 → 环境 → 世界观 → 插件，全部讨论完才能进入创作 ----------

  var guidedSession by mutableStateOf<GuidedSession?>(null)
    private set

  /** 每个项目自己的引导记录：中途关掉再打开，讨论过程还在 */
  private val guidedSessions = mutableMapOf<String, GuidedSession>()

  /** 打开引导页；引导已经走完的项目不会打开 */
  fun startGuided(projectId: String) {
    if (streaming || backfilling || skippingDiaries) {
      showNotice("正在生成中，等这一轮结束再开始")
      return
    }
    if (guidedSession?.projectId == projectId) {
      return
    }
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (!SetupStage.isGuided(project.setupStage)) {
      return
    }
    val session = guidedSessions.getOrPut(projectId) { GuidedSession(projectId, project.setupStage) }
    // 项目里记着走到第几步，就从那一步接着讨论
    session.stage = project.setupStage
    guidedSession = session
  }

  /** 关掉引导页；讨论记录留着，下次打开同一个项目接着聊 */
  fun closeGuided() {
    guidedSession = null
  }

  /** 引导页里发一句话：模型确认下来的条目当场落库 */
  fun sendGuided(text: String) {
    val session = guidedSession ?: return
    runCreateRound(session.current, text, guided = true)
  }

  /** 这一步讨论完了，进入下一步；最后一步走完引导就结束，可以进入创作 */
  fun advanceGuided() {
    val session = guidedSession ?: return
    if (session.streaming) {
      return
    }
    val next = SetupStage.next(session.stage)
    if (next == SetupStage.DONE) {
      finishGuided()
      return
    }
    session.stage = next
    persistStage(session.projectId, next)
  }

  /** 回头补已经走过的某一步（不能跳到还没讨论的步骤） */
  fun goToGuidedStage(stage: String) {
    val session = guidedSession ?: return
    if (session.streaming || stage == session.stage) {
      return
    }
    val currentPosition = SetupStage.positionOf(session.stage)
    val targetPosition = SetupStage.positionOf(stage)
    if (targetPosition < 1 || targetPosition > currentPosition) {
      return
    }
    session.stage = stage
    persistStage(session.projectId, stage)
  }

  /** 用户明确表示这一步不需要（目前只有插件这一步提供）；要先和 AI 讨论过一轮才能选 */
  fun declineGuidedStage() {
    val session = guidedSession ?: return
    if (session.streaming) {
      return
    }
    val discussed = session.current.messages.any { it.role == "assistant" && it.status == "done" }
    if (!discussed) {
      showNotice("先和 AI 讨论一轮，再决定要不要插件")
      return
    }
    session.declined = session.declined + session.stage
    advanceGuided()
  }

  private fun finishGuided() {
    val session = guidedSession ?: return
    val now = System.currentTimeMillis()
    updateProject(session.projectId) { it.copy(setupStage = SetupStage.DONE, updatedAt = now) }
      ?.let { persistNow(it) }
    guidedSessions.remove(session.projectId)
    guidedSession = null
    showNotice("设定讨论完了，可以开始创作")
  }

  /** 把「走到第几步」记进项目里：中途关掉应用，回来还在这一步 */
  private fun persistStage(projectId: String, stage: String) {
    val now = System.currentTimeMillis()
    updateProject(projectId) { it.copy(setupStage = stage, updatedAt = now) }?.let { persistNow(it) }
  }

  /** 创建页这一轮要用的项目：优先用内存里正开着的那份，不在了就从磁盘读 */
  private suspend fun currentProjectOf(projectId: String): Project? {
    activeProject?.takeIf { it.id == projectId }?.let { return it }
    streamingProject?.takeIf { it.id == projectId }?.let { return it }
    return withContext(Dispatchers.IO) { repository.load(projectId) }
  }

  /** 把这一轮确认下来的条目落库：项目还开着就更新内存里的那份，不在了就直接写盘 */
  private suspend fun saveCreated(projectId: String, next: Project) {
    val updated = updateProject(projectId) { next }
    if (updated != null) {
      persistNow(updated)
      return
    }
    // 项目已经被关掉或换掉了：直接写盘，写不成功要如实说出来，不能悄悄丢掉
    val saved = withContext(Dispatchers.IO) { runCatching { repository.save(next) }.isSuccess }
    if (!saved) {
      showNotice("这一轮讨论的结果没能写进本地存储，请重试一次")
    }
  }

  /** 创建页里建好的条目同时收进素材库，别的项目里也能拿来用 */  private fun addCreatedToLibrary(project: Project, kind: LibraryKind, names: List<String>, now: Long) {
    names.forEach { name ->
      when (kind) {
        LibraryKind.CHARACTER -> project.characters
          .find { it.name.equals(name, ignoreCase = true) }
          ?.let { addToLibrary(libraryItemOf(it, project.title, now)) }
        LibraryKind.BACKGROUND -> project.worldview
          .find { it.name.equals(name, ignoreCase = true) }
          ?.let { addToLibrary(libraryItemOf(it, project.title, now)) }
        LibraryKind.ENVIRONMENT -> project.environments
          .find { it.name.equals(name, ignoreCase = true) }
          ?.let { addToLibrary(libraryItemOf(it, project.title, now)) }
        LibraryKind.PLUGIN -> project.plugins
          .find { it.name.equals(name, ignoreCase = true) }
          ?.let { addToLibrary(libraryItemOf(it, project.title, now)) }
      }
    }
  }

  // ---------- 日期流程：日期只有用户能改，模型只能建议 ----------

  /** 忽略模型给的日期建议 */
  fun dismissDateAdvice(projectId: String) {
    updateProject(projectId) { proj ->
      if (proj.dateAdvice == null) proj else proj.copy(dateAdvice = null, updatedAt = System.currentTimeMillis())
    }?.let { persistNow(it) }
  }

  /** 用户点「进入下一天」：只挪当前日期，中间没有跳过的日子 */
  fun advanceToNextDay(projectId: String) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    val calendar = currentCalendarOf(project) ?: run {
      showNotice("还没有日历")
      return
    }
    val from = project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id }
      ?: run {
        showNotice("还没有当前日期")
        return
      }
    val target = nextDateOf(calendar, RuleDate(from.year, from.month, from.day))
    skipToDate(projectId, calendar.id, target.year, target.month, target.day)
  }

  /**
   * 用户点「跳到这一天」：先把当前日期挪过去，再让模型补被跳过那几天的日记。
   *
   * 终点那天是「今天」，不用补；中间那些日子才要补。
   *
   * [onTransition] 是补写出来的过渡段：正文流程用它把过渡段挂进自己的记录，
   * 互动流程用它把过渡段挂进这一场互动的记录。写不成就不会叫它。
   */
  fun skipToDate(
    projectId: String,
    calendarId: String,
    year: Int,
    month: Int,
    day: Int,
    onTransition: ((String) -> Unit)? = null,
  ) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (streaming || backfilling || skippingDiaries) {
      showNotice("正在生成中，等这一轮结束再换日期")
      return
    }
    // 上一段过渡段还没写完：日期照挪的话，这一段过渡段会被 requestDayTransition 直接丢掉，
    // 剧情就断在中间还没人知道。这里拦下来，让用户等一下。
    if (writingTransition) {
      showNotice("上一段过渡段还在写，等它写完再换日期")
      return
    }
    val calendar = project.calendars.find { it.id == calendarId } ?: return
    val target = RuleDate(year, month, day)
    val preview = previewDateSkip(project, target, calendar) ?: run {
      showNotice("目标日期不晚于当前日期，不用跳")
      return
    }
    val now = System.currentTimeMillis()
    val skipped = preview.days.dropLast(1)
    val fromKey = preview.from?.key
    val next = updateProject(projectId) { proj ->
      val moved = applyDateSkip(proj, calendarId, target, now) ?: proj
      moved.copy(lastInputTokens = null, updatedAt = now)
    } ?: return
    persistNow(next)
    // 日期挪过去了：插件记着的数值要跟着日期走（口渴、周期第几天……），
    // 不然模型这一轮看到的还是旧数值
    schedulePluginRun(projectId)
    val diaryJob = if (skipped.isEmpty()) {
      showNotice("已进入 ${preview.targetDay.label}")
      null
    } else {
      requestSkippedDiaries(projectId, calendar, skipped)
    }
    // 过渡段：日期是用户挪的，剧情就断在两个时间点中间，
    // 强制让模型补一段承接的文字，下一轮从它接着写。
    requestDayTransition(projectId, calendar, fromKey, preview.targetDay.key, skipped.size, diaryJob, onTransition)
  }

  /** 正在为被跳过的日子补写日记 */
  var skippingDiaries by mutableStateOf(false)
    private set

  /**
   * 让模型给被跳过的每一天补一篇日记。
   *
   * 只接日记这一种数据：模型写回来的状态块里别的字段一律不采纳，当前日期也一步不动。
   */
  private fun requestSkippedDiaries(projectId: String, calendar: Calendar, days: List<DayState>): Job {
    if (days.isEmpty()) {
      return Job().apply { complete() }
    }
    val config = currentConfig()
    skippingDiaries = true
    return viewModelScope.launch {
      var raw = ""
      try {
        // 换日时插件刚跑过一轮：等它跑完，再把日记写回去，别把插件的数值冲掉
        pluginJob?.join()
        val source = updateProject(projectId) { it } ?: return@launch
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        streamWithRetry(
          config = config,
          turns = buildSkippedDiaryContext(source, calendar, days),
          options = StreamOptions(maxTokens = 4096),
          onAttempt = { raw = "" },
          onText = { delta -> raw += delta },
          onUsage = { usage = it },
        )
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = projectId,
          kind = "diary",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = "补写被跳过日期的日记（${days.size} 天）",
        )
        val state = parseState(splitState(raw).second ?: raw)
        if (state == null) {
          showNotice("模型没有给出可用的日记，被跳过的日子没有补上")
        } else {
          val current = updateProject(projectId) { it } ?: return@launch
          val (next, added) = applySkippedDiaries(current, state, "", System.currentTimeMillis())
          updateProject(projectId) { next }
          showNotice(
            if (added > 0) "已为被跳过的日子补上 $added 篇日记" else "模型没有为被跳过的日子写日记",
          )
        }
      } catch (cancellation: CancellationException) {
        showNotice("已停止补写日记")
      } catch (error: Throwable) {
        showNotice("补写日记失败：${errorMessage(error)}")
      } finally {
        skippingDiaries = false
        updateProject(projectId) { it }?.let { persistNow(it) }
      }
    }
  }

  /** 正在写过渡段 */
  var writingTransition by mutableStateOf(false)
    private set

  /**
   * 换完日期以后，强制让模型写一段过渡段。
   *
   * 日期只有用户能改。用户把日期挪走，剧情就断在两个时间点中间，
   * 下一轮模型直接接着写常常像硬切；这里让它先补一小段承接文字，
   * 下一轮从这段接着写（过渡段会进上下文，见 Prompt.buildContext）。
   *
   * [after] 是被跳过那些天的补日记任务：过渡段要接在日记后面，所以先等它。
   * [onWritten] 是写好之后把正文交出去的钩子：互动流程要把它挂进互动记录。
   */
  private fun requestDayTransition(
    projectId: String,
    calendar: Calendar,
    fromKey: String?,
    toKey: String,
    skippedDays: Int,
    after: Job?,
    onWritten: ((String) -> Unit)? = null,
  ) {
    if (writingTransition) {
      // 日期已经挪过去了，这一段却没写成——不能悄悄丢掉，用户得知道剧情断在这儿
      showNotice("上一段过渡段还在写，这一段没写成")
      return
    }
    writingTransition = true
    viewModelScope.launch {
      try {
        after?.join()
        pluginJob?.join()
        val source = updateProject(projectId) { it }
        if (source == null) {
          // 用户中途切走了：这一段没地方写，明确说出来，别让它无声无息地没了
          showNotice("项目已切换，过渡段没写")
          return@launch
        }
        val config = currentConfig()
        var raw = ""
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        streamWithRetry(
          config = config,
          turns = buildTransitionTurns(source, calendar, fromKey, toKey, skippedDays),
          options = StreamOptions(maxTokens = 1024),
          onAttempt = { raw = "" },
          onText = { delta -> raw += delta },
          onUsage = { usage = it },
        )
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = projectId,
          kind = "transition",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = "换日期后的过渡段",
        )
        // 过渡段不要状态块：模型多写了也只留正文
        val text = splitState(raw).first.trim()
        if (text.isEmpty()) {
          showNotice("过渡段没写成，剧情可能接得有点硬")
          return@launch
        }
        val now = System.currentTimeMillis()
        val message = StoryMessage(
          id = createId(),
          role = "assistant",
          content = text,
          createdAt = now,
          status = "done",
          kind = "transition",
        )
        updateProject(projectId) { proj ->
          proj.copy(messages = proj.messages + message, updatedAt = now)
        }?.let {
          persistNow(it)
          showNotice("已补写过渡段")
          // 过渡段写好了：把它交出去（互动流程要挂进自己的记录）
          onWritten?.invoke(text)
        }
      } catch (cancellation: CancellationException) {
        showNotice("已停止写过渡段")
      } catch (error: Throwable) {
        showNotice("过渡段没写成：${errorMessage(error)}")
      } finally {
        writingTransition = false
      }
    }
  }

  // ---------- 互动分区：app 级的独立分区 ----------

  /**
   * 互动路径写盘的锁。
   *
   * 互动要往同一个项目里写两样东西：这一轮的对话记录，和插件算出来的身体状态。
   * 两样都是「从盘上读出来—改—写回去」，不串行的话后写的会把先写的抹掉
   * （对话记录最容易丢：它就挂在项目的一个字段上）。
   * 锁里每次都重新读盘，所以谁先谁后都不会丢东西。
   */
  private val interactiveWriteLock = Mutex()

  /** 可互动的人物：所有项目里的人物，一条就是一个人物 */
  var interactiveScenes by mutableStateOf<List<InteractiveScene>>(emptyList())
    private set

  /** 当前这次互动；null 表示还在选人 */
  var interactiveSession by mutableStateOf<InteractiveSession?>(null)
    private set

  /** 上一次聊过内容的互动：进互动分区时可以直接接着聊 */
  var lastInteractive by mutableStateOf<InteractiveSession?>(null)
    private set

  /** 打开互动分区：把所有项目里的人物整理成一份名单 */
  fun loadInteractiveScenes() {
    viewModelScope.launch {
      val projects = withContext(Dispatchers.IO) {
        runCatching { repository.loadAll() }.getOrElse { emptyList() }
      }
      interactiveScenes = projects.flatMap { project ->
        project.characters
          .filter { character -> character.name.isNotBlank() }
          .map { character ->
            InteractiveScene(
              projectId = project.id,
              projectTitle = project.title.ifBlank { "未命名项目" },
              project = project,
              characterName = character.name,
              environmentName = environmentNameOf(project, character.name),
            )
          }
      }
      // 上次聊过的那场留个入口：记录存在项目里，不该把人找回来还得从头聊
      lastInteractive = projects
        .flatMap { project -> project.interactiveSessions.map { project to it } }
        .filter { (_, session) -> session.turns.isNotEmpty() }
        .maxByOrNull { (_, session) -> session.updatedAt }
        ?.second
    }
  }

  /**
   * 开一场互动：和正常模式一样，进的是一个新页面。
   *
   * 项目也跟着打开（[activeProject]）：互动页要用项目页那套面板，
   * 面板里的改动和插件跑出来的状态都落在这一份项目上，两边看到的永远是同一份。
   */
  fun openInteractive(scene: InteractiveScene) {
    viewModelScope.launch {
      val project = withContext(Dispatchers.IO) {
        runCatching { repository.load(scene.projectId) }.getOrNull()
      } ?: run {
        showNotice("这个项目已经不在了")
        return@launch
      }
      activeProject = project
      interactiveSession = InteractiveMode.newSession(scene.copy(project = project))
    }
  }

  /**
   * 从零造一个角色和环境，开一场新的互动。
   *
   * 刻意不带任何已有项目的东西：人物、环境、插件、设定全是空的，
   * 只有用户刚填的那几行。用户要的是「从零开始」，
   * 不是「把某个老项目搬过来再改改」——老项目里的人物仍然在名单页里列着，
   * 想用哪个是用户自己的选择。
   *
   * 新角色落在一个新项目里：互动会话、项目面板、插件、日期都得有个项目可挂，
   * 与其造一套平行结构，不如就当成一个新项目——它以后也能接着写正文。
   */
  fun createInteractiveScene(
    characterName: String,
    environmentName: String,
    role: String = "",
    summary: String = "",
    environmentDescription: String = "",
  ) {
    val name = characterName.trim()
    if (name.isEmpty()) {
      showNotice("先给角色起个名字")
      return
    }
    val place = environmentName.trim().ifEmpty { "未命名环境" }
    val now = System.currentTimeMillis()
    // 自带一个最简日历与当前日期：日期推进、跳过时间、补过渡段都要有日期可动
    val calendar = Calendar(id = createId(), name = "日程")
    val firstKey = dateKey(calendar.id, 1, 1, 1)
    val project = createProject(createId(), now).copy(
      title = "互动 · $name",
      setupStage = SetupStage.DONE,
      characters = listOf(
        Character(
          id = createId(),
          name = name,
          role = role.trim(),
          summary = summary.trim(),
        ),
      ),
      environments = listOf(
        Environment(
          id = createId(),
          name = place,
          description = environmentDescription.trim(),
          characters = listOf(name),
        ),
      ),
      calendars = listOf(calendar),
      dates = listOf(
        DateRecord(
          key = firstKey,
          calendarId = calendar.id,
          year = 1,
          month = 1,
          day = 1,
          label = "日程 1年1月1日",
        ),
      ),
      currentDateKey = firstKey,
      updatedAt = now,
    )
    summaries[project.id] = project.toSummary()
    refreshList()
    persistNow(project)
    activeProject = project
    // 直接开一场互动：这个新角色就是这个场景的主角
    val scene = InteractiveScene(
      projectId = project.id,
      projectTitle = project.title,
      project = project,
      characterName = name,
      environmentName = place,
    )
    interactiveSession = InteractiveMode.newSession(scene)
    // 名单页也要看到它：直接加进去，不用等它落盘
    interactiveScenes = interactiveScenes + scene
  }

  /** 接着上次那场聊：项目一起打开，页面直接落到互动页 */
  fun resumeInteractive(session: InteractiveSession) {
    viewModelScope.launch {
      val project = withContext(Dispatchers.IO) {
        runCatching { repository.load(session.projectId) }.getOrNull()
      } ?: run {
        showNotice("这个项目已经不在了")
        return@launch
      }
      activeProject = project
      interactiveSession = session
    }
  }

  /** 退出互动页：回到人物名单 */
  fun closeInteractive() {
    interactiveSession = null
    activeProject = null
  }

  /**
   * 互动页的时刻：精确到分。
   *
   * 用户可以拨快拨慢（+5 分钟、跳到某个时刻），
   * 提示词里的【时间】会带上这个时刻，模型就知道现在几点。
   *
   * 时刻只在当天之内：日期是项目的东西，跨天得连着日期一起动，
   * 那边还要补日记、补过渡段。互动页里跨天走 [advanceInteractiveDay]。
   */
  fun setInteractiveClock(minutes: Int) {
    val session = interactiveSession ?: return
    val safe = minutes.coerceIn(0, MINUTES_PER_DAY - 1)
    if (safe != minutes) {
      showNotice("时刻只在当天之内（00:00–23:59）；换天用「进入下一天」")
    }
    if (safe == session.clockMinutes) {
      return
    }
    updateInteractiveSession(session.copy(clockMinutes = safe, updatedAt = System.currentTimeMillis()))
  }

  /**
   * 互动页里「进入下一天」。
   *
   * 日期是项目的东西，动它就等于动整本项目：插件记着的数值要跟着新日期重算，
   * 剧情断在两天中间也得补一段过渡段把线接上。
   * 所以这里走的是和日期面板里「进入下一天」同一条路（[skipToDate]），
   * 只是补写出来的过渡段会同时落到这一场互动的记录里，界面上看得见。
   */
  fun advanceInteractiveDay() {
    val session = interactiveSession ?: return
    val project = activeProject?.takeIf { it.id == session.projectId } ?: return
    if (streaming || backfilling || skippingDiaries || writingTransition) {
      showNotice("正在忙，等这一轮结束再换日期")
      return
    }
    val calendar = currentCalendarOf(project)
    if (calendar == null) {
      showNotice("这个项目还没有日历，换不了日期")
      return
    }
    val from = project.dates.find { it.key == project.currentDateKey && it.calendarId == calendar.id }
      ?: run {
        showNotice("这个项目还没有当前日期，换不了日期")
        return
      }
    val target = nextDateOf(calendar, RuleDate(from.year, from.month, from.day))
    // 换天了，时刻回到零点：几点几分是跟着哪一天说的
    updateInteractiveSession(session.copy(clockMinutes = 0, updatedAt = System.currentTimeMillis()))
    skipToDate(project.id, calendar.id, target.year, target.month, target.day) { text ->
      // 过渡段也进这一场互动：用户看得见，模型下一轮也能接上
      appendInteractiveTurn(
        InteractiveTurn(
          id = createId(),
          action = "",
          reactions = listOf(InteractiveReaction(character = "", text = text)),
          raw = text,
          clockMinutes = 0,
          createdAt = System.currentTimeMillis(),
          kind = "transition",
        ),
      )
    }
  }

  /** 会话变了：记下来，并存回它所属的项目（互动记录跟项目一起走） */
  fun updateInteractiveSession(session: InteractiveSession?) {
    val previous = interactiveSession
    interactiveSession = session
    if (session != null && session.turns.isNotEmpty()) {
      lastInteractive = session
    }
    val projectId = session?.projectId ?: previous?.projectId ?: return
    // 多出来的一轮互动也算剧情：让项目里启用的插件照常过一遍这段文字
    val newTurn = session?.turns?.lastOrNull()
    if (newTurn != null && newTurn.kind.isBlank() && (previous?.turns?.size ?: 0) < session.turns.size) {
      // 过渡段不算：它是补出来的承接文字，不是谁的动作，
      // 插件已经在日期推进那一步按新日期算过一遍了，别再当剧情算第二次
      runInteractivePlugins(projectId, interactionTextOf(newTurn), session.turns.size, session.clockMinutes)
    }
    // 互动记录跟着项目一起存：走内存里那一份，
    // 面板里刚改过的东西（插件跑出来的状态、用户改的人物）不会被这份旧快照抹掉
    val updated = updateProject(projectId) { proj ->
      if (session == null) {
        proj.copy(interactiveSessions = proj.interactiveSessions.filter { it.id != previous?.id })
      } else {
        val rest = proj.interactiveSessions.filter { it.id != session.id }
        // 同一个项目里没聊过内容的旧场次不留着：换人时会被刷掉一堆空壳
        val cleaned = rest.filterNot { it.turns.isEmpty() && it.projectId == session.projectId }
        proj.copy(interactiveSessions = (cleaned + session).takeLast(20), updatedAt = System.currentTimeMillis())
      }
    }
    if (updated != null) {
      persistNow(updated)
      return
    }
    // 不是当前打开的项目（互动页没开着）：退回到直接读写盘
    viewModelScope.launch(Dispatchers.IO) {
      interactiveWriteLock.withLock {
        val project = repository.load(projectId) ?: return@withLock
        val next = if (session == null) {
          project.copy(interactiveSessions = project.interactiveSessions.filter { it.id != previous?.id })
        } else {
          val rest = project.interactiveSessions.filter { it.id != session.id }
          val cleaned = rest.filterNot { it.turns.isEmpty() && it.projectId == session.projectId }
          project.copy(interactiveSessions = (cleaned + session).takeLast(20), updatedAt = System.currentTimeMillis())
        }
        repository.save(next)
      }
    }
  }

  /** 互动又聊了一轮：把这一条接到当前会话上 */
  fun appendInteractiveTurn(turn: InteractiveTurn) {
    val current = interactiveSession ?: return
    updateInteractiveSession(
      current.copy(turns = current.turns + turn, updatedAt = System.currentTimeMillis()),
    )
  }

  /** 一轮互动的正文：用户的动作 + 角色的反应，插件就从这里认事件 */
  private fun interactionTextOf(turn: InteractiveTurn): String = buildString {
    append(turn.action.trim())
    append('\n')
    turn.reactions.forEach { reaction ->
      if (reaction.character.isNotBlank()) {
        append(reaction.character).append('：')
      }
      append(reaction.text.trim()).append('\n')
    }
  }

  /**
   * 互动这一轮也算剧情：项目里启用的插件照常过一遍这段文字。
   *
   * 插件与主项目共用一套：它写在人物身上的状态，下一轮正文照样看得见。
   * 这里只跑人物面板（互动改的就是人物），不问模型、不发消息：
   * 脚本自己能从正文里认出事件。
   *
   * 失败不吞掉：每一次运行都写进运行日志（插件页里能翻到），
   * 脚本真出错了还要提示一句——
   * 不然用户只看到「数值没变」，分不清是插件没跑还是脚本没认出这一轮的动作。
   */
  private fun runInteractivePlugins(projectId: String, text: String, extraRounds: Int = 0, clockMinutes: Int? = null) {
    if (text.isBlank()) {
      return
    }
    val snapshot = activeProject?.takeIf { it.id == projectId } ?: return
    if (snapshot.plugins.none { it.enabled }) {
      return
    }
    val writes = mutableListOf<PanelBridge.PanelWrite>()
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      var working = snapshot
      val runs = mutableListOf<PluginRun>()
      val failures = mutableListOf<String>()
      // 轮次：正文轮数 + 互动轮数。互动不算正文轮，但插件脚本里
      // 「这是第几轮」也得往前数，不然它在互动里永远停在第一轮
      val round = snapshot.roundCount() + extraRounds
      snapshot.plugins.filter { it.enabled }.forEach { spec ->
        val panel = PluginPanels.CHARACTER
        if (panel !in spec.targets) {
          return@forEach
        }
        val boundNames = PluginBindings.boundNames(working, spec)
        val before = PanelBridge.entriesOf(working, panel)
        val outcome = withContext(Dispatchers.Default) {
          PluginEngine.run(
            spec,
            panel,
            before,
            round,
            context = pluginContextOf(
              working,
              spec,
              text,
              emptyList(),
              emptyMap(),
              // 互动里的时刻：插件按它算这一轮到底过了多少小时
              mapOf("clockMinutes" to clockMinutes),
            ),
          )
        }
        if (!outcome.ok) {
          runs += PluginRun(
            pluginId = spec.id,
            pluginName = spec.name,
            panel = panel,
            ok = false,
            message = outcome.message,
            changed = 0,
            elapsedMs = outcome.elapsedMs,
            at = now,
            boundCharacters = boundNames,
            source = PluginRunSources.INTERACTIVE,
          )
          failures += "${spec.name}：${outcome.message}"
          return@forEach
        }
        val scope = PluginBindings.scopeOf(working, spec)
        val verdict = PluginGuard.enforce(spec, panel, before, outcome.entries, scope)
        if (verdict.accepted == 0) {
          runs += PluginRun(
            pluginId = spec.id,
            pluginName = spec.name,
            panel = panel,
            ok = verdict.rejected == 0,
            message = if (verdict.rejected == 0) "没有改动" else verdict.reasons.joinToString("；"),
            changed = 0,
            elapsedMs = outcome.elapsedMs,
            at = now,
            boundCharacters = boundNames,
            source = PluginRunSources.INTERACTIVE,
          )
          return@forEach
        }
        val affected = PluginBindings.affectedCharacters(working, before, verdict.entries)
        runs += PluginRun(
          pluginId = spec.id,
          pluginName = spec.name,
          panel = panel,
          ok = true,
          message = verdict.reasons.joinToString("；"),
          changed = verdict.accepted,
          elapsedMs = outcome.elapsedMs,
          at = now,
          boundCharacters = boundNames,
          affectedCharacters = affected,
          source = PluginRunSources.INTERACTIVE,
        )
        val changed = verdict.entries.filter { entry ->
          val id = entry["id"]?.toString().orEmpty()
          before.firstOrNull { it["id"]?.toString() == id } != entry
        }
        if (changed.isEmpty()) {
          return@forEach
        }
        writes += PanelBridge.PanelWrite(panel, before, verdict.entries)
        working = PanelBridge.withEntries(working, panel, verdict.entries, now)
      }
      if (writes.isEmpty() && runs.isEmpty()) {
        return@launch
      }
      // 补到最新项目上：跑插件期间互动记录也写进去了，整份覆盖会把它们抹掉
      updateProject(projectId) { entry ->
        val merged = writes.fold(entry) { acc, write -> PanelBridge.mergeWrite(acc, write, now) }
        merged.copy(
          pluginRuns = (entry.pluginRuns + runs).takeLast(MAX_PLUGIN_RUNS),
          // 插件跑这一轮时问模型、记 token 的事一并保住，别被这份快照盖掉
          callLogs = entry.callLogs,
          auxiliaryTokens = entry.auxiliaryTokens,
          contextLimit = entry.contextLimit,
        )
      }?.let { updated ->
        persistNow(updated)
        // 名单里的项目快照要跟着更新，否则界面上看到的还是旧状态
        interactiveScenes = interactiveScenes.map { scene ->
          if (scene.projectId == projectId) scene.copy(project = updated) else scene
        }
      }
      if (failures.isNotEmpty()) {
        showNotice("互动里的插件没跑成：${failures.joinToString("；")}")
      }
    }
  }

  /** 某个角色所在的环境：环境出场名单里第一个有他的 */
  private fun environmentNameOf(project: Project, characterName: String): String =
    project.environments
      .firstOrNull { environment -> environment.characters.any { it.equals(characterName, ignoreCase = true) } }
      ?.name
      .orEmpty()

  // ---------- 讨论模式：用户和 AI 助手讨论剧情 ----------

  /** 当前这次讨论；null 表示没在讨论 */
  var discussion by mutableStateOf<DiscussionSession?>(null)
    private set

  /** 助手正在回话 */
  var discussionBusy by mutableStateOf(false)
    private set

  /** 讨论出错时的原因；界面上显示它 */
  var discussionError by mutableStateOf<String?>(null)
    private set

  /** 定稿出来的提示词 */
  var discussionFinalPrompt by mutableStateOf("")
    private set

  /** 打开讨论：接着上次没聊完的那次继续 */
  fun openDiscussion(projectId: String) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    if (discussionBusy) {
      return
    }
    // 讨论跟着剧情走：剧情往前写了新的一段，就另开一场讨论。
    // 旧的那场还在记录里，但不再混进新一轮——
    // 混着说，模型会把最早就聊过的那一段当成「接下来该写的」，剧情原地打转。
    val session = discussionFor(project, createId(), System.currentTimeMillis())
    discussion = session
    // 面板上只挂这一场的定稿提示词：上一轮的那条是写过了的，
    // 摆在这儿看着像「接下来要写的」，会把剧情拽回原地
    discussionFinalPrompt = session.finalPrompt
    discussionError = null
  }

  /** 退出讨论：记录留着，下次打开接着聊 */
  fun closeDiscussion() {
    discussion = null
    discussionFinalPrompt = ""
    discussionError = null
  }

  /** 说一句：助手回答，并且可以自己查状态 */
  fun sendDiscussion(projectId: String, text: String) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    val session = discussion ?: return
    val trimmed = text.trim()
    if (trimmed.isEmpty() || discussionBusy) {
      return
    }
    val now = System.currentTimeMillis()
    val withUser = session.copy(
      messages = session.messages + DiscussionMessage(
        id = createId(),
        role = "user",
        content = trimmed,
        createdAt = now,
      ),
      updatedAt = now,
    )
    discussion = withUser
    saveDiscussion(projectId, withUser)
    discussionBusy = true
    discussionError = null
    viewModelScope.launch {
      try {
        val source = updateProject(projectId) { it } ?: return@launch
        val config = currentConfig()
        var usage: Usage? = null
        var traces: List<ToolTrace> = emptyList()
        val started = System.currentTimeMillis()
        val result = requestWithTools(
          project = source,
          config = config,
          // 传的是加这句话之前的讨论记录：这句话由 buildDiscussionTurns 收尾时带上，
          // 两处都带就会把用户的话问两遍
          baseTurns = buildDiscussionTurns(source, session, trimmed),
          options = StreamOptions(maxTokens = 2048, temperature = settings.temperature),
          onVisible = { },
          onReasoningUpdate = { _, _ -> },
          onTracesUpdate = { list -> traces = list },
        )
        usage = result.totalUsage
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = projectId,
          kind = "discussion",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = "剧情讨论",
        )
        // 讨论不写正文，也不管模型有没有多吐状态块，只要说话的正文
        val content = splitState(result.raw).first.trim()
        if (content.isEmpty()) {
          discussionError = "助手没有回话"
          return@launch
        }
        val finished = withUser.copy(
          messages = withUser.messages + DiscussionMessage(
            id = createId(),
            role = "assistant",
            content = content,
            createdAt = System.currentTimeMillis(),
            toolTraces = traces,
          ),
          updatedAt = System.currentTimeMillis(),
        )
        discussion = finished
        saveDiscussion(projectId, finished)
      } catch (cancellation: CancellationException) {
        discussionError = "已停止"
      } catch (error: Throwable) {
        discussionError = errorMessage(error)
      } finally {
        discussionBusy = false
      }
    }
  }

  /**
   * 定稿：把讨论的结论压成一条提示词。
   *
   * @param onReady 定稿成功时回调这条提示词：伴随式 AI 用它直接开新一轮正文。
   */
  fun finalizeDiscussion(projectId: String, onReady: (String) -> Unit = {}) {
    val project = activeProject?.takeIf { it.id == projectId } ?: return
    val session = discussion ?: return
    if (discussionBusy) {
      return
    }
    discussionBusy = true
    discussionError = null
    viewModelScope.launch {
      try {
        val source = updateProject(projectId) { it } ?: return@launch
        val config = currentConfig()
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        var raw = ""
        streamWithRetry(
          config = config,
          turns = buildDiscussionFinalizeTurns(source, session),
          options = StreamOptions(maxTokens = 1024),
          onAttempt = { raw = "" },
          onText = { delta -> raw += delta },
          onUsage = { usage = it },
        )
        val elapsed = System.currentTimeMillis() - started
        recordCallLog(
          projectId = projectId,
          kind = "discussion",
          model = config.model,
          usage = usage,
          elapsedMs = elapsed,
          note = "讨论定稿提示词",
        )
        val prompt = splitState(raw).first.trim()
        if (prompt.isEmpty()) {
          discussionError = "没定出提示词，再聊聊试试"
          return@launch
        }
        discussionFinalPrompt = prompt
        val finished = session.copy(finalPrompt = prompt, updatedAt = System.currentTimeMillis())
        discussion = finished
        saveDiscussion(projectId, finished)
        onReady(prompt)
      } catch (cancellation: CancellationException) {
        discussionError = "已停止"
      } catch (error: Throwable) {
        discussionError = errorMessage(error)
      } finally {
        discussionBusy = false
      }
    }
  }

  /** 用定稿的提示词去生成正文：退出讨论，回到正文页发这一轮 */
  fun useDiscussionPrompt(projectId: String) {
    val prompt = discussionFinalPrompt.trim()
    if (prompt.isEmpty()) {
      showNotice("还没有定稿提示词")
      return
    }
    closeDiscussion()
    send(projectId, prompt)
  }

  /** 把讨论记录存回项目 */
  private fun saveDiscussion(projectId: String, session: DiscussionSession) {
    updateProject(projectId) { proj ->
      val rest = proj.discussionSessions.filter { it.id != session.id }
      proj.copy(
        discussionSessions = (rest + session).takeLast(5),
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
  }

  // ---------- 生成流程 ----------
  private fun currentConfig(): LlmConfig =
    LlmConfig(
      baseUrl = settings.baseUrl,
      protocol = settings.protocol,
      apiKey = settings.effectiveApiKey(),
      model = settings.model,
    )

  /** 当前的大模型配置：互动分区、讨论模式这些自己发请求的地方要用 */
  fun modelConfig(): LlmConfig = currentConfig()

  fun stopStream() {
    streamJob?.cancel()
  }

  /**
   * 发一次流式请求，断了就原样重试。
   * [onAttempt] 在每次尝试前调用一次：把上一趟写了一半的内容清掉，别把两段拼在一起。
   */
  private suspend fun streamWithRetry(
    config: LlmConfig,
    turns: List<ChatTurn>,
    options: StreamOptions,
    tools: List<ToolSpec>? = null,
    onAttempt: () -> Unit = {},
    onText: (String) -> Unit,
    onUsage: (Usage) -> Unit = {},
    onReasoning: (String) -> Unit = {},
    onToolCalls: (List<ToolCall>) -> Unit = {},
  ) {
    var retries = 0
    while (true) {
      onAttempt()
      try {
        client.stream(
          config = config,
          turns = turns,
          options = options,
          onText = onText,
          onUsage = onUsage,
          onReasoning = onReasoning,
          tools = tools,
          onToolCalls = onToolCalls,
        )
        retryHint = ""
        return
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: LlmException) {
        if (retries < MAX_RETRIES && error.isRetryable()) {
          retries++
          retryHint = "出错了，正在自动重试（$retries/$MAX_RETRIES）"
          Log.i("NovelRetry", "retry $retries/$MAX_RETRIES kind=${error.kind} status=${error.status} message=${error.message}")
          delay(RETRY_DELAY_MS)
          continue
        }
        throw error
      }
    }
  }

  /** 压缩最早的 65% 正文；没有可压缩的内容时返回原项目 */
  private suspend fun compressProject(id: String): Project {
    val before = updateProject(id) { it } ?: throw IllegalStateException("项目不存在")
    val plan = planCompression(before) ?: return before
    compressing = true
    val config = currentConfig()
    val started = System.currentTimeMillis()
    try {
      val previousSummary = before.summaries.lastOrNull()?.content.orEmpty()
      val (summary, usage) = summarizeRounds(
        client = client,
        config = config,
        rounds = plan,
        premise = before.premise,
        previousSummary = previousSummary,
      )
      val elapsed = System.currentTimeMillis() - started
      recordCallLog(
        projectId = id,
        kind = "compress",
        model = config.model,
        usage = usage,
        elapsedMs = elapsed,
        note = "压缩 ${plan.size} 轮前情",
      )
      val base = updateProject(id) { it } ?: before
      val next = withSummary(base, plan, summary, System.currentTimeMillis())
      updateProject(id) { next }?.let { persistNow(it) }
      return next
    } finally {
      compressing = false
    }
  }

  /** 手动压缩当前项目 */
  fun compressNow(id: String) {
    if (streaming || compressing) {
      return
    }
    val before = updateProject(id) { it } ?: return
    if (planCompression(before) == null) {
      showNotice("没有可压缩的正文")
      return
    }
    viewModelScope.launch {
      runCatching { compressProject(id) }
        .onSuccess { showNotice("已把最早的 65% 正文压缩成摘要") }
        .onFailure { error -> showNotice("压缩失败：${errorMessage(error)}") }
    }
  }

  /**
   * 按已有正文补全结构化数据：让模型只输出一个状态块，把正文里已经写出来、
   * 但结构化数据里还没有的部分补上。默认已有内容只填空缺，不会被改写或删除。
   */
  fun backfill(
    id: String,
    model: String? = null,
    types: Set<BackfillType> = BackfillType.ALL,
    spec: BackfillSpec = BackfillSpec(),
  ) {
    val project = activeProject?.takeIf { it.id == id } ?: return
    if (streaming || rewriting || compressing || backfilling) {
      return
    }
    if (project.messages.none { it.role == "assistant" && it.content.isNotBlank() }) {
      showNotice("还没有正文，先写一轮再补全")
      return
    }
    if (types.isEmpty()) {
      showNotice("没有选择要补全的数据类型")
      return
    }
    val config = currentConfig().let { base ->
      val chosen = model?.trim()?.takeIf { it.isNotEmpty() }
      if (chosen == null) base else base.copy(model = chosen)
    }
    backfilling = true
    resetLive()
    backfillJob = viewModelScope.launch {
      var raw = ""
      var state: JsonObject? = null
      try {
        Log.i("NovelBackfill", "start project=$id messages=${project.messages.size} model=${config.model} types=$types")
        var source = updateProject(id) { it } ?: project
        if (needsCompression(source, settings, "")) {
          source = compressProject(id)
        }
        var turns = buildBackfillContext(source, types, spec)
        var bad: String? = null
        var lastBad: String? = null
        var contextRetried = false
        var attemptIndex = 0
        while (!stateBlockIsAcceptable(state)) {
          var roundUsage: Usage? = null
          val started = System.currentTimeMillis()
          try {
            streamWithRetry(
              config = config,
              turns = turns,
              options = StreamOptions(maxTokens = 8192),
              onAttempt = {
                raw = ""
                resetLive()
              },
              onText = { delta ->
                raw += delta
                updateLiveOutput(raw)
              },
              onUsage = { usage -> roundUsage = usage },
              onReasoning = { onReasoningDelta(it) },
            )
          } catch (error: LlmException) {
            if (error.kind == LlmErrorKind.CONTEXT && !contextRetried) {
              contextRetried = true
              error.contextLimit?.let { limit ->
                updateProject(id) { it.copy(contextLimit = limit) }
              }
              val before = updateProject(id) { it }
              if (before != null && planCompression(before) != null) {
                compressProject(id)
                val after = updateProject(id) { it } ?: before
                turns = buildBackfillContext(after, types, spec)
                showNotice("正文太长，已压缩后重试")
                continue
              }
            }
            throw error
          }
          val elapsed = System.currentTimeMillis() - started
          recordCallLog(
            projectId = id,
            kind = if (attemptIndex == 0) "backfill" else "repair",
            model = config.model,
            usage = roundUsage,
            elapsedMs = elapsed,
            note = if (attemptIndex == 0) "提取补全（${types.size} 类）" else "修正补全格式",
          )
          attemptIndex++
          val stateText = splitState(raw).second ?: raw
          state = parseState(stateText)
          Log.i("NovelBackfill", "rawLen=${raw.length} parsed=${state != null} tail=${raw.takeLast(300)}")
          if (!stateBlockIsAcceptable(state)) {
            bad = stateText
            if (bad.trim() == lastBad) {
              Log.i("NovelBackfill", "same broken output again, stop repairing")
              break
            }
            lastBad = bad.trim()
            repairHint = "补全结果不合规范，正在让模型修正"
            showNotice("补全结果不合规范，正在让模型修正")
            turns = buildStateRepairContext(null, bad, describeStateProblem(bad))
          }
        }
        repairHint = ""
        if (state == null) {
          showNotice("模型没有给出可用的状态块，数据没有变化")
        } else {
          val current = updateProject(id) { it } ?: project
          val (next, counts) = applyBackfill(current, state, System.currentTimeMillis(), types, spec)
          updateProject(id) { next }
          showNotice(
            if (counts.total == 0) {
              "没有发现需要补全的数据"
            } else {
              "补全完成：新增 ${counts.total} 项（" +
                listOfNotNull(
                  counts.calendars.takeIf { it > 0 }?.let { "日历 $it" },
                  counts.dates.takeIf { it > 0 }?.let { "日期 $it" },
                  counts.organs.takeIf { it > 0 }?.let { "器官 $it" },
                  counts.items.takeIf { it > 0 }?.let { "道具 $it" },
                  counts.diary.takeIf { it > 0 }?.let { "日记 $it" },
                  counts.characters.takeIf { it > 0 }?.let { "人物 $it" },
                  counts.relations.takeIf { it > 0 }?.let { "关系 $it" },
                  counts.environments.takeIf { it > 0 }?.let { "环境 $it" },
                  counts.worldview.takeIf { it > 0 }?.let { "世界观 $it" },
                  counts.claimed.takeIf { it > 0 }?.let { "认领器官 $it" },
                  counts.colors.takeIf { it > 0 }?.let { "颜色含义 $it" },
                ).joinToString("、") + "）"
            },
          )
          fillColorMeanings(id, config)
        }
      } catch (cancellation: CancellationException) {
        showNotice("已停止补全")
      } catch (error: Throwable) {
        showNotice("补全失败：${errorMessage(error)}")
      } finally {
        repairHint = ""
        backfilling = false
        backfillJob = null
        retryHint = ""
        resetLive()
        updateProject(id) { it }?.let { persistNow(it) }
      }
    }
  }

  fun stopBackfill() {
    backfillJob?.cancel()
  }

  private fun autoTitle(project: Project): String {
    if (project.title.trim().isNotEmpty()) {
      return project.title
    }
    val first = project.messages.firstOrNull { it.role == "user" } ?: return ""
    return first.content.trim().take(24)
  }

  private fun finishTurn(
    projectId: String,
    messageId: String,
    raw: String,
    usage: Usage?,
    lastPromptTokens: Int?,
    status: String,
    error: String? = null,
    repairedState: JsonObject? = null,
    elapsedMs: Long = 0,
    reasoning: String? = null,
    toolTraces: List<ToolTrace> = emptyList(),
    modelName: String = "",
  ) {
    updateProject(projectId) { project ->
      val (text, json) = splitState(raw)
      val state = repairedState ?: parseState(json)
      var next = project
      var stateIssue: String? = null
      if (state == null && status == "done") {
        stateIssue = if (json == null) {
          "这一轮没有输出状态块，本轮的日期、身体、道具等数据没有更新"
        } else {
          "状态块不是合法的 JSON，本轮的日期、身体、道具等数据没有更新"
        }
      }
      val stateChanges = if (state != null) {
        val applied = applyState(project, state, messageId, System.currentTimeMillis())
        val diff = diffStateChanges(project, applied, state)
        next = applied
        val issues = describeStateIssues(state)
        if (issues.isNotEmpty()) {
          stateIssue = issues.joinToString("；")
        }
        diff
      } else {
        emptyList()
      }
      // 模型自己把正文写进了下一天：日历还停在原来那天，正文和日历就对不上了。
      // 这里不替用户改日期，而是让模型把这一段拉回当前日期。
      if (status == "done") {
        val drift = detectDateDrift(text)
        val currentDate = next.dates.find { it.key == next.currentDateKey }
        if (drift != null && currentDate != null) {
          val label = currentDate.label
          pendingDateDrift = DateDriftPlan(
            projectId = projectId,
            messageId = messageId,
            dateLabel = label,
          )
          stateIssue = listOfNotNull(
            stateIssue,
            "正文里出现了「${drift.marker}」，当前日期还是「$label」：正在自动改写，把时间拉回今天。",
          ).joinToString("；")
        }
      }
      val speed = usage?.let {
        val output = it.outputTokens ?: 0
        if (output > 0 && elapsedMs > 0) (output * 1000L / elapsedMs).toInt() else 0
      } ?: 0
      val usageWithSpeed = usage?.copy(tokensPerSecond = speed)
      val cleanReasoning = reasoning?.trim()?.takeIf { it.isNotEmpty() }
      val measuredInput = lastPromptTokens ?: usage?.inputTokens
      next = next.copy(
        messages = next.messages.map { message ->
          if (message.id == messageId) {
            message.copy(
              content = text,
              raw = if (json == null && repairedState == null) null else raw,
              reasoning = cleanReasoning ?: message.reasoning,
              status = status,
              error = error,
              stateIssue = stateIssue,
              usage = usageWithSpeed,
              toolTraces = if (toolTraces.isNotEmpty()) toolTraces else message.toolTraces,
              stateChanges = stateChanges,
              elapsedMs = elapsedMs,
            )
          } else {
            message
          }
        },
        suggestions = if (state != null) next.suggestions else emptyList(),
        lastInputTokens = measuredInput ?: next.lastInputTokens,
        lastMeasuredMessageId = if (measuredInput != null) messageId else next.lastMeasuredMessageId,
        contextLimit = usage?.contextLimit ?: next.contextLimit,
        updatedAt = System.currentTimeMillis(),
      )
      next.copy(title = autoTitle(next))
    }
    if (status == "done" || status == "stopped") {
      val toolSuffix = if (toolTraces.isEmpty()) "" else "（含 ${toolTraces.size} 次工具查询）"
      recordCallLog(
        projectId = projectId,
        kind = if (toolTraces.isEmpty()) "story" else "tool",
        model = modelName.ifEmpty { settings.model },
        usage = usage,
        elapsedMs = elapsedMs,
        note = "正文续写$toolSuffix",
        countAsAuxiliary = false,
      )
    }
    updateProject(projectId) { it }?.let { persistNow(it) }
    // 正文落定之后要跑一遍插件：它们负责整理面板数据，也会照着这一轮的情节微调数值。
    // 现在先记下来，等这一轮彻底结束（streaming 落下去）再跑——
    // 生成还没收尾时跑插件，它看到的是半截项目，改出来的东西也会被丢掉。
    if (status == "done") {
      val prose = activeProject?.messages?.firstOrNull { it.id == messageId }?.content.orEmpty()
      pendingPluginRun = projectId to prose
    }
  }

  /**
   * 结构化输出不合规范时，让模型自己改到对为止。
   */
  private suspend fun repairStateBlock(
    projectId: String,
    config: LlmConfig,
    prose: String?,
    bad: String?,
    maxTokens: Int,
  ): JsonObject? {
    var lastBad = bad?.trim()
    try {
      while (true) {
        repairHint = "结构化输出不合规范，正在让模型修正"
        var raw = ""
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        val outerJob = currentCoroutineContext()[Job]
        val finished = withTimeoutOrNull(REPAIR_TIMEOUT_MS) {
          try {
            streamWithRetry(
              config = config,
              turns = buildStateRepairContext(prose, lastBad, describeStateProblem(lastBad)),
              options = StreamOptions(maxTokens = maxTokens),
              onAttempt = { raw = "" },
              onText = { delta ->
                raw += delta
                updateLiveOutput(raw)
              },
              onUsage = { usage = it },
              onReasoning = { onReasoningDelta(it) },
            )
            true
          } catch (cancellation: CancellationException) {
            if (outerJob?.isCancelled == true) {
              throw cancellation
            }
            false
          }
        } ?: false
        recordCallLog(
          projectId = projectId,
          kind = "repair",
          model = config.model,
          usage = usage,
          elapsedMs = System.currentTimeMillis() - started,
          note = "修正状态块 JSON",
        )
        if (!finished) {
          Log.i("NovelRepair", "repair timed out")
          showNotice("模型修正超时，已停止")
          break
        }
        val stateText = splitState(raw).second ?: raw
        val state = parseState(stateText)
        if (stateBlockIsAcceptable(state)) {
          return state
        }
        if (stateText.trim() == lastBad) {
          Log.i("NovelRepair", "same broken output again, stop repairing")
          break
        }
        lastBad = stateText.trim()
      }
    } finally {
      repairHint = ""
    }
    return null
  }

  /**
   * 日历规则的试算核对：把试算结果发回去，让模型照着结果把规则改到对为止。
   */
  private suspend fun runProbeLoop(projectId: String, config: LlmConfig) {
    try {
      var lastResult = ""
      while (true) {
        val current = updateProject(projectId) { it } ?: return
        val probe = current.probes.firstOrNull { !it.confirmed } ?: return
        if (probe.result.isBlank()) {
          return
        }
        if (probe.result == lastResult) {
          Log.i("NovelProbe", "probe result unchanged, stop checking")
          return
        }
        lastResult = probe.result
        repairHint = "正在让模型核对日历规则：${probe.calendarName}"
        var raw = ""
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        val outerJob = currentCoroutineContext()[Job]
        val finished = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
          try {
            streamWithRetry(
              config = config,
              turns = buildProbeCheckContext(probe, probeRuleText(current, probe)),
              options = StreamOptions(maxTokens = 2048),
              onAttempt = { raw = "" },
              onText = { delta ->
                raw += delta
                updateLiveOutput(raw)
              },
              onUsage = { usage = it },
              onReasoning = { onReasoningDelta(it) },
            )
            true
          } catch (cancellation: CancellationException) {
            if (outerJob?.isCancelled == true) {
              throw cancellation
            }
            false
          }
        } ?: false
        recordCallLog(
          projectId = projectId,
          kind = "probe",
          model = config.model,
          usage = usage,
          elapsedMs = System.currentTimeMillis() - started,
          note = "核对日历规则：${probe.calendarName}",
        )
        if (!finished) {
          Log.i("NovelProbe", "probe check timed out")
          showNotice("核对日历规则超时，已停止")
          break
        }
        val state = parseState(splitState(raw).second ?: raw) ?: break
        updateProject(projectId) { applyCalendarOnly(it, state, System.currentTimeMillis()) }
          ?.let { persistNow(it) }
      }
    } finally {
      repairHint = ""
    }
  }

  /**
   * 底色含义：模型自己加的颜色如果没写说明，让它补上。
   */
  private suspend fun fillColorMeanings(projectId: String, config: LlmConfig) {
    try {
      val asked = askedColorMeanings.getOrPut(projectId) { mutableSetOf() }
      var rounds = 0
      while (rounds < 2) {
        val current = updateProject(projectId) { it } ?: return
        val missing = pendingColorMeanings(current, asked)
        if (missing.isEmpty()) {
          return
        }
        rounds++
        repairHint = "有 ${missing.size} 种底色还没写含义，正在让模型补齐"
        var raw = ""
        var usage: Usage? = null
        val started = System.currentTimeMillis()
        try {
          streamWithRetry(
            config = config,
            turns = buildColorMeaningContext(current, missing),
            options = StreamOptions(maxTokens = 2048),
            onAttempt = { raw = "" },
            onText = { delta ->
              raw += delta
              updateLiveOutput(raw)
            },
            onUsage = { usage = it },
            onReasoning = { onReasoningDelta(it) },
          )
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Throwable) {
          Log.i("NovelColor", "color meaning failed: ${error.message}")
          break
        }
        recordCallLog(
          projectId = projectId,
          kind = "color",
          model = config.model,
          usage = usage,
          elapsedMs = System.currentTimeMillis() - started,
          note = "补齐 ${missing.size} 种日历底色含义",
        )
        val state = parseState(splitState(raw).second ?: raw) ?: break
        val next = updateProject(projectId) { applyColorMeanings(it, state, System.currentTimeMillis()) }
        next?.let { persistNow(it) }
      }
      updateProject(projectId) { it }?.let { current ->
        missingColorMeanings(current).forEach { asked.add(colorKey(it)) }
      }
    } finally {
      repairHint = ""
    }
  }

  private fun errorMessage(error: Throwable): String = when (error) {
    is LlmException -> error.message?.takeIf { it.isNotEmpty() } ?: "请求失败（${error.kind}）"
    is BackupError -> error.message ?: "导入失败"
    else -> error.message ?: error.toString()
  }

  /**
   * 发一轮续写请求；模型调用工具时执行工具、记录轨迹、累加多轮 token 用量，并把结果喂回去继续写。
   */
  private suspend fun requestWithTools(
    project: Project,
    config: LlmConfig,
    baseTurns: List<ChatTurn>,
    options: StreamOptions,
    onVisible: (String) -> Unit,
    onReasoningUpdate: (String, String) -> Unit,
    onTracesUpdate: (List<ToolTrace>) -> Unit,
  ): TurnStreamResult {
    var turns = baseTurns
    var raw = ""
    var totalInput = 0
    var hasInput = false
    var totalOutput = 0
    var hasOutput = false
    var totalCached = 0
    var hasCached = false
    var latestContextLimit: Int? = null
    var lastPromptTokens: Int? = null
    var rounds = 0
    val traces = mutableListOf<ToolTrace>()
    val fullReasoning = StringBuilder()

    while (true) {
      var calls: List<ToolCall> = emptyList()
      var roundUsage: Usage? = null
      client.stream(
        config = config,
        turns = turns,
        options = options,
        onText = { delta ->
          raw += delta
          onVisible(splitState(raw).first)
        },
        onUsage = { roundUsage = it },
        onReasoning = { delta ->
          if (fullReasoning.length < MAX_STORED_REASONING) {
            val room = MAX_STORED_REASONING - fullReasoning.length
            fullReasoning.append(delta.take(room))
          }
          onReasoningUpdate(delta, fullReasoning.toString())
        },
        tools = toolsForRequest(),
        onToolCalls = { calls = it },
      )
      roundUsage?.let { u ->
        u.inputTokens?.let {
          totalInput += it
          hasInput = true
          lastPromptTokens = it
        }
        u.outputTokens?.let {
          totalOutput += it
          hasOutput = true
        }
        u.cachedTokens?.let {
          totalCached += it
          hasCached = true
        }
        u.contextLimit?.let { latestContextLimit = it }
      }
      if (calls.isEmpty() || rounds >= MAX_TOOL_ROUNDS) {
        val combinedUsage = if (!hasInput && !hasOutput && latestContextLimit == null) {
          null
        } else {
          Usage(
            inputTokens = if (hasInput) totalInput else null,
            outputTokens = if (hasOutput) totalOutput else null,
            contextLimit = latestContextLimit,
            cachedTokens = if (hasCached) totalCached else null,
          )
        }
        return TurnStreamResult(
          raw = raw,
          totalUsage = combinedUsage,
          lastPromptTokens = lastPromptTokens,
          toolTraces = traces.toList(),
          reasoning = fullReasoning.toString(),
        )
      }
      rounds++
      val callSummary = calls.joinToString("、") { describeToolCall(it) }
      toolHint = "模型正在查询（$rounds/$MAX_TOOL_ROUNDS）：$callSummary"
      val visible = splitState(raw).first
      val executed = calls.map { call -> executeToolWithTrace(project, call) }
      val results = executed.map { it.first }
      traces += executed.map { it.second }
      onTracesUpdate(traces.toList())
      if (fullReasoning.isNotEmpty() && !fullReasoning.endsWith("\n")) {
        fullReasoning.append("\n")
      }
      turns = turns +
        ChatTurn("assistant", visible, toolCalls = calls) +
        calls.mapIndexed { index, call -> ChatTurn("tool", results[index], toolCallId = call.id) }
      raw = visible
    }
  }

  /** 这一轮要不要带工具清单 */
  private fun toolsForRequest(): List<ToolSpec>? {
    if (!settings.toolsEnabled || toolsUnsupported) {
      return null
    }
    return toolSpecs()
  }

  private fun runTurn(projectId: String, messageId: String) {
    streaming = true
    streamingId = projectId
    streamingProject = activeProject
    resetLive()
    streamJob = viewModelScope.launch {
      var raw = ""
      var usage: Usage? = null
      var lastPromptTokens: Int? = null
      var collectedReasoning = ""
      var collectedTraces: List<ToolTrace> = emptyList()
      var usedModel = settings.model
      try {
        // 上一轮的插件可能还在跑：等它跑完，模型才能看到插件给人物写下的词条
        pluginJob?.join()
        var project = updateProject(projectId) { it } ?: return@launch
        if (needsCompression(project, settings, "")) {
          project = compressProject(projectId)
        }
        var contextRetried = false
        var retries = 0
        var elapsedMs = 0L
        var maxTokens = 4096
        while (true) {
          project = updateProject(projectId) { it } ?: return@launch
          val config = currentConfig()
          usedModel = config.model
          val limit = contextLimitOf(project, settings)
          maxTokens = minOf(8192, maxOf(1024, (limit * 0.2).toInt()))
          raw = ""
          usage = null
          lastPromptTokens = null
          collectedReasoning = ""
          collectedTraces = emptyList()
          resetLive()
          updateMessage(projectId, messageId) {
            it.copy(content = "", reasoning = null, toolTraces = emptyList())
          }
          try {
            val started = System.currentTimeMillis()
            val toolsActive = toolsForRequest() != null
            val result = requestWithTools(
              project = project,
              config = config,
              baseTurns = buildContext(project, toolsEnabled = toolsActive),
              options = StreamOptions(maxTokens = maxTokens, temperature = settings.temperature),
              onVisible = { visible ->
                updateLiveOutput(visible)
                updateMessage(projectId, messageId) { it.copy(content = visible) }
              },
              onReasoningUpdate = { delta, full ->
                onReasoningDelta(delta)
                collectedReasoning = full
                updateMessage(projectId, messageId) { it.copy(reasoning = full) }
              },
              onTracesUpdate = { list ->
                collectedTraces = list
                updateMessage(projectId, messageId) { it.copy(toolTraces = list) }
              },
            )
            elapsedMs = System.currentTimeMillis() - started
            raw = result.raw
            usage = result.totalUsage
            lastPromptTokens = result.lastPromptTokens
            collectedReasoning = result.reasoning
            collectedTraces = result.toolTraces
            if (splitState(raw).first.isBlank() && parseState(splitState(raw).second) == null) {
              throw LlmException(LlmErrorKind.STREAM, "模型没有返回内容")
            }
            retryHint = ""
            toolHint = ""
            break
          } catch (error: LlmException) {
            if (error.kind == LlmErrorKind.HTTP && error.status == 400 && toolsForRequest() != null) {
              toolsUnsupported = true
              showNotice("这个模型服务不支持工具调用，已退回普通请求")
              continue
            }
            if (error.kind == LlmErrorKind.CONTEXT && !contextRetried) {
              contextRetried = true
              val reported = error.contextLimit
              if (reported != null) {
                updateProject(projectId) { it.copy(contextLimit = reported) }
              }
              val current = updateProject(projectId) { it }
              if (current != null && planCompression(current) != null) {
                compressProject(projectId)
                continue
              }
            }
            if (retries < MAX_RETRIES && error.isRetryable()) {
              retries++
              retryHint = "出错了，正在自动重试（$retries/$MAX_RETRIES）"
              Log.i("NovelRetry", "retry $retries/$MAX_RETRIES kind=${error.kind} status=${error.status} message=${error.message}")
              delay(RETRY_DELAY_MS)
              continue
            }
            throw error
          }
        }
        val (prose, stateText) = splitState(raw)
        var state = parseState(stateText)
        if (!stateBlockIsAcceptable(state)) {
          state = repairStateBlock(projectId, currentConfig(), prose.ifBlank { null }, stateText, maxTokens)
        }
        finishTurn(
          projectId = projectId,
          messageId = messageId,
          raw = raw,
          usage = usage,
          lastPromptTokens = lastPromptTokens,
          status = "done",
          repairedState = state,
          elapsedMs = elapsedMs,
          reasoning = collectedReasoning,
          toolTraces = collectedTraces,
          modelName = usedModel,
        )
        fillColorMeanings(projectId, currentConfig())
        runProbeLoop(projectId, currentConfig())
      } catch (cancellation: CancellationException) {
        finishTurn(
          projectId = projectId,
          messageId = messageId,
          raw = raw,
          usage = usage,
          lastPromptTokens = lastPromptTokens,
          status = "stopped",
          reasoning = collectedReasoning,
          toolTraces = collectedTraces,
          modelName = usedModel,
        )
      } catch (error: Throwable) {
        finishTurn(
          projectId = projectId,
          messageId = messageId,
          raw = raw,
          usage = usage,
          lastPromptTokens = lastPromptTokens,
          status = "error",
          error = errorMessage(error),
          reasoning = collectedReasoning,
          toolTraces = collectedTraces,
          modelName = usedModel,
        )
      } finally {
        val finished = updateProject(projectId) { it }
        streaming = false
        streamingId = null
        streamingProject = null
        streamJob = null
        retryHint = ""
        toolHint = ""
        repairHint = ""
        resetLive()
        finished?.let { persistNow(it) }
        // 这一轮彻底结束了：现在跑插件，模型下一轮才看得到插件写下的最新数值
        pendingPluginRun?.let { (pid, prose) ->
          pendingPluginRun = null
          schedulePluginRun(pid, prose)
        }
        // 正文自己跑到了下一天：让模型把这一段拉回当前日期
        pendingDateDrift?.let { plan ->
          pendingDateDrift = null
          rewriteForDateDrift(plan)
        }
      }
    }
  }

  /** 发送一轮剧情引导并开始生成正文 */
  fun send(projectId: String, text: String): Boolean {
    val project = activeProject?.takeIf { it.id == projectId } ?: return false
    if (streaming || text.trim().isEmpty()) {
      return false
    }
    if (SetupStage.isGuided(project.setupStage)) {
      showNotice("先把设定引导的四步讨论完，再开始创作")
      return false
    }
    val now = System.currentTimeMillis()
    val user = StoryMessage(id = createId(), role = "user", content = text.trim(), createdAt = now)
    val assistant = StoryMessage(
      id = createId(),
      role = "assistant",
      content = "",
      createdAt = now,
      status = "streaming",
    )
    updateProject(projectId) { entry ->
      entry.copy(
        messages = entry.messages + user + assistant,
        undo = UndoSnapshot(messageId = assistant.id, state = entry.snapshotState()),
        updatedAt = now,
      )
    }
    runTurn(projectId, assistant.id)
    return true
  }

  private fun restoreState(project: Project, messageId: String): StoryState? =
    project.undo?.takeIf { it.messageId == messageId }?.state

  private fun applyRestoredState(entry: Project, restored: StoryState?): Project =
    if (restored == null) {
      entry
    } else {
      entry.copy(
        body = restored.body,
        bodyRecords = restored.bodyRecords,
        diary = restored.diary,
        items = restored.items,
        calendars = restored.calendars,
        dates = restored.dates,
        currentDateKey = restored.currentDateKey,
        characters = restored.characters,
        relations = restored.relations,
        environments = restored.environments,
        worldview = restored.worldview,
        probes = restored.probes,
        dateAdvice = restored.dateAdvice,
        characterRecords = restored.characterRecords,
      )
    }

  private fun dropSummaries(project: Project, removed: Set<String>) =
    project.summaries.filter { !removed.contains(it.upToMessageId) }

  /** 重新生成最后一轮回复：先把全部结构化数据（含世界观与试算报告）还原到本轮开始之前 */
  fun regenerate(projectId: String): Boolean {
    val project = activeProject?.takeIf { it.id == projectId } ?: return false
    if (streaming) {
      return false
    }
    if (SetupStage.isGuided(project.setupStage)) {
      showNotice("先把设定引导的四步讨论完，再开始创作")
      return false
    }
    val index = project.messages.indexOfLast { it.role == "assistant" }
    if (index == -1) {
      return false
    }
    val previous = project.messages[index]
    val restored = restoreState(project, previous.id)
    val removed = project.messages.drop(index).map { it.id }.toSet()
    val now = System.currentTimeMillis()
    val assistant = StoryMessage(
      id = createId(),
      role = "assistant",
      content = "",
      createdAt = now,
      status = "streaming",
    )
    updateProject(projectId) { entry ->
      val base = applyRestoredState(entry, restored)
      base.copy(
        messages = entry.messages.take(index) + assistant,
        summaries = dropSummaries(entry, removed),
        suggestions = emptyList(),
        lastInputTokens = null,
        lastMeasuredMessageId = null,
        undo = UndoSnapshot(messageId = assistant.id, state = base.snapshotState()),
        updatedAt = now,
      )
    }
    runTurn(projectId, assistant.id)
    return true
  }

  /** 删除最后一轮（用户引导与回复），结构化数据还原到本轮开始之前 */
  fun deleteLastRound(projectId: String): Boolean {
    val project = activeProject?.takeIf { it.id == projectId } ?: return false
    if (streaming) {
      return false
    }
    val index = project.messages.indexOfLast { it.role == "user" }
    if (index == -1) {
      return false
    }
    val tail = project.messages.drop(index)
    val removed = tail.map { it.id }.toSet()
    val assistantId = tail.lastOrNull { it.role == "assistant" }?.id
    val restored = assistantId?.let { restoreState(project, it) }
    updateProject(projectId) { entry ->
      val base = applyRestoredState(entry, restored)
      base.copy(
        messages = entry.messages.take(index),
        summaries = dropSummaries(entry, removed),
        suggestions = emptyList(),
        lastInputTokens = null,
        lastMeasuredMessageId = null,
        undo = null,
        updatedAt = System.currentTimeMillis(),
      )
    }?.let { persistNow(it) }
    return true
  }

  // ---------- 实时输出预览 ----------

  /** 模型思考的最新一小段（不计入正文），用于看模型是否还在输出 */
  var liveReasoning by mutableStateOf("")
    private set

  /** 正文输出的最新一小段 */
  var liveOutput by mutableStateOf("")
    private set

  private val reasoningBuffer = StringBuilder()

  /** 清空预览，开始一次新的请求前调用 */
  private fun resetLive() {
    reasoningBuffer.setLength(0)
    liveReasoning = ""
    liveOutput = ""
  }

  /** 取文本尾部的一小段，压平空白；长度有界，最新的字符一定在末尾，界面上不会被裁掉 */
  private fun tailOf(text: String): String {
    val flat = text.takeLast(LIVE_TAIL * 3).replace(Regex("\\s+"), " ").trim()
    return when {
      flat.isEmpty() -> "…"
      flat.length <= LIVE_TAIL -> flat
      else -> "…" + flat.takeLast(LIVE_TAIL)
    }
  }

  private fun onReasoningDelta(delta: String) {
    reasoningBuffer.append(delta)
    val extra = reasoningBuffer.length - LIVE_BUFFER
    if (extra > 0) {
      reasoningBuffer.delete(0, extra)
    }
    liveReasoning = tailOf(reasoningBuffer.toString())
  }

  /** 正文预览只喂可显示的内容：状态块 JSON 不算正文输出 */
  private fun updateLiveOutput(visible: String) {
    liveOutput = tailOf(visible)
  }

  // ---------- 片段重写 ----------

  /** 正在重写某条正文里的片段 */
  var rewriting by mutableStateOf(false)
    private set

  /** 正在被重写的消息 id */
  var rewritingMessageId by mutableStateOf<String?>(null)
    private set

  private var rewriteJob: Job? = null

  /** 本轮正文自己跑到了下一天：等这一轮收尾后，让模型把这段拉回当前日期 */
  private var pendingDateDrift: DateDriftPlan? = null

  fun stopRewrite() {
    rewriteJob?.cancel()
  }

  /**
   * 正文自己跑到了下一天：把那一段交给模型改写，把时间拉回当前日期。
   *
   * 只改正文，不动日期——日期仍然只有用户能改。改写成功后原文会留在改写备份里，可以撤销。
   *
   * 改完要再检查一遍：模型可能把话改了却仍然写着「翌日」，这时不能算成功，
   * 再说一遍更硬的要求重试一次，还不行就如实告诉用户对不上。
   */
  private fun rewriteForDateDrift(plan: DateDriftPlan, attempt: Int = 1) {
    val message = activeProject?.messages?.firstOrNull { it.id == plan.messageId } ?: return
    val drift = detectDateDrift(message.content)
    if (drift == null) {
      // 已经没有跳天的说法了：收工
      updateMessage(plan.projectId, plan.messageId) {
        it.copy(stateIssue = "正文曾自己写到下一天，已改回当前日期（${plan.dateLabel}）。")
      }
      return
    }
    val hint = buildString {
      append("这一段把时间推到了下一天（出现了「${drift.marker}」）。当前日期是「${plan.dateLabel}」，正文必须发生在这天。")
      append("请把这一段改写成仍然发生在当前日期：去掉「第二天」「次日」「翌日」这类跳天的说法，把时间线拉回今天；")
      append("人物、动作、场景与信息量保持不变，不要新增情节，也不要删掉别的内容。")
      if (attempt > 1) {
        append("上一次改写之后仍然写着「${drift.marker}」，这次必须把它去掉，不能再出现任何跳天的说法。")
      }
    }
    val repairNote = "片段里的时间必须和当前日期「${plan.dateLabel}」对得上：不要写「第二天」「次日」「翌日」这类把时间推开的说法。"
    val started = rewrite(
      projectId = plan.projectId,
      messageId = plan.messageId,
      start = drift.start,
      end = drift.end,
      hint = hint,
      repairNote = repairNote,
      onDone = { ok ->
        val after = activeProject?.messages?.firstOrNull { it.id == plan.messageId }?.content.orEmpty()
        val left = detectDateDrift(after)
        if (ok && left != null && attempt < DATE_DRIFT_REWRITE_TRIES) {
          // 还没改干净：再来一次，说得更硬一点
          updateMessage(plan.projectId, plan.messageId) {
            it.copy(stateIssue = "自动改写没有把时间拉回来，正在再试一次……")
          }
          viewModelScope.launch {
            delay(DATE_DRIFT_RETRY_DELAY_MS)
            rewriteForDateDrift(plan, attempt + 1)
          }
        } else {
          updateMessage(plan.projectId, plan.messageId) {
            it.copy(
              stateIssue = when {
                !ok -> "正文里出现了「${drift.marker}」，当前日期还是「${plan.dateLabel}」：自动改写没成功，正文和日历仍然对不上。"
                left != null ->
                  "正文改写之后仍然写着「${left.marker}」，当前日期还是「${plan.dateLabel}」：正文和日历可能还对不上，可以选中这段手动再改一次。"
                else ->
                  "正文曾自己写到下一天（${drift.marker}），已自动改回当前日期（${plan.dateLabel}）。想换日可以在「日期」面板点「进入下一天」。"
              },
            )
          }
          if (ok && left == null) {
            // 正文已经被拉回当前日期，模型原来的「推进到下一天」建议要跟着改口
            updateProject(plan.projectId) { proj ->
              val advice = proj.dateAdvice
              if (advice != null && advice.kind == DateAdviceKind.NEXT && advice.messageId == plan.messageId) {
                proj.copy(
                  dateAdvice = advice.copy(
                    reason = "正文已改回当前日期；如果这轮确实要写第二天，在「日期」面板点「进入下一天」",
                  ),
                )
              } else {
                proj
              }
            }
          }
        }
      },
    )
    if (!started) {
      updateMessage(plan.projectId, plan.messageId) {
        it.copy(
          stateIssue = "正文里出现了「${drift.marker}」，当前日期还是「${plan.dateLabel}」：自动改写没能开始，正文和日历仍然对不上。",
        )
      }
    }
  }

  /**
   * 把某条正文里 [start, end) 这一段连同重写要求发给模型，流式回填替换该段。
   * 不新增消息，也不改动状态块数据，但计入大模型调用监控与辅助 token。
   *
   * [onDone] 在重写收尾时回调：改写成功为 true，失败或被取消为 false。
   * [repairNote] 是这次重写特有的补充要求（例如「时间必须停在当前日期」），修格式时也会带上。
   */
  fun rewrite(
    projectId: String,
    messageId: String,
    start: Int,
    end: Int,
    hint: String,
    repairNote: String = "",
    onDone: (Boolean) -> Unit = {},
  ): Boolean {
    val project = activeProject?.takeIf { it.id == projectId } ?: return false
    if (streaming || rewriting || compressing) {
      return false
    }
    val message = project.messages.find { it.id == messageId && it.role == "assistant" } ?: return false
    if (start < 0 || end > message.content.length || start >= end || hint.trim().isEmpty()) {
      return false
    }
    val original = message.content
    val prefix = original.substring(0, start)
    val suffix = original.substring(end)
    val fragment = original.substring(start, end)
    rewriting = true
    rewritingMessageId = messageId
    resetLive()
    rewriteJob = viewModelScope.launch {
      var raw = ""
      var replaced = ""
      var bad: String? = null
      val config = currentConfig()
      try {
        var lastBad: String? = null
        while (true) {
          var roundUsage: Usage? = null
          val started = System.currentTimeMillis()
          streamWithRetry(
            config = config,
            turns = if (bad == null) {
              buildRewriteContext(project, message, start, end, hint)
            } else {
              buildRewriteRepairContext(fragment, bad, describeRewriteProblem(bad), repairNote)
            },
            options = StreamOptions(
              maxTokens = minOf(4096, maxOf(512, fragment.length * 2)),
              temperature = settings.temperature,
            ),
            onAttempt = {
              raw = ""
              updateMessage(projectId, messageId) { it.copy(content = original) }
            },
            onText = { delta ->
              raw += delta
              val live = cleanRewrite(raw)
              updateLiveOutput(live)
              updateMessage(projectId, messageId) { it.copy(content = prefix + live + suffix) }
            },
            onUsage = { roundUsage = it },
            onReasoning = { onReasoningDelta(it) },
          )
          recordCallLog(
            projectId = projectId,
            kind = "rewrite",
            model = config.model,
            usage = roundUsage,
            elapsedMs = System.currentTimeMillis() - started,
            note = "重写片段（${fragment.length} 字）",
          )
          replaced = cleanRewrite(raw)
          if (replaced.isNotEmpty()) {
            break
          }
          if (raw.trim() == lastBad) {
            Log.i("NovelRewrite", "same broken output again, stop repairing")
            break
          }
          lastBad = raw.trim()
          bad = raw
          repairHint = "重写结果不合规范，正在让模型修正"
        }
        repairHint = ""
        if (replaced.isEmpty()) {
          updateMessage(projectId, messageId) { it.copy(content = original) }
          showNotice("模型没有返回可用的片段")
          onDone(false)
        } else {
          updateMessage(projectId, messageId) {
            it.copy(content = prefix + replaced + suffix, rewriteBackup = original)
          }
          onDone(true)
        }
      } catch (cancellation: CancellationException) {
        repairHint = ""
        if (raw.isNotBlank()) {
          updateMessage(projectId, messageId) { it.copy(rewriteBackup = original) }
        } else {
          updateMessage(projectId, messageId) { it.copy(content = original) }
        }
        onDone(false)
      } catch (error: Throwable) {
        repairHint = ""
        updateMessage(projectId, messageId) { it.copy(content = original) }
        showNotice("重写失败：${errorMessage(error)}")
        onDone(false)
      } finally {
        repairHint = ""
        retryHint = ""
        rewriting = false
        rewritingMessageId = null
        rewriteJob = null
        resetLive()
        updateProject(projectId) { it.copy(lastInputTokens = null) }?.let { persistNow(it) }
      }
    }
    return true
  }

  /** 撤销最近一次片段重写（或手动编辑），恢复原文 */
  fun undoRewrite(projectId: String, messageId: String): Boolean {
    if (streaming || rewriting) {
      return false
    }
    val message = activeProject?.messages?.find { it.id == messageId } ?: return false
    val backup = message.rewriteBackup ?: return false
    updateMessage(projectId, messageId) { it.copy(content = backup, rewriteBackup = null) }
    updateProject(projectId) { it.copy(lastInputTokens = null) }?.let { persistNow(it) }
    return true
  }

  // ---------- 模型与导入导出 ----------

  /** 拉取模型列表；网络抖动断流时原样重试 */
  suspend fun fetchModels(): List<ModelInfo> {
    var retries = 0
    while (true) {
      try {
        return client.listModels(currentConfig())
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: LlmException) {
        if (retries < MAX_RETRIES && error.isRetryable()) {
          retries++
          Log.i("NovelRetry", "fetch models retry $retries/$MAX_RETRIES kind=${error.kind} message=${error.message}")
          delay(RETRY_DELAY_MS)
          continue
        }
        throw error
      }
    }
  }

  /** 导出全部项目，返回文件内容 */
  suspend fun exportText(): String = withContext(Dispatchers.IO) {
    repository.exportText(System.currentTimeMillis())
  }

  /** 导入项目：同 ID 的项目整体覆盖，其余保留。返回导入的项目数量 */
  suspend fun importText(text: String): Int = withContext(saveDispatcher) {
    // 拿插件文件来导项目是常有的误会：说清楚该去哪里导，而不是只说「格式不对」
    if (PluginCodec.readDraft(text) is PluginCodec.DraftResult.Ok) {
      throw BackupError(
        "这是插件文件，不是项目数据；导入插件请打开项目，在插件页点「导入」，或用素材库右上角的导入",
      )
    }
    val imported = repository.parseBackup(text)
    repository.saveAll(imported)
    imported.forEach { summaries[it.id] = it.toSummary() }
    refreshList()
    val activeId = activeProject?.id
    if (activeId != null && imported.any { it.id == activeId }) {
      activeProject = repository.load(activeId)
    }
    imported.size
  }
}

/**
 * 一条待处理的日期漂移。
 *
 * 正文自己写进了下一天，等这一轮收尾后按它把那段改回当前日期。
 */
private data class DateDriftPlan(
  val projectId: String,
  val messageId: String,
  /** 当前日期的显示名 */
  val dateLabel: String,
)

/** 日期漂移最多自动改写几次 */
private const val DATE_DRIFT_REWRITE_TRIES = 2

/** 重试之间隔多久（毫秒） */
private const val DATE_DRIFT_RETRY_DELAY_MS = 400L
