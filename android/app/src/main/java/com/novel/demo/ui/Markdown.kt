package com.novel.demo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

private val INLINE = Regex("""\*\*(.+?)\*\*|\*(.+?)\*|`([^`]+)`|\[([^\]]+)\]\(([^)]+)\)""")

private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
private val UNORDERED = Regex("""^\s*[-*+]\s+(.*)$""")
private val ORDERED = Regex("""^\s*(\d+)[.)]\s+(.*)$""")

private fun AnnotatedString.Builder.appendInline(line: String, linkColor: Color) {
  var last = 0
  INLINE.findAll(line).forEach { match ->
    if (match.range.first > last) {
      append(line.substring(last, match.range.first))
    }
    when {
      match.groups[1] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
        append(match.groupValues[1])
      }
      match.groups[2] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
        append(match.groupValues[2])
      }
      match.groups[3] != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
        append(match.groupValues[3])
      }
      else -> withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
        append(match.groupValues[4])
      }
    }
    last = match.range.last + 1
  }
  if (last < line.length) {
    append(line.substring(last))
  }
}

/**
 * 轻量 Markdown 渲染：标题、加粗、斜体、行内代码、引用、列表、分隔线与代码块。
 * 保留原始换行结构，正文里的道具名由界面另外处理。
 */
fun renderMarkdown(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
  val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
  var index = 0
  var first = true
  fun breakLine() {
    if (!first) {
      append("\n")
    }
    first = false
  }
  while (index < lines.size) {
    val line = lines[index]
    val trimmed = line.trimStart()
    when {
      trimmed.startsWith("```") -> {
        val fence = mutableListOf<String>()
        index++
        while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
          fence += lines[index]
          index++
        }
        index++
        breakLine()
        withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
          append(fence.joinToString("\n"))
        }
      }
      line.isBlank() -> {
        breakLine()
        index++
      }
      HEADING.matchEntire(trimmed) != null -> {
        val match = HEADING.matchEntire(trimmed)!!
        val level = match.groupValues[1].length
        val size = when (level) {
          1 -> 24.sp
          2 -> 21.sp
          3 -> 18.sp
          else -> 16.sp
        }
        breakLine()
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size)) {
          appendInline(match.groupValues[2], linkColor)
        }
        index++
      }
      trimmed.startsWith(">") -> {
        breakLine()
        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
          append("▍ ")
          appendInline(trimmed.removePrefix(">").trimStart(), linkColor)
        }
        index++
      }
      trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
        breakLine()
        append("────────────")
        index++
      }
      UNORDERED.matchEntire(line) != null -> {
        val match = UNORDERED.matchEntire(line)!!
        breakLine()
        append("• ")
        appendInline(match.groupValues[1], linkColor)
        index++
      }
      ORDERED.matchEntire(line) != null -> {
        val match = ORDERED.matchEntire(line)!!
        breakLine()
        append("${match.groupValues[1]}. ")
        appendInline(match.groupValues[2], linkColor)
        index++
      }
      else -> {
        breakLine()
        appendInline(line, linkColor)
        index++
      }
    }
  }
}
