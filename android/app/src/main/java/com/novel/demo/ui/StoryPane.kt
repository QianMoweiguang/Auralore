package com.novel.demo.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.data.DateRecord
import com.novel.demo.data.Item
import com.novel.demo.data.Project
import com.novel.demo.data.StateChangeTag
import com.novel.demo.data.StoryMessage
import com.novel.demo.data.ToolTrace
import com.novel.demo.data.countStoryChars
import com.novel.demo.novel.formatCharacterText
import com.novel.demo.novel.formatEnvironmentText
import com.novel.demo.novel.formatItemText
import com.novel.demo.novel.formatWorldviewText
import com.novel.demo.novel.locationsOf
import kotlinx.coroutines.launch

internal sealed interface StoryRow {
  /** uid 保证列表 key 唯一：同一天的正文被另一天隔开时，分隔线只在第一次出现 */
  data class DateBar(val date: DateRecord, val uid: Int) : StoryRow
  data class Message(val message: StoryMessage) : StoryRow
}

/** 把正文与日期分隔线排成列表：每个日期只在它的第一条正文前插一次 */
internal fun buildStoryRows(project: Project): List<StoryRow> {
  val dateOf = mutableMapOf<String, DateRecord>()
  project.dates.forEach { date -> date.messageIds.forEach { id -> dateOf.putIfAbsent(id, date) } }
  val list = mutableListOf<StoryRow>()
  val seenDates = mutableSetOf<String>()
  project.messages.forEach { message ->
    val date = dateOf[message.id]
    if (date != null && seenDates.add(date.key)) {
      list += StoryRow.DateBar(date, list.size)
    }
    list += StoryRow.Message(message)
  }
  return list
}

/**
 * 每一轮在列表里的行区间：一条用户引导加上紧跟的回复。
 * 紧贴在这一轮前面的日期分隔线算进本轮，跳到本轮开头时能同时看到日期。
 */
internal fun roundRanges(rows: List<StoryRow>): List<IntRange> {
  val starts = rows.mapIndexedNotNull { index, row ->
    if (row is StoryRow.Message && row.message.role == "user") index else null
  }
  if (starts.isEmpty()) {
    return emptyList()
  }
  val froms = starts.map { start ->
    var from = start
    while (from > 0 && rows[from - 1] is StoryRow.DateBar) {
      from--
    }
    from
  }
  return froms.mapIndexed { i, from ->
    val end = (froms.getOrNull(i + 1) ?: rows.size) - 1
    from..end
  }
}

/**
 * 正文页：全屏消息流（含思考折叠卡、工具调用轨迹、状态变更直达胶囊与消息操作栏）+ 智能跟随滚动 + 多维实体快捷插入输入区。
 */
