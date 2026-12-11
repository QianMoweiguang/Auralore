package com.novel.demo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novel.demo.app.InteractiveController
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.InteractiveSession
import com.novel.demo.data.InteractiveTurn
import com.novel.demo.data.Project
import com.novel.demo.llm.LlmConfig
import com.novel.demo.novel.InteractiveMode
import com.novel.demo.novel.InteractiveScene
import com.novel.demo.novel.contextLimitOf
import com.novel.demo.novel.contextUsageOf
import com.novel.demo.novel.formatItemText

/**
 * 互动分区：名单页与互动页。
 *
 * 名单页是底部导航「互动」那一栏：以人物命名，副标题写项目与环境。
 * 互动页和正常模式的项目页一样，是独立的一个全屏页面：
 * 顶栏能回名单、能打开项目页那套面板（人物 / 日期 / 插件 / 世界观……），
 * 中间是在场角色的反应，底下是你写动作的地方。
 *
 * 插件、日记、日期跟主项目共用同一份数据：互动页打开的就是那个项目本身。
 */

/**
 * 场景选择页：列出所有可以互动的人物。
 *
 * 每一条以人物命名，副标题写项目与环境；一个场景都没有时给一句提示，不崩。
 *
 * 顶上还有一个「从零创建」：新建的角色不来自任何已有项目，
 * 人物、环境、设定都是空白起手——想玩谁就自己写一个，不用从老项目里挑。
 */
