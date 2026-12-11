package com.novel.demo.ui

import java.util.Locale

/** token 数量：一千以上用 k，一百万以上用 M */
fun formatTokens(count: Int): String = when {
  count >= 1_000_000 -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
  count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
  else -> count.toString()
}

/** 输出速度：每秒多少 token；没有数据时给个占位 */
fun formatSpeed(tokensPerSecond: Int): String =
  if (tokensPerSecond <= 0) "—" else "$tokensPerSecond tok/s"