@Composable
fun StoryPane(
  project: Project,
  streaming: Boolean,
  composer: TextFieldValue,
  onComposerChange: (TextFieldValue) -> Unit,
  highlightId: String?,
  onSend: () -> Unit,
  onStop: () -> Unit,
  onRegenerate: () -> Unit,
  onDeleteRound: () -> Unit,
  onInsertText: (String) -> Unit,
  onInsertItem: (Item) -> Unit = { onInsertText(formatItemText(it)) },
  onComposerFocus: () -> Unit = {},
  onOpenDate: (DateRecord) -> Unit,
  onOpenPanelTab: (String) -> Unit = {},
  rewritingMessageId: String? = null,
  onRewriteMessage: (StoryMessage) -> Unit = {},
  onUndoRewrite: (StoryMessage) -> Unit = {},
  onEditMessage: (StoryMessage, String) -> Unit = { _, _ -> },
  onCopiedNotice: () -> Unit = {},
  onUseSuggestion: (String) -> Unit = {},
  liveReasoning: String = "",
  liveOutput: String = "",
  retryHint: String = "",
  toolHint: String = "",
  repairHint: String = "",
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  val clipboard = LocalClipboardManager.current
  val rows = remember(project) { buildStoryRows(project) }
  val rounds = remember(rows) { roundRanges(rows) }
  val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = (rows.size - 1).coerceAtLeast(0),
  )
  val scope = rememberCoroutineScope()
  val lastMsg = project.messages.lastOrNull()
  val lastLength = (lastMsg?.content?.length ?: 0) + (lastMsg?.reasoning?.length ?: 0)
  val hasRound = project.messages.any { it.role == "assistant" }
  var composerLines by remember { mutableStateOf(1) }
  var jumpedToBottom by remember(project.id) { mutableStateOf(false) }

  // 智能跟随：流式输出期间若用户主动上滑阅读前文，暂停强制贴底，避免抢夺滚动控制权
  var autoFollow by remember { mutableStateOf(true) }
  val isNearBottom by remember {
    derivedStateOf {
      val info = listState.layoutInfo
      val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
      val targetLast = (info.totalItemsCount - 1).coerceAtLeast(0)
      lastVisible.index >= targetLast - 1 &&
        (lastVisible.offset + lastVisible.size - info.viewportEndOffset) <= 240
    }
  }

  LaunchedEffect(streaming) {
    if (streaming) {
      autoFollow = true
    } else if (rows.isNotEmpty() && autoFollow) {
      listState.animateScrollToItem(rows.lastIndex, Int.MAX_VALUE)
    }
  }

  LaunchedEffect(listState.isScrollInProgress, isNearBottom) {
    if (listState.isScrollInProgress) {
      autoFollow = isNearBottom
    } else if (isNearBottom) {
      autoFollow = true
    }
  }

  LaunchedEffect(project.id, rows.size) {
    if (rows.isNotEmpty()) {
      if (!jumpedToBottom) {
        jumpedToBottom = true
        listState.scrollToItem(rows.lastIndex, Int.MAX_VALUE)
      } else if (autoFollow) {
        listState.animateScrollToItem(rows.lastIndex)
      }
    }
  }

  LaunchedEffect(lastLength) {
    if (streaming && autoFollow && rows.isNotEmpty()) {
      listState.scrollToItem(rows.lastIndex, Int.MAX_VALUE)
    }
  }

  LaunchedEffect(highlightId, rows.size) {
    if (highlightId == null) {
      return@LaunchedEffect
    }
    val index = rows.indexOfFirst { it is StoryRow.Message && it.message.id == highlightId }
    if (index >= 0) {
      autoFollow = false
      listState.animateScrollToItem(index)
    }
  }

  LaunchedEffect(composerLines, project.suggestions.size) {
    if (rows.isNotEmpty() && isNearBottom) {
      listState.animateScrollToItem(rows.lastIndex, Int.MAX_VALUE)
    }
  }

  var editingMessage by remember { mutableStateOf<StoryMessage?>(null) }
  var viewingRawMessage by remember { mutableStateOf<StoryMessage?>(null) }

  Column(modifier = modifier.fillMaxSize()) {
    if (rows.isEmpty()) {
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(32.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = s["story.empty"],
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      val lastAssistantId = project.messages.lastOrNull { it.role == "assistant" }?.id
      Box(modifier = Modifier.weight(1f)) {
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
          items(
            items = rows,
            key = { row ->
              when (row) {
                is StoryRow.DateBar -> "date:${row.date.key}#${row.uid}"
                is StoryRow.Message -> "message:${row.message.id}"
              }
            },
          ) { row ->
            when (row) {
              is StoryRow.DateBar -> DateDivider(
                project = project,
                date = row.date,
                onClick = { onOpenDate(row.date) },
              )
              is StoryRow.Message -> MessageView(
                message = row.message,
                highlighted = row.message.id == highlightId,
                rewriting = row.message.id == rewritingMessageId,
                isLatestAssistant = row.message.id == lastAssistantId,
                globalBusy = streaming,
                onRewrite = { onRewriteMessage(row.message) },
                onUndoRewrite = { onUndoRewrite(row.message) },
                onEdit = { editingMessage = row.message },
                onCopy = {
                  clipboard.setText(AnnotatedString(row.message.content))
                  onCopiedNotice()
                },
                onViewRaw = { viewingRawMessage = row.message },
                onRetryTurn = onRegenerate,
                onOpenPanelTab = onOpenPanelTab,
              )
            }
          }
          if (hasRound && !streaming) {
            item(key = "round-actions") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 2.dp),
                horizontalArrangement = Arrangement.End,
              ) {
                TextButton(onClick = onRegenerate) {
                  Text(s["story.regenerate"], style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onDeleteRound) {
                  Text(s["story.deleteRound"], style = MaterialTheme.typography.labelMedium)
                }
              }
            }
          }
        }

        // 流式输出期间用户上滑阅读时，底部居中浮现「跟随最新输出」胶囊
        androidx.compose.animation.AnimatedVisibility(
          visible = streaming && !autoFollow,
          enter = fadeIn() + scaleIn(),
          exit = fadeOut() + scaleOut(),
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 14.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .shadow(4.dp, RoundedCornerShape(100))
              .clip(RoundedCornerShape(100))
              .background(MaterialTheme.colorScheme.primary)
              .clickable {
                autoFollow = true
                scope.launch { listState.animateScrollToItem(rows.lastIndex, Int.MAX_VALUE) }
              }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          ) {
            PulsingDot(color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(6.dp))
            Text(
              text = s["live.follow"],
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onPrimary,
            )
          }
        }

        // 快捷跳到「当前轮」的开头 / 结尾
        val bottomIndex = rows.lastIndex + if (hasRound && !streaming) 1 else 0
        val firstVisible = listState.firstVisibleItemIndex
        val layoutInfo = listState.layoutInfo
        val lastItem = layoutInfo.visibleItemsInfo.lastOrNull()
        val currentRound = rounds.firstOrNull { firstVisible in it } ?: rounds.lastOrNull()
        if (currentRound != null) {
          val endIndex = if (currentRound == rounds.last()) {
            maxOf(currentRound.last, bottomIndex)
          } else {
            currentRound.last
          }
          val endItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == endIndex }
          val passedEnd = firstVisible > endIndex || (lastItem != null && lastItem.index > endIndex)
          val endFullyVisible = passedEnd ||
            (endItem != null && endItem.offset + endItem.size <= layoutInfo.viewportEndOffset)
          val showJumpTop = firstVisible > currentRound.first || listState.firstVisibleItemScrollOffset > 0
          val showJumpBottom = !endFullyVisible
          Column(
            modifier = Modifier
              .align(Alignment.BottomEnd)
              .padding(end = 12.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            AnimatedVisibility(
              visible = showJumpTop,
              enter = fadeIn() + scaleIn(),
              exit = fadeOut() + scaleOut(),
            ) {
              JumpButton(Icons.Default.KeyboardArrowUp, s["story.jumpTop"]) {
                autoFollow = false
                scope.launch { listState.animateScrollToItem(currentRound.first) }
              }
            }
            AnimatedVisibility(
              visible = showJumpBottom,
              enter = fadeIn() + scaleIn(),
              exit = fadeOut() + scaleOut(),
            ) {
              JumpButton(Icons.Default.KeyboardArrowDown, s["story.jumpBottom"]) {
                scope.launch {
                  listState.scrollToItem(endIndex)
                  val info = listState.layoutInfo
                  val item = info.visibleItemsInfo.firstOrNull { it.index == endIndex }
                  if (item != null) {
                    val overflow = (item.offset + item.size - info.viewportEndOffset).toFloat()
                    if (overflow != 0f) {
                      listState.scrollBy(overflow)
                    }
                  }
                  if (currentRound == rounds.last()) {
                    autoFollow = true
                  }
                }
              }
            }
          }
        }
      }
    }

    val hasLiveStatus = retryHint.isNotEmpty() ||
      toolHint.isNotEmpty() ||
      repairHint.isNotEmpty() ||
      liveReasoning.isNotEmpty() ||
      liveOutput.isNotEmpty()

    AnimatedVisibility(
      visible = hasLiveStatus,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      LiveStatusBanner(
        retryHint = retryHint,
        toolHint = toolHint,
        repairHint = repairHint,
        reasoning = liveReasoning,
        output = liveOutput,
      )
    }

    AnimatedVisibility(
      visible = project.suggestions.isNotEmpty() && !streaming,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      SuggestionRow(project.suggestions, onUseSuggestion)
    }

    Composer(
      project = project,
      streaming = streaming,
      composer = composer,
      onComposerChange = onComposerChange,
      onSend = onSend,
      onStop = onStop,
      onInsertText = onInsertText,
      onInsertItem = onInsertItem,
      onLinesChange = { composerLines = it },
      onFocus = onComposerFocus,
    )
  }

  editingMessage?.let { target ->
    var draft by remember(target.id) { mutableStateOf(target.content) }
    AlertDialog(
      onDismissRequest = { editingMessage = null },
      title = { Text(s["msg.edit"]) },
      text = {
        OutlinedTextField(
          value = draft,
          onValueChange = { draft = it },
          minLines = 5,
          maxLines = 14,
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(
          enabled = draft.isNotBlank(),
          onClick = {
            onEditMessage(target, draft)
            editingMessage = null
          },
        ) { Text(s["common.save"]) }
      },
      dismissButton = {
        TextButton(onClick = { editingMessage = null }) { Text(s["common.cancel"]) }
      },
    )
  }

  viewingRawMessage?.let { target ->
    val rawState = remember(target.raw) {
      val r = target.raw.orEmpty()
      val idx = r.lowercase().indexOf("<novel-state>")
      if (idx >= 0) r.substring(idx) else r
    }
    AlertDialog(
      onDismissRequest = { viewingRawMessage = null },
      title = { Text(s["msg.rawState"]) },
      text = {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        ) {
          Text(
            text = rawState.ifBlank { s["common.empty"] },
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = {
          clipboard.setText(AnnotatedString(rawState))
          onCopiedNotice()
          viewingRawMessage = null
        }) { Text(s["common.copy"]) }
      },
      dismissButton = {
        TextButton(onClick = { viewingRawMessage = null }) { Text(s["common.close"]) }
      },
    )
  }
}

