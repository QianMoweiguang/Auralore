package com.novel.demo.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.Item
import com.novel.demo.data.LibraryKind
import com.novel.demo.data.Project
import com.novel.demo.plugin.PluginBindings

/** 抽屉里的面板标签：key、名字、右上角那个条目数 */
internal data class PanelTabSpec(val key: String, val label: String, val count: Int)

/**
 * 项目页与互动页共用的面板标签。
 *
 * 日记与身体两个模块默认关着，跟着项目设置走；插件自己声明的面板排最后。
 */
@Composable
internal fun projectPanelTabs(project: Project): List<PanelTabSpec> {
  val s = LocalStrings.current
  return buildList {
    if (project.options.diary) add(PanelTabSpec("diary", s["tab.diary"], project.diary.size))
    if (project.options.body) add(PanelTabSpec("body", s["tab.body"], project.body.organs.size))
    add(PanelTabSpec("character", s["tab.character"], project.characters.size))
    add(PanelTabSpec("relation", s["tab.relation"], project.relations.size))
    add(PanelTabSpec("environment", s["tab.environment"], project.environments.size))
    add(PanelTabSpec("worldview", s["tab.worldview"], project.worldview.size))
    add(PanelTabSpec("date", s["tab.date"], project.dates.size))
    add(PanelTabSpec("item", s["tab.item"], project.items.size))
    add(PanelTabSpec("plugin", s["tab.plugin"], project.plugins.size))
    // 插件自己声明的面板：显示这个插件对被绑定角色做了什么
    project.plugins.filter { it.enabled }.forEach { spec ->
      spec.panels.forEach { panel ->
        add(
          PanelTabSpec(
            key = pluginPanelKey(spec.id, panel.id),
            label = panel.title.ifBlank { spec.name },
            count = PluginBindings.boundCharacters(project, spec).size,
          ),
        )
      }
    }
  }
}

/**
 * 右侧抽屉：正常模式的项目页与互动模式的互动页共用同一套面板。
 *
 * 两个页面看的是同一个项目，面板内容也就该是同一份：
 * 互动的时候想看一眼她现在的身体状态、或者临时加一个插件，
 * 不用退出互动回到项目页再折腾一遍。
 *
 * @param onUseItem 道具面板里点了「用」：项目页塞进输入框，互动页塞进动作框
 * @param onJumpToMessage 日期面板里点了某天：项目页跳到那条消息，互动页回项目页看
 */
