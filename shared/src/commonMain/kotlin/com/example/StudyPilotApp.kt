package com.example

import com.example.ui.theme.pressSqueeze
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.filled.EditNote
import com.example.ui.theme.AppStyle
import com.example.ui.theme.LocalAppStyle
import com.example.ui.FloatingTabWindow
import com.example.ui.GlassShell
import com.example.ui.WorkspaceLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import com.example.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.platform.PlatformBackHandler
import com.example.shared.resources.Res
import com.example.shared.resources.studypilot_logo
import com.example.ui.components.ActiveAlarmAlertDialog
import com.example.ui.screens.ActiveQuizScreen
import com.example.ui.screens.AiChatImportScreen
import com.example.ui.screens.AiTutorScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.ProgressScreen
import com.example.ui.screens.QuizScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TasksScreen
import com.example.ui.screens.TimetableScreen
import com.example.ui.screens.TopicsScreen
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.StudyPilotTheme
import com.example.ui.viewmodel.Screen
import com.example.ui.viewmodel.StudyPilotViewModel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyPilotApp(viewModel: StudyPilotViewModel) {
  val currentScreen by viewModel.currentScreen.collectAsState()
  val currentUser by viewModel.currentUser.collectAsState()
  val isAuthenticated by viewModel.isAuthenticated.collectAsState()
  val tasks by viewModel.tasks.collectAsState()
  val ringingAlarmSession by viewModel.ringingAlarmSession.collectAsState()
  val pendingTaskCount = tasks.count { !it.isCompleted }

  val snackbarHostState = remember { SnackbarHostState() }

  var quickAddTopicTrigger by remember { mutableStateOf(false) }
  var quickAddSessionTrigger by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    viewModel.snackbarMessage.collectLatest { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  // System back returns to the Dashboard from any other screen (the quiz has its own exit flow).
  PlatformBackHandler(enabled = currentScreen != Screen.Dashboard && currentScreen != Screen.ActiveQuiz) {
    viewModel.navigateTo(Screen.Dashboard)
  }

  val navItems = listOf(
    // One outlined set, so every icon has the same stroke and visual size.
    Triple(Screen.Dashboard, "Dashboard", Icons.Outlined.Dashboard),
    Triple(Screen.Timetable, "Timetable", Icons.Outlined.Schedule),
    Triple(Screen.Notes, "Notes", Icons.Outlined.EditNote),
    Triple(Screen.MyTopics, "Subjects", Icons.Outlined.Book),
    Triple(Screen.WeekendQuizzes, "Quizzes", Icons.Outlined.AutoAwesome),
    Triple(Screen.Progress, "Progress", Icons.AutoMirrored.Outlined.TrendingUp)
  )

  val isSubScreen = currentScreen == Screen.AiTutor ||
    currentScreen == Screen.Tasks ||
    currentScreen == Screen.Settings ||
    currentScreen == Screen.AiChatImport

  val screenTitle = when (currentScreen) {
    Screen.Login -> "Sign in"
    Screen.Dashboard -> "StudyPilot"
    Screen.Timetable -> "Timetable"
    Screen.MyTopics -> "Subjects"
    Screen.WeekendQuizzes -> "Quizzes"
    Screen.Progress -> "Progress"
    Screen.AiTutor -> "AI Tutor"
    Screen.Tasks -> "Tasks"
    Screen.Settings -> "Settings"
    Screen.ActiveQuiz -> "Quiz"
    Screen.AiChatImport -> "Memory"
    Screen.Notes -> "Notes"
  }

  // The alarm banner and the current screen; the same in every layout.
  val screenBody: @Composable () -> Unit = {
    Column(modifier = Modifier.fillMaxSize()) {
      ringingAlarmSession?.let { ringingSession ->
        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.errorContainer,
          shadowElevation = 0.dp,
          border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Default.NotificationsActive,
              contentDescription = "Alarm Ringing",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Alarm: ${ringingSession.subjectName}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "${ringingSession.topic} (${ringingSession.startTime})",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
              onClick = { viewModel.dismissAlarm() },
              colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
              ),
              shape = RoundedCornerShape(8.dp),
              contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              modifier = Modifier.heightIn(min = 40.dp).pressSqueeze()
            ) {
              Icon(
                imageVector = Icons.Default.AlarmOff,
                contentDescription = "Stop alarm",
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text("Stop", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
          }
        }
      }

      Box(Modifier.weight(1f).fillMaxWidth()) {
        ScreenContent(
          target = currentScreen,
          viewModel = viewModel,
          quickAddTopicTrigger = quickAddTopicTrigger,
          onClearQuickAddTopic = { quickAddTopicTrigger = false },
          quickAddSessionTrigger = quickAddSessionTrigger,
          onClearQuickAddSession = { quickAddSessionTrigger = false }
        )
      }
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isWideScreen = maxWidth >= 600.dp
    var layout by remember { mutableStateOf(WorkspaceLayout.SINGLE) }
    var extraPanes by remember { mutableStateOf(listOf(Screen.AiTutor, Screen.Notes, Screen.WeekendQuizzes)) }
    var floatingWindows by remember { mutableStateOf<List<FloatingTabWindow>>(emptyList()) }
    var nextFloatId by remember { mutableStateOf(1) }

    val paneScreens = listOf(currentScreen) + extraPanes
    val openFloating: (Screen) -> Unit = { screen ->
      val idx = floatingWindows.size
      floatingWindows = floatingWindows + FloatingTabWindow(
        id = nextFloatId++,
        screen = screen,
        xPx = 110f + (idx % 5) * 42f,
        yPx = 70f + (idx % 5) * 34f
      )
    }

    val renderTab: @Composable (Screen) -> Unit = { sec ->
      ScreenContent(
        target = sec,
        viewModel = viewModel,
        quickAddTopicTrigger = quickAddTopicTrigger,
        onClearQuickAddTopic = { quickAddTopicTrigger = false },
        quickAddSessionTrigger = quickAddSessionTrigger,
        onClearQuickAddSession = { quickAddSessionTrigger = false }
      )
    }

    // Desktop: the glass layout with sliding sidebar, Windows-style snap layouts, and movable floating tab windows.
    if (LocalAppStyle.current == AppStyle.Glass && isWideScreen && currentScreen != Screen.Login && currentScreen != Screen.ActiveQuiz) {
      GlassShell(
        viewModel = viewModel,
        currentScreen = currentScreen,
        pendingTaskCount = pendingTaskCount,
        snackbarHostState = snackbarHostState,
        layout = layout,
        paneScreens = paneScreens,
        floatingWindows = floatingWindows,
        onSelectLayout = { picked -> layout = picked },
        onChangePaneScreen = { idx, screen ->
          if (idx == 0) {
            viewModel.navigateTo(screen)
          } else {
            extraPanes = extraPanes.toMutableList().also { list ->
              if (idx - 1 in list.indices) list[idx - 1] = screen
            }
          }
        },
        onSwapPanes = { a, b ->
          val full = paneScreens.toMutableList()
          if (a in full.indices && b in full.indices) {
            val tmp = full[a]; full[a] = full[b]; full[b] = tmp
            if (full[0] != currentScreen) viewModel.navigateTo(full[0])
            extraPanes = full.drop(1)
          }
        },
        onPopOutPane = { idx ->
          val screen = paneScreens.getOrNull(idx) ?: currentScreen
          openFloating(screen)
          val remaining = paneScreens.filterIndexed { i, _ -> i != idx }
          if (remaining.isNotEmpty()) {
            if (remaining[0] != currentScreen) viewModel.navigateTo(remaining[0])
            extraPanes = (remaining.drop(1) + extraPanes).distinct().take(3).ifEmpty { listOf(Screen.AiTutor, Screen.Notes, Screen.WeekendQuizzes) }
          }
          layout = when (layout.paneCount) {
            4 -> WorkspaceLayout.ONE_PLUS_TWO
            3 -> WorkspaceLayout.SPLIT_EVEN
            else -> WorkspaceLayout.SINGLE
          }
        },
        onClosePane = { idx ->
          val remaining = paneScreens.filterIndexed { i, _ -> i != idx }
          if (remaining.isNotEmpty()) {
            if (remaining[0] != currentScreen) viewModel.navigateTo(remaining[0])
            val tail = remaining.drop(1)
            extraPanes = listOf(
              tail.getOrElse(0) { Screen.AiTutor },
              tail.getOrElse(1) { Screen.Notes },
              tail.getOrElse(2) { Screen.WeekendQuizzes }
            )
          }
          layout = when (layout.paneCount) {
            4 -> WorkspaceLayout.ONE_PLUS_TWO
            3 -> WorkspaceLayout.SPLIT_EVEN
            else -> WorkspaceLayout.SINGLE
          }
        },
        onOpenFloating = openFloating,
        onUpdateFloating = { updated ->
          floatingWindows = floatingWindows.map { if (it.id == updated.id) updated else it }
        },
        onBringFloatingToFront = { id ->
          val target = floatingWindows.firstOrNull { it.id == id }
          if (target != null && floatingWindows.lastOrNull()?.id != id) {
            floatingWindows = floatingWindows.filterNot { it.id == id } + target
          }
        },
        onCloseFloating = { id ->
          floatingWindows = floatingWindows.filterNot { it.id == id }
        },
        renderScreen = renderTab,
        content = screenBody
      )
      return@BoxWithConstraints
    }

    Row(modifier = Modifier.fillMaxSize()) {
      // Navigation rail on tablets and foldables, bottom bar on phones.
      if (isWideScreen && currentScreen != Screen.ActiveQuiz && currentScreen != Screen.Login) {
        NavigationRail(
          containerColor = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.primary,
          header = {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier.padding(top = 16.dp, bottom = 12.dp)
            ) {
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF17253B),
                modifier = Modifier
                  .size(42.dp)
                  .testTag("nav_rail_logo")
              ) {
                Image(
                  painter = painterResource(Res.drawable.studypilot_logo),
                  contentDescription = "StudyPilot Logo",
                  contentScale = ContentScale.Fit,
                  modifier = Modifier.fillMaxSize()
                )
              }
            }
          }
        ) {
          navItems.forEach { (screen, label, icon) ->
            val isSelected = currentScreen == screen
            NavigationRailItem(
              selected = isSelected,
              onClick = { viewModel.navigateTo(screen) },
              icon = {
                Icon(
                  imageVector = icon,
                  contentDescription = label
                )
              },
              label = {
                Text(
                  text = label,
                  fontSize = 11.sp,
                  fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              },
              colors = NavigationRailItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                indicatorColor = MaterialTheme.colorScheme.primaryContainer
              )
            )
          }
        }
      }

      Scaffold(
        modifier = Modifier.weight(1f),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
      if (LocalAppStyle.current == AppStyle.Glass) {
        // Phone, glass style: the serif page title and round glass buttons over the backdrop.
        if (currentScreen != Screen.ActiveQuiz && currentScreen != Screen.Login) {
          com.example.ui.GlassPhoneTopBar(viewModel, currentScreen, showBack = isSubScreen, pendingTaskCount = pendingTaskCount)
        }
      } else if (currentScreen != Screen.ActiveQuiz && currentScreen != Screen.Login) {
        CenterAlignedTopAppBar(
          title = {
            Text(
              text = screenTitle,
              style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
              ),
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          },
          colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface
          ),
          navigationIcon = {
            if (isSubScreen) {
              com.example.ui.theme.Hint("Back to Dashboard") { IconButton(onClick = { viewModel.navigateTo(Screen.Dashboard) }, modifier = Modifier.pressSqueeze()) {
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                  contentDescription = "Back to Dashboard",
                  tint = MaterialTheme.colorScheme.onSurface
                )
              } }
            }
          },
          actions = {
            IconButton(
              onClick = { viewModel.navigateTo(Screen.Tasks) }, modifier = Modifier.pressSqueeze()
            ) {
              Box(
                modifier = Modifier
                  .size(36.dp)
                  .clip(CircleShape)
                  .background(if (currentScreen == Screen.Tasks) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                contentAlignment = Alignment.Center
              ) {
                if (pendingTaskCount > 0 && currentScreen != Screen.Tasks) {
                  BadgedBox(
                    badge = {
                      Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                      ) {
                        Text(pendingTaskCount.toString(), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                      }
                    }
                  ) {
                    Icon(
                      imageVector = Icons.AutoMirrored.Filled.Assignment,
                      contentDescription = "Tasks",
                      tint = MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.size(20.dp)
                    )
                  }
                } else {
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.Assignment,
                    contentDescription = "Tasks",
                    tint = if (currentScreen == Screen.Tasks) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                  )
                }
              }
            }

            IconButton(
              onClick = { viewModel.navigateTo(Screen.Settings) }, modifier = Modifier.pressSqueeze()
            ) {
              Surface(
                shape = CircleShape,
                color = if (currentScreen == Screen.Settings) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(1.dp, if (currentScreen == Screen.Settings) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(34.dp)
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Text(
                    text = currentUser.avatarInitials,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp
                  )
                }
              }
            }
          }
        )
      }
    },
    bottomBar = {
      if (LocalAppStyle.current == AppStyle.Glass) {
        if (!isWideScreen && currentScreen != Screen.ActiveQuiz && currentScreen != Screen.Login) {
          com.example.ui.GlassPhoneNavBar(
            items = navItems.map { (screen, label, icon) -> Triple(screen, label, icon) },
            current = currentScreen,
            onSelect = { viewModel.navigateTo(it) }
          )
        }
      } else if (!isWideScreen && currentScreen != Screen.ActiveQuiz && currentScreen != Screen.Login) {
        NavigationBar(
          containerColor = MaterialTheme.colorScheme.surface,
          contentColor = MaterialTheme.colorScheme.primary,
          tonalElevation = 4.dp
        ) {
          navItems.forEach { (screen, label, icon) ->
            val isSelected = currentScreen == screen
            NavigationBarItem(
              selected = isSelected,
              onClick = { viewModel.navigateTo(screen) },
              icon = {
                Icon(
                  imageVector = icon,
                  contentDescription = label
                )
              },
              label = {
                Text(
                  text = label,
                  fontSize = 11.sp,
                  fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              },
              colors = NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                indicatorColor = MaterialTheme.colorScheme.primaryContainer
              )
            )
          }
        }
      }
    }
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 860.dp),
        contentAlignment = Alignment.TopCenter
      ) {
        screenBody()
      }
    }
  }
}

}

  // On every page and in both layouts (the desktop one returns early above): the quiz loading
  // screen and a ringing alarm.
  com.example.ui.screens.QuizPrepOverlay(viewModel)

  // An API key reached its limit or was rejected: warn and let the user choose which key to use instead.
  val keyAlert by viewModel.keyAlert.collectAsState()
  keyAlert?.let { alert ->
    var selectedKey by remember(alert.provider, alert.key) {
      mutableStateOf(alert.alternatives.firstOrNull { it.available } ?: alert.alternatives.firstOrNull())
    }
    androidx.compose.material3.AlertDialog(
      onDismissRequest = { viewModel.dismissKeyAlert() },
      icon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.WarningAmber, contentDescription = null) },
      title = { Text("API key limit") },
      text = {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(alert.message, style = MaterialTheme.typography.bodyMedium)
          if (alert.alternatives.isNotEmpty()) {
            Spacer(modifier = Modifier.padding(top = 12.dp))
            Text(
              "Use another API key instead:",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.padding(top = 6.dp))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
              verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
            ) {
              alert.alternatives.forEach { alt ->
                val isSelected = selectedKey?.key == alt.key && selectedKey?.provider == alt.provider
                Surface(
                  onClick = { selectedKey = alt },
                  shape = RoundedCornerShape(10.dp),
                  color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                  border = if (isSelected) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    else null,
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    androidx.compose.material3.RadioButton(
                      selected = isSelected,
                      onClick = { selectedKey = alt }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = alt.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                      )
                      Text(
                        text = alt.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (alt.available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                      )
                    }
                  }
                }
              }
            }
          }
        }
      },
      confirmButton = {
        val chosen = selectedKey
        if (chosen != null) {
          androidx.compose.material3.TextButton(
            onClick = { viewModel.switchToApiKey(chosen.provider, chosen.key, alert.provider) }
          ) { Text("Use selected key") }
        } else {
          androidx.compose.material3.TextButton(
            onClick = { viewModel.dismissKeyAlert(); viewModel.navigateTo(Screen.Settings) }
          ) { Text("Open settings") }
        }
      },
      dismissButton = {
        Row {
          if (alert.alternatives.isNotEmpty()) {
            androidx.compose.material3.TextButton(
              onClick = { viewModel.dismissKeyAlert(); viewModel.navigateTo(Screen.Settings) }
            ) { Text("Settings") }
          }
          androidx.compose.material3.TextButton(onClick = { viewModel.dismissKeyAlert() }) {
            Text(if (alert.alternatives.isNotEmpty()) "Keep Auto" else "OK")
          }
        }
      }
    )
  }

  ringingAlarmSession?.let { ringingSession ->
    ActiveAlarmAlertDialog(
      session = ringingSession,
      onDismiss = { viewModel.dismissAlarm() },
      onSnooze = { viewModel.snoozeAlarm(ringingSession, 5) },
      onStartSession = {
        viewModel.dismissAlarm()
        viewModel.openTutorForSubject(ringingSession.subjectId, "I'm starting my scheduled session on ${ringingSession.topic}.")
        viewModel.navigateTo(Screen.AiTutor)
      }
    )
  }
}

