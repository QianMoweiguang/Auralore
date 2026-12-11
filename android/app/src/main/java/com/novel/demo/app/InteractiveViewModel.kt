package com.novel.demo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.novel.demo.data.InteractiveSession
import com.novel.demo.data.InteractiveTurn
import com.novel.demo.data.createId
import com.novel.demo.llm.LlmClient
import com.novel.demo.llm.LlmConfig
import com.novel.demo.llm.StreamOptions
import com.novel.demo.novel.InteractiveMode
import com.novel.demo.novel.InteractiveScene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 互动模式的状态与模型调用。
 *
 * 这个项目没有 DI 框架，界面状态一律用 remember 持有，
 * 所以这里做成普通类而不是 ViewModel：它只管住「正在等模型 / 出错信息 / 流式文本」，
 * 会话本身由宿主拿着，它只负责把新会话交出去。
 *
 * 互动记录不写进主线的 story message：会话挂在 [InteractiveSession.turns] 上，
 * 和正文互不干扰；宿主通过 [onSessionChanged] 把它存回项目的 interactiveSessions。
 */
internal class InteractiveController(
  private val scope: CoroutineScope,
  private val client: LlmClient = LlmClient(),
) {

  /** 正在等模型 */
  var busy by mutableStateOf(false)
    private set

  /** 出错原因；界面上拼在「互动失败：」后面 */
  var error by mutableStateOf<String?>(null)
    private set

  /**
   * 模型这一轮已经吐出来的字。
   *
   * 走 StateFlow 而不是普通状态：流式回调是在 IO 线程上被调用的，
   * 直接写 Compose 状态会有跨线程问题，交给界面 collectAsState 收最稳。
   */
  private val streamed = MutableStateFlow("")

  /** 流式输出中的原文：界面拿它实时显示 */
  val streamingText: StateFlow<String> = streamed.asStateFlow()

  /**
   * 这一轮聊完了：把新的一条交给宿主。
   *
   * 只交这一条，不交整份会话：
   * 生成的过程中用户可能改过时刻或关系，宿主拿着当前那份会话接上这一条就行，
   * 旧快照不会把用户刚改的东西盖回去。
   */
  var onTurn: (InteractiveTurn) -> Unit = {}

  /**
   * 开一场新的互动。
   *
   * 会话本身由宿主创建（[com.novel.demo.novel.InteractiveMode.newSession]）：
   * 宿主手里有项目的活数据，插件跑完的状态才接得上。
   */
  fun start(scene: InteractiveScene): InteractiveSession = InteractiveMode.newSession(scene)

  /** 清掉上一次的错误 */
  fun clearError() {
    error = null
  }

  /**
   * 发出一个动作，等在场角色各自回应。
   *
   * 失败只记错误信息，不抛给界面：互动是玩票，模型挂了不该把整个界面带下去。
   */
  fun send(
    scene: InteractiveScene,
    session: InteractiveSession,
    config: LlmConfig,
    action: String,
  ) {
    val text = action.trim()
    if (text.isEmpty() || busy) return

    busy = true
    error = null
    streamed.value = ""
    scope.launch {
      try {
        val turns = InteractiveMode.buildTurns(scene, session, text)
        val raw = StringBuilder()
        client.stream(
          config = config,
          turns = turns,
          options = StreamOptions(maxTokens = 1024, temperature = 0.8),
          onText = { chunk ->
            raw.append(chunk)
            streamed.value = raw.toString()
          },
          onUsage = {},
        )
        val finished = raw.toString()
        val turn = InteractiveTurn(
          id = createId(),
          action = text,
          reactions = InteractiveMode.parseReplies(finished, session.characterNames),
          raw = finished,
          // 记下这一轮发生在几点：回头看记录能对上时间线
          clockMinutes = session.clockMinutes,
          createdAt = System.currentTimeMillis(),
        )
        onTurn(turn)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (failure: Throwable) {
        error = failure.message?.takeIf { it.isNotBlank() } ?: failure.toString()
      } finally {
        busy = false
        streamed.value = ""
      }
    }
  }
}
