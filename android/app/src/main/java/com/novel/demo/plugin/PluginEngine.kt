package com.novel.demo.plugin

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.compiler.LuaC
import org.luaj.vm2.lib.BaseLib
import org.luaj.vm2.lib.DebugLib
import org.luaj.vm2.lib.PackageLib
import org.luaj.vm2.lib.VarArgFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.Function as JsFunction

/**
 * 插件脚本的沙箱执行器。
 *
 * 脚本可能是用户从外部导入的，也可能由大模型现场写，一律在沙箱里跑：
 * 拿不到文件、网络、进程、Java 类与反射；
 * 超出指令预算或者超时都算失败，失败时把调用方传进来的条目原样还回去，
 * 绝不能把脚本改坏的数据交出去。脚本返回之后还要由 [PluginGuard] 复核一遍约束。
 *
 * 两种脚本语言的约定一样：脚本里定义一个 `transform(input)`，
 * `input` 的形状固定为 `{ panel: String, round: Int, entries: [ {字段名: 值}, ... ] }`，
 * 返回处理后的条目数组。
 *
 * 这个类不依赖任何 Android 类，单元测试可以在纯 JVM 上跑。
 */
object PluginEngine {

  /** 一次运行的结果：失败时 [entries] 是调用方原来给的那一份 */
  data class Outcome(
    val ok: Boolean,
    val entries: List<PluginEntry>,
    val message: String = "",
    val elapsedMs: Long = 0,
    /** 插件发给别的插件的消息 */
    val messages: List<PluginMessage> = emptyList(),
  )

  /** 每执行这么多条指令检查一次预算 */
  private const val INSTRUCTION_STEP = 1_000

  /** JS 侧要删掉的全局：Java 类与包、文件、进程、反射 */
  private val BLOCKED_JS_GLOBALS = listOf(
    "Packages", "java", "javax", "org", "com", "edu", "net", "android",
    "JavaAdapter", "JavaImporter", "getClass", "importClass", "importPackage",
    "defineClass", "load", "loadWithNewGlobal", "readline", "quit", "print",
  )

  /** Lua 侧要置空的全局：文件、系统、Java 桥、模块加载 */
  private val BLOCKED_LUA_GLOBALS = listOf(
    "io", "os", "luajava", "package", "require", "module",
    "print", "load", "loadfile", "loadstring", "dofile",
  )

  /**
   * 指令预算用完时抛出。
   *
   * 必须是 Error 而不是异常：Rhino 只有在指令计数回调里抛 Error 才会无条件终止脚本，
   * 脚本自己的 try/catch 接不住它。
   */
  private class BudgetExceeded : Error("脚本超出指令预算")

  /**
   * 跑过时限时抛出。
   *
   * 工作线程的超时只保证调用方及时拿到结果，卡住的脚本还得自己收尾；
   * 这个检查让脚本在下一个指令检查点就停下，不至于一直烧 CPU。
   */
  private class ScriptTimeout : Error("脚本运行超时")

  /** 脚本本身的问题（没定义 transform、返回的不是数组等），失败原因直接写给用户看 */
  private class ScriptFailure(message: String) : RuntimeException(message)

  /** 脚本跑完的结果：改动后的条目，加上它发给别的插件的消息 */
  private data class ScriptResult(
    val entries: List<PluginEntry>,
    val messages: List<PluginMessage>,
  )

  /** 一条消息最多这么多字：消息是给别的插件看的，不是日志 */
  private const val MAX_MESSAGE_CHARS = 2000

  /** 执行脚本的工作线程：守护线程，脚本卡死也不会拖住进程 */
  private val workers: ExecutorService by lazy {
    Executors.newCachedThreadPool { runnable ->
      Thread(runnable, "plugin-sandbox").apply { isDaemon = true }
    }
  }

