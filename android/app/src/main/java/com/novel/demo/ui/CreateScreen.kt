package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.CreateMessage
import com.novel.demo.app.CreateSession
import com.novel.demo.data.LibraryKind

/**
 * 全屏创建页：和模型讨论着建一个人物 / 背景 / 环境。
 *
 * 每确定一个条目，模型就在当轮的状态块里写出来，应用立刻落库并收进素材库；
 * 这页只负责把讨论过程和「已经建好的东西」摆给人看。
 */
@Composable
internal fun CreateScreen(
  session: CreateSession,
  onSend: (String) -> Unit,
  onClose: () -> Unit,
) {
  val s = LocalStrings.current
  var input by remember { mutableStateOf("") }
  val listState = rememberLazyListState()
  val title = when (session.kind) {
    LibraryKind.CHARACTER -> s["create.title.character"]
    LibraryKind.BACKGROUND -> s["create.title.background"]
    else -> s["create.title.environment"]
  }

  LaunchedEffect(session.messages.size, session.live) {
    val target = session.messages.size
    if (target > 0) {
      listState.animateScrollToItem(target - 1)
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .imePadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Text(
          text = s["create.subtitle"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(onClick = onClose) {
        Icon(Icons.Default.Close, contentDescription = s["common.close"])
      }
    }

    if (session.created.isNotEmpty()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "${s["create.created"]}：${session.created.joinToString("、")}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }

    LazyColumn(
      modifier = Modifier.weight(1f),
      state = listState,
      contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (session.messages.isEmpty()) {
        item {
          Text(
            text = s["create.empty"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      items(session.messages, key = { it.id }) { message ->
        CreateBubble(
          message = message,
          live = if (message.status == "streaming") session.live else "",
        )
      }
    }

    if (session.streaming) {
      LoadingHint(
        text = s["loading.thinking"],
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
      )
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        placeholder = { Text(s["create.hint"]) },
        modifier = Modifier.weight(1f),
        maxLines = 4,
        enabled = !session.streaming,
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
        enabled = !session.streaming && input.isNotBlank(),
      ) {
        Icon(Icons.Default.Send, contentDescription = s["create.send"])
      }
    }
  }
}

@Composable
internal fun CreateBubble(message: CreateMessage, live: String) {
  val s = LocalStrings.current
  val isUser = message.role == "user"
  val text = when {
    message.status == "streaming" -> live
    message.content.isNotBlank() -> message.content
    else -> ""
  }
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
  ) {
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(12.dp))
        .background(
          if (isUser) {
            MaterialTheme.colorScheme.primaryContainer
          } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
          },
        )
        .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      Text(
        text = text.ifBlank { if (message.status == "streaming") "…" else s["common.empty"] },
        style = MaterialTheme.typography.bodyMedium,
      )
    }
    if (message.created.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = "${s["create.created"]}：${message.created.joinToString("、")}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    if (message.error != null) {
      Spacer(Modifier.height(4.dp))
      Text(
        text = message.error,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
    Spacer(Modifier.size(2.dp))
  }
}
