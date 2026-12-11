package com.novel.demo.novel

/**
 * 正文自己把时间推开了。
 *
 * 模型常常不打招呼就把剧情写进下一天（「第二天清晨，…」），当前日期却还停在原来那天，
 * 于是正文和日历对不上。这里只做识别：不改正文，也不动日期，
 * 识别出来就告诉用户，或者让模型把这段改回当前日期。
 *
 * @param marker 命中的说法，比如「第二天」
 * @param days 正文跳开了几天：第二天算一天，第三天算两天
 * @param excerpt 命中的那一句原文
 * @param start 要改写的起点（正文里的字符下标）
 * @param end 要改写的终点（正文里的字符下标，含）
 */
data class DateDrift(
  val marker: String,
  val days: Int,
  val excerpt: String,
  val start: Int,
  val end: Int,
)

/** 一眼就是跳天的说法：出现在正文任何位置都算数 */
private val STRONG_MARKERS = listOf(
  "翌日" to 1,
  "次日" to 1,
  "隔日" to 1,
  "第三天" to 2,
  "第三日" to 2,
  "第三晚" to 2,
  "第四天" to 3,
  "第四日" to 3,
)

/** 常见但也可能只是「打算」的说法：出现在句首或段首才算数 */
private val WEAK_MARKERS = listOf(
  "第二天" to 1,
  "第二日" to 1,
  "隔天" to 1,
)

/** 引号里是人物在说话，不算正文把时间推开了 */
private val QUOTE_PAIRS = listOf('「' to '」', '"' to '"', '‘' to '’', '“' to '”')

/** 这些词前面出现的说法，是已经跳过去了 */
private val PAST_PREFIXES = listOf("到了", "已是", "便是", "正是")

/** 句末标点：它们后面开始的新句子算新的一句 */
private val SENTENCE_ENDS = setOf('。', '！', '？', '…', '；', '\n', '\r', '」', '”')

/**
 * 找出正文里把时间推开的说法。
 *
 * 只看助手写的正文，不看状态块；引号里的对话不算数。
 * 命中多处时取最早的那一处——正文先跳到下一天，后面再说什么都要跟着拉回来。
 */
fun detectDateDrift(text: String): DateDrift? {
  if (text.isBlank()) return null
  val plain = maskQuotes(text)
  var bestIndex = Int.MAX_VALUE
  var bestMarker = ""
  var bestDays = 0
  fun consider(marker: String, days: Int, index: Int) {
    if (index < bestIndex) {
      bestIndex = index
      bestMarker = marker
      bestDays = days
    }
  }
  STRONG_MARKERS.forEach { (marker, days) ->
    var index = plain.indexOf(marker)
    while (index >= 0) {
      consider(marker, days, index)
      index = plain.indexOf(marker, index + 1)
    }
  }
  WEAK_MARKERS.forEach { (marker, days) ->
    var index = plain.indexOf(marker)
    while (index >= 0) {
      if (startsSentence(plain, index)) {
        consider(marker, days, index)
      }
      index = plain.indexOf(marker, index + 1)
    }
  }
  if (bestMarker.isEmpty()) return null
  return driftAt(text, bestMarker, bestDays, bestIndex)
}

/** 命中的位置换算成要改写的区间：从命中那一行的开头，到正文结束 */
private fun driftAt(text: String, marker: String, days: Int, index: Int): DateDrift {
  val lineStart = text.lastIndexOf('\n', index).let { if (it < 0) 0 else it + 1 }
  return DateDrift(
    marker = marker,
    days = days,
    excerpt = excerptAt(text, index, marker.length),
    start = lineStart,
    end = text.length,
  )
}

/** 把引号里的内容换成空格，免得人物说的话被当成正文 */
private fun maskQuotes(text: String): String {
  val chars = text.toCharArray()
  var close: Char? = null
  chars.forEachIndexed { index, ch ->
    val expected = close
    if (expected != null) {
      // 引号还没关，里面的话一律不算
      chars[index] = ' '
      if (ch == expected) close = null
    } else {
      val pair = QUOTE_PAIRS.firstOrNull { it.first == ch }
      if (pair != null) {
        close = pair.second
        chars[index] = ' '
      }
    }
  }
  return String(chars)
}

/** 这个位置是不是一句话的开头 */
private fun startsSentence(text: String, index: Int): Boolean {
  var cursor = index - 1
  // 同一行里只跳过空格；换行本身就是分段
  while (cursor >= 0 && (text[cursor] == ' ' || text[cursor] == '\t')) cursor--
  if (cursor < 0) return true
  if (text[cursor] == '\n' || text[cursor] == '\r') return true
  if (text[cursor] in SENTENCE_ENDS) return true
  val head = text.substring(maxOf(0, cursor - 1), cursor + 1)
  return PAST_PREFIXES.any { head.endsWith(it) }
}

/** 命中处前后各截一点，让人看得懂是在说什么 */
private fun excerptAt(text: String, index: Int, length: Int): String {
  val from = maxOf(0, index - 8)
  val to = minOf(text.length, index + length + 12)
  return text.substring(from, to).replace('\n', ' ').trim()
}
