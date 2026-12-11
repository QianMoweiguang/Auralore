package com.novel.demo.plugin

import kotlinx.serialization.Serializable

/**
 * 插件能改动的面板。
 *
 * 面板里的数据原本由大模型直接改写；升级成插件之后，改写这一步可以交给脚本，
 * 脚本必须先声明自己能碰哪些面板，越界的一律被 [PluginGuard] 拦掉。
 */
object PluginPanels {
  const val CHARACTER = "character"
  const val RELATION = "relation"
  const val ENVIRONMENT = "environment"
  const val WORLDVIEW = "worldview"
  const val DIARY = "diary"
  const val BODY = "body"
  const val ITEM = "item"
  const val DATE = "date"

  val ALL = listOf(CHARACTER, RELATION, ENVIRONMENT, WORLDVIEW, DIARY, BODY, ITEM, DATE)
}

/** 插件的来源：内置 / 用户从外部导入 / 由大模型创建或改写 */
object PluginSource {
  const val BUILTIN = "builtin"
  const val IMPORTED = "imported"
  const val AGENT = "agent"
}

/** 一次插件运行的来源：正文轮 / 互动轮。运行日志里据此标出「这一轮是谁触发的」 */
object PluginRunSources {
  const val STORY = "story"
  const val INTERACTIVE = "interactive"
}

/** 插件的绑定方式：它管哪些人 */
object PluginBindingTypes {
  /** 按标签：角色身上带这个标签就算被绑定 */
  const val TAG = "tag"

  /** 按人物：直接写人物名或人物 id */
  const val CHARACTER = "character"

  /** 全部人物 */
  const val ALL = "all"

  val ALL_VALUES = listOf(TAG, CHARACTER, ALL)
}

/**
 * 插件的绑定：它管哪些人。
 *
 * 插件作者在插件文件里声明，宿主照着算：被绑定的角色才会被这个插件改，
 * 没绑定的角色，插件连碰都不许碰。
 */
@Serializable
data class PluginBinding(
  /** [PluginBindingTypes] 里的取值 */
  val type: String = PluginBindingTypes.TAG,
  /** 标签名或人物名；[PluginBindingTypes.ALL] 时不用填 */
  val value: String = "",
)

/**
 * 插件自己声明的面板：显示这个插件在被绑定角色身上留下了什么。
 *
 * 面板本身不另存一份数据，它只是「插件的词条」的一扇窗：
 * 数据还是角色面板里的那些条目，显示哪几项由插件自己挑（[fields]、[items]）。
 */
@Serializable
data class PluginPanel(
  /** 面板的编号，项目内唯一 */
  val id: String,
  /** 面板标题 */
  val title: String = "",
  /** 一句话说明这个面板看什么 */
  val description: String = "",
  /** 显示哪些字段：summary / organs / tags / role；留空表示全都显示 */
  val fields: List<String> = emptyList(),
  /** 只显示这些条目（器官 id 或名字）；留空表示全都显示 */
  val items: List<String> = emptyList(),
)

/** 脚本语言 */
object PluginLanguage {
  const val JS = "js"
  const val LUA = "lua"

  val ALL = listOf(JS, LUA)
}

/** 插件提问的范围 */
object PluginAskScopes {
  /** 每个被绑定的角色问一次 */
  const val BOUND = "bound"

  /** 整个项目问一次（不区分角色） */
  const val PROJECT = "project"

  val ALL = listOf(BOUND, PROJECT)
}

/**
 * 插件向模型提的一个问题。
 *
 * 脚本在沙箱里拿不到网络，所以它不能自己问模型；能问的方式是「声明式」的：
 * 插件在文件里写好问题，宿主在跑插件之前按声明去问模型，
 * 再把答案放进 [PluginSpec.asks] 对应的 input.answers 里，脚本自己取用。
 *
 * 这样插件就有了「读情节」的渠道：不用指望大模型在状态块里记得更新状态，
 * 插件可以自己问模型「这段情节里她喝水了吗」，然后自己把状态写下去。
 */
@Serializable
data class PluginAsk(
  /** 这个问题的名字：脚本按它取答案 */
  val key: String,
  /** 问题正文；{name} 会被换成角色名 */
  val question: String,
  /** 问的范围，[PluginAskScopes] 里的取值 */
  val scope: String = PluginAskScopes.BOUND,
  /** 允许的回答：模型的回答里命中其中一个，就归一化成它 */
  val choices: List<String> = emptyList(),
  /** 这次回答最多要多少 token */
  val maxTokens: Int = 200,
)

/**
 * 插件之间的通信通道。
 *
 * 插件可以往自己声明发布的通道发消息，也可以订阅别的插件的通道：
 * 订阅方在自己的 input.messages 里读到上游这一轮发出的消息。
 */
@Serializable
data class PluginChannels(
  /** 往哪些通道发消息 */
  val publish: List<String> = emptyList(),
  /** 订阅哪些通道 */
  val subscribe: List<String> = emptyList(),
)

/** 插件之间传来的一条消息 */
data class PluginMessage(
  /** 通道名 */
  val channel: String,
  /** 消息正文 */
  val text: String,
  /** 发消息的插件名 */
  val from: String = "",
  /** 发消息的插件 id */
  val pluginId: String = "",
)

