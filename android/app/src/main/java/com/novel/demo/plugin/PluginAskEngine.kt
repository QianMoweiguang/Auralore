package com.novel.demo.plugin

import com.novel.demo.data.Character
import com.novel.demo.llm.ChatTurn
import kotlinx.coroutines.CancellationException

/**
 * 插件向模型提问。
 *
 * 脚本在沙箱里拿不到网络，也不能发起任何请求；能问模型的方式是「声明式」的：
 * 插件在文件里写好问题（[PluginAsk]），宿主在跑插件之前替它问，
 * 再把答案放进 input.answers，脚本自己取用、自己决定怎么改状态。
 *
 * 这样插件就有了读情节的渠道：大模型忘了在状态块里更新状态，
 * 插件可以自己问「这段情节里她喝水了吗」，然后自己把数值写下去。
 */
object PluginAskEngine {

  /** 一个插件一轮最多问几次：问多了既慢又烧额度 */
  const val MAX_QUESTIONS_PER_RUN = 4

  /** 交给模型的正文最多这么多字 */
  const val MAX_STORY_CHARS = 4000

  /** 答案最多保留这么多字 */
  const val MAX_ANSWER_CHARS = 600

  /** 一个待问的问题 */
  data class Question(
    val ask: PluginAsk,
    /** 问的是哪个角色；项目级的问题这里为空 */
    val characterId: String = "",
    val characterName: String = "",
    /** 填好角色名之后的问题正文 */
    val prompt: String,
  )

  /**
   * 按插件的声明组装这一轮要问的问题。
   *
   * 没有正文就不问：换日、手动运行的时候没有新情节，问了也是白问。
   */
  fun questionsOf(spec: PluginSpec, bound: List<Character>, storyText: String): List<Question> {
    if (spec.asks.isEmpty()) {
      return emptyList()
    }
    val story = storyText.trim()
    if (story.isEmpty()) {
      return emptyList()
    }
    val out = mutableListOf<Question>()
    spec.asks.forEach { ask ->
      if (out.size >= MAX_QUESTIONS_PER_RUN) {
        return@forEach
      }
      if (ask.scope == PluginAskScopes.PROJECT || bound.isEmpty()) {
        out += Question(ask = ask, prompt = ask.question.replace("{name}", ""))
        return@forEach
      }
      bound.forEach { character ->
        if (out.size >= MAX_QUESTIONS_PER_RUN) {
          return@forEach
        }
        out += Question(
          ask = ask,
          characterId = character.id,
          characterName = character.name,
          prompt = ask.question.replace("{name}", character.name),
        )
      }
    }
    return out
  }

  /**
   * 问模型的对话。
   *
   * 只给正文与问题：项目里的其它内容（人物词条、道具、日期……）一个都不给，
   * 免得模型被别的东西带偏，或者把别人的数据问出来。
   */
  fun turnsOf(question: Question, storyText: String): List<ChatTurn> {
    val body = storyText.trim().takeLast(MAX_STORY_CHARS)
    return listOf(
      ChatTurn(
        "system",
        "你在帮一个小说插件判断情节。只依据给出的正文回答，不要发挥，不要续写正文，用一句话回答。",
      ),
      ChatTurn("user", "【正文】\n$body\n\n【问题】\n${question.prompt}"),
    )
  }

  /**
   * 归一化模型的回答。
   *
   * 声明了 choices 就把回答落到那几个说法里：先找完全相等的，
   * 再找包含的（长的先找，免得「没有」被当成「有」），都不中就原样保留（截断过），
   * 让脚本自己判断。
   */
  fun parseAnswer(ask: PluginAsk, raw: String): String {
    val text = raw.trim().trim('"').trim()
    if (ask.choices.isEmpty()) {
      return text.take(MAX_ANSWER_CHARS)
    }
    val choices = ask.choices.map { it.trim() }.filter { it.isNotEmpty() }
    choices.forEach { choice ->
      if (text == choice) {
        return choice
      }
    }
    // 长的先找：「没有月经」要先于「有」被认出来
    choices.sortedByDescending { it.length }.forEach { choice ->
      if (text.contains(choice)) {
        return choice
      }
    }
    return text.take(MAX_ANSWER_CHARS)
  }
}

/**
 * 跑一轮提问：把答案收齐。
 *
 * 问不到就当没答：模型调用失败、被取消、服务不可用……
 * 这一轮插件照常用正文里的线索推进，不阻断别的插件，也不把整轮作废。
 */
class PluginAskRunner(
  /** 真正去问模型：拿到问题与对话，返回模型的原话；抛异常就是没问到 */
  private val ask: suspend (PluginAskEngine.Question, List<ChatTurn>) -> String,
) {

  suspend fun run(
    spec: PluginSpec,
    bound: List<Character>,
    storyText: String,
  ): List<PluginAnswer> {
    val questions = PluginAskEngine.questionsOf(spec, bound, storyText)
    if (questions.isEmpty()) {
      return emptyList()
    }
    val answers = mutableListOf<PluginAnswer>()
    questions.forEach { question ->
      val raw = try {
        ask(question, PluginAskEngine.turnsOf(question, storyText))
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Throwable) {
        // 问不到就算了：插件照常按线索推进
        ""
      }
      if (raw.isBlank()) {
        return@forEach
      }
      answers += PluginAnswer(
        key = question.ask.key,
        value = PluginAskEngine.parseAnswer(question.ask, raw),
        raw = raw.take(PluginAskEngine.MAX_ANSWER_CHARS),
        characterId = question.characterId,
        characterName = question.characterName,
      )
    }
    return answers
  }
}