@Composable
private fun ScreenContent(
  target: Screen,
  viewModel: StudyPilotViewModel,
  quickAddTopicTrigger: Boolean,
  onClearQuickAddTopic: () -> Unit,
  quickAddSessionTrigger: Boolean,
  onClearQuickAddSession: () -> Unit
) {
  when (target) {
    Screen.Login -> {
      LoginScreen(
        viewModel = viewModel,
        onLoginSuccess = { viewModel.navigateTo(Screen.Dashboard) }
      )
    }
    Screen.Dashboard -> {
      DashboardScreen(
        viewModel = viewModel,
        onNavigate = { screen -> viewModel.navigateTo(screen) },
        onQuickAddTopic = { viewModel.navigateTo(Screen.MyTopics) },
        onQuickAddSession = { viewModel.navigateTo(Screen.Timetable) }
      )
    }
    Screen.Timetable -> {
      val openAddDialog = quickAddSessionTrigger
      LaunchedEffect(Unit) { onClearQuickAddSession() }
      if (LocalAppStyle.current == AppStyle.Glass) {
        com.example.ui.orbit.DesktopTimetable(viewModel = viewModel, showAddDialogOnInit = openAddDialog)
      } else {
        TimetableScreen(viewModel = viewModel, showAddDialogOnInit = openAddDialog)
      }
    }
    Screen.MyTopics -> {
      val openAddDialog = quickAddTopicTrigger
      LaunchedEffect(Unit) { onClearQuickAddTopic() }
      TopicsScreen(viewModel = viewModel, showAddDialogOnInit = openAddDialog)
    }
    Screen.WeekendQuizzes -> QuizScreen(viewModel = viewModel)
    Screen.ActiveQuiz -> ActiveQuizScreen(viewModel = viewModel)
    Screen.AiTutor -> AiTutorScreen(viewModel = viewModel)
    Screen.Progress -> ProgressScreen(viewModel = viewModel)
    Screen.Tasks -> TasksScreen(viewModel = viewModel)
    Screen.Settings -> SettingsScreen(viewModel = viewModel)
    Screen.Notes -> com.example.ui.screens.NotesScreen(viewModel = viewModel)
    Screen.AiChatImport -> AiChatImportScreen(viewModel = viewModel)
  }
}

