package com.novel.demo

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import com.novel.demo.app.AccountViewModel
import com.novel.demo.app.AuthStage
import com.novel.demo.app.BackupScheduler
import com.novel.demo.app.NovelViewModel
import com.novel.demo.data.SetupStage
import com.novel.demo.ui.LocalStrings
import com.novel.demo.ui.AuthWebScreen
import com.novel.demo.ui.CloudManageScreen
import com.novel.demo.ui.CreateScreen
import com.novel.demo.ui.GuidedSetupScreen
import com.novel.demo.ui.InteractiveScenePicker
import com.novel.demo.ui.InteractiveScreen
import com.novel.demo.ui.LibraryScreen
import com.novel.demo.ui.NovelTheme
import com.novel.demo.ui.ProfileScreen
import com.novel.demo.ui.ProjectListScreen
import com.novel.demo.ui.ProjectScreen
import com.novel.demo.ui.SettingsDialog
import com.novel.demo.ui.Strings
import com.novel.demo.ui.readPickedFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val viewModel: NovelViewModel by viewModels()
  private val account: AccountViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // 备份前先把还在排队的落盘写完，备份包读到的才是最新的一版
    account.flushBeforeBackup = { viewModel.flushSaves() }
    setContent {
      NovelApp(viewModel, account)
    }
    // 登录状态还在就把后台定时备份补登记一次（同一个任务号，重复登记只是覆盖）
    if (account.loggedIn && account.autoBackupEnabled) {
      BackupScheduler.schedule(this)
    }
    // 应用一直开着的时候每十分钟看一次：改完东西不切走，也不用等离开前台
    lifecycleScope.launch {
      while (isActive) {
        delay(AUTO_BACKUP_INTERVAL_MS)
        account.autoBackupNow()
      }
    }
  }

  override fun onStart() {
    super.onStart()
    account.autoBackupNow()
  }

  override fun onStop() {
    // 离开前台时再备份一次：写完就切走，这一下就是最后一次机会
    account.autoBackupNow()
    super.onStop()
  }

  private companion object {
    const val AUTO_BACKUP_INTERVAL_MS = 10 * 60 * 1000L
  }
}

