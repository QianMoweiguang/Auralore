package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.novel.demo.data.DiscussionMessage
import com.novel.demo.data.DiscussionSession

/**
 * 伴随式 AI：贴在正文页底下的半屏面板。
 *
 * 它不是另一个页面——正文一直留在上面，面板只是半屏盖住下半部分，
 * 随时能收起来接着写正文。
 *
 * 助手能自己查当前状态（它查得到的，用户也查得到）；
 * 聊到满意了按「定稿并生成」，助手把结论压成一条提示词，直接用它开新一轮正文。
 * 讨论本身不写正文，也不改任何结构化数据。
 */
@Composable
internal fun CompanionAiSheet(
  session: DiscussionSession?,
  busy: Boolean,
  error: String?,
  finalPrompt: String,
  onSend: (String) -> Unit,
  onFinalize: () -> Unit,
  onCollapse: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  var input by remember { mutableStateOf("") }
  val listState = rememberLazyListState()
  val messages = session?.messages.orEmpty()
  val focusRequester = remember { FocusRequester() }

  // 面板一展开就把焦点给讨论输入框：接着上面那半句就能聊
  LaunchedEffect(Unit) {
    runCatching { focusRequester.requestFocus() }
  }

  // 有新消息就滚到底，跟着聊
  LaunchedEffect(messages.size, busy) {
    if (messages.isNotEmpty()) {
      listState.animateScrollToItem(messages.size - 1)
    }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 320.dp)
      .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
      .background(MaterialTheme.colorScheme.surface)
      .border(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
      )
      .navigationBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 4.dp, top = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = s["discussion.title"],
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = s["discussion.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      IconButton(onClick = onCollapse) {
        Icon(
          imageVector = Icons.Default.ExpandLess,
          contentDescription = s["discussion.collapse"],
          modifier = Modifier.size(20.dp),
        )
      }
    }

    LazyColumn(
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 12.dp),
      state = listState,
      verticalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(vertical = 8.dp),
    ) {
      if (messages.isEmpty()) {
        item {
          Text(
            text = s["discussion.empty"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      items(messages, key = { it.id }) { message ->
        DiscussionBubble(message)
      }
    }

    if (finalPrompt.isNotBlank()) {
      PanelCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(
          verticalArrangement = Arrangement.spacedBy(6.dp),
          // 定稿提示词可能很长：不给它封顶，它会把上面的消息列表和下面的输入行
          // 一起挤出屏幕（面板只有半屏高，装不下）
          modifier = Modifier
            .heightIn(max = 96.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = s["discussion.finalize.hint"],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = renderMarkdown(finalPrompt, MaterialTheme.colorScheme.primary),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }

    error?.let { reason ->
      Text(
        text = "${s["discussion.error"]}$reason",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
      )
    }

    if (busy) {
      LoadingHint(
        text = s["loading.discussing"],
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text(s["discussion.placeholder"]) },
        modifier = Modifier
          .weight(1f)
          .focusRequester(focusRequester),
        maxLines = 3,
        enabled = !busy,
      )
      Spacer(Modifier.width(8.dp))
      IconButton(
        onClick = {
          val text = input.trim()
          if (text.isNotEmpty()) {
            input = ""
            onSend(text)
          }
        },
        enabled = !busy && input.isNotBlank(),
      ) {
        Icon(Icons.Default.Send, contentDescription = s["discussion.send"])
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
        .padding(bottom = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Button(
        onClick = onFinalize,
        enabled = !busy && messages.isNotEmpty(),
        modifier = Modifier.weight(1f),
      ) {
        Text(s["discussion.finalize.generate"])
      }
      TextButton(onClick = onCollapse, enabled = !busy) {
        Text(s["discussion.collapse"])
      }
    }
  }
}

/**
 * 一条讨论消息：用户靠右，助手靠左；助手查过的状态列在下面。
 *
 * 重心在助手写的那些话上：助手那条是正文级字号、最深的颜色，不加底色；
 * 用户自己说的话退成小号浅色，给个灰底区分就行，不要抢视线。
 */
@Composable
private fun DiscussionBubble(message: DiscussionMessage) {
  val s = LocalStrings.current
  val isUser = message.role == "user"
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
  ) {
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(12.dp))
        .background(
          if (isUser) {
            MaterialTheme.colorScheme.surfaceContainerHigh
          } else {
            MaterialTheme.colorScheme.surface
          },
        )
        .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      Text(
        // 助手爱用 Markdown 排版（「## 小标题」「**强调**」），不渲染就是一堆符号
        text = renderMarkdown(message.content, MaterialTheme.colorScheme.primary),
        style = if (isUser) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
        color = if (isUser) {
          MaterialTheme.colorScheme.onSurfaceVariant
        } else {
          MaterialTheme.colorScheme.onSurface
        },
      )
    }
    if (message.toolTraces.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .border(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant,
            RoundedCornerShape(100),
          )
          .clickable { }
          .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = s["discussion.tools"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = message.toolTraces.joinToString("、") { trace -> trace.summary.ifBlank { trace.name } },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}