  /**
   * 在沙箱里跑一遍脚本。
   *
   * @param spec 插件：取其中的脚本与语言
   * @param panel 当前改动的面板名，会作为 input.panel 交给脚本
   * @param entries 改动前的条目，原样交给脚本
   * @param round 当前轮次，作为 input.round 交给脚本
   * @param instructionBudget 一轮最多允许执行多少条指令
   * @param timeoutMs 一轮最多允许跑多久
   * @param context 额外的只读上下文（当前日期、日历形状、其它面板的快照），原样并进 input
   */
  fun run(
    spec: PluginSpec,
    panel: String,
    entries: List<PluginEntry>,
    round: Int = 0,
    // 指令预算是 Rhino 执行的字节数，不是脚本自己数的语句：
    // 宿主把面板快照转成脚本对象也要算进去（几十条日期、二十几个人物就是上百上千次调用），
    // 200k 不够用。真正的看门狗是下面的超时：一百万条指令也就零点几秒。
    instructionBudget: Int = 1_000_000,
    timeoutMs: Long = 1_500,
    context: PluginPayload = emptyMap(),
  ): Outcome {
    val started = System.currentTimeMillis()
    val language = spec.language
    if (language != PluginLanguage.JS && language != PluginLanguage.LUA) {
      return Outcome(
        ok = false,
        entries = entries,
        message = "不支持的脚本语言「$language」，目前只支持 js 与 lua",
        elapsedMs = System.currentTimeMillis() - started,
      )
    }
    if (spec.script.isBlank()) {
      return Outcome(
        ok = false,
        entries = entries,
        message = "插件「${spec.name}」的脚本是空的",
        elapsedMs = System.currentTimeMillis() - started,
      )
    }
    val payload: PluginPayload = buildMap {
      put("panel", panel)
      put("round", round)
      put("entries", entries)
      // 宿主给的只读上下文：当前日期、日历形状、其它面板的快照
      context.forEach { (key, value) -> put(key, value) }
    }
    // 脚本自己也要看住时限：工作线程超时只保证调用方能及时拿到结果，
    // 卡住的脚本还得靠这个截止时间在下一个检查点收尾
    val deadline = started + timeoutMs
    val task = Callable {
      if (language == PluginLanguage.JS) {
        runJs(spec, payload, instructionBudget, deadline)
      } else {
        runLua(spec, payload, instructionBudget, deadline)
      }
    }
    var future: Future<ScriptResult>? = null
    return try {
      future = workers.submit(task)
      val produced = future.get(timeoutMs, TimeUnit.MILLISECONDS)
      Outcome(
        ok = true,
        entries = produced.entries,
        messages = produced.messages,
        elapsedMs = System.currentTimeMillis() - started,
      )
    } catch (timeout: TimeoutException) {
      future?.cancel(true)
      Outcome(
        ok = false,
        entries = entries,
        message = "脚本运行超时",
        elapsedMs = System.currentTimeMillis() - started,
      )
    } catch (failure: ExecutionException) {
      Outcome(
        ok = false,
        entries = entries,
        message = describe(failure.cause),
        elapsedMs = System.currentTimeMillis() - started,
      )
    } catch (interrupted: InterruptedException) {
      future?.cancel(true)
      Thread.currentThread().interrupt()
      Outcome(
        ok = false,
        entries = entries,
        message = "脚本运行被中断",
        elapsedMs = System.currentTimeMillis() - started,
      )
    }
  }

  /** 把异常翻译成人能看懂的一句话 */
  private fun describe(cause: Throwable?): String = when {
    cause == null -> "脚本执行失败"
    cause is BudgetExceeded -> "脚本超出指令预算"
    cause is ScriptTimeout -> "脚本运行超时"
    cause is ScriptFailure -> cause.message ?: "脚本执行失败"
    cause is EvaluatorException -> "脚本语法错误：${cause.message}"
    cause is RhinoException -> "脚本报错：${cause.message}"
    cause is LuaError -> "脚本报错：${cause.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()}"
    else -> {
      val text = cause.message?.trim().orEmpty()
      if (text.isEmpty()) "脚本执行出错：${cause.javaClass.simpleName}" else "脚本执行出错：$text"
    }
  }

  // ---------------- JavaScript ----------------

  /**
   * JS 的上下文工厂。
   *
   * optimizationLevel 设成 -1：走解释器，不生成字节码，安卓上没有 ClassLoader.defineClass 也能跑。
   * 同时打开指令计数，超出预算就抛 Error 终止脚本。
   */
  private class JsFactory(private val budget: Int, private val deadline: Long) : ContextFactory() {
    private var used = 0L

    public override fun makeContext(): Context {
      val cx = super.makeContext()
      cx.optimizationLevel = -1
      cx.instructionObserverThreshold = INSTRUCTION_STEP
      return cx
    }

