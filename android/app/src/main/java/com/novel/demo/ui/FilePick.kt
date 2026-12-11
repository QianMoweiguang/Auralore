package com.novel.demo.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.novel.demo.plugin.PluginCodec

/** 从文件选择器挑回来的一个文件 */
data class PickedFile(
  /** 文件名，用来在提示里点名是哪个文件 */
  val name: String,
  /** 文件内容；null 表示读不出来 */
  val text: String?,
  /** 读不出来时的原因 */
  val error: String? = null,
)

/** 挑回来的文件最大这么大：再大基本是选错了文件 */
private const val MAX_PICKED_BYTES = 64 * 1024 * 1024

/**
 * 把用户挑的文件读成文本。
 *
 * 三处选文件都用这一套：项目里的插件页、素材库、设置里的导入项目。
 * 读不出来时把原因一起带回去（没有权限、文件已被挪走、根本不是文本），
 * 界面上才能说清楚是哪一类问题，而不是一律「格式不对」。
 */
internal fun readPickedFile(context: Context, uri: Uri): PickedFile {
  val name = displayNameOf(context, uri) ?: "所选文件"
  val bytes = try {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
  } catch (failure: Exception) {
    return PickedFile(name, null, failure.message ?: failure.javaClass.simpleName)
  } ?: return PickedFile(name, null, "文件打不开")
  if (bytes.size > MAX_PICKED_BYTES) {
    return PickedFile(name, null, "文件有 ${bytes.size / 1024 / 1024} MB，太大了")
  }
  val text = PluginCodec.decodeText(bytes)
    ?: return PickedFile(name, null, "这不是文本文件（可能是图片、压缩包或安装包）")
  return PickedFile(name, text)
}

/** 文件在选择器里显示的名字；拿不到就退回路径里的最后一段 */
private fun displayNameOf(context: Context, uri: Uri): String? {
  val fromProvider = runCatching {
    context.contentResolver
      .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
      }
  }.getOrNull()
  return fromProvider?.takeIf { it.isNotBlank() }
    ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
}
