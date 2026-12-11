package com.novel.demo.plugin

/**
 * 宿主侧的约束核对：脚本跑完之后，逐条检查它到底改了什么。
 *
 * 这里不依赖脚本自觉——插件自己声明了能碰哪些面板、能改哪些字段，
 * 越界的一律还原或者拒绝。[PluginEngine] 负责把脚本关在沙箱里，
 * 这里负责保证沙箱里出来的结果也不会超出插件的授权。
 */
object PluginGuard {

  /**
   * 核对结果。
   *
   * @param entries 核对之后真正生效的条目
   * @param accepted 生效的改动条目数：新增、删除、被修改各算一条
   * @param rejected 被拒绝的改动条目数：同一条目里多个越界字段算一条
   * @param reasons 每一条拒绝的理由，写给人看
   */
  data class Verdict(
    val entries: List<PluginEntry>,
    val accepted: Int,
    val rejected: Int,
    val reasons: List<String>,
  )

  /** 条目里代表身份的字段，永远不许改 */
  private const val ID_FIELD = "id"

  /**
   * 核对脚本对某个面板的改动。
   *
   * @param spec 插件：面板范围与约束都从它那里来
   * @param panel 被改动的面板
   * @param before 改动前的条目
   * @param after 脚本返回的条目
   * @param scope 插件声明的绑定范围：不在范围内的角色不许改（null 表示不限制）
   */
  fun enforce(
    spec: PluginSpec,
    panel: String,
    before: List<PluginEntry>,
    after: List<PluginEntry>,
    scope: BindingScope? = null,
  ): Verdict {
    if (panel !in spec.targets) {
      return Verdict(
        entries = before,
        accepted = 0,
        rejected = changedCount(before, after),
        reasons = listOf("插件「${spec.name}」没有声明可以改动面板「$panel」，这一批改动全部被拒绝"),
      )
    }

    val constraints = spec.constraints
    // editableFields 为空表示这个面板的可写字段都可以改
    val editable = constraints.editableFields.filter { it.isNotBlank() }.toSet()
    val limit = constraints.maxChangesPerRound.coerceAtLeast(0)

    val beforeById = LinkedHashMap<String, PluginEntry>()
    before.forEach { entry ->
      val id = idOf(entry)
      if (id.isNotEmpty() && !beforeById.containsKey(id)) beforeById[id] = entry
    }

    // 同 id 只认第一条，其余算重复；另外把没有 id 的挑出来，它们没法当作新增条目
    val afterById = LinkedHashMap<String, PluginEntry>()
    val afterExtra = mutableListOf<PluginEntry>()
    after.forEach { entry ->
      val id = idOf(entry)
      when {
        id.isEmpty() -> afterExtra += entry
        afterById.containsKey(id) -> afterExtra += entry
        else -> afterById[id] = entry
      }
    }

    val result = mutableListOf<PluginEntry>()
    val reasons = mutableListOf<String>()
    var accepted = 0
    var rejected = 0
    var remaining = limit

    // 先处理改动前就有的条目：删除与修改都按 before 的顺序来，超预算时从后往前被拒
    before.forEach { original ->
      val id = idOf(original)
      val changed = if (id.isEmpty()) null else afterById[id]
      if (changed == null) {
        when {
          id.isEmpty() -> {
            // 没有 id 的条目没法配对，原样留着
            result += original
          }
          // 声明了绑定的插件只能动被绑定的角色：动不了的人不许删
          panel == PluginPanels.CHARACTER && scope != null && !scope.contains(id) -> {
            reasons += "插件「${spec.name}」没有绑定角色「${scope.label(id)}」，这一条改动被拒绝"
            rejected++
            result += original
          }
          !constraints.allowDelete -> {
            reasons += "插件「${spec.name}」不允许删除条目「$id」"
            rejected++
            result += original
          }
          remaining <= 0 -> {
            reasons += overBudget(spec, limit)
            rejected++
            result += original
          }
          else -> {
            remaining--
            accepted++
            // 真的删掉：不放进结果
          }
        }
        return@forEach
      }
      val mark = reasons.size
      val merged = merge(spec, original, changed, editable, reasons)
      val violated = reasons.size > mark
      if (merged == original) {
        // 改动全被挡下来了：条目保持原样，但越界的理由已经记下来了
        result += original
        if (violated) rejected++
        return@forEach
      }
      // 声明了绑定的插件只能动被绑定的角色。
      // 只在脚本真的改了这个人时才拦：没碰过的人不该算成越界。
      if (id.isNotEmpty() && panel == PluginPanels.CHARACTER && scope != null && !scope.contains(id)) {
        reasons += "插件「${spec.name}」没有绑定角色「${scope.label(id)}」，这一条改动被拒绝"
        rejected++
        result += original
        return@forEach
      }
      if (panel == PluginPanels.DATE && !dateEntryIsConsistent(merged)) {
        reasons += "插件「${spec.name}」把日期条目「$id」改得和它自己的 id 对不上了，已还原"
        rejected++
        result += original
        return@forEach
      }
      if (remaining <= 0) {
        reasons += overBudget(spec, limit)
        rejected++
        result += original
        return@forEach
      }
      remaining--
      accepted++
      if (violated) rejected++
      result += merged
    }

    // 再处理新增的条目
    val knownFields = PanelBridge.fieldsOf(panel)
    afterById.forEach { (id, entry) ->
      if (beforeById.containsKey(id)) return@forEach
      when {
        panel == PluginPanels.CHARACTER && scope != null && !scope.contains(id) -> {
          reasons += "插件「${spec.name}」没有绑定角色「${scope.label(id)}」，不能新增这个人"
          rejected++
        }
        !constraints.allowCreate -> {
          reasons += "插件「${spec.name}」不允许新增条目「$id」"
          rejected++
        }
        remaining <= 0 -> {
          reasons += overBudget(spec, limit)
          rejected++
        }
        else -> {
          // 新增条目只能带这个面板本来就有的字段，别的一律丢掉
          val cleaned = if (knownFields.isEmpty()) entry else entry.filterKeys { it in knownFields }
          var rejectedHere = false
          if (cleaned.size != entry.size) {
            reasons += "插件「${spec.name}」新增的条目「$id」带了该面板没有的字段，已丢弃"
            rejectedHere = true
          }
          if (panel == PluginPanels.DATE && !dateEntryIsConsistent(cleaned)) {
            reasons += "插件「${spec.name}」新增的日期条目「$id」和它自己的年月日对不上，已拒绝"
            rejected++
          } else {
            remaining--
            accepted++
            if (rejectedHere) rejected++
            result += cleaned
          }
        }
      }
    }

    // 重复 id 与没有 id 的条目一律不采纳
    afterExtra.forEach { entry ->
      val id = idOf(entry)
      if (id.isEmpty()) {
        reasons += "插件「${spec.name}」新增的条目必须带非空的 id"
      } else {
        reasons += "插件「${spec.name}」返回了重复的条目 id「$id」"
      }
      rejected++
    }

    return Verdict(
      entries = result,
      accepted = accepted,
      rejected = rejected,
      reasons = reasons,
    )
  }

