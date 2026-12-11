package com.novel.demo.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.Item
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.novel.contextLimitOf
import com.novel.demo.novel.contextUsageOf
import com.novel.demo.novel.estimateTokens
import com.novel.demo.novel.formatItemText
import com.novel.demo.plugin.PluginBindings

/**
 * 项目页：正文始终占满整屏，日记 / 身体 / 人物 / 关系 / 环境 / 世界观 / 日期 / 道具收进右侧抽屉。
 * 顶栏点击可打开「上下文注入与调用监控」，系统返回手势支持「先收抽屉、再回首页」。
 */
@Composable
fun ProjectScreen(
  vm: NovelViewModel,
  project: Project,
  onOpenSettings: () -> Unit,
  onOpenLibrary: () -> Unit = {},
) {
  val s = LocalStrings.current
  var drawerOpen by rememberSaveable { mutableStateOf(false) }
  var drawerTab by rememberSaveable { mutableStateOf("date") }
  var focusCalendarId by remember { mutableStateOf<String?>(null) }
  var showPremise by remember { mutableStateOf(false) }
  var showOutputPrompt by remember { mutableStateOf(false) }
  var showRename by remember { mutableStateOf(false) }
  var showMonitor by remember { mutableStateOf(false) }
  var showDelete by remember { mutableStateOf(false) }
  var showBackfill by remember { mutableStateOf(false) }
  var menuOpen by remember { mutableStateOf(false) }
  var highlightId by remember { mutableStateOf<String?>(null) }
  var rewriteTarget by remember { mutableStateOf<String?>(null) }
  var composer by remember { mutableStateOf(TextFieldValue("")) }
  // 伴随式 AI：开着的时候点正文输入框，底下就弹出半屏的讨论面板
  var companionOn by rememberSaveable { mutableStateOf(false) }
  var companionSheet by rememberSaveable { mutableStateOf(false) }

  // 项目背景图：选一张图片复制进应用目录；清掉后跟着主页背景走
  val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
    if (uri != null) {
      vm.setProjectBackground(project.id, uri)
    }
  }

  val busy = vm.streaming || vm.compressing || vm.backfilling || vm.rewriting

  val panelTabs = projectPanelTabs(project)
  val currentPanel = if (panelTabs.any { it.key == drawerTab }) drawerTab else panelTabs.first().key

  val baseUsage = remember(project) { contextUsageOf(project) }
  val typingUsage = remember(composer.text) {
    if (composer.text.isBlank()) 0 else estimateTokens(composer.text)
  }
  val usage = baseUsage + typingUsage
  val limit = remember(project, vm.settings.modelContextLimit, vm.settings.contextLimit) {
    contextLimitOf(project, vm.settings)
  }

  fun insertAtCursor(snippet: String) {
    val start = composer.selection.min.coerceIn(0, composer.text.length)
    val end = composer.selection.max.coerceIn(start, composer.text.length)
    val prefix = composer.text.substring(0, start)
    val needSpace = prefix.isNotEmpty() && !prefix.last().isWhitespace()
    val inserted = if (needSpace) " $snippet" else snippet
    val next = composer.text.replaceRange(start, end, inserted)
    composer = TextFieldValue(next, TextRange(start + inserted.length))
  }

  fun insertItem(item: Item) {
    insertAtCursor(formatItemText(item))
  }

  // 系统返回键：抽屉开着先关抽屉，抽屉关着返回项目列表页（不再直接杀掉 Activity）
  BackHandler {
    if (drawerOpen) {
      drawerOpen = false
    } else {
      vm.closeProject()
    }
  }

  val targetRatio = if (limit > 0) (usage.toFloat() / limit).coerceIn(0f, 1f) else 0f
  val animatedRatio by animateFloatAsState(
    targetValue = targetRatio,
    animationSpec = tween(320),
    label = "context-ratio",
  )
  val barColor by animateColorAsState(
    targetValue = when {
      targetRatio > 0.85f -> MaterialTheme.colorScheme.error
      targetRatio > 0.68f -> Color(0xFFF59E0B)
      else -> MaterialTheme.colorScheme.primary
    },
    animationSpec = tween(320),
    label = "context-color",
  )

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
  ) {
    WallpaperBackground(project.backgroundImage ?: vm.settings.homeBackground, modifier = Modifier.fillMaxSize())
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
    ) {
      ProjectHeader(
        title = project.title.ifBlank { s["project.untitled"] },
        subtitle = buildString {
          append("${s["project.context"]} ${formatTokens(usage)} / ${formatTokens(limit)}")
          val speed = project.messages.lastOrNull { it.role == "assistant" }?.usage?.tokensPerSecond ?: 0
          if (speed > 0) {
            append(" · ${formatSpeed(speed)}")
          }
        },
        compressing = vm.compressing,
        onBack = { vm.closeProject() },
        onOpenMonitor = { showMonitor = true },
        onOpenPanels = { drawerOpen = true },
        menu = {
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(s["project.rename"]) },
              onClick = {
                menuOpen = false
                showRename = true
              },
            )
            DropdownMenuItem(
              text = { Text(s["project.premise"]) },
              onClick = {
                menuOpen = false
                showPremise = true
              },
            )
            DropdownMenuItem(
              text = { Text(s["project.outputPrompt"]) },
              onClick = {
                menuOpen = false
                showOutputPrompt = true
              },
            )
            DropdownMenuItem(
              text = { Text(s["context.monitor.title"]) },
              onClick = {
                menuOpen = false
                showMonitor = true
              },
            )
            DropdownMenuItem(
              text = { Text(if (vm.compressing) s["project.compressing"] else s["project.compress"]) },
              enabled = !vm.streaming && !vm.compressing && !vm.backfilling,
              onClick = {
                menuOpen = false
                vm.compressNow(project.id)
              },
            )
            DropdownMenuItem(
              text = { Text(if (vm.backfilling) s["project.backfilling"] else s["project.backfill"]) },
              enabled = !busy,
              onClick = {
                menuOpen = false
                showBackfill = true
              },
            )
            DropdownMenuItem(
              text = { Text(s["wallpaper.project"]) },
              onClick = {
                menuOpen = false
                wallpaperPicker.launch("image/*")
              },
            )
            if (project.backgroundImage != null) {
              DropdownMenuItem(
                text = { Text(s["wallpaper.project.clear"]) },
                onClick = {
                  menuOpen = false
                  vm.setProjectBackground(project.id, null)
                },
              )
            }
            DropdownMenuItem(
              text = { Text(s["project.settings"]) },
              onClick = {
                menuOpen = false
                onOpenSettings()
              },
            )
            DropdownMenuItem(
              text = { Text(s["project.delete"], color = MaterialTheme.colorScheme.error) },
              onClick = {
                menuOpen = false
                showDelete = true
              },
            )
          }
        },
        onOpenMenu = { menuOpen = true },
      )

      // 2dp 动态平滑水位条
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(2.dp)
          .background(MaterialTheme.colorScheme.surfaceContainerHighest)
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth(animatedRatio)
            .fillMaxHeight()
            .background(barColor)
        )
      }

      if (vm.storageError) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = s["settings.storageError"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
          )
          TextButton(onClick = { vm.retrySave() }) {
            Text(s["common.retry"], style = MaterialTheme.typography.labelMedium)
          }
        }
      }

      // 伴随式 AI 的开关：不是切换到另一个页面，正文一直留在上面
      // 伴随式 AI 的开关：不是切换到另一个页面，正文一直留在上面
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(
          selected = companionOn,
          onClick = {
            companionOn = !companionOn
            if (companionOn) {
              vm.openDiscussion(project.id)
              companionSheet = true
            } else {
              companionSheet = false
              vm.closeDiscussion()
            }
          },
          label = { Text(s["discussion.companion"], style = MaterialTheme.typography.labelSmall) },
        )
        if (companionOn) {
          Text(
            text = s["discussion.companion.hint"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      StoryPane(
        project = project,
        streaming = vm.streaming || vm.rewriting || vm.backfilling,
        composer = composer,
        onComposerChange = { composer = it },
        // 点正文输入框：伴随 AI 开着就把半屏讨论面板唤出来
        onComposerFocus = {
          if (companionOn) {
            vm.openDiscussion(project.id)
            companionSheet = true
          }
        },
        highlightId = highlightId,
        onSend = {
          if (vm.send(project.id, composer.text)) {
            composer = TextFieldValue("")
            highlightId = null
          }
        },
        onStop = {
          when {
            vm.rewriting -> vm.stopRewrite()
            vm.backfilling -> vm.stopBackfill()
            else -> vm.stopStream()
          }
        },
        onRegenerate = { vm.regenerate(project.id) },
        onDeleteRound = { vm.deleteLastRound(project.id) },
        onInsertText = { insertAtCursor(it) },
        onInsertItem = { insertItem(it) },
        onOpenDate = { record ->
          focusCalendarId = record.calendarId
          drawerTab = "date"
          drawerOpen = true
        },
        onOpenPanelTab = { tabKey ->
          if (tabKey == "diary" && !project.options.diary) {
            vm.setOption(project.id, "diary", true)
          }
          if (tabKey == "body" && !project.options.body) {
            vm.setOption(project.id, "body", true)
          }
          drawerTab = tabKey
          drawerOpen = true
        },
        rewritingMessageId = vm.rewritingMessageId,
        onRewriteMessage = { rewriteTarget = it.id },
        onUndoRewrite = { vm.undoRewrite(project.id, it.id) },
        onEditMessage = { msg, draft -> vm.editMessageContent(project.id, msg.id, draft) },
        onCopiedNotice = { vm.showNotice(s["common.copied"]) },
        onUseSuggestion = { suggestion ->
          composer = TextFieldValue(suggestion, TextRange(suggestion.length))
        },
        liveReasoning = vm.liveReasoning,
        liveOutput = vm.liveOutput,
        retryHint = vm.retryHint,
        toolHint = vm.toolHint,
        repairHint = vm.repairHint,
        modifier = Modifier.weight(1f),
      )
    }

    AnimatedVisibility(
      visible = drawerOpen,
      enter = fadeIn(tween(200)),
      exit = fadeOut(tween(180)),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color(0x55000000))
          .clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
          ) { drawerOpen = false }
      )
    }

    AnimatedVisibility(
      visible = drawerOpen,
      enter = slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { it },
      exit = slideOutHorizontally(tween(200)) { it },
      modifier = Modifier.align(Alignment.CenterEnd),
    ) {
      ProjectPanelDrawer(
        project = project,
        vm = vm,
        busy = busy,
        currentTab = currentPanel,
        initialFocusCalendarId = focusCalendarId,
        onSelectTab = { drawerTab = it },
        onClose = { drawerOpen = false },
        onOpenBackfill = { showBackfill = true },
        onOpenLibrary = {
          drawerOpen = false
          onOpenLibrary()
        },
        onUseItem = { item -> insertItem(item) },
        onJumpToMessage = { messageId ->
          highlightId = messageId
          drawerOpen = false
        },
      )
    }

    // 伴随式 AI 的半屏面板：盖住下半屏，正文还在上面
    AnimatedVisibility(
      visible = companionSheet,
      enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
      exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(150)),
      // imePadding 挪到这里：键盘弹起时，面板要贴着键盘顶上来，
      // 而且高度按「键盘以上还剩多少」算——否则 62% 的屏高里塞进键盘，
      // 标题、输入行和按钮会被挤到屏幕外去。
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .imePadding(),
    ) {
      CompanionAiSheet(
        session = vm.discussion,
        busy = vm.discussionBusy,
        error = vm.discussionError,
        finalPrompt = vm.discussionFinalPrompt,
        onSend = { text -> vm.sendDiscussion(project.id, text) },
        onFinalize = {
          // 定稿完直接用它开新一轮正文：面板收起，正文页接着跑
          vm.finalizeDiscussion(project.id) { prompt ->
            vm.send(project.id, prompt)
          }
          companionSheet = false
        },
        onCollapse = { companionSheet = false },
        modifier = Modifier.fillMaxHeight(0.62f),
      )
    }
  }

  if (showRename) {
    var title by remember(project.id) { mutableStateOf(project.title) }
    AlertDialog(
      onDismissRequest = { showRename = false },
      title = { Text(s["project.rename"]) },
      text = {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          singleLine = true,
          label = { Text(s["project.name.hint"]) },
        )
      },
      confirmButton = {
        TextButton(onClick = {
          vm.renameProject(project.id, title)
          showRename = false
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { showRename = false }) { Text(s["common.cancel"]) }
      },
    )
  }

  if (showMonitor) {
    ContextMonitorDialog(
      project = project,
      settings = vm.settings,
      pendingText = composer.text,
      busy = busy,
      onCompressNow = {
        showMonitor = false
        vm.compressNow(project.id)
      },
      onDismiss = { showMonitor = false },
    )
  }

  if (showPremise) {
    var premise by remember { mutableStateOf(project.premise) }
    AlertDialog(
      onDismissRequest = { showPremise = false },
      title = { Text(s["project.premise"]) },
      text = {
        OutlinedTextField(
          value = premise,
          onValueChange = { premise = it },
          placeholder = { Text(s["project.premise.hint"]) },
          minLines = 6,
          maxLines = 12,
        )
      },
      confirmButton = {
        TextButton(onClick = {
          vm.setPremise(project.id, premise)
          showPremise = false
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { showPremise = false }) { Text(s["common.cancel"]) }
      },
    )
  }

  if (showOutputPrompt) {
    var prompt by remember { mutableStateOf(project.outputPrompt) }
    AlertDialog(
      onDismissRequest = { showOutputPrompt = false },
      title = { Text(s["project.outputPrompt"]) },
      text = {
        OutlinedTextField(
          value = prompt,
          onValueChange = { prompt = it },
          placeholder = { Text(s["project.outputPrompt.hint"]) },
          minLines = 6,
          maxLines = 12,
        )
      },
      confirmButton = {
        TextButton(onClick = {
          vm.setOutputPrompt(project.id, prompt)
          showOutputPrompt = false
        }) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { showOutputPrompt = false }) { Text(s["common.cancel"]) }
      },
    )
  }

  if (showDelete) {
    AlertDialog(
      onDismissRequest = { showDelete = false },
      title = { Text(s["project.delete"]) },
      text = { Text(s["project.delete.confirm"]) },
      confirmButton = {
        TextButton(onClick = {
          vm.removeProject(project.id)
          showDelete = false
        }) { Text(s["project.delete.yes"], color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = { showDelete = false }) { Text(s["project.delete.no"]) }
      },
    )
  }

  if (showBackfill) {
    BackfillDialog(
      project = project,
      currentModel = vm.settings.model,
      fetchModels = { vm.fetchModels() },
      busy = busy,
      onDismiss = { showBackfill = false },
      onConfirm = { model, types, spec ->
        showBackfill = false
        vm.backfill(project.id, model, types, spec)
      },
    )
  }

  val rewriteMessage = rewriteTarget?.let { id -> project.messages.find { it.id == id } }
  if (rewriteMessage != null) {
    RewriteDialog(
      message = rewriteMessage,
      onDismiss = { rewriteTarget = null },
      onConfirm = { start, end, hint ->
        if (vm.rewrite(project.id, rewriteMessage.id, start, end, hint)) {
          rewriteTarget = null
        }
      },
    )
  }
}