@Composable
internal fun InteractiveScenePicker(
  vm: NovelViewModel,
  scenes: List<InteractiveScene>,
  lastSession: InteractiveSession?,
  onPick: (InteractiveScene) -> Unit,
  onResume: (InteractiveSession) -> Unit,
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  var showCreate by remember { mutableStateOf(false) }
  Column(
    modifier = modifier
      .fillMaxSize()
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Text(
      text = s["interactive.title"],
      style = MaterialTheme.typography.titleMedium,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
    Text(
      text = s["interactive.hint"],
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    Spacer(Modifier.height(8.dp))

    // 从零开始：新建一个角色和一个地方，不带任何已有项目的东西
    PanelCard(
      modifier = Modifier
        .padding(horizontal = 12.dp)
        .clickable { showCreate = true },
    ) {
      Column {
        Text(
          text = s["interactive.create.new"],
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = s["interactive.create.hint"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    // 上次聊过的那场：直接接着聊，不用从头再来
    if (lastSession != null && lastSession.turns.isNotEmpty()) {
      PanelCard(modifier = Modifier.padding(horizontal = 12.dp).clickable { onResume(lastSession) }) {
        Column {
          Text(
            text = s["interactive.resume"],
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = listOfNotNull(
              lastSession.environmentName.takeIf { it.isNotBlank() },
              s["interactive.turns"].format(lastSession.turns.size),
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (scenes.isEmpty()) {
      Text(
        text = s["interactive.noScene"],
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
      )
      return@Column
    }
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(scenes, key = { "${it.projectId}::${it.characterName}::${it.environmentName}" }) { scene ->
        SceneRow(scene = scene, onPick = { onPick(scene) })
      }
    }
  }

  if (showCreate) {
    NewSceneDialog(
      onDismiss = { showCreate = false },
      onInvalid = { vm.showNotice(s["interactive.create.needName"]) },
      onCreate = { character, place, role, summary, description ->
        showCreate = false
        vm.createInteractiveScene(
          characterName = character,
          environmentName = place,
          role = role,
          summary = summary,
          environmentDescription = description,
        )
      },
    )
  }
}

/**
 * 从零创建角色与环境的表单。
 *
 * 只有这几行字：不问模型、不搬已有项目、不塞插件——
 * 用户写什么就是什么，模型照着这些设定演。
 */
@Composable
private fun NewSceneDialog(
  onDismiss: () -> Unit,
  onInvalid: () -> Unit,
  onCreate: (character: String, place: String, role: String, summary: String, description: String) -> Unit,
) {
  val s = LocalStrings.current
  var character by remember { mutableStateOf("") }
  var place by remember { mutableStateOf("") }
  var role by remember { mutableStateOf("") }
  var summary by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(s["interactive.create.title"]) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = character,
          onValueChange = { character = it },
          singleLine = true,
          label = { Text(s["interactive.create.character"]) },
          placeholder = { Text(s["interactive.create.character.hint"]) },
        )
        OutlinedTextField(
          value = place,
          onValueChange = { place = it },
          singleLine = true,
          label = { Text(s["interactive.create.place"]) },
          placeholder = { Text(s["interactive.create.place.hint"]) },
        )
        OutlinedTextField(
          value = role,
          onValueChange = { role = it },
          singleLine = true,
          label = { Text(s["interactive.create.role"]) },
          placeholder = { Text(s["interactive.create.role.hint"]) },
        )
        OutlinedTextField(
          value = summary,
          onValueChange = { summary = it },
          label = { Text(s["interactive.create.summary"]) },
          placeholder = { Text(s["interactive.create.summary.hint"]) },
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text(s["interactive.create.env"]) },
          placeholder = { Text(s["interactive.create.env.hint"]) },
        )
      }
    },
    confirmButton = {
      TextButton(onClick = {
        if (character.isBlank()) {
          onInvalid()
          return@TextButton
        }
        onCreate(character.trim(), place.trim(), role.trim(), summary.trim(), description.trim())
      }) {
        Text(s["interactive.create.ok"])
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(s["common.cancel"]) }
    },
  )
}

/** 场景选择页的一行：以人物命名，副标题写项目和环境 */
@Composable
private fun SceneRow(scene: InteractiveScene, onPick: () -> Unit) {
  PanelCard(modifier = Modifier.clickable { onPick() }) {
    Column {
      Text(
        text = scene.characterName,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        text = listOfNotNull(
          scene.projectTitle.takeIf { it.isNotBlank() },
          scene.environmentName.takeIf { it.isNotBlank() },
        ).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * 互动页：独立的一个全屏页面，和项目页一样的顶栏与面板。
 *
 * @param project 这个互动所属的项目（活数据，面板与插件都落在它身上）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InteractiveScreen(
  vm: NovelViewModel,
  project: Project,
  session: InteractiveSession,
  config: LlmConfig,
  onBack: () -> Unit,
  onOpenLibrary: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  val scope = rememberCoroutineScope()
  val controller = remember(scope) { InteractiveController(scope) }
  var input by remember { mutableStateOf("") }
  var relationTarget by remember { mutableStateOf<String?>(null) }
  var relationDraft by remember { mutableStateOf("") }
  var pairTarget by remember { mutableStateOf<String?>(null) }
  var pairDraft by remember { mutableStateOf("") }
  var showClock by remember { mutableStateOf(false) }
  var clockDraft by remember { mutableStateOf("") }
  var drawerOpen by remember { mutableStateOf(false) }
  var drawerTab by remember { mutableStateOf("character") }
  var menuOpen by remember { mutableStateOf(false) }
  val streaming by controller.streamingText.collectAsState()

  // 控制器交出来的新的一条，递给宿主（宿主负责落盘）
  SideEffect { controller.onTurn = { turn -> vm.appendInteractiveTurn(turn) } }

  val scene = InteractiveScene(
    projectId = project.id,
    projectTitle = project.title,
    project = project,
    characterName = session.characterNames.firstOrNull().orEmpty(),
    environmentName = session.environmentName,
  )

  val listState = rememberLazyListState()
  LaunchedEffect(session.turns.size, streaming) {
    if (session.turns.isNotEmpty()) {
      listState.animateScrollToItem(session.turns.size - 1)
    }
  }

  val usage = remember(project) { contextUsageOf(project) }
  val limit = remember(project, vm.settings.modelContextLimit, vm.settings.contextLimit) {
    contextLimitOf(project, vm.settings)
  }

  // 系统返回键：抽屉开着先关抽屉，关着才回名单
  BackHandler(enabled = true) {
    if (drawerOpen) {
      drawerOpen = false
    } else {
      onBack()
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
  ) {
    WallpaperBackground(project.backgroundImage ?: vm.settings.homeBackground, modifier = Modifier.fillMaxSize())

    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        // 键盘弹起来时把输入框顶上去：只用导航栏与键盘的并集，
        // 免得把系统栏重复算一遍，输入框和键盘之间留出空档
        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
      ProjectHeader(
        title = session.characterNames.joinToString("、").ifBlank { s["interactive.title"] },
        subtitle = listOfNotNull(
          session.environmentName.takeIf { it.isNotBlank() },
          InteractiveMode.clockLabel(session.clockMinutes),
          "${formatTokens(usage)}/${formatTokens(limit)}",
        ).joinToString(" · "),
        compressing = false,
        onBack = onBack,
        onOpenMonitor = { vm.showNotice(s["interactive.hint"]) },
        onOpenPanels = { drawerOpen = true },
        onOpenMenu = { menuOpen = true },
        menu = {
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(s["interactive.leave"]) },
              onClick = {
                menuOpen = false
                onBack()
              },
            )
          }
        },
      )

      // 时刻：精确到分，用户可以自己拨快拨慢；换天走「进入下一天」
      val currentDate = project.dates.firstOrNull { it.key == project.currentDateKey }
      ClockBar(
        minutes = session.clockMinutes,
        dateLabel = currentDate?.label?.trim().orEmpty(),
        onQuick = { delta -> vm.setInteractiveClock(session.clockMinutes + delta) },
        onJump = {
          clockDraft = InteractiveMode.clockLabel(session.clockMinutes)
          showClock = true
        },
        onNextDay = { vm.advanceInteractiveDay() },
      )

      // 立绘位：以后接 Live2D 只改这一块
      if (session.characterNames.isNotEmpty()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          session.characterNames.forEach { name ->
            Live2DSlot(name = name)
          }
        }
      }

      // 关系：用户自己定
      if (session.characterNames.isNotEmpty()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          session.characterNames.forEach { name ->
            val relation = session.relations[name].orEmpty()
            Text(
              text = if (relation.isBlank()) "$name：${s["interactive.relation.set"]}" else "$name：$relation",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier
                .clip(RoundedCornerShape(100))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
                .clickable {
                  relationTarget = name
                  relationDraft = relation
                }
                .padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }

      // 在场角色两两之间的关系：也由用户定，和「我和 TA」分开两排
      val pairs = pairsOf(session.characterNames)
      if (pairs.isNotEmpty()) {
        Text(
          text = s["interactive.relation.pair.section"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        FlowRow(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          pairs.forEach { (first, second) ->
            val key = InteractiveMode.pairKeyOf(first, second)
            val relation = session.pairRelations[key].orEmpty()
            val label = if (relation.isBlank()) {
              "$first ↔ $second：${s["interactive.relation.set"]}"
            } else {
              "$first ↔ $second：$relation"
            }
            Text(
              text = label,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier
                .clip(RoundedCornerShape(100))
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
                .clickable {
                  pairTarget = key
                  pairDraft = relation
                }
                .padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }

      if (session.characterNames.isEmpty()) {
        Text(
          text = s["interactive.noCast"],
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      LazyColumn(
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 12.dp),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
      ) {
        if (session.turns.isEmpty()) {
          item {
            Text(
              text = s["interactive.empty"],
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        items(session.turns, key = { it.id }) { turn ->
          TurnBlock(turn = turn)
        }
        if (streaming.isNotBlank()) {
          item {
            TurnBlock(
              turn = InteractiveTurn(
                id = "streaming",
                action = "",
                reactions = emptyList(),
                raw = streaming,
              ),
            )
          }
        }
      }

      controller.error?.let { reason ->
        Text(
          text = "${s["interactive.error"]}$reason",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
      }

      if (controller.busy) {
        LoadingHint(
          text = s["interactive.thinking"],
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
      ) {
        OutlinedTextField(
          value = input,
          onValueChange = { input = it },
          placeholder = { Text(s["interactive.action.hint"]) },
          modifier = Modifier.weight(1f),
          maxLines = 4,
          enabled = !controller.busy,
        )
        Spacer(Modifier.width(8.dp))
        IconButton(
          onClick = {
            val text = input.trim()
            if (text.isNotEmpty()) {
              input = ""
              controller.send(scene, session, config, text)
            }
          },
          enabled = !controller.busy && input.isNotBlank(),
        ) {
          Icon(Icons.AutoMirrored.Filled.Send, contentDescription = s["interactive.send"])
        }
      }
    }

    // 面板抽屉：和项目页同一套，人物 / 日期 / 插件 / 世界观都在里面
    AnimatedVisibility(
      visible = drawerOpen,
      enter = fadeIn(tween(200)),
      exit = fadeOut(tween(180)),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(Color(0x55000000))
          .clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
          ) { drawerOpen = false },
      )
    }
    AnimatedVisibility(
      visible = drawerOpen,
      enter = slideInHorizontally(spring(stiffness = Spring.StiffnessMediumLow)) { it },
      exit = slideOutHorizontally(tween(200)) { it },
      modifier = Modifier.align(Alignment.CenterEnd),
    ) {
      ProjectPanelDrawer(
        project = project,
        vm = vm,
        busy = controller.busy,
        currentTab = drawerTab,
        onSelectTab = { drawerTab = it },
        onClose = { drawerOpen = false },
        onOpenBackfill = { vm.showNotice(s["interactive.noBackfill"]) },
        onOpenLibrary = {
          drawerOpen = false
          onOpenLibrary()
        },
        onUseItem = { item -> input = (input.trim() + " " + formatItemText(item)).trim() },
        onJumpToMessage = { messageId ->
          vm.showNotice(s["interactive.jumpHint"].replace("%s", messageId.take(6)))
        },
      )
    }
  }

  relationTarget?.let { name ->
    AlertDialog(
      onDismissRequest = { relationTarget = null },
      title = { Text(s["interactive.relation.title"].replace("%s", name)) },
      text = {
        OutlinedTextField(
          value = relationDraft,
          onValueChange = { relationDraft = it },
          singleLine = true,
          label = { Text(s["interactive.relation.hint"]) },
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val updated = session.relations + (name to relationDraft.trim())
          vm.updateInteractiveSession(session.copy(relations = updated, updatedAt = System.currentTimeMillis()))
          relationTarget = null
        }) {
          Text(s["common.save"])
        }
      },
      dismissButton = {
        TextButton(onClick = { relationTarget = null }) {
          Text(s["common.cancel"])
        }
      },
    )
  }

  // 角色之间的关系：改成空就是删掉这一对
  pairTarget?.let { key ->
    val names = key.split('|')
    val title = if (names.size == 2) {
      s["interactive.relation.pair.title"]
        .replace("%s", names[0])
        .replace("%s", names[1])
    } else {
      s["interactive.relation.pair.title"].replace("%s", key).replace("%s", "")
    }
    AlertDialog(
      onDismissRequest = { pairTarget = null },
      title = { Text(title) },
      text = {
        OutlinedTextField(
          value = pairDraft,
          onValueChange = { pairDraft = it },
          singleLine = true,
          label = { Text(s["interactive.relation.pair.hint"]) },
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val updated = session.pairRelations + (key to pairDraft.trim())
          vm.updateInteractiveSession(session.copy(pairRelations = updated, updatedAt = System.currentTimeMillis()))
          pairTarget = null
        }) {
          Text(s["common.save"])
        }
      },
      dismissButton = {
        TextButton(onClick = { pairTarget = null }) {
          Text(s["common.cancel"])
        }
      },
    )
  }

  // 跳到指定时刻
  if (showClock) {
    AlertDialog(
      onDismissRequest = { showClock = false },
      title = { Text(s["interactive.time.title"]) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = clockDraft,
            onValueChange = { clockDraft = it },
            singleLine = true,
            label = { Text(s["interactive.time.hint"]) },
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(5 to "+5", 15 to "+15", 60 to "+60").forEach { (delta, label) ->
              Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                  .clip(RoundedCornerShape(100))
                  .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
                  .clickable { clockDraft = addMinutes(clockDraft, delta) }
                  .padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          val minutes = parseClock(clockDraft)
          if (minutes == null) {
            vm.showNotice(s["interactive.time.bad"])
          } else {
            vm.setInteractiveClock(minutes)
          }
          showClock = false
        }) {
          Text(s["common.save"])
        }
      },
      dismissButton = {
        TextButton(onClick = { showClock = false }) {
          Text(s["common.cancel"])
        }
      },
    )
  }
}

/**
 * 时刻条：今天是几号、现在是几点，拨快拨慢，跳到某个时刻，或者直接进入下一天。
 *
 * 时间精确到分：模型看到的【时间】里写的就是这一刻。
 * 「进入下一天」是互动页里唯一能跨天的入口：它会推进项目日期、
 * 让插件按新日期重算、并自动补一段过渡段把剧情接上。
 */
@Composable
private fun ClockBar(
  minutes: Int,
  dateLabel: String,
  onQuick: (Int) -> Unit,
  onJump: () -> Unit,
  onNextDay: () -> Unit,
) {
  val s = LocalStrings.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = listOfNotNull(
        dateLabel.takeIf { it.isNotBlank() },
        "${s["interactive.time.label"]} ${InteractiveMode.clockLabel(minutes)}",
      ).joinToString(" · "),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurface,
    )
    listOf(5 to s["interactive.time.plus5"], 15 to s["interactive.time.plus15"], 60 to s["interactive.time.plus1h"]).forEach { (delta, label) ->
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
          .clickable { onQuick(delta) }
          .padding(horizontal = 8.dp, vertical = 3.dp),
      )
    }
    Text(
      text = s["interactive.time.jump"],
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier
        .clip(RoundedCornerShape(100))
        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
        .clickable { onJump() }
        .padding(horizontal = 8.dp, vertical = 3.dp),
    )
    Text(
      text = s["interactive.day.next"],
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier
        .clip(RoundedCornerShape(100))
        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
        .clickable { onNextDay() }
        .padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

/** 「23:45」这样的写法解析成当天第几分钟；写错了就是空 */
internal fun parseClock(text: String): Int? {
  val parts = text.trim().split(":", "：", ".", "、")
  if (parts.size != 2) return null
  val hour = parts[0].trim().toIntOrNull() ?: return null
  val minute = parts[1].trim().toIntOrNull() ?: return null
  if (hour !in 0..23 || minute !in 0..59) return null
  return hour * 60 + minute
}

/** 在「23:45」上加几分钟 */
internal fun addMinutes(text: String, delta: Int): String {
  val base = parseClock(text) ?: return text
  return InteractiveMode.clockLabel(base + delta)
}

/**
 * 一轮互动：用户动作 + 各角色反应。
 *
 * 视觉重心放在模型写的内容上：用户的动作只是「我做了什么」的一句提示，
 * 用小号浅色字；角色说的话是正文，字号最大、颜色最深；
 * 角色名只是正文前面的一个前缀，不单独占一行，免得把正文拆散。
 */
@Composable
private fun TurnBlock(turn: InteractiveTurn) {
  val s = LocalStrings.current
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (turn.kind == "transition") {
      // 过渡段：不是谁的动作，是换日期时补出来的一段承接文字，标出来免得当成对话看
      Text(
        text = s["story.transition"],
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clip(RoundedCornerShape(100))
          .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(100))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      )
    }
    if (turn.action.isNotBlank()) {
      Text(
        text = "${s["interactive.you"]}：${turn.action}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    turn.reactions.forEach { reaction ->
      if (reaction.character.isBlank()) {
        // 旁白也是模型写的，一样用正文色，只是不带名字
        Text(
          text = reaction.text,
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
      } else {
        Text(
          text = buildAnnotatedString {
            withStyle(
              SpanStyle(
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
              ),
            ) {
              append(reaction.character)
            }
            if (reaction.expression.isNotBlank()) {
              withStyle(
                SpanStyle(
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  fontSize = 13.sp,
                ),
              ) {
                append("（${reaction.expression}）")
              }
            }
            append("：")
            append(reaction.text)
          },
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
    if (turn.reactions.isEmpty() && turn.raw.isNotBlank()) {
      Text(
        text = turn.raw,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

/**
 * 在场角色两两配对。
 *
 * 人数不定，组合会爆炸（八个人就是二十八对），
 * 所以只取前 [InteractiveMode.PAIR_LIMIT] 对，够用又不至于刷屏。
 */
private fun pairsOf(cast: List<String>): List<Pair<String, String>> {
  val names = cast.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
  val out = mutableListOf<Pair<String, String>>()
  for (i in names.indices) {
    for (j in (i + 1) until names.size) {
      out += names[i] to names[j]
      if (out.size >= InteractiveMode.PAIR_LIMIT) {
        return out
      }
    }
  }
  return out
}

/**
 * 立绘位：先放角色名首字。
 *
 * 以后接 Live2D 只改这一个 composable：把首字换成模型渲染的立绘，
 * 上面的反应文字照旧传给渲染器（表情字段已经有了）。
 */
@Composable
internal fun Live2DSlot(name: String, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .size(56.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = name.take(1),
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