  /**
   * 合并改动前后的同一条目。
   *
   * 只有可写字段上的改动会被采纳，其余一律保留改动前的值；
   * id 永远保持改动前的样子，宿主不替脚本改身份。
   */
  private fun merge(
    spec: PluginSpec,
    original: PluginEntry,
    changed: PluginEntry,
    editable: Set<String>,
    reasons: MutableList<String>,
  ): PluginEntry {
    val merged = LinkedHashMap(original)
    val keys = LinkedHashSet<String>()
    keys += original.keys
    keys += changed.keys
    keys.forEach { key ->
      if (key == ID_FIELD) return@forEach
      val before = valueAt(original, key)
      val after = valueAt(changed, key)
      if (sameValue(before, after)) return@forEach
      val writable = editable.isEmpty() || editable.contains(key)
      if (writable) {
        merged[key] = after
      } else {
        reasons += "插件「${spec.name}」不允许改动字段「$key」"
      }
    }
    return merged
  }

  /** 改动条数超上限时的说法 */
  private fun overBudget(spec: PluginSpec, limit: Int): String =
    "插件「${spec.name}」这一轮最多允许改动 $limit 条，超出的改动被拒绝"

  /** 条目的 id */
  private fun idOf(entry: PluginEntry): String = entry[ID_FIELD]?.toString()?.trim().orEmpty()

  /**
   * 日期条目的 id 就是「日历id|年-月-日」，必须和它自己的字段对得上。
   *
   * 对不上的话日历会画出错误的格子，跳过日期、当前日期这些判断也会跟着乱，
   * 所以这种条目一律不采纳。
   */
  private fun dateEntryIsConsistent(entry: PluginEntry): Boolean {
    val id = idOf(entry)
    if (id.isEmpty()) {
      return false
    }
    val calendarId = entry["calendarId"]?.toString().orEmpty()
    val year = (entry["year"] as? Number)?.toInt() ?: return false
    val month = (entry["month"] as? Number)?.toInt() ?: return false
    val day = (entry["day"] as? Number)?.toInt() ?: return false
    return id == "$calendarId|$year-$month-$day"
  }

  /** 取字段值；字段不存在与字段是空值都当成空 */
  private fun valueAt(entry: Map<*, *>, key: String): Any? =
    entry.entries.firstOrNull { it.key.toString() == key }?.value

  /**
   * 两个字段值是否一样。
   *
   * 字段不存在与字段是空值视为一样（Lua 侧分不出这两种）；
   * 数字按数值比，脚本算出 3.0 不算改了 3。
   */
  private fun sameValue(left: Any?, right: Any?): Boolean {
    if (left == null || right == null) return left == null && right == null
    if (left is Number && right is Number) return left.toDouble() == right.toDouble()
    if (left is Map<*, *> && right is Map<*, *>) {
      val leftKeys = left.keys.map { it.toString() }.toSet()
      val rightKeys = right.keys.map { it.toString() }.toSet()
      if (leftKeys != rightKeys) return false
      return leftKeys.all { key -> sameValue(valueAt(left, key), valueAt(right, key)) }
    }
    if (left is List<*> && right is List<*>) {
      if (left.size != right.size) return false
      return left.indices.all { index -> sameValue(left[index], right[index]) }
    }
    if (left is CharSequence && right is CharSequence) return left.toString() == right.toString()
    return left == right
  }

  /** 改动前后的条目差了多少条：新增 + 删除 + 内容有差异的都算 */
  private fun changedCount(before: List<PluginEntry>, after: List<PluginEntry>): Int {
    val beforeIds = before.map { idOf(it) }.toSet()
    val afterIds = after.map { idOf(it) }.toSet()
    var count = afterIds.count { it !in beforeIds }
    count += beforeIds.count { it !in afterIds }
    val beforeById = before.associateBy { idOf(it) }
    after.forEach { entry ->
      val id = idOf(entry)
      val original = beforeById[id] ?: return@forEach
      if (!sameEntry(original, entry)) count++
    }
    return count
  }

  /** 两条内容是否一样 */
  private fun sameEntry(left: PluginEntry, right: PluginEntry): Boolean {
    val leftKeys = left.keys.map { it.toString() }.toSet()
    val rightKeys = right.keys.map { it.toString() }.toSet()
    if (leftKeys != rightKeys) return false
    return leftKeys.all { key -> sameValue(valueAt(left, key), valueAt(right, key)) }
  }
}
