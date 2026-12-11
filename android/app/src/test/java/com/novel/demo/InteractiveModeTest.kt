package com.novel.demo

import com.novel.demo.data.Character
import com.novel.demo.data.DateRecord
import com.novel.demo.data.Environment
import com.novel.demo.data.InteractiveSession
import com.novel.demo.data.InteractiveTurn
import com.novel.demo.data.Organ
import com.novel.demo.data.Project
import com.novel.demo.data.Relation
import com.novel.demo.novel.InteractiveMode
import com.novel.demo.novel.InteractiveScene
import com.novel.demo.ui.parseClock
import com.novel.demo.ui.addMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 互动模式的两块纯逻辑：给模型造提示、拆模型的回答。
 *
 * 互动和正文续写的区别就在这里：
 * 模型只准回应用户给的一个动作，不许推进剧情；
 * 拆出来的反应要按角色分好，将来好对上 Live2D 立绘。
 */
class InteractiveModeTest {

  private fun character(
    name: String,
    role: String = "",
    summary: String = "",
    organs: List<Organ> = emptyList(),
  ) = Character(
    id = "c-$name",
    name = name,
    role = role,
    summary = summary,
    organs = organs,
  )

  private fun environment(name: String, cast: List<String>) = Environment(
    id = "e-$name",
    name = name,
    description = "夜里起雾的旧码头",
    characters = cast,
  )

  private fun project(): Project = Project(
    id = "p1",
    title = "测试",
    characters = listOf(
      character("林岚", "主角", "在城里长大的医生", listOf(Organ("o1", "左眼", "淤青"))),
      character("周野", "码头工头", "话很少"),
    ),
    environments = listOf(environment("旧码头", listOf("林岚", "周野"))),
  )

  private fun session(turns: List<InteractiveTurn> = emptyList()) = InteractiveSession(
    id = "s1",
    projectId = "p1",
    environmentName = "旧码头",
    characterNames = listOf("林岚", "周野"),
    turns = turns,
  )

  private fun scene(
    project: Project = project(),
    environmentName: String = "旧码头",
    characterName: String = "林岚",
  ) = InteractiveScene(
    projectId = project.id,
    projectTitle = project.title,
    project = project,
    characterName = characterName,
    environmentName = environmentName,
  )

  private fun turn(action: String, text: String = "她抬起头") = InteractiveTurn(
    id = "t-$action",
    action = action,
    reactions = InteractiveMode.parseReplies(text, listOf("林岚", "周野")),
  )

  // ---------- 拆模型的回答 ----------

  @Test
  fun `角色名开头的一行拆成这个角色的反应`() {
    val reactions = InteractiveMode.parseReplies("林岚：她抬起头", listOf("林岚", "周野"))
    assertEquals(1, reactions.size)
    assertEquals("林岚", reactions[0].character)
    assertEquals("她抬起头", reactions[0].text)
  }

  @Test
  fun `半角冒号和名字前后的空格都认`() {
    val half = InteractiveMode.parseReplies("林岚:她抬起头", listOf("林岚", "周野"))
    assertEquals("林岚", half[0].character)
    assertEquals("她抬起头", half[0].text)

    val spaced = InteractiveMode.parseReplies("  林岚 ： 她抬起头  ", listOf("林岚", "周野"))
    assertEquals("林岚", spaced[0].character)
    assertEquals("她抬起头", spaced[0].text)
  }

  @Test
  fun `不在在场名单里的名字当旁白但文本保留`() {
    val reactions = InteractiveMode.parseReplies("王五：走开了", listOf("林岚", "周野"))
    assertEquals(1, reactions.size)
    assertEquals("", reactions[0].character)
    assertTrue("文本不能丢", reactions[0].text.contains("走开了"))
    assertTrue(reactions[0].text.contains("王五"))
  }

  @Test
  fun `多行拆成多条反应`() {
    val reactions = InteractiveMode.parseReplies(
      "林岚：她抬起头\n周野：他没有动",
      listOf("林岚", "周野"),
    )
    assertEquals(2, reactions.size)
    assertEquals("林岚", reactions[0].character)
    assertEquals("周野", reactions[1].character)
    assertEquals("他没有动", reactions[1].text)
  }

  @Test
  fun `没有名字的纯描写行单独算旁白`() {
    val reactions = InteractiveMode.parseReplies(
      "林岚：她抬起头\n风从门缝吹进来\n周野：他没有动",
      listOf("林岚", "周野"),
    )
    assertEquals(3, reactions.size)
    assertEquals("林岚", reactions[0].character)
    assertEquals("", reactions[1].character)
    assertEquals("风从门缝吹进来", reactions[1].text)
    assertEquals("周野", reactions[2].character)
  }

