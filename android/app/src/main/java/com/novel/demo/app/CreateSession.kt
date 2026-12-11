package com.novel.demo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.SetupStage

/** 创建页里的一条对话 */
data class CreateMessage(
  val id: String,
  /** "user" | "assistant" */
  val role: String,
  val content: String = "",
  /** 这一轮和用户确认下来、已经落库的条目名 */
  val created: List<String> = emptyList(),
  /** "streaming" | "done" | "stopped" | "error" */
  val status: String = "done",
  val error: String? = null,
)

/**
 * 一次创建对话：和模型讨论要建一个什么样的人物 / 背景 / 环境。
 *
 * 每确定一个条目就立刻落库（并收进素材库），不攒到最后一起建。
 */
class CreateSession(val projectId: String, val kind: LibraryKind) {
  var messages by mutableStateOf<List<CreateMessage>>(emptyList())
  var streaming by mutableStateOf(false)
  var live by mutableStateOf("")
  /** 这次对话里已经建好的条目名 */
  var created by mutableStateOf<List<String>>(emptyList())
}

/**
 * 新项目引导：人物 → 环境 → 世界观 → 插件，四步各自的讨论都留着。
 *
 * 每一步都是一次独立的 [CreateSession]：模型每确认一个条目就当场落库，
 * 回头补前面某一步时不用把后面几步的对话再听一遍。
 */
class GuidedSession(val projectId: String, startStage: String) {

  /** 当前在讨论哪一步：[SetupStage] 里的取值 */
  var stage by mutableStateOf(startStage)

  /** 用户明确表示「这一步不需要」的几步 */
  var declined by mutableStateOf<Set<String>>(emptySet())

  private val sessions = mutableMapOf<String, CreateSession>()

  /** 某一步的讨论；第一次进来时现建 */
  fun sessionOf(stage: String): CreateSession =
    sessions.getOrPut(stage) { CreateSession(projectId, SetupStage.kindOf(stage)) }

  /** 当前这一步的讨论 */
  val current: CreateSession get() = sessionOf(stage)

  val streaming: Boolean get() = current.streaming
}