/** 呼吸闪烁的小圆点，用于流式生成与思考中的状态指示 */
@Composable
private fun PulsingDot(color: Color, modifier: Modifier = Modifier) {
  val transition = rememberInfiniteTransition(label = "pulse")
  val alpha by transition.animateFloat(
    initialValue = 0.35f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
    label = "pulse-alpha",
  )
  Box(
    modifier = modifier
      .size(7.dp)
      .alpha(alpha)
      .clip(CircleShape)
      .background(color)
  )
}

/** 跳到开头 / 结尾的小圆钮，浮在正文右下角 */
@Composable
private fun JumpButton(icon: ImageVector, label: String, onClick: () -> Unit) {
  Box(
    modifier = Modifier
      .size(36.dp)
      .shadow(2.dp, CircleShape)
      .clip(CircleShape)
      .background(MaterialTheme.colorScheme.surface)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
  }
}

/**
 * 统一的实时大模型活动与输出预览条：整合重试、工具查证、状态修正与思考/正文实时双行流预览。
 */
@Composable
private fun LiveStatusBanner(
  retryHint: String,
  toolHint: String,
  repairHint: String,
  reasoning: String,
  output: String,
) {
  val s = LocalStrings.current
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (retryHint.isNotEmpty()) {
      InlineHint(text = retryHint, tint = MaterialTheme.colorScheme.error)
    }
    if (toolHint.isNotEmpty()) {
      InlineHint(text = toolHint, tint = MaterialTheme.colorScheme.primary)
    }
    if (repairHint.isNotEmpty()) {
      InlineHint(text = repairHint, tint = MaterialTheme.colorScheme.primary)
    }
    if (reasoning.isNotEmpty()) {
      LiveLine(s["live.thinking"], reasoning, MaterialTheme.colorScheme.primary)
    }
    if (output.isNotEmpty()) {
      LiveLine(s["live.output"], output, MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun InlineHint(text: String, tint: Color) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(13.dp),
      strokeWidth = 2.dp,
      color = tint,
    )
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      color = tint,
    )
  }
}