@Composable
internal fun ProjectPanelDrawer(
  project: Project,
  vm: NovelViewModel,
  busy: Boolean,
  currentTab: String,
  initialFocusCalendarId: String? = null,
  onSelectTab: (String) -> Unit,
  onClose: () -> Unit,
  onOpenBackfill: () -> Unit,
  onOpenLibrary: () -> Unit,
  onUseItem: (Item) -> Unit,
  onJumpToMessage: (String) -> Unit,
) {
  // 人物面板里点了某个日历，这里记着，日期面板打开时切过去
  var focusCalendarId by remember { mutableStateOf(initialFocusCalendarId) }
  // 外面的页面也可能点名要切到某个日历（比如正文里点了某天的分隔线）
  LaunchedEffect(initialFocusCalendarId) {
    if (initialFocusCalendarId != null) {
      focusCalendarId = initialFocusCalendarId
    }
  }
  val tabs = projectPanelTabs(project)
  val active = if (tabs.any { it.key == currentTab }) currentTab else tabs.first().key
  PanelDrawer(
    project = project,
    tabs = tabs,
    currentTab = active,
    busy = busy,
    onSelectTab = onSelectTab,
    onClose = onClose,
    onOpenBackfill = onOpenBackfill,
    onOpenLibrary = onOpenLibrary,
    onToggleOption = { key, value -> vm.setOption(project.id, key, value) },
  ) { panel ->
    when (panel) {
      "diary" -> DiaryPane(
        project = project,
        onSaveDiary = { id, title, content -> vm.saveDiaryManual(project.id, id, title, content) },
        onDeleteDiary = { id -> vm.deleteDiaryManual(project.id, id) },
      )
      "body" -> BodyPane(project)
      "character" -> CharacterPane(
        project = project,
        onSaveCharacter = { id, name, role, summary, tags, organs ->
          vm.saveCharacterManual(project.id, id, name, role, summary, tags, organs)
        },
        onDeleteCharacter = { id -> vm.deleteCharacterManual(project.id, id) },
        onOpenCalendar = { calId ->
          focusCalendarId = calId
          onSelectTab("date")
        },
        onSaveToLibrary = { id -> vm.saveProjectPieceToLibrary(project.id, LibraryKind.CHARACTER, id) },
        onDiscussCreate = {
          onClose()
          vm.startCreate(project.id, LibraryKind.CHARACTER)
        },
      )
      "relation" -> RelationPane(
        project = project,
        onAddRelation = { from, to, label, description ->
          vm.addRelationManual(project.id, from, to, label, description)
        },
        onRemoveRelation = { relationId -> vm.removeRelationManual(project.id, relationId) },
        onUpdateRelation = { relationId, label, description ->
          vm.updateRelationManual(project.id, relationId, label, description)
        },
      )
      "environment" -> EnvironmentPane(
        project = project,
        onSaveToLibrary = { id -> vm.saveProjectPieceToLibrary(project.id, LibraryKind.ENVIRONMENT, id) },
        onDiscussCreate = {
          onClose()
          vm.startCreate(project.id, LibraryKind.ENVIRONMENT)
        },
        onSetCast = { environmentName, characterName, present ->
          vm.setEnvironmentCast(project.id, environmentName, characterName, present)
        },
        onUpdateDescription = { environmentId, description ->
          vm.updateEnvironmentDescription(project.id, environmentId, description)
        },
      )
      "worldview" -> WorldviewPane(
        project = project,
        onSaveWorldview = { id, name, content -> vm.saveWorldviewManual(project.id, id, name, content) },
        onDeleteWorldview = { id -> vm.deleteWorldviewManual(project.id, id) },
        onSaveToLibrary = { id -> vm.saveProjectPieceToLibrary(project.id, LibraryKind.BACKGROUND, id) },
        onDiscussCreate = {
          onClose()
          vm.startCreate(project.id, LibraryKind.BACKGROUND)
        },
      )
      "date" -> DatePane(
        project = project,
        initialCalendarId = focusCalendarId,
        onUpdateDateRecord = { key, label, note, setCurrent ->
          vm.updateDateRecordManual(project.id, key, label, note, setCurrent)
        },
        onUpdateColorMeaning = { calId, color, meaning ->
          vm.updateColorMeaningManual(project.id, calId, color, meaning)
        },
        onJump = { messageId ->
          onJumpToMessage(messageId)
          onClose()
        },
        onNextDay = { vm.advanceToNextDay(project.id) },
        onSkipToDate = { calId, year, month, day ->
          vm.skipToDate(project.id, calId, year, month, day)
        },
        onDismissAdvice = { vm.dismissDateAdvice(project.id) },
        busy = vm.streaming || vm.backfilling || vm.skippingDiaries || vm.writingTransition,
        // 换完日期模型还在补日记、写过渡段：转圈 + 说明，别让人以为按钮没按上
        busyLabel = when {
          vm.writingTransition -> LocalStrings.current["loading.transition"]
          vm.skippingDiaries -> LocalStrings.current["loading.diary"]
          else -> ""
        },
      )
      "item" -> ItemPane(
        project = project,
        onSaveItem = { id, name, status, desc -> vm.saveItemManual(project.id, id, name, status, desc) },
        onDeleteItem = { id -> vm.deleteItemManual(project.id, id) },
        onUse = { item ->
          onUseItem(item)
          onClose()
        },
      )
      "plugin" -> PluginPane(
        project = project,
        busy = busy || vm.pluginBusy,
        onToggle = { id, enabled -> vm.setPluginEnabled(project.id, id, enabled) },
        onToggleAsk = { id, enabled -> vm.setPluginAskEnabled(project.id, id, enabled) },
        onRun = { id -> vm.runPluginNow(project.id, id) },
        onRemove = { id -> vm.removePlugin(project.id, id) },
        onImportFile = { file -> vm.importPluginFile(project.id, file) },
        onAskAgent = { id, instruction -> vm.askAgentForPlugin(project.id, id, instruction) },
        onApprove = { id -> vm.approvePluginRevision(project.id, id) },
        onReject = { id -> vm.rejectPluginRevision(project.id, id) },
        onSaveToLibrary = { id -> vm.saveProjectPieceToLibrary(project.id, LibraryKind.PLUGIN, id) },
        conflict = vm.pluginImportConflict,
        onResolveConflict = { choice -> vm.resolvePluginImportConflict(choice) },
      )
      else -> {
        // 插件自己声明的面板
        val parts = panel.removePrefix(PLUGIN_PANEL_PREFIX).split("|")
        val spec = project.plugins.firstOrNull { it.id == parts.getOrNull(0) }
        val pluginPanel = spec?.panels?.firstOrNull { it.id == parts.getOrNull(1) }
        if (spec != null && pluginPanel != null) {
          PluginPanelPane(project = project, spec = spec, panel = pluginPanel)
        }
      }
    }
  }
}

