package com.novel.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 大模型在跑的时候统一用这一个转圈提示。
 *
 * 只要这一轮调了模型，页面就该有东西在转：
 * 用户点了「进入下一天」「按正文补全」「让模型改插件」之后如果界面一动不动，
 * 分不清是还在算还是卡住了。
 */
@Composable
internal fun LoadingHint(
  text: String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(14.dp),
      strokeWidth = 2.dp,
    )
    Spacer(Modifier.width(0.dp))
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
