package com.novel.demo.github

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 云端备份的压缩。
 *
 * 项目正文是纯文本 JSON，gzip 后通常只剩原来的两三成，上传下载都更快，
 * 也更不容易在慢网络上传到一半被中断。
 */
internal fun gzipText(text: String): ByteArray {
  val out = ByteArrayOutputStream()
  GZIPOutputStream(out).use { stream ->
    stream.write(text.toByteArray(Charsets.UTF_8))
  }
  return out.toByteArray()
}

/** 解压 [gzipText] 压缩出来的内容；内容不是合法的 gzip 时抛出 [java.util.zip.ZipException] */
internal fun gunzipText(bytes: ByteArray): String =
  GZIPInputStream(ByteArrayInputStream(bytes)).use { stream ->
    stream.readBytes().toString(Charsets.UTF_8)
  }

/**
 * 判断一份云端文件是不是 gzip 压缩过的。
 *
 * 用来兼容早期写下的未压缩备份：老文件没有 gzip 魔数，直接按 UTF-8 文本读。
 */
internal fun looksGzipped(bytes: ByteArray): Boolean =
  bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
