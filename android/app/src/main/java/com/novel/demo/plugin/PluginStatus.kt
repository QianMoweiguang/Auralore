package com.novel.demo.plugin

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 插件写在角色身上的状态：拆开来看。
 *
 * 插件自己写的状态是固定格式的文本：
 * - 消化系统：「62/100｜明显口渴｜日 cal|2026-1-5」
 * - 生理期：「周期第12天｜阶段：卵泡期｜激素：正常｜分泌物：29/100 透明稀薄｜上次月经：cal|2026-1-5」
 *
 * 面板上要把数值画成一条条读得懂的东西，所以先把它拆开：
 * 数值画成进度条，纯文字当描述，「阶段：卵泡期」这种当键值对一行行摆出来，
 * 「分泌物：29/100 透明稀薄」这种带数的键值对也画成一条小进度条。
 *
 * @param value 数值；状态里没有「数字/数字」这种写法时为 null
 * @param max 数值上限
 * @param text 纯文字描述
 * @param pairs 「阶段：卵泡期」这样的键值对
 * @param gauges 带数值的键值对：分泌物量这种，画成小进度条
 */
data class PluginStatus(
  val value: Int? = null,
  val max: Int = 100,
  val text: String = "",
  val pairs: List<Pair<String, String>> = emptyList(),
  val gauges: List<PluginGauge> = emptyList(),
  /** 成分：插件把一项总量拆成几份时写的 */
  val components: List<PluginComponent> = emptyList(),
) {
  /** 有没有能画成进度条的数值 */
  val hasValue: Boolean get() = value != null

  /** 数值占上限的比例，0f–1f */
  val fraction: Float
    get() = value?.let { (it.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f) } ?: 0f
}

/**
 * 插件把一项总量拆成几份时写的那些份。
 *
 * 键写成「组名.条目名」，例如 `占总分泌物.黏液：45/59`：
 * 组名是面板上那一组的小标题，条目名是这一行的名字，
 * 数值按「多少占多少」写（45 占 59），宿主直接画成条并标出百分比。
 */
data class PluginComponent(
  val group: String,
  val name: String,
  val value: Int,
  val max: Int,
  /** 数值后面的说明 */
  val text: String = "",
  /** 占分母的百分比；同组里的加起来正好 100% */
  val percent: Int = percentOf(value, max),
) {
  /** 占分母的比例，0f–1f */
  val fraction: Float
    get() = if (max <= 0) 0f else (value.toFloat() / max).coerceIn(0f, 1f)
}

/** 一个数占另一个数的百分比 */
private fun percentOf(value: Int, max: Int): Int =
  if (max <= 0) 0 else ((value.toFloat() / max) * 100f).roundToInt()

/**
 * 同组里的百分比加起来正好 100%。
 *
 * 各自四舍五入会差一点（60/89、12/89、7/89、10/89 会算成 99%），
 * 所以先各自取整，剩下的按小数部分从大到小补齐。
 * 这一组本来就加不到一（比如插件只写了一半成分）时就不硬凑。
 */
private fun balancedPercents(items: List<PluginComponent>): List<PluginComponent> {
  if (items.size < 2) return items
  val fractions = items.map { it.fraction }
  if (kotlin.math.abs(fractions.sum() - 1f) > 0.02f) return items
  val floors = fractions.map { floor(it * 100f).toInt() }
  var left = 100 - floors.sum()
  if (left <= 0) return items
  val order = fractions.indices.sortedByDescending { fractions[it] * 100f - floors[it] }
  val extra = HashMap<Int, Int>()
  var cursor = 0
  while (left > 0 && order.isNotEmpty()) {
    val at = order[cursor % order.size]
    extra[at] = (extra[at] ?: 0) + 1
    left--
    cursor++
  }
  return items.mapIndexed { index, item -> item.copy(percent = floors[index] + (extra[index] ?: 0)) }
}

/**
 * 键值对里带数值的那些：「分泌物：29/100 透明稀薄」。
 *
 * 数值照旧能画进度条，后面跟着的文字是这一条的说明。
 */