@Composable
fun NovelApp(vm: NovelViewModel, account: AccountViewModel) {
  val settings = vm.settings
  NovelTheme(settings.themePreference) {
    CompositionLocalProvider(LocalStrings provides Strings(settings.locale)) {
      val s = LocalStrings.current
      val context = LocalContext.current
      val scope = rememberCoroutineScope()
      val snackbar = remember { SnackbarHostState() }
      var showSettings by remember { mutableStateOf(false) }
      var tab by remember { mutableStateOf(0) }
      var showLibrary by remember { mutableStateOf(false) }
      var libraryPickProjectId by remember { mutableStateOf<String?>(null) }
      var showAuthPage by remember { mutableStateOf(false) }
      var showCloudManage by remember { mutableStateOf(false) }
      val authWaiting = account.authStage as? AuthStage.Waiting

      // 互动分区是 app 级的独立分区：进这一页就把各项目里的人物整理出来
      LaunchedEffect(tab) {
        if (tab == 1) {
          vm.loadInteractiveScenes()
        }
      }

      // 授权一完成（或被取消），应用内的授权页自己关掉
      LaunchedEffect(authWaiting) {
        if (authWaiting == null) {
          showAuthPage = false
        }
      }

      LaunchedEffect(vm.notice) {
        vm.notice?.let { message ->
          snackbar.showSnackbar(message)
          vm.clearNotice()
        }
      }

      val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
      ) { uri: Uri? ->
        if (uri == null) {
          return@rememberLauncherForActivityResult
        }
        scope.launch {
          runCatching {
            val text = vm.exportText()
            context.contentResolver.openOutputStream(uri)?.use { stream ->
              stream.write(text.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("无法写入所选文件")
          }
            .onSuccess { vm.showNotice(s["settings.export.done"]) }
            .onFailure { error -> vm.showNotice(s["settings.export.failed"] + (error.message ?: error.toString())) }
        }
      }

      val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
      ) { uri: Uri? ->
        if (uri == null) {
          return@rememberLauncherForActivityResult
        }
        scope.launch {
          val picked = readPickedFile(context, uri)
          if (picked.text == null) {
            vm.showNotice(
              "读不到「${picked.name}」的内容" + (picked.error?.let { "：$it" }.orEmpty()) +
                "；换个文件管理器再选一次，或先把文件存到手机本地",
            )
            return@launch
          }
          runCatching { vm.importText(picked.text) }
            .onSuccess { count -> vm.showNotice(s["settings.import.done"].replace("%d", count.toString())) }
            .onFailure { error -> vm.showNotice(s["settings.import.failed"] + (error.message ?: error.toString())) }
        }
      }

      // 内层页面自己处理系统栏与键盘避让，这里不再重复消费 insets
      Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
      ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
          val activeId = vm.activeProject?.id
          AnimatedContent(
            targetState = activeId,
            transitionSpec = {
              if (targetState != null && initialState == null) {
                (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(220))) togetherWith
                  (slideOutHorizontally(tween(220)) { -it / 8 } + fadeOut(tween(180)))
              } else if (targetState == null && initialState != null) {
                (slideInHorizontally(tween(220)) { -it / 6 } + fadeIn(tween(200))) togetherWith
                  (slideOutHorizontally(tween(220)) { it / 5 } + fadeOut(tween(160)))
              } else {
                fadeIn(tween(180)) togetherWith fadeOut(tween(150))
              }
            },
            label = "screen-transition",
          ) { targetId ->
            val current = vm.activeProject?.takeIf { it.id == targetId }
            // 互动页也是独立的一个全屏页面：它打开的项目就是正在互动的那个项目
            val interactive = current?.let { project ->
              vm.interactiveSession?.takeIf { session -> session.projectId == project.id }
            }
            if (targetId == null || current == null) {
              BackHandler(enabled = tab != 0) { tab = 0 }
              Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f)) {
                  AnimatedContent(
                    targetState = tab,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                    label = "tab-transition",
                  ) { selected ->
                    when (selected) {
                      0 -> ProjectListScreen(vm = vm, onOpenSettings = { showSettings = true })
                      1 -> InteractiveScenePicker(
                        vm = vm,
                        scenes = vm.interactiveScenes,
                        lastSession = vm.lastInteractive,
                        onPick = { scene -> vm.openInteractive(scene) },
                        onResume = { session -> vm.resumeInteractive(session) },
                      )
                      else -> ProfileScreen(
                        vm = vm,
                        account = account,
                        onRestored = {
                          // 恢复是直接写盘完成的：项目、素材库与设置都要回到内存里
                          vm.reloadFromDisk()
                          vm.reloadLibrary()
                          vm.settings.reload()
                        },
                        onOpenLibrary = {
                          libraryPickProjectId = null
                          showLibrary = true
                        },
                        onOpenAuthPage = { showAuthPage = true },
                        onOpenCloudManage = { showCloudManage = true },
                      )
                    }
                  }
                }
                NavigationBar {
                  NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Outlined.Home, contentDescription = null) },
                    label = { Text(s["app.tab.home"]) },
                  )
                  NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Outlined.Forum, contentDescription = null) },
                    label = { Text(s["app.tab.interactive"]) },
                  )
                  NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                    label = { Text(s["app.tab.profile"]) },
                  )
                }
              }
            } else if (interactive != null) {
              // 互动页：和项目页一样占满整屏，面板也共用同一套
              BackHandler(enabled = true) { vm.closeInteractive() }
              InteractiveScreen(
                vm = vm,
                project = current,
                session = interactive,
                config = vm.modelConfig(),
                onBack = { vm.closeInteractive() },
                onOpenLibrary = {
                  libraryPickProjectId = current.id
                  showLibrary = true
                },
              )
            } else {
              // 新项目还没走完设定引导：只能继续和 AI 讨论，进不了创作页
              val guided = vm.guidedSession?.takeIf { it.projectId == current.id }
              if (SetupStage.isGuided(current.setupStage)) {
                LaunchedEffect(current.id) { vm.startGuided(current.id) }
                if (guided != null) {
                  BackHandler(enabled = true) {
                    vm.closeGuided()
                    vm.closeProject()
                  }
                  GuidedSetupScreen(
                    session = guided,
                    onSend = { text -> vm.sendGuided(text) },
                    onAdvance = { vm.advanceGuided() },
                    onDecline = { vm.declineGuidedStage() },
                    onGoToStage = { stage -> vm.goToGuidedStage(stage) },
                    onClose = {
                      vm.closeGuided()
                      vm.closeProject()
                    },
                  )
                } else {
                  Box(modifier = Modifier.fillMaxSize())
                }
              } else {
                ProjectScreen(
                  vm = vm,
                  project = current,
                  onOpenSettings = { showSettings = true },
                  onOpenLibrary = {
                    libraryPickProjectId = current.id
                    showLibrary = true
                  },
                )
              }
            }
          }

          if (showLibrary) {
            BackHandler(enabled = true) { showLibrary = false }
            LibraryScreen(
              vm = vm,
              onBack = { showLibrary = false },
              pickProjectId = libraryPickProjectId,
            )
          }

          if (showCloudManage) {
            BackHandler(enabled = true) { showCloudManage = false }
            CloudManageScreen(
              account = account,
              onClose = { showCloudManage = false },
              // 本机项目里的人名：搜云端时也能按人名找出她在哪个项目里
              localNames = remember(vm.projects) {
                vm.projects.associate { it.id to it.searchableNames }
              },
            )
          }

          vm.createSession?.let { session ->
            BackHandler(enabled = true) { vm.closeCreate() }
            CreateScreen(
              session = session,
              onSend = { text -> vm.sendCreate(text) },
              onClose = { vm.closeCreate() },
            )
          }

          if (showAuthPage && authWaiting != null) {
            AuthWebScreen(
              userCode = authWaiting.userCode,
              verificationUri = authWaiting.verificationUri,
              remainingSeconds = authWaiting.remainingSeconds,
              onCopyCode = {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                  as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Auralore", authWaiting.userCode))
                vm.showNotice(s["profile.copied"])
              },
              onClose = { showAuthPage = false },
            )
          }
        }
      }

      if (showSettings) {
        SettingsDialog(
          vm = vm,
          onDismiss = { showSettings = false },
          onExport = { exportLauncher.launch("novel-projects.json") },
          onImport = { importLauncher.launch(arrayOf("*/*")) },
        )
      }
    }
  }
}