    public override fun observeInstructionCount(cx: Context, instructionCount: Int) {
      used += instructionCount.toLong()
      if (used > budget) throw BudgetExceeded()
      if (System.currentTimeMillis() > deadline) throw ScriptTimeout()
    }
  }

  private fun runJs(
    spec: PluginSpec,
    payload: PluginPayload,
    instructionBudget: Int,
    deadline: Long,
  ): ScriptResult {
    val cx = JsFactory(instructionBudget, deadline).enterContext()
    try {
      // 任何 Java 类都看不见，脚本即使找到别的路子也拿不到类
      cx.setClassShutter(ClassShutter { false })
      val scope: ScriptableObject = cx.initStandardObjects()
      BLOCKED_JS_GLOBALS.forEach { scope.delete(it) }
      val input = toJs(payload, cx, scope)
      cx.evaluateString(scope, spec.script, "plugin", 1, null)
      val transform = scope.get("transform", scope)
      if (transform !is JsFunction) {
        throw ScriptFailure("脚本没有定义 transform(input) 函数")
      }
      val produced = transform.call(cx, scope, scope, arrayOf<Any?>(input))
      return toResult(fromJs(produced))
    } finally {
      Context.exit()
    }
  }

  /** Kotlin 的值转成脚本能操作的普通对象：Map 变对象，List 变数组，不碰 Java 类型 */
  private fun toJs(value: Any?, cx: Context, scope: Scriptable): Any? = when (value) {
    null -> null
    is Map<*, *> -> {
      val obj = cx.newObject(scope)
      value.forEach { (key, item) ->
        ScriptableObject.putProperty(obj, key.toString(), toJs(item, cx, scope))
      }
      obj
    }
    is List<*> -> {
      val array = cx.newArray(scope, value.size)
      value.forEachIndexed { index, item ->
        ScriptableObject.putProperty(array, index, toJs(item, cx, scope))
      }
      array
    }
    is Boolean -> value
    is Int -> value
    is Long -> value
    is Double -> value
    is Float -> value.toDouble()
    is Number -> value.toDouble()
    else -> value.toString()
  }

  /**
   * 脚本返回的值转回 Kotlin。
   *
   * Rhino 的字符串拼接结果是 ConsString，它只实现了 CharSequence，equals 按对象比较，
   * 所以这里必须转成真正的 String，否则后面按字段比对会全部对不上。
   */
  private fun fromJs(value: Any?): Any? = when {
    value == null -> null
    Undefined.isUndefined(value) -> null
    value is CharSequence -> value.toString()
    value is NativeArray -> {
      val array = value
      val length = array.length.toInt()
      (0 until length).map { fromJs(array.get(it, array)) }
    }
    value is Scriptable -> {
      val obj = value
      val map = LinkedHashMap<String, Any?>()
      obj.ids.forEach { id ->
        if (id is String) map[id] = fromJs(obj.get(id, obj))
      }
      map
    }
    else -> value
  }

  // ---------------- Lua ----------------

  /** Lua 的指令预算钩子：每 INSTRUCTION_STEP 条指令检查一次，超了就抛错终止脚本 */
  private class LuaBudget(private val budget: Int, private val deadline: Long) {
    private var used = 0L

    val hook: VarArgFunction = object : VarArgFunction() {
      override fun invoke(args: Varargs): Varargs {
        used += INSTRUCTION_STEP.toLong()
        if (used > budget) throw BudgetExceeded()
        if (System.currentTimeMillis() > deadline) throw ScriptTimeout()
        return LuaValue.NONE
      }
    }
  }

  private fun runLua(
    spec: PluginSpec,
    payload: PluginPayload,
    instructionBudget: Int,
    deadline: Long,
  ): ScriptResult {
    val globals = Globals()
    globals.load(BaseLib())
    // DebugLib 安装时要往 package.loaded 里塞自己，所以先装 PackageLib，装完马上置空
    globals.load(PackageLib())
    LuaC.install(globals)
    globals.load(DebugLib())
    BLOCKED_LUA_GLOBALS.forEach { globals.set(it, LuaValue.NIL) }

    val budget = LuaBudget(instructionBudget, deadline)
    globals.get("debug").get("sethook")
      .call(budget.hook, LuaValue.valueOf(""), LuaValue.valueOf(INSTRUCTION_STEP))

    globals.load(spec.script, "plugin").call()
    val transform = globals.get("transform")
    if (!transform.isfunction()) {
      throw ScriptFailure("脚本没有定义 transform(input) 函数")
    }
    return toResult(fromLua(transform.call(toLua(payload))))
  }