/** 模型的回答：插件问了一个问题，模型答了这么一句 */
data class PluginAnswer(
  /** 对应 [PluginAsk.key] */
  val key: String,
  /** 归一化之后的答案；没有 choices 时就是模型原话（截断过） */
  val value: String,
  /** 模型的原话 */
  val raw: String = "",
  /** 问的是哪个角色 */
  val characterId: String = "",
  val characterName: String = "",
)

/**
 * 插件的约束：宿主在脚本返回之后逐条核对，超出的改动一律拒绝。
 *
 * 这些约束由宿主强制执行，不依赖脚本自觉。
 */
@Serializable
data class PluginConstraints(
  /** 一轮里最多允许改动多少条 */
  val maxChangesPerRound: Int = 20,
  /** 是否允许新增条目 */
  val allowCreate: Boolean = true,
  /** 是否允许删除条目 */
  val allowDelete: Boolean = false,
  /** 允许改动的字段名；留空表示该面板的全部可写字段 */
  val editableFields: List<String> = emptyList(),
)

/**
 * 一份待审批的改动。
 *
 * 大模型改写「用户从外部导入的插件」时不会直接生效，而是存成这里的一份待审版本，
 * 用户同意之后才覆盖 [PluginSpec.script]。模型自己新建的插件不需要这一步。
 */
@Serializable
data class PluginRevision(
  val script: String,
  val description: String = "",
  val targets: List<String> = emptyList(),
  val constraints: PluginConstraints = PluginConstraints(),
  /** 改写之后管哪些人 */
  val bindings: List<PluginBinding> = emptyList(),
  /** 改写之后的面板 */
  val panels: List<PluginPanel> = emptyList(),
  /** 改写之后要问模型的问题 */
  val asks: List<PluginAsk> = emptyList(),
  /** 改写之后的通信通道 */
  val channels: PluginChannels = PluginChannels(),
  val proposedBy: String = PluginSource.AGENT,
  /** 给用户看的一句话改动说明 */
  val note: String = "",
  val createdAt: Long = 0,
)

/** 一个插件：脚本 + 它声明能碰的面板 + 约束 + 来源与启用状态 */
@Serializable
data class PluginSpec(
  val id: String,
  val name: String,
  val version: Int = 1,
  val description: String = "",
  /** [PluginLanguage] 里的取值 */
  val language: String = PluginLanguage.JS,
  val script: String = "",
  /** [PluginPanels] 里的取值 */
  val targets: List<String> = emptyList(),
  val constraints: PluginConstraints = PluginConstraints(),
  /** [PluginSource] 里的取值 */
  val source: String = PluginSource.BUILTIN,
  /**
   * 插件自己写的创作提示：启用后会追加到系统提示词里，告诉模型这个插件希望它怎么配合。
   *
   * 插件的脚本只能整理面板数据，没法让模型主动去写某个标签；缓解口渴、进食这类
   * 「剧情里发生了才该记」的事就得靠提示。提示是插件作者写的话，不是宿主的授权，
   * 注入时会标明出处，并且只在用户打开这个插件之后才生效。
   */
  val hints: List<String> = emptyList(),
  /**
   * 插件管哪些人。
   *
   * 声明了绑定，宿主就按它来：没绑定的角色，插件改了也要被驳回。
   * 留空表示不绑定任何人——老插件靠脚本自己挑人时可以用这个。
   */
  val bindings: List<PluginBinding> = emptyList(),
  /** 插件自己声明的面板：显示它对被绑定角色做了什么 */
  val panels: List<PluginPanel> = emptyList(),
  val enabled: Boolean = false,
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
  /** 等用户同意的改动；没有待审改动时为 null */
  val pendingRevision: PluginRevision? = null,
  /**
   * 插件向模型提的问题。
   *
   * 声明了问题，宿主才会在跑插件之前问模型；答案放进 input.answers。
   * 插件自己不声明就一次模型都不会问。
   */
  val asks: List<PluginAsk> = emptyList(),
  /**
   * 允许这个插件调用模型吗？
   *
   * 默认关闭：调用模型要花用户自己的额度，正文也会发给服务商，
   * 所以由用户在插件页上自己打开。插件页会显示「这个插件会调用模型」。
   */
  val askEnabled: Boolean = false,
  /** 插件之间的通信通道 */
  val channels: PluginChannels = PluginChannels(),
)

/** 面板里的一条数据：字段名到值。约定一定有 id 字段，用来和改动前逐条对上 */
typealias PluginEntry = Map<String, Any?>

/** 交给脚本的输入 */
typealias PluginPayload = Map<String, Any?>

/** 一次插件运行的记录，界面上的「运行日志」就列这个 */
@Serializable
data class PluginRun(
  val pluginId: String,
  val pluginName: String = "",
  val panel: String = "",
  val ok: Boolean = true,
  val message: String = "",
  val changed: Int = 0,
  val elapsedMs: Long = 0,
  val at: Long = 0,
  /** 这一轮开始时绑定了哪些角色 */
  val boundCharacters: List<String> = emptyList(),
  /** 这一轮实际改动了哪些角色 */
  val affectedCharacters: List<String> = emptyList(),
  /**
   * 这一轮是谁触发的：[PluginRunSources] 里的取值。
   *
   * 旧记录没有这个字段，反序列化时落到默认值 story——
   * 那些本来就是正文轮触发的，正好对上。
   */
  val source: String = PluginRunSources.STORY,
)
