package com.novel.demo

import com.novel.demo.plugin.calendarDaysOf
import com.novel.demo.plugin.parsePluginStatus
import com.novel.demo.plugin.plainPairsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件写在角色身上的状态怎么拆。
 *
 * 插件自己写的状态是固定格式的文本，界面上要把数值画成进度条、
 * 把「阶段：卵泡期」摆成小标签，所以得先把它拆对。
 */
class PluginStatusTest {

  @Test
  fun `数值与描述都拆出来`() {
    val status = parsePluginStatus("62/100｜明显口渴")
    assertEquals(62, status.value)
    assertEquals(100, status.max)
    assertEquals("明显口渴", status.text)
    assertTrue(status.pairs.isEmpty())
    assertTrue(status.hasValue)
  }

  @Test
  fun `记日期的那段不显示`() {
    val status = parsePluginStatus("12/100｜正常｜日 cal|2026-1-5")
    assertEquals(12, status.value)
    assertEquals("正常", status.text)
    assertTrue(status.pairs.isEmpty())
  }

  @Test
  fun `键值对拆成一行行`() {
    val status = parsePluginStatus("周期第12天｜阶段：卵泡期｜激素：正常｜上次月经：cal|2026-1-5")
    assertNull(status.value)
    assertEquals("周期第12天", status.text)
    assertEquals(listOf("阶段" to "卵泡期", "激素" to "正常"), status.pairs)
  }

  @Test
  fun `上限不是一百也能算`() {
    val status = parsePluginStatus("8/10")
    assertEquals(8, status.value)
    assertEquals(10, status.max)
    assertEquals(0.8f, status.fraction, 0.001f)
  }

  @Test
  fun `键值对里带数值的拆成小进度条`() {
    val status = parsePluginStatus("周期第12天｜阶段：卵泡期｜分泌物：29/100 透明稀薄｜安全期：否")
    assertEquals("周期第12天", status.text)
    // 阶段、安全期还是普通键值对
    assertEquals(listOf("阶段" to "卵泡期", "安全期" to "否"), status.pairs)
    // 分泌物带数，单独拆出来
    assertEquals(1, status.gauges.size)
    val gauge = status.gauges.first()
    assertEquals("分泌物", gauge.key)
    assertEquals(29, gauge.value)
    assertEquals(100, gauge.max)
    assertEquals("透明稀薄", gauge.text)
    assertEquals(0.29f, gauge.fraction, 0.001f)
  }

  @Test
  fun `没写数值的分泌物仍旧是小标签`() {
    // 老插件写的纯文字也要认，不能因为格式变了就丢掉
    val status = parsePluginStatus("周期第12天｜分泌物：少量透明")
    assertTrue(status.gauges.isEmpty())
    assertEquals(listOf("分泌物" to "少量透明"), status.pairs)
  }

  @Test
  fun `带组的键值对拆成成分`() {
    val status = parsePluginStatus(
      "周期第14天｜阴道空间：100｜总分泌物：59/100 占阴道空间｜占总分泌物.黏液：45/59｜占总分泌物.经血：0/59",
    )
    assertEquals("周期第14天", status.text)
    assertEquals("100", status.pairs.first { it.first == "阴道空间" }.second)
    // 总分泌物是普通的一条带数键值对
    val total = status.gauges.first { it.key == "总分泌物" }
    assertEquals(59, total.value)
    assertEquals(100, total.max)
    // 成分单独归组：组名 + 条目名 + 多少占多少
    assertEquals(2, status.components.size)
    val mucus = status.components.first { it.name == "黏液" }
    assertEquals("占总分泌物", mucus.group)
    assertEquals(45, mucus.value)
    assertEquals(59, mucus.max)
    assertEquals(76, mucus.percent)
    assertEquals(0, status.components.first { it.name == "经血" }.percent)
  }

  @Test
  fun `分母是零也不会算崩`() {
    // 没有量可占就写 0/0：宿主不替它编一个分母出来
    val status = parsePluginStatus("总分泌物：0/0 占阴道空间｜占总分泌物.经血：0/0")
    val total = status.gauges.first { it.key == "总分泌物" }
    assertEquals(0, total.value)
    assertEquals(0, total.max)
    assertEquals(0f, total.fraction, 0.001f)
    assertEquals(0f, status.components.first().fraction, 0.001f)
    assertEquals(0, status.components.first().percent)
  }