  /** Kotlin 的值转成 Lua 表：Map 变表，List 变成从 1 开始的下标 */
  private fun toLua(value: Any?): LuaValue = when (value) {
    null -> LuaValue.NIL
    is Map<*, *> -> {
      val table = LuaTable()
      value.forEach { (key, item) -> table.set(key.toString(), toLua(item)) }
      table
    }
    is List<*> -> {
      val table = LuaTable()
      value.forEachIndexed { index, item -> table.set(index + 1, toLua(item)) }
      table
    }
    is Boolean -> LuaValue.valueOf(value)
    is Int -> LuaValue.valueOf(value)
    is Long -> LuaValue.valueOf(value.toDouble())
    is Double -> LuaValue.valueOf(value)
    is Float -> LuaValue.valueOf(value.toDouble())
    is Number -> LuaValue.valueOf(value.toDouble())
    else -> LuaValue.valueOf(value.toString())
  }

  /**
   * Lua 的值转回 Kotlin。
   *
   * 下标是 1..n 的表当数组用，其余当对象用；Lua 的 nil 存不进表，
   * 所以「字段是 nil」和「没有这个字段」在 Lua 侧分不出来，这里统一按空值处理。
   */
  private fun fromLua(value: LuaValue): Any? = when {
    value.isnil() -> null
    value.isboolean() -> value.toboolean()
    value.isint() -> value.toint()
    value.isnumber() -> value.todouble()
    value.isstring() -> value.tojstring()
    value.istable() -> {
      val table = value.checktable()
      val keys = table.keys()
      val length = table.length()
      val isList = keys.all { it.isint() && it.toint() in 1..length }
      if (isList) {
        (1..length).map { fromLua(table.get(it)) }
      } else {
        val map = LinkedHashMap<String, Any?>()
        keys.filter { it.isstring() }.forEach { key ->
          map[key.tojstring()] = fromLua(table.get(key))
        }
        map
      }
    }
    else -> null
  }

  // ---------------- 公共 ----------------

  /**
   * 脚本的返回值。
   *
   * 两种写法都认：
   * - 老写法：直接返回条目数组；
   * - 新写法：返回 `{ "entries": [ ... ], "messages": [ { "channel": "...", "text": "..." } ] }`。
   *
   * 消息是插件之间通信用的，条目是面板数据——宿主只对条目做约束核对。
   */
  private fun toResult(value: Any?): ScriptResult {
    if (value is List<*>) {
      return ScriptResult(entries = toEntries(value), messages = emptyList())
    }
    val map = value as? Map<*, *> ?: throw ScriptFailure("脚本的 transform 必须返回条目数组")
    val rawEntries = map["entries"]
    if (rawEntries !is List<*>) {
      throw ScriptFailure("脚本的 transform 必须返回条目数组")
    }
    return ScriptResult(entries = toEntries(rawEntries), messages = toMessages(map["messages"]))
  }

  /** 脚本发的消息：通道名与正文都要有，别的字段一律不要 */
  private fun toMessages(value: Any?): List<PluginMessage> {
    val raw = value as? List<*> ?: return emptyList()
    return raw.mapNotNull { item ->
      val map = item as? Map<*, *> ?: return@mapNotNull null
      val channel = map["channel"]?.toString()?.trim().orEmpty()
      if (channel.isEmpty()) {
        return@mapNotNull null
      }
      val text = map["text"]?.toString()?.trim().orEmpty()
      if (text.isEmpty()) {
        return@mapNotNull null
      }
      PluginMessage(channel = channel, text = text.take(MAX_MESSAGE_CHARS))
    }
  }

  /** 脚本必须返回条目数组；返回别的东西就当失败 */
  private fun toEntries(value: List<*>): List<PluginEntry> {
    return value.mapNotNull { item ->
      val raw = item as? Map<*, *> ?: return@mapNotNull null
      val entry = LinkedHashMap<String, Any?>()
      raw.forEach { (key, cell) -> entry[key.toString()] = cell }
      entry
    }
  }
}