  @Test
  fun `模型乱写一整段也至少留下一条且文本不丢`() {
    val raw = "她抬起头看了看你，然后笑了笑，什么也没说。"
    val reactions = InteractiveMode.parseReplies(raw, listOf("林岚", "周野"))
    assertTrue("至少要留一条", reactions.isNotEmpty())
    assertEquals("", reactions[0].character)
    assertTrue("原文不能丢", reactions[0].text.contains("什么也没说"))
  }

  @Test
  fun `空回答不产生任何反应`() {
    assertTrue(InteractiveMode.parseReplies("   \n  ", listOf("林岚")).isEmpty())
  }

  @Test
  fun `表情关键词能抽出来`() {
    val frown = InteractiveMode.parseReplies("林岚：她皱了皱眉，冷冷地看着你", listOf("林岚"))
    assertEquals("皱眉", frown[0].expression)
    val laugh = InteractiveMode.parseReplies("林岚：她笑了", listOf("林岚"))
    assertEquals("笑了", laugh[0].expression)
    // 抽不到就是空
    val plain = InteractiveMode.parseReplies("林岚：她把书合上", listOf("林岚"))
    assertEquals("", plain[0].expression)
  }

  @Test
  fun `在场角色人数不限都要拆得出来`() {
    val names = (1..20).map { "角色$it" }
    val raw = names.mapIndexed { index, name -> "$name：第${index + 1}个反应" }.joinToString("\n")
    val reactions = InteractiveMode.parseReplies(raw, names)
    assertEquals(20, reactions.size)
    assertEquals("角色1", reactions[0].character)
    assertEquals("角色20", reactions[19].character)
  }

  // ---------- 造给模型的提示 ----------

  @Test
  fun `提示词里有系统提示在场角色和这次的动作`() {
    val turns = InteractiveMode.buildTurns(scene(), session(), "我推开门走进去")
    assertEquals(2, turns.size)
    assertEquals("system", turns[0].role)
    assertEquals("user", turns[1].role)
    val user = turns[1].content
    assertTrue(user.contains("旧码头"))
    assertTrue(user.contains("林岚"))
    assertTrue(user.contains("周野"))
    assertTrue(user.contains("我推开门走进去"))
  }

  @Test
  fun `系统提示写死了不许推进剧情`() {
    val system = InteractiveMode.buildTurns(scene(), session(), "我推开门走进去")[0].content
    assertTrue(system.contains("不得推进剧情"))
    assertTrue(system.contains("不得替用户行动"))
    assertTrue(system.contains("不得跳过时间"))
    // 输出格式也要写清楚，拆的时候才认得出角色
    assertTrue(system.contains("角色名"))
  }

  @Test
  fun `提示词里写死了面对面`() {
    val user = InteractiveMode.buildTurns(scene(), session(), "我推开门走进去")[1].content
    assertTrue(user.contains("面对面"))
  }

  @Test
  fun `提示词里有我和角色的关系`() {
    val withRelation = session().copy(relations = mapOf("林岚" to "房东"))
    val user = InteractiveMode.buildTurns(scene(), withRelation, "我推开门走进去")[1].content
    assertTrue(user.contains("我和 林岚 的关系：房东"))
  }

  @Test
  fun `提示词里有角色之间的关系`() {
    val withRelations = project().copy(
      relations = listOf(
        Relation(id = "r1", from = "林岚", to = "周野", label = "旧相识", description = "一起做过事"),
      ),
    )
    val user = InteractiveMode.buildTurns(scene(project = withRelations), session(), "我推开门走进去")[1].content
    assertTrue(user.contains("林岚 和 周野"))
    assertTrue(user.contains("旧相识"))
  }

  @Test
  fun `用户自己写的角色之间的关系也进提示词`() {
    val key = InteractiveMode.pairKeyOf("林岚", "周野")
    val withPairs = session().copy(pairRelations = mapOf(key to "互相看不顺眼"))
    val user = InteractiveMode.buildTurns(scene(), withPairs, "我推开门走进去")[1].content
    assertTrue(user.contains("林岚 和 周野：互相看不顺眼"))
  }

  @Test
  fun `用户写的关系盖掉项目里同一对角色的关系`() {
    val withRelations = project().copy(
      relations = listOf(
        Relation(id = "r1", from = "林岚", to = "周野", label = "旧相识", description = "一起做过事"),
      ),
    )
    val key = InteractiveMode.pairKeyOf("林岚", "周野")
    val withPairs = session().copy(pairRelations = mapOf(key to "翻了脸"))
    val user = InteractiveMode.buildTurns(scene(project = withRelations), withPairs, "我推开门走进去")[1].content
    assertTrue(user.contains("翻了脸"))
    assertTrue("用户写的算数，项目里的旧说法就不该再出现", !user.contains("旧相识"))
  }