  @Test
  fun `上限写坏了也不能崩`() {
    // 上限是插件自己写的，写成负数就当没有上限信息：按默认刻度算，不崩
    val negative = parsePluginStatus("5/-10｜异常")
    assertEquals(5, negative.value)
    assertEquals(100, negative.max)
    assertEquals("异常", negative.text)

    // 上限写成 0：就是 0，不替它编一个分母
    val zero = parsePluginStatus("5/0｜异常")
    assertEquals(0, zero.value)
    assertEquals(0, zero.max)
    assertEquals(0f, zero.fraction, 0.001f)
  }

  @Test
  fun `各成分的百分比加起来正好一百`() {
    val status = parsePluginStatus("占总分泌物.黏液：45/59｜占总分泌物.白带：14/59")
    assertEquals(100, status.components.sumOf { it.percent })
    val other = parsePluginStatus("占总分泌物.经血：53/82｜占总分泌物.脱落物：11/82｜占总分泌物.黏液：8/82｜占总分泌物.白带：10/82")
    assertEquals(100, other.components.sumOf { it.percent })
    // 逐条四舍五入会算成 99%：配平之后正好 100%
    val day1 = parsePluginStatus("占总分泌物.经血：60/89｜占总分泌物.脱落物：12/89｜占总分泌物.黏液：7/89｜占总分泌物.白带：10/89")
    assertEquals(100, day1.components.sumOf { it.percent })
    assertEquals(listOf(67, 14, 8, 11), day1.components.map { it.percent })
  }

  @Test
  fun `空状态就什么都不显示`() {
    val status = parsePluginStatus("   ")
    assertNull(status.value)
    assertFalse(status.hasValue)
    assertEquals("", status.text)
  }

  // ---------------- 日历预览 ----------------

  @Test
  fun `日期键挑出来当月历用`() {
    val status = parsePluginStatus("2026-1-25：经期｜2026-1-26：经期｜2026-1-27：卵泡期")
    val days = calendarDaysOf(status)
    assertEquals(3, days.size)
    assertEquals(2026, days[0].year)
    assertEquals(1, days[0].month)
    assertEquals(25, days[0].day)
    assertEquals("经期", days[0].status)
    assertEquals("卵泡期", days[2].status)
  }

  @Test
  fun `画成月历的那几天不再摆成小标签`() {
    val status = parsePluginStatus("2026-1-25：经期｜阶段：卵泡期｜激素：正常")
    val plain = plainPairsOf(status)
    assertEquals(listOf("阶段" to "卵泡期", "激素" to "正常"), plain)
    assertTrue(plain.none { it.first == "2026-1-25" })
  }

  @Test
  fun `不像日期的键不进月历`() {
    val status = parsePluginStatus("阶段：卵泡期｜2026年1月25日：经期｜上轮轮次：3")
    // 键是「2026年1月25日」这种写法，不认得日期键的形式，当普通键值对
    assertTrue(calendarDaysOf(status).isEmpty())
    assertEquals(3, plainPairsOf(status).size)
  }

  @Test
  fun `月份与日子不合法就不进月历`() {
    val status = parsePluginStatus("2026-13-1：经期｜2026-1-32：经期｜2026-0-5：经期")
    assertTrue("不存在的月份与日子要挡掉", calendarDaysOf(status).isEmpty())
  }

  @Test
  fun `按项目日历的形状核对日期`() {
    // 每月三十天的日历里没有 31 号：那种日期不该画成月历的一格
    val status = parsePluginStatus("2026-1-30：经期｜2026-1-31：经期")
    assertEquals(2, calendarDaysOf(status).size)
    assertEquals(1, calendarDaysOf(status, monthsPerYear = 12, daysPerMonth = 30).size)
    // 存不下来的日子不当普通标签丢掉，要留个标签摆出来
    val plain = plainPairsOf(status, monthsPerYear = 12, daysPerMonth = 30)
    assertEquals(listOf("2026-1-31" to "经期"), plain)
  }

  @Test
  fun `一年只有几个月的日历也不认多出来的月份`() {
    val status = parsePluginStatus("2026-3-1：经期｜2026-6-1：经期")
    assertEquals(2, calendarDaysOf(status).size)
    assertEquals(1, calendarDaysOf(status, monthsPerYear = 4, daysPerMonth = 30).size)
  }

  @Test
  fun `带日历id的键不进月历`() {
    // 「cal|2026-1-25」是插件自己记的账，不是给人看的日历预览
    val status = parsePluginStatus("上次月经：cal|2026-1-5")
    assertTrue(calendarDaysOf(status).isEmpty())
  }
}
