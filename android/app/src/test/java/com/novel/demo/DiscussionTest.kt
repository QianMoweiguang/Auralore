package com.novel.demo

import com.novel.demo.data.AppJson
import com.novel.demo.data.DiscussionMessage
import com.novel.demo.data.DiscussionSession
import com.novel.demo.data.Project
import com.novel.demo.data.StoryMessage
import com.novel.demo.novel.ANCHOR_NO_STORY
import com.novel.demo.novel.buildDiscussionFinalizeTurns
import com.novel.demo.novel.buildDiscussionTurns
import com.novel.demo.novel.discussionFor
import com.novel.demo.novel.discussionSessionFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 讨论模式：讨论要跟着剧情走。
 *
 * 写完一段再讨论时，如果还接着上一场聊（那一段的事早就写过了），
 * 模型会把旧话题当成「接下来该写的」，定稿出来的提示词永远是第一段的，
 * 剧情就在原地打转。所以剧情往前写了新的一段，就该另开一场干净的讨论。
 */
class DiscussionTest {

  private fun user(id: String, text: String) = StoryMessage(id = id, role = "user", content = text)

  private fun reply(id: String, text: String, kind: String = "") = StoryMessage(
    id = id,
    role = "assistant",
    content = text,
    status = "done",
    kind = kind,
  )

  private fun ask(text: String) = DiscussionMessage(id = "dm-${text.hashCode()}", role = "user", content = text)

  private fun answer(text: String) = DiscussionMessage(id = "dm-a-${text.hashCode()}", role = "assistant", content = text)

  /** 写完第一段，并有一场聊过第一段的讨论 */
  private fun projectAfterFirstParagraph(): Project {
    val session = DiscussionSession(
      id = "s1",
      messages = listOf(ask("第一段之后问过的话"), answer("第一段之后的回答")),
      finalPrompt = "第一段定下来的提示词",
      anchorMessageId = "a1",
      createdAt = 1,
    )
    return Project(
      id = "p1",
      title = "测试",
      messages = listOf(user("u1", "写第一段"), reply("a1", "第一段的正文")),
      discussionSessions = listOf(session),
    )
  }

  @Test
  fun `剧情没往前走就接着上次那场讨论`() {
    val project = projectAfterFirstParagraph()
    val session = discussionSessionFor(project)
    assertNotNull("剧情没动就该接着上次那场", session)
    assertEquals("s1", session!!.id)
    assertEquals("接着的那场还要带着它自己的定稿提示词", "第一段定下来的提示词", session.finalPrompt)
  }

  @Test
  fun `换了日期写了过渡段不该把讨论重置掉`() {
    // 过渡段是同一段的承接文字，不是新的一段：讨论接着聊
    val project = projectAfterFirstParagraph().copy(
      messages = listOf(
        user("u1", "写第一段"),
        reply("a1", "第一段的正文"),
        reply("t1", "第二天早上的过渡文字", kind = "transition"),
      ),
    )
    val session = discussionSessionFor(project)
    assertNotNull("过渡段不算换了场", session)
    assertEquals("s1", session!!.id)
  }

  @Test
  fun `剧情写了新一段就另开一场讨论`() {
    val project = projectAfterFirstParagraph().copy(
      messages = listOf(
        user("u1", "写第一段"),
        reply("a1", "第一段的正文"),
        user("u2", "接着写"),
        reply("a2", "第二段的正文"),
      ),
    )
    // 上一场的锚点是 a1，故事已经写到 a2 了：不能再接着那场
    assertNull("剧情往前走了就不该接着旧的那场", discussionSessionFor(project))
    val fresh = discussionFor(project, "s2", 100)
    assertEquals("s2", fresh.id)
    assertEquals("新一场的锚点要是故事最新的那条", "a2", fresh.anchorMessageId)
  }

  @Test
  fun `新一场讨论不带着上一场的定稿提示词`() {
    val project = projectAfterFirstParagraph().copy(
      messages = listOf(
        user("u1", "写第一段"),
        reply("a1", "第一段的正文"),
        user("u2", "接着写"),
        reply("a2", "第二段的正文"),
      ),
    )
    val fresh = discussionFor(project, "s2", 100)
    assertEquals("上一轮定过的提示词不该再摆出来", "", fresh.finalPrompt)
    assertEquals("新的一场是干净的", 0, fresh.messages.size)
  }

