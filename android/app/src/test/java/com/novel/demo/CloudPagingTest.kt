package com.novel.demo

import com.novel.demo.ui.pageCountOf
import com.novel.demo.ui.pageSliceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端数据管理：每一类数据各自分页。
 *
 * 版本历史能攒到一百多版，一次全列出来根本翻不到底；
 * 项目、素材库、插件、背景图同理，所以每段各记各的页码。
 */
class CloudPagingTest {

  @Test
  fun `总共几页按整页往上取`() {
    assertEquals(1, pageCountOf(0, 8))
    assertEquals(1, pageCountOf(8, 8))
    assertEquals(2, pageCountOf(9, 8))
    assertEquals(2, pageCountOf(16, 8))
    assertEquals(18, pageCountOf(137, 8))
  }

  @Test
  fun `第一页就是最前面那几条`() {
    val items = (1..10).toList()
    assertEquals((1..8).toList(), pageSliceOf(items, 0, 8))
  }

  @Test
  fun `最后一页可能不满`() {
    val items = (1..10).toList()
    assertEquals(listOf(9, 10), pageSliceOf(items, 1, 8))
  }

  @Test
  fun `页码超出范围就夹回最后一页`() {
    val items = (1..10).toList()
    assertEquals(listOf(9, 10), pageSliceOf(items, 99, 8))
    assertEquals((1..8).toList(), pageSliceOf(items, -3, 8))
  }

  @Test
  fun `一页刚好装完时只有一页`() {
    val items = (1..8).toList()
    assertEquals(items, pageSliceOf(items, 0, 8))
  }

  @Test
  fun `空列表切出来也是空的`() {
    assertTrue(pageSliceOf(emptyList<Int>(), 0, 8).isEmpty())
  }

  @Test
  fun `翻完所有页正好把条目走完`() {
    val items = (1..137).toList()
    val pages = pageCountOf(items.size, 8)
    val seen = mutableListOf<Int>()
    for (page in 0 until pages) {
      seen.addAll(pageSliceOf(items, page, 8))
    }
    assertEquals(items, seen)
  }
}
