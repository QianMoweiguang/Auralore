package com.novel.demo.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.util.UUID

/**
 * 背景图的存放。
 *
 * 用户挑的图片复制一份到应用自己的目录里，并缩到手机屏幕够用的尺寸；
 * 设置与项目数据里只记一个文件名，图片本身单独放、云端备份时整目录一起带走。
 */
object WallpaperStore {

  private const val DIR = "backgrounds"

  /** 长边最多这么大：再大手机上也只是白占内存 */
  private const val MAX_SIDE = 1600

  fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

  /** 这个文件名对应的图片；没有设背景图或者文件已经不在了就是 null */
  fun fileOf(context: Context, name: String?): File? =
    name?.takeIf { it.isNotBlank() }?.let { File(dir(context), it) }?.takeIf { it.exists() }

  /** 把用户挑的图片存进来，返回文件名；读不出来就返回 null */
  fun import(context: Context, uri: Uri): String? {
    // 只量尺寸这一步 decodeStream 本来就返回 null（只填 outWidth / outHeight），
    // 所以这里看的是「流能不能打开」，不能拿返回值当成功与否
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val measured = runCatching {
      val stream = context.contentResolver.openInputStream(uri) ?: return@runCatching false
      stream.use { BitmapFactory.decodeStream(it, null, bounds) }
      true
    }.getOrDefault(false)
    if (!measured || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
      return null
    }
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (longest / sample > MAX_SIDE) {
      sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = runCatching {
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull() ?: return null
    val name = "${UUID.randomUUID()}.jpg"
    val target = File(dir(context), name)
    val saved = runCatching {
      target.outputStream().use { stream -> bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream) }
    }.getOrDefault(false)
    bitmap.recycle()
    return if (saved) name else null
  }

  /** 删掉一张背景图文件 */
  fun remove(context: Context, name: String?) {
    fileOf(context, name)?.delete()
  }
}
