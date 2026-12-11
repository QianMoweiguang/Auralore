package com.novel.demo.plugin

/**
 * 插件之间的消息总线。
 *
 * 一轮里插件按依赖顺序跑：往某个通道发消息的先跑，订阅这个通道的后跑，
 * 这样订阅方一定能在自己的 input.messages 里读到上游这一轮发出的消息。
 *
 * 两条硬规矩：
 * - 插件只能往**自己声明发布**的通道发消息；没声明的通道，消息一律丢掉；
 * - 插件只能收到**自己声明订阅**的通道的消息。
 *
 * 消息只在这一轮里活着：下一轮开始就是空的。
 */
class PluginBus {

  /** 通道名 -> 这一轮收到的消息 */
  private val channels = LinkedHashMap<String, MutableList<PluginMessage>>()

  /**
   * 收下某个插件发出的消息。
   *
   * @param spec 发消息的插件：只有它声明发布的通道才收
   * @param messages 脚本返回的消息
   * @return 真正被收下的消息条数
   */
  fun publish(spec: PluginSpec, messages: List<PluginMessage>): Int {
    val allowed = spec.channels.publish.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    if (allowed.isEmpty() || messages.isEmpty()) {
      return 0
    }
    var taken = 0
    messages.forEach { message ->
      val channel = message.channel.trim()
      if (channel !in allowed) {
        return@forEach
      }
      channels.getOrPut(channel) { mutableListOf() } += message.copy(
        channel = channel,
        from = spec.name,
        pluginId = spec.id,
      )
      taken++
    }
    return taken
  }

  /** 某个插件这一轮能收到的消息：只给它订阅的通道 */
  fun messagesFor(spec: PluginSpec): List<PluginMessage> {
    val subscribed = spec.channels.subscribe.map { it.trim() }.filter { it.isNotEmpty() }
    if (subscribed.isEmpty()) {
      return emptyList()
    }
    return subscribed.flatMap { channel -> channels[channel].orEmpty() }
  }

  /**
   * 交给脚本的消息快照：通道名 -> 消息数组。
   *
   * 消息是普通的数据（不是宿主对象），脚本拿到的形状和别的字段一样。
   */
  fun snapshotFor(spec: PluginSpec): Map<String, List<Map<String, Any?>>> {
    val out = LinkedHashMap<String, List<Map<String, Any?>>>()
    spec.channels.subscribe.map { it.trim() }.filter { it.isNotEmpty() }.forEach { channel ->
      val list = channels[channel].orEmpty()
      if (list.isEmpty()) {
        return@forEach
      }
      out[channel] = list.map { message ->
        mapOf(
          "channel" to message.channel,
          "text" to message.text,
          "from" to message.from,
          "pluginId" to message.pluginId,
        )
      }
    }
    return out
  }

  /** 这一轮一共收到多少条消息 */
  fun size(): Int = channels.values.sumOf { it.size }

  companion object {

    /**
     * 按通道依赖给插件排序：发布方在前，订阅方在后。
     *
     * 排序是稳定的：没有依赖关系的插件按项目里原来的先后顺序跑。
     * 依赖成环（甲订阅乙的通道、乙又订阅甲的）时不报错，按原顺序跑完。
     */
    fun order(specs: List<PluginSpec>): List<PluginSpec> {
      if (specs.size <= 1) {
        return specs
      }
      val publishes = specs.map { spec ->
        spec.channels.publish.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
      }
      val subscribes = specs.map { spec ->
        spec.channels.subscribe.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
      }
      // 发布方 -> 订阅方
      val edges = Array(specs.size) { mutableListOf<Int>() }
      val indegree = IntArray(specs.size)
      for (sub in specs.indices) {
        if (subscribes[sub].isEmpty()) {
          continue
        }
        for (pub in specs.indices) {
          if (pub == sub || publishes[pub].isEmpty()) {
            continue
          }
          if (publishes[pub].any { it in subscribes[sub] }) {
            edges[pub] += sub
            indegree[sub]++
          }
        }
      }
      val done = BooleanArray(specs.size)
      val out = mutableListOf<PluginSpec>()
      while (out.size < specs.size) {
        // 每次挑原顺序最靠前的那个就绪插件：同样的输入永远得到同样的顺序
        var picked = -1
        for (index in specs.indices) {
          if (!done[index] && indegree[index] == 0) {
            picked = index
            break
          }
        }
        if (picked < 0) {
          // 有环：按原顺序把剩下的补上，别把插件漏掉
          for (index in specs.indices) {
            if (!done[index]) {
              out += specs[index]
              done[index] = true
            }
          }
          break
        }
        done[picked] = true
        out += specs[picked]
        edges[picked].forEach { indegree[it]-- }
      }
      return out
    }
  }
}
