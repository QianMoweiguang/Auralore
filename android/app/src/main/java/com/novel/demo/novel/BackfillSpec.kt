package com.novel.demo.novel

/**
 * 用户指定的日历设定。
 *
 * 日历是「历法」本身：名字、说明、每年几个月、每月几天，以及一张底色含义表。
 * 留空的字段表示不限定，交给模型按正文推断。
 */
data class CalendarSpec(
  val name: String,
  val description: String = "",
  val monthsPerYear: Int? = null,
  val daysPerMonth: Int? = null,
)

/** 历法上的一个日子 */
data class DatePoint(val year: Int, val month: Int, val day: Int) : Comparable<DatePoint> {
  override fun compareTo(other: DatePoint): Int {
    if (year != other.year) return year.compareTo(other.year)
    if (month != other.month) return month.compareTo(other.month)
    return day.compareTo(other.day)
  }

  override fun toString(): String = "$year-$month-$day"
}

/** 要生成日期的时间范围，含首尾 */
data class DateRange(val from: DatePoint, val to: DatePoint) {
  fun contains(point: DatePoint): Boolean = point >= from && point <= to

  override fun toString(): String = "$from ~ $to"
}

/**
 * 一次补全里用户额外给的要求。
 *
 * [calendar] 指定要生成哪个日历；[range] 限定只生成这段时间里的日期；
 * [refillColors] 打开后，模型给出的颜色含义会覆盖同一种颜色的旧含义（没提到的旧颜色保留）。
 */
data class BackfillSpec(
  val calendar: CalendarSpec? = null,
  val range: DateRange? = null,
  val refillColors: Boolean = false,
) {
  val isEmpty: Boolean
    get() = calendar == null && range == null && !refillColors
}

/**
 * 解析「年-月-日」这样的输入，允许用 - 或 / 分隔。
 *
 * 解析不出来就返回 null：用户留空或写错时当作没有填，而不是猜一个日期。
 */
fun parseDatePoint(text: String): DatePoint? {
  val parts = text.trim().split('-', '/', '.', ' ')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
  if (parts.size != 3) return null
  val numbers = parts.map { it.toIntOrNull() ?: return null }
  val year = numbers[0]
  val month = numbers[1]
  val day = numbers[2]
  if (year < -99999 || year > 99999 || month < 1 || month > 100 || day < 1 || day > 400) return null
  return DatePoint(year, month, day)
}

/**
 * 解析日期范围文本，形如 `41-1-1 ~ 41-12-30`。
 *
 * 两端都留空表示不限范围（返回 null）；有一端写了却解析不出来，整段范围都当作没填。
 */
fun parseDateRange(from: String, to: String): DateRange? {
  val start = parseDatePoint(from)
  val end = parseDatePoint(to)
  if (from.isNotBlank() && start == null) return null
  if (to.isNotBlank() && end == null) return null
  if (start == null && end == null) return null
  val low = start ?: end!!
  val high = end ?: start!!
  return DateRange(minOf(low, high), maxOf(low, high))
}
