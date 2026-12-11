package com.novel.demo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novel.demo.data.LlmCallLog
import com.novel.demo.data.Project
import com.novel.demo.data.SettingsRepository
import com.novel.demo.data.tokensUsed
import com.novel.demo.novel.analyzeContext
import com.novel.demo.novel.planCompression

/**
 * 上下文注入构成与大模型调用监控对话框。
 *
 * 点击顶栏上下文水位或菜单即可打开：
 * 1. 可视化拆解系统规则/设定、结构化面板状态、前情摘要、活跃正文轮次与待发输入的 Token 占比；
 * 2. 一键手动压缩最早 65% 正文；
 * 3. 查看本项目历次大模型调用（续写、工具查证、前情压缩、数据补全、格式自修、片段重写、规则试算、底色补义）的耗时、速度与 Token 明细。
 */
@Composable
fun ContextMonitorDialog(
  project: Project,
  settings: SettingsRepository,
  pendingText: String,
  busy: Boolean,
  onCompressNow: () -> Unit,
  onDismiss: () -> Unit,
) {
  val s = LocalStrings.current
  val breakdown = remember(project, pendingText, settings.toolsEnabled, settings.modelContextLimit, settings.contextLimit) {
    analyzeContext(project, settings, pendingText, settings.toolsEnabled)
  }
  val canCompress = !busy && remember(project) { planCompression(project) != null }

  val partColors = listOf(
    Color(0xFF3964FE), // 系统规则与设定
    Color(0xFF10B981), // 结构化状态注入
    Color(0xFFF59E0B), // 前情摘要
    Color(0xFF8B5CF6), // 活跃正文
    Color(0xFFEC4899), // 待发内容
  )
  val parts = listOf(
    Triple(s["context.part.system"], breakdown.systemRulesTokens, partColors[0]),
    Triple(s["context.part.state"], breakdown.stateTokens, partColors[1]),
    Triple("${s["context.part.summary"]} (${breakdown.summaryCount})", breakdown.summaryTokens, partColors[2]),
    Triple("${s["context.part.rounds"]} (${breakdown.activeRoundCount})", breakdown.activeRoundsTokens, partColors[3]),
    Triple(s["context.part.pending"], breakdown.pendingTokens, partColors[4]),
  )
  val partsSum = parts.sumOf { it.second }.coerceAtLeast(1)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["context.monitor.title"]) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = "${s["context.section.breakdown"]}  (${formatTokens(breakdown.totalTokens)} / ${formatTokens(breakdown.limitTokens)})",
          style = MaterialTheme.typography.titleSmall,
        )

        // 分段彩色占比条
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(100))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
          val capRatio = (breakdown.totalTokens.toFloat() / breakdown.limitTokens.coerceAtLeast(1)).coerceIn(0.02f, 1f)
          Row(modifier = Modifier.fillMaxWidth(capRatio).fillMaxHeight()) {
            parts.filter { it.second > 0 }.forEach { (_, count, color) ->
              Box(
                modifier = Modifier
                  .weight((count.toFloat() / partsSum).coerceAtLeast(0.01f))
                  .fillMaxHeight()
                  .background(color)
              )
            }
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          parts.forEach { (label, tokens, color) ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier = Modifier
                  .size(8.dp)
                  .clip(CircleShape)
                  .background(color)
              )
              Spacer(Modifier.width(8.dp))
              Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = formatTokens(tokens),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        if (canCompress) {
          OutlinedButton(
            onClick = onCompressNow,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(s["project.compress"])
          }
        }

        // 累计 Token 统计卡
        PanelCard {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(s["context.totalTokens"], style = MaterialTheme.typography.bodySmall)
              Text(
                text = "${formatTokens(project.tokensUsed())} ${s["app.unit.tokens"]}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            if (project.auxiliaryTokens > 0) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = s["context.auxTokens"],
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text = formatTokens(project.auxiliaryTokens),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }

        Spacer(Modifier.height(2.dp))
        Text(
          text = s["context.section.logs"],
          style = MaterialTheme.typography.titleSmall,
        )
        if (project.callLogs.isEmpty()) {
          Text(
            text = s["context.logs.empty"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            project.callLogs.asReversed().forEach { log ->
              CallLogItem(log)
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(s["common.close"])
      }
    },
  )
}

@Composable
private fun CallLogItem(log: LlmCallLog) {
  val s = LocalStrings.current
  val kindLabel = s["call.kind.${log.kind}"].let { if (it.startsWith("call.kind.")) log.kind else it }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = kindLabel,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .background(MaterialTheme.colorScheme.primaryContainer)
          .padding(horizontal = 7.dp, vertical = 2.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = log.model,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = formatTime(log.createdAt).substringAfter(' '),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (log.note.isNotBlank()) {
      Text(
        text = log.note,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    val metrics = buildList {
      if (log.inputTokens > 0 || log.outputTokens > 0) {
        add("↑${formatTokens(log.inputTokens)} ↓${formatTokens(log.outputTokens)}")
      }
      if (log.elapsedMs > 0) {
        add(String.format(java.util.Locale.US, "%.1fs", log.elapsedMs / 1000.0))
      }
      if (log.tokensPerSecond > 0) {
        add(formatSpeed(log.tokensPerSecond))
      }
    }.joinToString(" · ")
    if (metrics.isNotEmpty()) {
      Text(
        text = metrics,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
