package com.novel.demo.plugin

/**
 * 用户在文件选择器里挑的一个插件文件。
 *
 * [text] 为 null 表示内容读不出来：没有权限、文件已经被挪走，或者它根本不是文本文件；
 * [readError] 是给用户看的具体原因。[name] 用来在提示里点名是哪个文件。
 */
data class PluginImportFile(
  val name: String,
  val text: String?,
  val readError: String? = null,
)