/** 右侧抽屉：模块胶囊开关 + 带数量角标的面板切换 + AnimatedContent 平滑面板切换 */
@Composable
internal fun PanelDrawer(
  project: Project,
  tabs: List<PanelTabSpec>,
  currentTab: String,
  busy: Boolean,
  onSelectTab: (String) -> Unit,
  onClose: () -> Unit,
  onOpenBackfill: () -> Unit,
  onOpenLibrary: () -> Unit,
  onToggleOption: (String, Boolean) -> Unit,
  content: @Composable (String) -> Unit,
) {
  val s = LocalStrings.current
  Column(
    modifier = Modifier
      .fillMaxHeight()
      .fillMaxWidth(0.9f)
      .background(MaterialTheme.colorScheme.surface)
      .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp)
        .padding(start = 16.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(s["panel.title"], style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
      TextButton(onClick = onOpenLibrary) {
        Text(s["library.title"], style = MaterialTheme.typography.labelMedium)
      }
      TextButton(onClick = onOpenBackfill, enabled = !busy) {
        Text(s["panel.backfill"], style = MaterialTheme.typography.labelMedium)
      }
      IconButton(onClick = onClose) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = s["common.close"],
          modifier = Modifier.size(20.dp),
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 2.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ModuleChip(
        label = s["project.module.diary"],
        checked = project.options.diary,
        onClick = { onToggleOption("diary", !project.options.diary) },
      )
      ModuleChip(
        label = s["project.module.body"],
        checked = project.options.body,
        onClick = { onToggleOption("body", !project.options.body) },
      )
    }

    ActivePluginStrip(project)

    LazyRow(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 4.dp),
      contentPadding = PaddingValues(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      items(tabs.size) { index ->
        val spec = tabs[index]
        val selected = spec.key == currentTab
        Column(
          modifier = Modifier
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .clickable { onSelectTab(spec.key) }
            .padding(horizontal = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 8.dp),
          ) {
            Text(
              text = spec.label,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
              color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (spec.count > 0) {
              Spacer(Modifier.width(4.dp))
              Text(
                text = spec.count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                  .clip(RoundedCornerShape(100))
                  .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                  )
                  .padding(horizontal = 5.dp, vertical = 1.dp),
              )
            }
          }
          Box(
            modifier = Modifier
              .width(24.dp)
              .height(2.dp)
              .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
              ),
          )
        }
      }
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant),
    )

    AnimatedContent(
      targetState = currentTab,
      transitionSpec = {
        val fromIdx = tabs.indexOfFirst { it.key == initialState }
        val toIdx = tabs.indexOfFirst { it.key == targetState }
        val dir = if (toIdx >= fromIdx) 1 else -1
        (slideInHorizontally(tween(190)) { dir * it / 8 } + fadeIn(tween(180))) togetherWith
          (slideOutHorizontally(tween(170)) { -dir * it / 8 } + fadeOut(tween(140)))
      },
      modifier = Modifier.weight(1f),
      label = "drawer-tab-content",
    ) { tabKey ->
      content(tabKey)
    }
  }
}