@Composable
private fun LiveLine(label: String, text: String, labelColor: Color) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    PulsingDot(color = labelColor)
    Spacer(Modifier.width(6.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = labelColor,
      modifier = Modifier.widthIn(min = 52.dp),
    )
    Spacer(Modifier.width(6.dp))
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
  }
}

/** 日期分隔：两侧细线 + 底色圆点 + 日期名 + 底色含义 +「当前」胶囊，点击进入日期面板 */
@Composable
private fun DateDivider(project: Project, date: DateRecord, onClick: () -> Unit) {
  val s = LocalStrings.current
  val meaning = project.calendars
    .find { it.id == date.calendarId }
    ?.colors
    ?.find { it.color == date.colorId }
    ?.meaning
    .orEmpty()
  val isCurrent = date.key == project.currentDateKey

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .weight(1f)
        .height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant)
    )
    Spacer(Modifier.width(8.dp))
    Box(
      modifier = Modifier
        .size(10.dp)
        .clip(CircleShape)
        .then(
          parseHexColor(date.colorId)?.let { Modifier.background(it) }
            ?: Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
        )
    )
    Spacer(Modifier.width(8.dp))
    Text(date.label, style = MaterialTheme.typography.labelMedium)
    if (meaning.isNotEmpty()) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = meaning,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false),
      )
    }
    if (isCurrent) {
      Spacer(Modifier.width(6.dp))
      Text(
        text = s["date.current"],
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.primaryContainer)
          .padding(horizontal = 6.dp, vertical = 1.dp),
      )
    }
    Spacer(Modifier.width(8.dp))
    Box(
      modifier = Modifier
        .weight(1f)
        .height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant)
    )
  }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageView(
  message: StoryMessage,
  highlighted: Boolean,
  rewriting: Boolean = false,
  isLatestAssistant: Boolean = false,
  globalBusy: Boolean = false,
  onRewrite: () -> Unit = {},
  onUndoRewrite: () -> Unit = {},
  onEdit: () -> Unit = {},
  onCopy: () -> Unit = {},
  onViewRaw: () -> Unit = {},
  onRetryTurn: () -> Unit = {},
  onOpenPanelTab: (String) -> Unit = {},
) {
  val s = LocalStrings.current
  if (message.role == "user") {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 12.dp, bottom = 6.dp),
      horizontalAlignment = Alignment.End,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!globalBusy) {
          Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = s["msg.edit"],
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
              .size(14.dp)
              .clickable(onClick = onEdit),
          )
        }
        Icon(
          imageVector = Icons.Outlined.ContentCopy,
          contentDescription = s["common.copy"],
          tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
          modifier = Modifier
            .size(13.dp)
            .clickable(onClick = onCopy),
        )
        Text(
          text = s["story.guide"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.height(4.dp))
      Text(
        text = message.content,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
          .widthIn(max = 320.dp)
          .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
          .background(MaterialTheme.colorScheme.primaryContainer)
          .combinedClickable(onClick = {}, onLongClick = { if (!globalBusy) onEdit() })
          .padding(horizontal = 14.dp, vertical = 10.dp),
      )
    }
    return
  }

  val highlightBg by animateColorAsState(
    targetValue = if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else Color.Transparent,
    animationSpec = tween(300),
    label = "highlight-bg",
  )

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 6.dp, bottom = 10.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(highlightBg)
      .combinedClickable(onClick = {}, onLongClick = { if (!globalBusy && message.content.isNotEmpty()) onRewrite() })
      .then(if (highlighted) Modifier.padding(horizontal = 8.dp, vertical = 6.dp) else Modifier)
  ) {
    // 1. 模型调用查询工具轨迹卡（可展开查看查了什么、返回了什么）
    if (message.toolTraces.isNotEmpty()) {
      ToolTracesCard(traces = message.toolTraces)
      Spacer(Modifier.height(6.dp))
    }

    // 2. 模型思考链折叠卡（流式纯思考阶段默认展开，正文输出后自动收起或按用户点击保持）
    val reasoning = message.reasoning
    if (!reasoning.isNullOrBlank()) {
      val activelyThinking = message.status == "streaming" && message.content.isEmpty()
      ThinkingCard(reasoning = reasoning, activelyThinking = activelyThinking)
      Spacer(Modifier.height(8.dp))
    }

    // 换日期时自动补的过渡段：标一下，别跟正文的正式轮次混在一起看不出来
    if (message.kind == "transition") {
      Text(
        text = s["story.transition"],
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .padding(bottom = 4.dp)
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.primaryContainer)
          .padding(horizontal = 6.dp, vertical = 1.dp),
      )
    }

    // 3. 小说正文
    if (message.content.isEmpty() && message.status == "streaming") {
      Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
          text = s["story.generating"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else if (message.content.isNotEmpty()) {
      StreamingBodyText(
        content = message.content,
        streaming = message.status == "streaming",
        style = MaterialTheme.typography.bodyLarge,
        linkColor = MaterialTheme.colorScheme.primary,
      )
    }

    // 4. 本轮状态块产生的面板变更直达胶囊
    if (message.stateChanges.isNotEmpty()) {
      Spacer(Modifier.height(8.dp))
      StateChangesRow(changes = message.stateChanges, onOpenPanelTab = onOpenPanelTab)
    }

    if (message.status == "stopped") {
      Spacer(Modifier.height(4.dp))
      Text(
        text = s["story.stopped"],
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    message.error?.let { error ->
      Spacer(Modifier.height(8.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.errorContainer)
          .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      ) {
        Text(
          text = s["story.error"] + error,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.weight(1f),
        )
        if (isLatestAssistant && !globalBusy) {
          TextButton(onClick = onRetryTurn) {
            Text(s["common.retry"], style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
          }
        }
      }
    }

    message.stateIssue?.let { issue ->
      Spacer(Modifier.height(8.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerHigh)
          .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      ) {
        Text(
          text = issue,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        if (message.raw != null) {
          TextButton(onClick = onViewRaw) {
            Text(s["msg.rawState"], style = MaterialTheme.typography.labelSmall)
          }
        }
      }
    }

    if (rewriting) {
      Spacer(Modifier.height(6.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
          text = s["rewrite.running"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else if (message.status != "streaming" && (message.content.isNotEmpty() || message.raw != null)) {
      // 5. 底部元数据（字数 · Token · 速度）与快捷操作图标
      Spacer(Modifier.height(6.dp))
      MessageFooterBar(
        message = message,
        busy = globalBusy,
        onRewrite = onRewrite,
        onEdit = onEdit,
        onCopy = onCopy,
        onViewRaw = onViewRaw,
        onUndoRewrite = onUndoRewrite,
      )
    }
  }
}

/** 流式正文新增文字的淡入时长（毫秒） */
private const val FADE_IN_MILLIS = 250L

/**
 * 一段新增文字：尾部渲染文本里的 [start, end) 区间，外加这段字到达的时刻（毫秒）。
 */
private class FadeChunk(val start: Int, val end: Int, val at: Long)

/**
 * 记录流式正文「新增文字」的到达时刻。
 *
 * 用普通对象保存（不进快照），随尾部文本变化在组合期一起更新：
 * 淡入起点和文字出现落在同一帧，不会先闪一下全亮再淡下去。
 * 区间按尾部渲染文本的下标记录；尾部被 markdown 标记改写时，
 * 取新旧文本的最长公共前缀作为新增起点，前缀之前的部分照旧继续淡入。
 */
private class TailFadeTracker {
  private var prevText: String = ""
  private var inited: Boolean = false
  private val chunks = mutableListOf<FadeChunk>()

  /** 尾部渲染文本变化时调用一次 */
  fun onTailChanged(text: String, now: Long) {
    if (!inited) {
      // 首次进入页面时已经存在的文字不做动画，直接完全显示
      inited = true
      prevText = text
      return
    }
    if (text == prevText) {
      return
    }
    var common = 0
    val limit = minOf(prevText.length, text.length)
    while (common < limit && prevText[common] == text[common]) {
      common++
    }
    // 落在新增区间里的旧分段作废，其余保留（继续按各自的时刻淡入）
    val kept = chunks.mapNotNull { chunk ->
      when {
        chunk.start >= common -> null
        chunk.end <= common -> chunk
        else -> FadeChunk(chunk.start, common, chunk.at)
      }
    }
    chunks.clear()
    chunks.addAll(kept)
    if (text.length > common) {
      chunks.add(FadeChunk(common, text.length, now))
    }
    prevText = text
  }

  /** 还没淡完的新增区间 */
  fun pending(now: Long): List<FadeChunk> = chunks.filter { now - it.at < FADE_IN_MILLIS }
}

/**
 * 流式正文：稳定部分按整行缓存，只有正在流出的最后一行逐帧重算。
 *
 * 新追加的文字按到达时刻从全透明淡入到完全可见（[FADE_IN_MILLIS]）：
 * 文字一开始就占好位置，只改透明度，不会引起排版抖动；
 * 稳定部分不会因为逐帧动画被重新解析，长文本不会被逐字符重组。
 * 不是流式中的正文（历史轮次、重写与编辑后的正文）直接完全显示，不做动画。
 */
@Composable
private fun StreamingBodyText(
  content: String,
  streaming: Boolean,
  style: TextStyle,
  linkColor: Color,
) {
  if (!streaming || content.isEmpty()) {
    Text(text = renderMarkdown(content, linkColor), style = style)
    return
  }
  // 最后一个换行符之前是稳定部分，之后是正在流出的最后一行
  val cut = content.lastIndexOf('\n')
  val stableRaw = if (cut >= 0) content.substring(0, cut).removeSuffix("\r") else ""
  val tailRaw = if (cut >= 0) content.substring(cut + 1) else content
  if (tailRaw.isEmpty()) {
    Text(text = renderMarkdown(content, linkColor), style = style)
    return
  }
  val bodyColor = LocalContentColor.current
  // 稳定部分只在整行变化时重算，逐帧动画不会碰它
  val stableText = remember(stableRaw, linkColor) { renderMarkdown(stableRaw, linkColor) }
  val tailText = remember(tailRaw, linkColor) { renderMarkdown(tailRaw, linkColor) }
  val tracker = remember { TailFadeTracker() }
  remember(tailText.text) { tracker.onTailChanged(tailText.text, System.currentTimeMillis()) }
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  // 有新增文字在淡入时逐帧推进时钟，淡完自动停下，不空转
  LaunchedEffect(tailText.text) {
    while (tracker.pending(System.currentTimeMillis()).isNotEmpty()) {
      withFrameNanos { now = System.currentTimeMillis() }
    }
  }
  val fading = tracker.pending(now).map { chunk ->
    chunk to ((now - chunk.at).toFloat() / FADE_IN_MILLIS.toFloat()).coerceIn(0f, 1f)
  }
  // 只给新增区间叠一层透明度，样式与排版都不动
  val tailAnnotated = if (fading.isEmpty()) {
    tailText
  } else {
    buildAnnotatedString {
      append(tailText)
      fading.forEach { (chunk, alpha) ->
        addStyle(SpanStyle(color = bodyColor.copy(alpha = alpha)), chunk.start, chunk.end)
      }
    }
  }
  Column(modifier = Modifier.fillMaxWidth()) {
    if (stableText.text.isNotEmpty()) {
      Text(text = stableText, style = style)
    }
    Text(text = tailAnnotated, style = style)
  }
}

@Composable
private fun ThinkingCard(reasoning: String, activelyThinking: Boolean) {
  val s = LocalStrings.current
  var userExpanded by remember { mutableStateOf<Boolean?>(null) }
  val expanded = userExpanded ?: activelyThinking
  val charCount = remember(reasoning.length) { countStoryChars(reasoning) }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
      .padding(horizontal = 10.dp, vertical = 6.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .clickable { userExpanded = !expanded },
    ) {
      if (activelyThinking) {
        PulsingDot(color = MaterialTheme.colorScheme.primary)
      } else {
        Icon(
          imageVector = Icons.Outlined.Psychology,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(14.dp),
        )
      }
      Spacer(Modifier.width(6.dp))
      Text(
        text = "${s["msg.thinking"]} ($charCount ${s["app.unit.words"]})",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      Icon(
        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
      )
    }
    AnimatedVisibility(
      visible = expanded,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Text(
        text = reasoning.trim(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
      )
    }
  }
}

@Composable
private fun ToolTracesCard(traces: List<ToolTrace>) {
  val s = LocalStrings.current
  var expanded by remember { mutableStateOf(false) }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
      .padding(horizontal = 10.dp, vertical = 6.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .clickable { expanded = !expanded },
    ) {
      Icon(
        imageVector = Icons.Outlined.TravelExplore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(14.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = "${s["msg.tools"]} ×${traces.size} · ${traces.joinToString("、") { it.summary }}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Icon(
        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
    }
    AnimatedVisibility(
      visible = expanded,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Column(
        modifier = Modifier.padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        traces.forEach { trace ->
          Row(modifier = Modifier.fillMaxWidth()) {
            Text(
              text = "• ${trace.summary}",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = trace.resultSummary,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateChangesRow(changes: List<StateChangeTag>, onOpenPanelTab: (String) -> Unit) {
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    changes.forEach { tag ->
      Text(
        text = tag.label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
          .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), RoundedCornerShape(100))
          .clickable { onOpenPanelTab(tag.tab) }
          .padding(horizontal = 8.dp, vertical = 3.dp),
      )
    }
  }
}

@Composable
private fun MessageFooterBar(
  message: StoryMessage,
  busy: Boolean,
  onRewrite: () -> Unit,
  onEdit: () -> Unit,
  onCopy: () -> Unit,
  onViewRaw: () -> Unit,
  onUndoRewrite: () -> Unit,
) {
  val s = LocalStrings.current
  val meta = remember(message.content.length, message.usage) {
    buildList {
      val chars = countStoryChars(message.content)
      if (chars > 0) add("$chars ${s["app.unit.words"]}")
      message.usage?.let { u ->
        val inT = u.inputTokens ?: 0
        val outT = u.outputTokens ?: 0
        if (inT > 0 || outT > 0) {
          add("↑${formatTokens(inT)} ↓${formatTokens(outT)}")
        }
        if (u.tokensPerSecond > 0) {
          add(formatSpeed(u.tokensPerSecond))
        }
      }
    }.joinToString(" · ")
  }

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = meta,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (message.rewriteBackup != null && !busy) {
        FooterIconAction(Icons.Outlined.Undo, s["rewrite.undo"], tint = MaterialTheme.colorScheme.primary, onClick = onUndoRewrite)
      }
      if (message.content.isNotEmpty() && !busy) {
        FooterIconAction(Icons.Outlined.AutoFixHigh, s["rewrite.title"], onClick = onRewrite)
        FooterIconAction(Icons.Outlined.Edit, s["msg.edit"], onClick = onEdit)
      }
      if (message.content.isNotEmpty()) {
        FooterIconAction(Icons.Outlined.ContentCopy, s["common.copy"], onClick = onCopy)
      }
      if (message.raw != null) {
        FooterIconAction(Icons.Outlined.Code, s["msg.rawState"], onClick = onViewRaw)
      }
    }
  }
}

@Composable
private fun FooterIconAction(
  icon: ImageVector,
  label: String,
  tint: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
  onClick: () -> Unit,
) {
  Icon(
    imageVector = icon,
    contentDescription = label,
    tint = tint,
    modifier = Modifier
      .size(16.dp)
      .clickable(onClick = onClick),
  )
}

/** 下一段推荐：每轮结束后整组替换，支持折叠与点击填入 */
@Composable
private fun SuggestionRow(suggestions: List<String>, onUse: (String) -> Unit) {
  val s = LocalStrings.current
  var collapsed by remember { mutableStateOf(false) }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .clickable { collapsed = !collapsed }
        .padding(vertical = 2.dp),
    ) {
      Text(
        text = "${s["suggest.title"]} (${suggestions.size})",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.width(4.dp))
      Icon(
        imageVector = if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp),
      )
    }
    AnimatedVisibility(
      visible = !collapsed,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
      ) {
        items(suggestions.size) { index ->
          val suggestion = suggestions[index]
          Text(
            text = suggestion,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
              .widthIn(max = 280.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.primaryContainer)
              .clickable { onUse(suggestion) }
              .padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }
    }
  }
}

private data class QuickEntityChip(val key: String, val name: String, val insertText: String)

/** 输入区：多维实体上下文快捷插入胶囊（道具/人物/环境/世界观）+ 圆角 20dp 输入框 */
@Composable
private fun Composer(
  project: Project,
  streaming: Boolean,
  composer: TextFieldValue,
  onComposerChange: (TextFieldValue) -> Unit,
  onSend: () -> Unit,
  onStop: () -> Unit,
  onInsertText: (String) -> Unit,
  onInsertItem: (Item) -> Unit,
  onLinesChange: (Int) -> Unit = {},
  /** 输入框拿到焦点：伴随式 AI 靠这个把半屏讨论面板唤出来 */
  onFocus: () -> Unit = {},
) {
  val s = LocalStrings.current
  var focused by remember { mutableStateOf(false) }
  val canSend = composer.text.isNotBlank() && !streaming

  val categories = remember(project.items, project.characters, project.environments, project.worldview) {
    buildList {
      if (project.items.isNotEmpty()) add("item" to s["insert.bar.item"])
      if (project.characters.isNotEmpty()) add("character" to s["insert.bar.character"])
      if (project.environments.isNotEmpty()) add("environment" to s["insert.bar.environment"])
      if (project.worldview.isNotEmpty()) add("worldview" to s["insert.bar.worldview"])
    }
  }
  var activeCategory by remember { mutableStateOf("item") }
  val resolvedCategory = categories.firstOrNull { it.first == activeCategory }?.first
    ?: categories.firstOrNull()?.first
    ?: "item"

  val quickChips: List<QuickEntityChip> = remember(project, resolvedCategory) {
    when (resolvedCategory) {
      "character" -> project.characters.map { ch ->
        QuickEntityChip("ch:${ch.id}", ch.name, formatCharacterText(ch, locationsOf(project, ch.name)))
      }
      "environment" -> project.environments.map { env ->
        QuickEntityChip("env:${env.id}", env.name, formatEnvironmentText(env))
      }
      "worldview" -> project.worldview.map { wv ->
        QuickEntityChip("wv:${wv.id}", wv.name, formatWorldviewText(wv))
      }
      else -> project.items.map { item ->
        QuickEntityChip("item:${item.id}", item.name, formatItemText(item))
      }
    }
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 6.dp)
  ) {
    if (categories.isNotEmpty()) {
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (categories.size > 1) {
          items(categories, key = { "cat:${it.first}" }) { (catKey, catLabel) ->
            val selected = catKey == resolvedCategory
            Text(
              text = catLabel,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
              color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                  if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                )
                .clickable { activeCategory = catKey }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
          item(key = "cat-divider") {
            Box(
              modifier = Modifier
                .width(1.dp)
                .height(14.dp)
                .background(MaterialTheme.colorScheme.outlineVariant)
            )
          }
        }
        items(quickChips, key = { it.key }) { chip ->
          Text(
            text = chip.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier
              .clip(RoundedCornerShape(100))
              .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(100))
              .clickable {
                if (resolvedCategory == "item") {
                  val targetItem = project.items.find { "item:${it.id}" == chip.key }
                  if (targetItem != null) onInsertItem(targetItem) else onInsertText(chip.insertText)
                } else {
                  onInsertText(chip.insertText)
                }
              }
              .padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .border(
          width = 1.dp,
          color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
          shape = RoundedCornerShape(20.dp),
        )
        .background(MaterialTheme.colorScheme.surface)
        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      Box(modifier = Modifier.weight(1f)) {
        BasicTextField(
          value = composer,
          onValueChange = onComposerChange,
          enabled = !streaming,
          maxLines = 4,
          onTextLayout = { onLinesChange(it.lineCount) },
          textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .padding(vertical = 5.dp)
            .onFocusChanged {
              focused = it.isFocused
              if (it.isFocused) {
                onFocus()
              }
            },
          decorationBox = { inner ->
            if (composer.text.isEmpty()) {
              Text(
                text = s["story.placeholder"],
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
              )
            }
            inner()
          },
        )
      }
      Spacer(Modifier.width(6.dp))
      Box(
        modifier = Modifier
          .size(32.dp)
          .clip(CircleShape)
          .background(
            when {
              streaming -> MaterialTheme.colorScheme.error
              canSend -> MaterialTheme.colorScheme.primary
              else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
          )
          .clickable(enabled = streaming || canSend) { if (streaming) onStop() else onSend() },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (streaming) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
          contentDescription = if (streaming) s["story.stop"] else s["story.send"],
          tint = if (streaming || canSend) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }
}
