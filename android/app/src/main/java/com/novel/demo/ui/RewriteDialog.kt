package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.novel.demo.data.StoryMessage
import kotlin.math.roundToInt

/**
 * 片段重写对话框：自绘选择工具（不使用系统选择），底部填重写要求。
 * 点击正文选中一个词，拖动两端的圆点调整范围；选中的文字完整显示在下方，随时能确认选的是哪一段。
 * 提交后立即关闭，正文里会流式回填重写后的片段。
 */
@Composable
fun RewriteDialog(
  message: StoryMessage,
  onDismiss: () -> Unit,
  onConfirm: (start: Int, end: Int, hint: String) -> Unit,
) {
  val s = LocalStrings.current
  // 只记住打开时的原文：重写过程中正文会被实时替换，对话框不该跟着变
  val text = remember(message.id) { message.content }
  var start by remember(message.id) { mutableStateOf(-1) }
  var end by remember(message.id) { mutableStateOf(-1) }
  var hint by remember(message.id) { mutableStateOf("") }
  var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
  val hasSelection = start in 0 until end
  val selected = if (hasSelection) text.substring(start, end) else ""
  val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
  val highlighted = remember(text, start, end, highlight) {
    buildAnnotatedString {
      append(text)
      if (hasSelection) {
        addStyle(SpanStyle(background = highlight), start, end)
      }
    }
  }
  val result = layout

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["rewrite.title"]) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 200.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .verticalScroll(rememberScrollState()),
        ) {
          // 文本与手柄共用同一个坐标系，手柄位置直接取自排版结果
          Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
              text = highlighted,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              onTextLayout = { layout = it },
              modifier = Modifier
                .fillMaxWidth()
                .pointerInput(text) {
                  detectTapGestures { position ->
                    val current = layout ?: return@detectTapGestures
                    val range = wordRangeAt(text, current.getOffsetForPosition(position))
                    if (!range.isEmpty()) {
                      start = range.first
                      end = range.last + 1
                    }
                  }
                },
            )
            if (hasSelection && result != null) {
              SelectionHandle(result, start) { position ->
                start = clampStart(text, result.getOffsetForPosition(position), end)
              }
              SelectionHandle(result, end) { position ->
                end = clampEnd(text, result.getOffsetForPosition(position), start)
              }
            }
          }
        }
        Text(
          text = if (hasSelection) {
            s["rewrite.selected"].replace("%d", (end - start).toString())
          } else {
            s["rewrite.select"]
          },
          style = MaterialTheme.typography.labelSmall,
          color = if (hasSelection) {
            MaterialTheme.colorScheme.primary
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
        )
        if (hasSelection) {
          // 选中的文字完整列出来：长选区可以滚动看，不靠省略号猜
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 76.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 10.dp, vertical = 8.dp),
          ) {
            Text(
              text = selected,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
        OutlinedTextField(
          value = hint,
          onValueChange = { hint = it },
          label = { Text(s["rewrite.hint"]) },
          placeholder = { Text(s["rewrite.hint.placeholder"]) },
          minLines = 2,
          maxLines = 3,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = hasSelection && hint.isNotBlank(),
        onClick = { onConfirm(start, end, hint) },
      ) { Text(s["rewrite.do"]) }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

/**
 * 选区一端的手柄：一根竖线加底部圆点，命中区比看到的稍大，方便手指拖动。
 * 拖动时把触摸位置换算回文本坐标系，交给调用方换算成字符偏移。
 */
@Composable
private fun SelectionHandle(
  layout: TextLayoutResult,
  offset: Int,
  onDrag: (Offset) -> Unit,
) {
  val density = LocalDensity.current
  val halfHit = with(density) { 18.dp.toPx() }
  val padY = with(density) { 10.dp.toPx() }
  val lineWidth = with(density) { 2.dp.toPx() }
  val dotRadius = with(density) { 6.dp.toPx() }
  val color = MaterialTheme.colorScheme.primary
  val rect = layout.getCursorRect(offset)
  // 手柄在文本坐标系里的左上角；用 rememberUpdatedState 避免拖动中途重建手势
  val origin = rememberUpdatedState(Offset(rect.left - halfHit, rect.top - padY))
  Box(
    modifier = Modifier
      .offset { IntOffset(origin.value.x.roundToInt(), origin.value.y.roundToInt()) }
      .size(width = 36.dp, height = with(density) { (rect.height + padY * 2).toDp() })
      .pointerInput(Unit) {
        detectDragGestures { change, _ ->
          change.consume()
          // 触摸位置是相对手柄的本地坐标，加上手柄当前的原点就是文本坐标
          onDrag(change.position + origin.value)
        }
      },
  ) {
    Box(
      modifier = Modifier
        .offset { IntOffset((halfHit - lineWidth / 2f).roundToInt(), padY.roundToInt()) }
        .width(2.dp)
        .height(with(density) { rect.height.toDp() })
        .background(color)
    )
    Box(
      modifier = Modifier
        .offset {
          IntOffset(
            (halfHit - dotRadius).roundToInt(),
            (padY + rect.height - dotRadius).roundToInt(),
          )
        }
        .size(12.dp)
        .clip(CircleShape)
        .background(color)
    )
  }
}