data class PluginGauge(
  val key: String,
  val value: Int,
  val max: Int,
  /** 数值后面的说明（「透明稀薄」）；没有就空着 */
  val text: String = "",
) {
  /** 数值占上限的比例，0f–1f */
  val fraction: Float
    get() = (value.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * 拆插件写的状态文本。
 *
 * 只认全角竖线「｜」做分隔：日期键里还有半角竖线，拆了就把日期打散了。
 * 记日期的片段（「日 cal|2026-1-5」）不显示——那是插件自己的账，不是给人看的内容。
 */
fun parsePluginStatus(status: String): PluginStatus {
  val raw = status.trim()
  if (raw.isEmpty()) return PluginStatus()
  val segments = raw.split('｜').map { it.trim() }.filter { it.isNotEmpty() }
  if (segments.isEmpty()) return PluginStatus()

  var value: Int? = null
  var max = 100
  var text = ""
  val pairs = mutableListOf<Pair<String, String>>()
  val gauges = mutableListOf<PluginGauge>()
  val components = mutableListOf<PluginComponent>()

  segments.forEachIndexed { index, segment ->
    if (index == 0) {
      val gauge = parseGauge(segment)
      if (gauge != null) {
        value = gauge.value
        max = gauge.max
        if (gauge.text.isNotEmpty()) text = gauge.text
        return@forEachIndexed
      }
    }
    if (looksLikeDate(segment)) return@forEachIndexed
    val colon = segment.indexOf('：')
    if (colon > 0) {
      val key = segment.substring(0, colon).trim()
      val valueText = segment.substring(colon + 1).trim()
      if (key.isNotEmpty() && valueText.isNotEmpty() && !looksLikeDate(valueText)) {
        // 「分泌物：29/100 透明稀薄」这种带数的，画成小进度条
        val gauge = parseGauge(valueText)
        if (gauge == null) {
          pairs += key to valueText
        } else {
          val dot = key.indexOf('.')
          if (dot > 0 && dot < key.length - 1) {
            // 「占总分泌物.黏液：45/59」这种带组的，单独归成一组
            components += PluginComponent(
              group = key.substring(0, dot).trim(),
              name = key.substring(dot + 1).trim(),
              value = gauge.value,
              max = gauge.max,
              text = gauge.text,
            )
          } else {
            gauges += PluginGauge(key = key, value = gauge.value, max = gauge.max, text = gauge.text)
          }
        }
      }
    } else if (text.isEmpty()) {
      text = segment
    } else {
      text = "$text · $segment"
    }
  }

  return PluginStatus(
    value = value,
    max = max,
    text = text,
    pairs = pairs,
    gauges = gauges,
    // 同一组的成分百分比配平：加起来正好 100%
    components = balancedPercents(components),
  )
}

/**
 * 拆「29/100 透明稀薄」这种写法：数值、上限、后面的说明。
 *
 * 上限是插件自己写的，写成 0 或负数就当没有上限；
 * 不认得这种写法时返回 null，交给别的分支处理。
 */
private fun parseGauge(text: String): PluginGauge? {
  val raw = text.trim()
  if (raw.isEmpty()) return null
  val slash = raw.indexOf('/')
  if (slash <= 0) return null
  val number = raw.substring(0, slash).trim().toIntOrNull() ?: return null
  val rest = raw.substring(slash + 1).trim()
  val space = rest.indexOf(' ')
  val limitText = if (space >= 0) rest.substring(0, space).trim() else rest
  val limit = limitText.toIntOrNull()
  // 上限是插件自己写的：
  // - 没写上限：按默认刻度 100 算；
  // - 写成负数：写坏了，按默认刻度算；
  // - 写成 0：就是 0（没有量可占），不替它编一个分母。
  val safeLimit = when {
    limit == null -> 100
    limit < 0 -> 100
    else -> limit
  }
  val note = if (space >= 0) rest.substring(space + 1).trim() else ""
  val safeValue = if (safeLimit <= 0) 0 else number.coerceIn(0, safeLimit)
  return PluginGauge(key = "", value = safeValue, max = safeLimit, text = note)
}

/** 这段是不是记日期的（「日 cal|2026-1-5」「2026-1-5」） */
private fun looksLikeDate(segment: String): Boolean {
  if (segment.startsWith("日 ")) return true
  if (segment.contains('|')) return true
  return DATE_LIKE.matches(segment)
}

/** 像日期的片段：2026-1-5、2026年1月5日 这类 */
private val DATE_LIKE = Regex("""^\d{1,4}[-/年]\d{1,2}[-/月]\d{1,2}日?$""")

/**
 * 插件写下的日历预览：一天一行，键是日期，值是那天的状态。
 *
 * 插件把「往后一个月的经期状态」写成 `2026-1-25：经期｜2026-1-26：经期｜…`，
 * 界面认得这种键，就把它画成月历，而不是一行行的小标签。
 */
data class PluginCalendarDay(
  val year: Int,
  val month: Int,
  val day: Int,
  val status: String,
)

/** 日历预览的键：2026-1-25 */
private val CALENDAR_KEY = Regex("""^(\d{1,4})-(\d{1,2})-(\d{1,2})$""")

/**
 * 这个键是不是日历预览里的一天。
 *
 * 除了「像不像日期」，还得看那天在项目的日历里存不存在：
 * 每月三十天的日历里就没有 2 月 31 日，写进来的那种日期不该画成月历的一格。
 *
 * @param monthsPerYear 项目日历一年几个月；0 表示不按月份上限核对
 * @param daysPerMonth 项目日历每月几天；0 表示不按日期上限核对
 */
private fun calendarDayOf(
  key: String,
  value: String,
  monthsPerYear: Int,
  daysPerMonth: Int,
): PluginCalendarDay? {
  val match = CALENDAR_KEY.matchEntire(key.trim()) ?: return null
  val year = match.groupValues[1].toIntOrNull() ?: return null
  val month = match.groupValues[2].toIntOrNull() ?: return null
  val day = match.groupValues[3].toIntOrNull() ?: return null
  if (month !in 1..12 || day !in 1..31) return null
  if (monthsPerYear > 0 && month > monthsPerYear) return null
  if (daysPerMonth > 0 && day > daysPerMonth) return null
  return PluginCalendarDay(year = year, month = month, day = day, status = value)
}

/**
 * 从状态里挑出日历预览的那些天。
 *
 * @param monthsPerYear 项目日历一年几个月；0 表示不按月份上限核对
 * @param daysPerMonth 项目日历每月几天；0 表示不按日期上限核对
 */
fun calendarDaysOf(
  status: PluginStatus,
  monthsPerYear: Int = 0,
  daysPerMonth: Int = 0,
): List<PluginCalendarDay> =
  status.pairs.mapNotNull { (key, value) ->
    calendarDayOf(key, value, monthsPerYear, daysPerMonth)
  }

/**
 * 不是日历预览的那些键值对：画成月历的那几天不重复摆成标签。
 *
 * 存不下来的日期（比方说每月三十天的日历里写了个 2 月 31 日）
 * 也不进月历，但要留下当普通标签摆出来，不能凭空消失。
 */
fun plainPairsOf(
  status: PluginStatus,
  monthsPerYear: Int = 0,
  daysPerMonth: Int = 0,
): List<Pair<String, String>> =
  status.pairs.filter { (key, _) ->
    calendarDayOf(key, "", monthsPerYear, daysPerMonth) == null
  }
