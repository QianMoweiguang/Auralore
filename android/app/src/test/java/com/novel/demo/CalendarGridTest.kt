package com.novel.demo

import com.novel.demo.plugin.PluginCalendarDay
import com.novel.demo.ui.calendarCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 生理日历的月历怎么排格子。
 *
 * 一号落在星期几要按项目日历的形状算（日历里第几天落在星期几），
 * 不是按现实里的日历；前面留的空位就是那一段。
 */
class CalendarGridTest {

  private fun days(vararg pairs: Pair<Int, String>) = pairs.map { (day, status) ->
    PluginCalendarDay(year = 2026, month = 1, day = day, status = status)
  }

  @Test
  fun `一号前面留的空位按日历形状算`() {
    // 每月三十天的日历：2026 年 1 月 1 号是第 (2026*12+0)*30 = 729360 格
    // 729360 % 7 = 2，所以前面留两个空位
    val cells = calendarCells(days(1 to "经期", 2 to "经期"), monthsPerYear = 12, daysPerMonth = 30)
    val firstWeek = cells.first()
    assertEquals(7, firstWeek.size)
    assertNull("一号前面要留空位", firstWeek[0])
    assertNull("一号前面要留空位", firstWeek[1])
    assertEquals(1, firstWeek[2]?.day)
  }

  @Test
  fun `每一行都是七格`() {
    val cells = calendarCells((1..30).map { day -> PluginCalendarDay(2026, 1, day, "卵泡期") }, monthsPerYear = 12, daysPerMonth = 30)
    cells.forEach { week ->
      assertEquals("每一行都得是七格", 7, week.size)
    }
    // 三十天加前面的空位，最多五行
    assertTrue("三十天排不下六行", cells.size <= 5)
  }

  @Test
  fun `日子按先后排开`() {
    val cells = calendarCells(days(5 to "经期", 1 to "经期", 3 to "经期"), monthsPerYear = 12, daysPerMonth = 30)
    val listed = cells.flatten().filterNotNull().map { it.day }
    assertEquals(listOf(1, 3, 5), listed)
  }

  @Test
  fun `没有日子时排不出格子`() {
    assertTrue(calendarCells(emptyList(), monthsPerYear = 12, daysPerMonth = 30).isEmpty())
  }
}
