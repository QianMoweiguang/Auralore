package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.app.GuidedSession
import com.novel.demo.data.SetupStage

/**
 * 新项目设定引导：人物 → 环境 → 世界观 → 插件，四步都和 AI 讨论完才能进入创作。
 *
 * 讨论出的每一条都由 AI 在当轮的状态块里写出来，应用当场落库；
 * 这一页只负责把「走到第几步、已经建好什么、还能聊什么」摆给人看。
 */
@Composable
internal fun GuidedSetupScreen(
  session: GuidedSession,
  onSend: (String) -> Unit,
  onAdvance: () -> Unit,
  onDecline: () -> Unit,
  onGoToStage: (String) -> Unit,
  onClose: () -> Unit,
) {
  val s = LocalStrings.current
  val stage = session.stage
  val current = session.current
  var input by remember { mutableStateOf("") }
  val listState = rememberLazyListState()
  val position = SetupStage.positionOf(stage)
  val isLast = stage == SetupStage.ORDER.last()

  LaunchedEffect(stage, current.messages.size, current.live) {
    val target = current.messages.size
    if (target > 0) {
      listState.animateScrollToItem(target - 1)
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .imePadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(text = s["guide.title"], style = MaterialTheme.typography.titleMedium)
        Text(
          text = s["guide.subtitle"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(onClick = onClose) {
        Icon(Icons.Default.Close, contentDescription = s["common.close"])
      }
    }

    // 四步的进度：当前步高亮，走过的步可以点回去补
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SetupStage.ORDER.forEachIndexed { index, item ->
        val itemPosition = index + 1
        val reached = itemPosition <= position
        Surface(
          shape = RoundedCornerShape(100),
          color = when {
            item == stage -> MaterialTheme.colorScheme.primary
            reached -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
          },
          modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(100))
            .clickable(enabled = reached && item != stage) { onGoToStage(item) },
        ) {
          Text(
            text = "${if (itemPosition < position) "✓ " else ""}${stageLabel(s, item)}",
            style = MaterialTheme.typography.labelMedium,
            color = if (item == stage) {
              MaterialTheme.colorScheme.onPrimary
            } else {
              MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
          )
        }
      }
    }

    Text(
      text = "${s["guide.progress"].replace("%1\$d", position.toString())} · ${stageLabel(s, stage)}",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )

    if (current.created.isNotEmpty()) {
      Text(
        text = "${s["create.created"]}：${current.created.joinToString("、")}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
      )
    }

    LazyColumn(
      modifier = Modifier.weight(1f),
      state = listState,
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (current.messages.isEmpty()) {
        item {
          Text(
            text = s["guide.empty"].replace("%s", stageLabel(s, stage)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      items(current.messages, key = { it.id }) { message ->
        CreateBubble(
          message = message,
          live = if (message.status == "streaming") current.live else "",
        )
      }
    }

    if (current.streaming) {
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
        enabled = !current.streaming,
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
        enabled = !current.streaming && input.isNotBlank(),
      ) {
        Icon(Icons.Default.Send, contentDescription = s["create.send"])
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Button(
        onClick = onAdvance,
        enabled = !current.streaming,
        modifier = Modifier.weight(1f),
      ) {
        Text(
          text = if (isLast) {
            s["guide.finish"]
          } else {
            s["guide.next"].replace("%s", stageLabel(s, SetupStage.next(stage)))
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (stage == SetupStage.PLUGIN) {
        // 「不需要插件」是和 AI 讨论过之后才能选的结论：没讨论过一轮不让点
        val discussed = current.messages.any { it.role == "assistant" && it.status == "done" }
        TextButton(onClick = onDecline, enabled = !current.streaming && discussed) {
          Text(s["guide.decline.plugin"], maxLines = 1)
        }
      }
    }
    Spacer(Modifier.height(4.dp))
  }
}

private fun stageLabel(s: Strings, stage: String): String = when (stage) {
  SetupStage.CHARACTER -> s["guide.step.character"]
  SetupStage.ENVIRONMENT -> s["guide.step.environment"]
  SetupStage.WORLDVIEW -> s["guide.step.worldview"]
  else -> s["guide.step.plugin"]
}