  @Test
  fun `定稿的上下文里没有上一场讨论的话`() {
    val project = projectAfterFirstParagraph().copy(
      messages = listOf(
        user("u1", "写第一段"),
        reply("a1", "第一段的正文"),
        user("u2", "接着写"),
        reply("a2", "第二段的正文"),
      ),
    )
    val fresh = discussionFor(project, "s2", 100).copy(
      messages = listOf(ask("这一轮问的话"), answer("这一轮的回答")),
    )
    val turns = buildDiscussionFinalizeTurns(project, fresh)
    val all = turns.joinToString("\n") { it.content }
    assertFalse("上一场的旧话不能混进来：$all", all.contains("第一段之后问过的话"))
    assertTrue("这一轮的话要在里面：$all", all.contains("这一轮问的话"))
    assertTrue("定稿要接着最近正文结尾写：$all", all.contains("最近正文结尾"))
  }

  @Test
  fun `讨论时给助手看的是最新的正文结尾`() {
    val project = projectAfterFirstParagraph().copy(
      messages = listOf(
        user("u1", "写第一段"),
        reply("a1", "第一段的正文"),
        user("u2", "接着写"),
        reply("a2", "第二段的正文"),
      ),
    )
    val turns = buildDiscussionTurns(project, DiscussionSession(id = "s2"), "接下来怎么走")
    val digest = turns.first { it.role == "user" && it.content.contains("作品设定") }.content
    assertTrue("摘要里要带最新的正文结尾：$digest", digest.contains("第二段的正文"))
    assertFalse("摘要里不该还挂着第一段：$digest", digest.contains("第一段的正文"))
  }

  @Test
  fun `故事还没开始时关掉再打开讨论还能接着聊`() {
    val session = DiscussionSession(
      id = "s1",
      messages = listOf(ask("先聊过的话")),
      anchorMessageId = ANCHOR_NO_STORY,
    )
    val project = Project(id = "p1", title = "测试", discussionSessions = listOf(session))
    val found = discussionSessionFor(project)
    assertNotNull("故事还没写东西时也要能接着聊", found)
    assertEquals("s1", found!!.id)
    assertEquals("接着的那场要把之前聊的带上", 1, found.messages.size)
  }

  @Test
  fun `旧记录在空项目里也不会被接着用`() {
    val legacy = DiscussionSession(id = "s0", messages = listOf(ask("旧的")), finalPrompt = "旧提示词")
    val project = Project(id = "p1", title = "测试", discussionSessions = listOf(legacy))
    assertNull("旧记录没有锚点，不能被当成这一轮的讨论", discussionSessionFor(project))
    val fresh = discussionFor(project, "s2", 100)
    assertEquals("新的一场是干净的", "", fresh.finalPrompt)
    assertEquals("新的一场不带旧的话", 0, fresh.messages.size)
  }

  @Test
  fun `用户那句话只发一遍`() {
    val project = projectAfterFirstParagraph()
    val session = DiscussionSession(id = "s1", messages = listOf(ask("先聊过的话"), answer("先聊过的回答")))
    val turns = buildDiscussionTurns(project, session, "新问的一句")
    assertEquals(
      "用户那句话不能问两遍",
      1,
      turns.count { it.content == "新问的一句" },
    )
  }

  @Test
  fun `旧记录没有锚点时不会被当成这一轮的讨论`() {
    // 升级前存下来的讨论记录里根本没有 anchorMessageId：
    // 反序列化要落空值，而且它不能被当成「这一轮该接着的那场」
    val legacy = """{"id":"s0","messages":[],"finalPrompt":"旧提示词","createdAt":1}"""
    val session = AppJson.decodeFromString(DiscussionSession.serializer(), legacy)
    assertEquals("旧记录没有锚点就落空", "", session.anchorMessageId)
    val project = projectAfterFirstParagraph().copy(discussionSessions = listOf(session))
    assertNull("旧的那场不能被接着用", discussionSessionFor(project))
    val fresh = discussionFor(project, "s2", 100)
    assertEquals("s2", fresh.id)
    assertEquals("新的一场是干净的", "", fresh.finalPrompt)
  }
}