  @Test
  fun `角色关系写成空就是删掉这一对`() {
    val withRelations = project().copy(
      relations = listOf(
        Relation(id = "r1", from = "林岚", to = "周野", label = "旧相识"),
      ),
    )
    val key = InteractiveMode.pairKeyOf("林岚", "周野")
    val cleared = session().copy(pairRelations = mapOf(key to ""))
    val user = InteractiveMode.buildTurns(scene(project = withRelations), cleared, "我推开门走进去")[1].content
    assertTrue(!user.contains("旧相识"))
    assertTrue(!user.contains("林岚 和 周野"))
  }

  @Test
  fun `两边的顺序不影响是不是同一对角色`() {
    assertEquals(
      InteractiveMode.sortedKeyOf("林岚", "周野"),
      InteractiveMode.sortedKeyOf("周野", "林岚"),
    )
    // 存的键按界面上摆的顺序来，显示才跟用户看到的一致
    assertEquals("林岚|周野", InteractiveMode.pairKeyOf("林岚", "周野"))
  }

  // ---------- 时刻：精确到分 ----------

  @Test
  fun `时刻写成时分`() {
    assertEquals("00:00", InteractiveMode.clockLabel(0))
    assertEquals("03:42", InteractiveMode.clockLabel(222))
    assertEquals("23:59", InteractiveMode.clockLabel(1439))
    // 负数不算数
    assertEquals("00:00", InteractiveMode.clockLabel(-30))
  }

  @Test
  fun `提示词里带着当前时刻`() {
    val session = session().copy(clockMinutes = 222)
    val user = InteractiveMode.buildTurns(scene(), session, "我推开门走进去")[1].content
    assertTrue(user.contains("当前时刻：03:42"))
  }

  @Test
  fun `跳到指定时刻能解析`() {
    assertEquals(1425, parseClock("23:45"))
    assertEquals(0, parseClock("00:00"))
    // 全角冒号也认
    assertEquals(222, parseClock("3：42"))
    // 不成样子的写法一律不认
    assertEquals(null, parseClock("24:00"))
    assertEquals(null, parseClock("12:60"))
    assertEquals(null, parseClock("晚上"))
    assertEquals(null, parseClock(""))
  }

  @Test
  fun `在时刻上加几分钟会跨过零点`() {
    assertEquals("00:05", addMinutes("23:45", 20))
    assertEquals("23:45", addMinutes("23:45", 0))
    // 看不懂就原样返回，不乱改
    assertEquals("晚上", addMinutes("晚上", 10))
  }

  // ---------- 开一场互动 ----------

  @Test
  fun `新会话的在场角色是这个环境的全部角色`() {
    val created = InteractiveMode.newSession(scene())
    assertEquals(listOf("林岚", "周野"), created.characterNames)
    assertEquals("p1", created.projectId)
    assertEquals("旧码头", created.environmentName)
    assertTrue(created.turns.isEmpty())
  }

  @Test
  fun `角色不在这个环境里也把他算进来`() {
    val created = InteractiveMode.newSession(scene(environmentName = "别处"))
    assertEquals(listOf("林岚"), created.characterNames)
  }

  @Test
  fun `提示词里有插件写下的器官状态`() {
    val user = InteractiveMode.buildTurns(scene(), session(), "我推开门走进去")[1].content
    assertTrue("器官名字要看得见", user.contains("左眼"))
    assertTrue("插件写下的状态也要看得见", user.contains("淤青"))
  }

  @Test
  fun `提示词里有当前日期`() {
    val dated = project().copy(
      currentDateKey = "cal|1-1-1",
      dates = listOf(
        DateRecord(key = "cal|1-1-1", calendarId = "cal", year = 1, month = 1, day = 1, label = "霜月一日"),
      ),
    )
    val user = InteractiveMode.buildTurns(scene(project = dated), session(), "我推开门走进去")[1].content
    assertTrue(user.contains("霜月一日"))
  }

  @Test
  fun `提示词里只带最近几轮互动`() {
    val turns = (1..8).map { turn("动作$it", "林岚：第$it 次回应") }
    val user = InteractiveMode.buildTurns(scene(), session(turns), "现在呢")[1].content
    assertTrue(user.contains("动作3"))
    assertTrue(user.contains("动作8"))
    assertTrue("更早的轮次不用再带", !user.contains("动作1\n"))
    assertTrue(!user.contains("动作2"))
  }

  @Test
  fun `提示词里的角色设定取自场景带过来的项目`() {
    val other = Project(
      id = "p2",
      title = "另一个项目",
      characters = listOf(character("林岚", "配角", "另一个人")),
    )
    val user = InteractiveMode.buildTurns(scene(project = other), session(), "我推开门走进去")[1].content
    assertTrue(user.contains("另一个人"))
    assertTrue("场景里的项目说了算", !user.contains("在城里长大的医生"))
  }
}
