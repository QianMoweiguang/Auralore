package com.novel.demo.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong

private val tempCounter = AtomicLong(0)

/**
 * 原子写文件：先完整写到同目录下的独立临时文件，再用 rename 覆盖目标。
 *
 * 绝对不要「先删目标、再改名」：两次保存交错时，后到的那次会把前一次刚改名好的
 * 文件删掉，然后它自己的临时文件已经不存在，项目文件就整个消失了。
 */
internal fun writeAtomically(target: File, text: String) {
  val dir = target.parentFile ?: throw IllegalStateException("目标文件没有父目录")
  if (!dir.exists()) {
    dir.mkdirs()
  }
  val temp = File(dir, "${target.name}.${tempCounter.incrementAndGet()}.tmp")
  try {
    temp.writeText(text, Charsets.UTF_8)
    moveOnto(temp, target)
  } finally {
    if (temp.exists()) {
      temp.delete()
    }
  }
}

/** 二进制版本的原子写：背景图恢复时用，写到一半被杀掉也不会留下半个文件 */
internal fun writeBytesAtomically(target: File, bytes: ByteArray) {
  val dir = target.parentFile ?: throw IllegalStateException("目标文件没有父目录")
  if (!dir.exists()) {
    dir.mkdirs()
  }
  val temp = File(dir, "${target.name}.${tempCounter.incrementAndGet()}.tmp")
  try {
    temp.writeBytes(bytes)
    moveOnto(temp, target)
  } finally {
    if (temp.exists()) {
      temp.delete()
    }
  }
}

/** 把临时文件改名覆盖到目标上；目标正被别的写入占用时重试几次 */
private fun moveOnto(temp: File, target: File) {
  var lastError: IOException? = null
  repeat(8) {
    try {
      Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
      return
    } catch (error: AtomicMoveNotSupportedException) {
      // 个别文件系统不支持原子改名，退回到普通覆盖
      try {
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return
      } catch (retry: IOException) {
        lastError = retry
      }
    } catch (error: IOException) {
      lastError = error
    }
    if (!temp.exists()) {
      return
    }
    Thread.sleep(4)
  }
  // 始终覆盖不成就直接报错：宁可这一轮不落盘，也不能把磁盘上已有的项目文件删掉
  throw lastError ?: IOException("无法保存 ${target.name}")
}

/**
 * 项目存储：每个项目一个 JSON 文件，放在应用私有目录里。
 * 导入导出走 [BackupCodec]，格式与 Web 端一致，两端可以互相导入。
 */
class ProjectRepository(private val dir: File) {

  constructor(context: Context) : this(File(context.filesDir, "projects"))

  private fun fileOf(id: String) = File(dir, "$id.json")

  private fun ensureDir() {
    if (!dir.exists()) {
      dir.mkdirs()
    }
  }

  /**
   * 进程在生成中途被杀时，磁盘上会留下「生成中」的消息；重新打开时它永远不会再有内容进来，
   * 所以统一按「已停止」处理。
   */
  private fun normalize(project: Project): Project =
    if (project.messages.none { it.status == "streaming" }) {
      project
    } else {
      project.copy(
        messages = project.messages.map { message ->
          if (message.status == "streaming") message.copy(status = "stopped") else message
        },
      )
    }

  /** 项目列表元数据，按更新时间降序 */
  fun loadSummaries(): List<ProjectSummary> =
    loadAll()
      .map { it.toSummary() }
      .sortedByDescending { it.updatedAt }

  fun load(id: String): Project? {
    val file = fileOf(id)
    if (!file.exists()) {
      return null
    }
    return runCatching { AppJson.decodeFromString(Project.serializer(), file.readText(Charsets.UTF_8)) }
      .getOrNull()
      ?.let(::normalize)
  }

  fun loadAll(): List<Project> {
    ensureDir()
    return dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
      ?.mapNotNull { file ->
        runCatching { AppJson.decodeFromString(Project.serializer(), file.readText(Charsets.UTF_8)) }
          .getOrNull()
          ?.let(::normalize)
      }
      ?: emptyList()
  }

  /** 保存项目；同一仓库的写操作串行执行，避免并发保存互相踩踏 */
  @Synchronized
  fun save(project: Project) {
    ensureDir()
    writeAtomically(fileOf(project.id), AppJson.encodeToString(Project.serializer(), project))
  }

  fun saveAll(projects: List<Project>) = projects.forEach(::save)

  /**
   * 改项目名。
   *
   * 项目列表页里项目并没有打开，内存里没有它，改名只能直接读盘改完再写回去。
   * 找不到项目时返回 null；名字为空时保持原样。
   */
  @Synchronized
  fun rename(id: String, title: String): Project? {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) {
      return load(id)
    }
    val current = load(id) ?: return null
    val next = current.copy(title = trimmed)
    save(next)
    return next
  }

  @Synchronized
  fun delete(id: String) {
    fileOf(id).delete()
  }

  /** 复制一份完整项目（新 id、新标题与新时间戳，保留全部正文与结构化数据） */
  @Synchronized
  fun duplicate(id: String, newTitle: String, now: Long): Project? {
    val source = load(id) ?: return null
    val copy = source.copy(
      id = createId(),
      title = newTitle.trim().ifEmpty { source.title },
      createdAt = now,
      updatedAt = now,
    )
    save(copy)
    return copy
  }

  /** 导出全部项目；按创建时间升序，与 Web 端一致 */
  fun exportText(now: Long): String = BackupCodec.serialize(loadAll().sortedBy { it.createdAt }, now)

  fun parseBackup(text: String): List<Project> = BackupCodec.parse(text)
}