/** 顶栏：一行 50dp，点击标题或上下文副标题可查看上下文构成与调用监控 */
@Composable
internal fun ProjectHeader(
  title: String,
  subtitle: String,
  compressing: Boolean,
  onBack: () -> Unit,
  onOpenMonitor: () -> Unit,
  onOpenPanels: () -> Unit,
  onOpenMenu: () -> Unit,
  menu: @Composable () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .height(50.dp)
      .padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(onClick = onBack) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = LocalStrings.current["project.back"],
        modifier = Modifier.size(20.dp),
      )
    }
    Column(
      modifier = Modifier
        .weight(1f)
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onOpenMonitor)
        .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
    if (compressing) {
      CircularProgressIndicator(
        modifier = Modifier
          .padding(horizontal = 12.dp)
          .size(16.dp),
        strokeWidth = 2.dp,
      )
    }
    IconButton(onClick = onOpenPanels) {
      Icon(
        imageVector = Icons.AutoMirrored.Outlined.ViewSidebar,
        contentDescription = LocalStrings.current["panel.open"],
        modifier = Modifier.size(20.dp),
      )
    }
    Box {
      IconButton(onClick = onOpenMenu) {
        Icon(
          imageVector = Icons.Default.MoreVert,
          contentDescription = LocalStrings.current["project.more"],
          modifier = Modifier.size(20.dp),
        )
      }
      menu()
    }
  }
}

@Composable
internal fun ModuleChip(label: String, checked: Boolean, onClick: () -> Unit) {
  Text(
    text = label,
    style = MaterialTheme.typography.labelMedium,
    color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier
      .clip(RoundedCornerShape(100))
      .then(
        if (checked) {
          Modifier.background(MaterialTheme.colorScheme.primaryContainer)
        } else {
          Modifier
        }
      )
      .border(
        width = 1.dp,
        color = if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline,
        shape = RoundedCornerShape(100),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 4.dp),
  )
}
