package com.novel.demo.ui

import java.text.BreakIterator

/**
 * 自绘选择工具的纯逻辑：点击选词与手柄对齐。
 * 偏移一律按 Kotlin 的 UTF-16 下标，但边界落在完整的字素上，不会把 emoji、组合字符或 ZWJ 序列切一半。
 */

private const val KIND_OTHER = 0
private const val KIND_WORD = 1
private const val KIND_CJK = 2

private fun kindOf(codePoint: Int): Int = when {
  // 先判中文：汉字也算字母，不先拦下会被连成整句
  isCjk(codePoint) -> KIND_CJK
  Character.isLetterOrDigit(codePoint) -> KIND_WORD
  else -> KIND_OTHER
}

private fun isCjk(codePoint: Int): Boolean =
  codePoint in 0x4E00..0x9FFF ||
    codePoint in 0x3400..0x4DBF ||
    codePoint in 0x3000..0x303F ||
    codePoint in 0xFF00..0xFFEF

/** index 之前那个码位的起始下标 */
private fun offsetBefore(text: String, index: Int): Int =
  if (index >= 2 && Character.isLowSurrogate(text[index - 1]) && Character.isHighSurrogate(text[index - 2])) {
    index - 2
  } else {
    index - 1
  }

/** 把落在字素中间的偏移对齐到最近的字素边界（向前取整） */
fun snapToBoundary(text: String, offset: Int): Int {
  val at = offset.coerceIn(0, text.length)
  if (at == 0 || at == text.length) {
    return at
  }
  val iterator = BreakIterator.getCharacterInstance()
  iterator.setText(text)
  if (iterator.isBoundary(at)) {
    return at
  }
  // 当前位置在开头，先跳到 at 之后，再退一步就是 at 之前最近的边界
  iterator.following(at)
  val backward = iterator.previous()
  return if (backward == BreakIterator.DONE) 0 else backward
}

/** 严格大于 from 的最小字素边界 */
fun nextBoundary(text: String, from: Int): Int {
  val at = from.coerceIn(0, text.length)
  if (at >= text.length) {
    return text.length
  }
  val iterator = BreakIterator.getCharacterInstance()
  iterator.setText(text)
  val next = iterator.following(at)
  return if (next == BreakIterator.DONE) text.length else next
}

/** 严格小于 from 的最大字素边界 */
fun previousBoundary(text: String, from: Int): Int =
  snapToBoundary(text, (from - 1).coerceAtLeast(0))

/** 拖动起点手柄：结果始终是小于 end 的字素边界 */
fun clampStart(text: String, index: Int, end: Int): Int {
  val snapped = snapToBoundary(text, index)
  return if (snapped < end) snapped.coerceAtLeast(0) else previousBoundary(text, end)
}

/** 拖动终点手柄：结果始终是大于 start 的字素边界，最小是 start 之后的第一个边界 */
fun clampEnd(text: String, index: Int, start: Int): Int {
  val snapped = snapToBoundary(text, index)
  return if (snapped > start) snapped.coerceAtMost(text.length) else nextBoundary(text, start)
}

/** 从 from 往后找第一个非空白字符的下标 */
private fun nextNonSpace(text: String, from: Int): Int? {
  var index = from
  while (index < text.length) {
    val codePoint = text.codePointAt(index)
    if (!Character.isWhitespace(codePoint)) {
      return index
    }
    index += Character.charCount(codePoint)
  }
  return null
}

/** 从 from 往前找最后一个非空白字符的下标 */
private fun prevNonSpace(text: String, from: Int): Int? {
  var index = from
  while (index > 0) {
    val previous = offsetBefore(text, index)
    if (!Character.isWhitespace(text.codePointAt(previous))) {
      return previous
    }
    index = previous
  }
  return null
}

/** 字母数字连成一段 */
private fun expandWord(text: String, start: Int, end: Int): IntRange {
  var from = start
  while (from > 0) {
    val previous = offsetBefore(text, from)
    if (kindOf(text.codePointAt(previous)) != KIND_WORD) {
      break
    }
    from = previous
  }
  var to = end
  while (to < text.length) {
    val codePoint = text.codePointAt(to)
    if (kindOf(codePoint) != KIND_WORD) {
      break
    }
    to += Character.charCount(codePoint)
  }
  return from until to
}

/**
 * 点击处所在的词：字母数字连成一段，中文按单字，其余符号按单个码位；
 * 点在空白上时取后面第一个词，后面没有就取前面最近的一个。
 */
fun wordRangeAt(text: String, offset: Int): IntRange {
  if (text.isEmpty()) {
    return IntRange.EMPTY
  }
  val at = snapToBoundary(text, offset.coerceIn(0, text.length - 1))
  val codePoint = text.codePointAt(at)
  // 词尾按字素边界取：组合字符、ZWJ 序列不会被拆成两半
  val end = nextBoundary(text, at)
  return when (kindOf(codePoint)) {
    KIND_WORD -> expandWord(text, at, end)
    KIND_CJK -> at until end
    else -> {
      if (Character.isWhitespace(codePoint)) {
        val forward = nextNonSpace(text, end)
        val backward = if (forward == null) prevNonSpace(text, at) else null
        val target = forward ?: backward
        if (target != null) {
          return wordRangeAt(text, target)
        }
      }
      at until end
    }
  }
}
