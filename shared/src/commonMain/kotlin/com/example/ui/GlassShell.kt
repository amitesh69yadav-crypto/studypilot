package com.example.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuOpen
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.graphicsLayer
import com.example.ui.theme.pressable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shared.resources.Res
import com.example.shared.resources.studypilot_logo
import com.example.ui.theme.GlassColors
import com.example.ui.theme.LocalGlass
import com.example.ui.theme.glass
import com.example.ui.viewmodel.Screen
import com.example.ui.viewmodel.StudyPilotViewModel
import org.jetbrains.compose.resources.painterResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The desktop layout: a frosted sidebar with the wordmark, the pages and a small streak card, and a
 * page header with a serif title, its one-line purpose and round glass buttons.
 */
@Composable
fun GlassShell(
  viewModel: StudyPilotViewModel,
  currentScreen: Screen,
  pendingTaskCount: Int,
  snackbarHostState: SnackbarHostState,
  layout: WorkspaceLayout = WorkspaceLayout.SINGLE,
  paneScreens: List<Screen> = listOf(currentScreen, Screen.AiTutor, Screen.Notes, Screen.WeekendQuizzes),
  floatingWindows: List<FloatingTabWindow> = emptyList(),
  onSelectLayout: (WorkspaceLayout) -> Unit = {},
  onChangePaneScreen: (Int, Screen) -> Unit = { _, _ -> },
  onSwapPanes: (Int, Int) -> Unit = { _, _ -> },
  onPopOutPane: (Int) -> Unit = {},
  onClosePane: (Int) -> Unit = {},
  onOpenFloating: (Screen) -> Unit = {},
  onUpdateFloating: (FloatingTabWindow) -> Unit = {},
  onBringFloatingToFront: (Int) -> Unit = {},
  onCloseFloating: (Int) -> Unit = {},
  renderScreen: (@Composable (Screen) -> Unit)? = null,
  content: @Composable () -> Unit
) {
  val glass = LocalGlass.current ?: return
  var sidebarExpanded by remember { mutableStateOf(true) }
  val sidebarWidth by animateDpAsState(
    targetValue = if (sidebarExpanded) 224.dp else 0.dp,
    animationSpec = com.example.ui.theme.motion(com.example.ui.theme.Motion.sheet())
  )
  val isMultiPane = layout != WorkspaceLayout.SINGLE && renderScreen != null

  Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize()) {
      if (sidebarWidth > 0.dp) {
        Box(Modifier.width(sidebarWidth).fillMaxHeight().clipToBounds()) {
          Box(Modifier.width(224.dp).fillMaxHeight()) {
            Sidebar(
              viewModel = viewModel,
              current = currentScreen,
              pendingTasks = pendingTaskCount,
              glass = glass,
              onOpenFloating = if (renderScreen != null) onOpenFloating else null
            )
          }
        }
      }
      // Header and page share one centred column, so their edges line up at any window width.
      Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
        Column(
          Modifier
            .then(if (isMultiPane || !sidebarExpanded) Modifier else Modifier.widthIn(max = 1240.dp))
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(
              start = if (isMultiPane) 8.dp else 20.dp,
              end = if (isMultiPane) 8.dp else 20.dp,
              top = if (isMultiPane) 10.dp else 20.dp,
              bottom = 20.dp
            )
        ) {
          // Pages inset their content by 16dp; the header matches so left/right edges line up cleanly.
          // Pages can hand controls up into the header; they're cleared when the page leaves.
          val headerControls = remember(currentScreen) { mutableStateOf<(@Composable () -> Unit)?>(null) }
          Box(Modifier.padding(horizontal = if (isMultiPane) 0.dp else 16.dp)) {
            PageHeader(
              viewModel = viewModel,
              current = currentScreen,
              glass = glass,
              controls = headerControls.value,
              sidebarExpanded = sidebarExpanded,
              onToggleSidebar = { sidebarExpanded = !sidebarExpanded },
              layout = layout,
              onSelectLayout = onSelectLayout,
              onOpenFloating = if (renderScreen != null) onOpenFloating else null
            )
          }
          Spacer(Modifier.height(if (isMultiPane) 6.dp else 14.dp))
          val enter = remember(currentScreen) { androidx.compose.animation.core.Animatable(0f) }
          val reduceMotion = com.example.ui.theme.LocalSystemAccessibility.current.reduceMotion
          androidx.compose.runtime.LaunchedEffect(currentScreen) {
            enter.animateTo(1f, if (reduceMotion) com.example.ui.theme.Motion.fade() else com.example.ui.theme.Motion.sheet())
          }
          if (!isMultiPane) {
            Box(
              Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer {
                  alpha = 0.35f + 0.65f * enter.value
                  translationY = if (reduceMotion) 0f else (1f - enter.value) * 8.dp.toPx()
                }
            ) {
              CompositionLocalProvider(LocalHeaderControls provides headerControls) { content() }
            }
          } else {
            TiledWorkspaceGrid(
              layout = layout,
              paneScreens = paneScreens,
              glass = glass,
              onChangePaneScreen = onChangePaneScreen,
              onSwapPanes = onSwapPanes,
              onPopOutPane = onPopOutPane,
              onClosePane = onClosePane,
              renderScreen = renderScreen!!,
              primaryContent = {
                CompositionLocalProvider(LocalHeaderControls provides null) { content() }
              },
              modifier = Modifier.weight(1f).fillMaxWidth()
            )
          }
        }
      }
    }
    if (renderScreen != null && floatingWindows.isNotEmpty()) {
      FloatingWindowsLayer(
        windows = floatingWindows,
        onUpdate = onUpdateFloating,
        onBringToFront = onBringFloatingToFront,
        onClose = onCloseFloating,
        renderScreen = renderScreen
      )
    }
    SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
  }
}

private class NavEntry(val screen: Screen, val label: String, val icon: ImageVector)

private val mainPages = listOf(
  NavEntry(Screen.Dashboard, "Dashboard", Icons.Default.WbSunny),
  NavEntry(Screen.Timetable, "Timetable", Icons.Default.Schedule),
  NavEntry(Screen.Notes, "Notes", Icons.Default.EditNote),
  NavEntry(Screen.MyTopics, "Subjects", Icons.Default.Book),
  NavEntry(Screen.WeekendQuizzes, "Quizzes", Icons.Default.AutoAwesome),
  NavEntry(Screen.Progress, "Progress", Icons.AutoMirrored.Filled.TrendingUp)
)

private val toolPages = listOf(
  NavEntry(Screen.AiTutor, "Tutor", Icons.Default.Psychology),
  NavEntry(Screen.AiChatImport, "Memory", Icons.Default.Forum),
  NavEntry(Screen.Tasks, "Tasks", Icons.AutoMirrored.Filled.Assignment),
  NavEntry(Screen.Settings, "Settings", Icons.Default.Settings)
)

@Composable
private fun Sidebar(
  viewModel: StudyPilotViewModel,
  current: Screen,
  pendingTasks: Int,
  glass: GlassColors,
  onOpenFloating: ((Screen) -> Unit)? = null
) {
  val streak by viewModel.studyStreak.collectAsState()
  val display = MaterialTheme.typography.displaySmall.fontFamily
  Column(
    Modifier
      .width(224.dp)
      .fillMaxHeight()
      .background(glass.fill.copy(alpha = glass.fill.alpha * 0.6f))
      .padding(horizontal = 14.dp, vertical = 20.dp)
  ) {
    // Wordmark: the logo, the name in the serif, and a small tracked tagline.
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
      Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF17253B))) {
        Image(painterResource(Res.drawable.studypilot_logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
      }
      Spacer(Modifier.width(10.dp))
      Column {
        Text("StudyPilot", fontFamily = display, fontSize = 22.sp, color = glass.text, letterSpacing = (-0.2).sp, lineHeight = 24.sp)
        Text(
          "PLAN · STUDY · RECALL",
          fontSize = 9.5.sp,
          fontWeight = FontWeight.SemiBold,
          letterSpacing = 1.4.sp,
          color = glass.muted,
          modifier = Modifier.padding(top = 3.dp)
        )
      }
    }

    Spacer(Modifier.height(26.dp))
    mainPages.forEach { entry ->
      NavItem(
        entry = entry,
        selected = current == entry.screen,
        glass = glass,
        onOpenFloating = onOpenFloating?.let { fn -> { fn(entry.screen) } }
      ) { viewModel.navigateTo(entry.screen) }
    }
    Text(
      "TOOLS",
      fontSize = 10.5.sp,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 1.5.sp,
      color = glass.muted,
      modifier = Modifier.padding(start = 14.dp, top = 20.dp, bottom = 6.dp)
    )
    toolPages.forEach { entry ->
      NavItem(
        entry = entry,
        selected = current == entry.screen,
        glass = glass,
        badge = if (entry.screen == Screen.Tasks && pendingTasks > 0) pendingTasks.toString() else null,
        onOpenFloating = onOpenFloating?.let { fn -> { fn(entry.screen) } }
      ) {
        viewModel.navigateTo(entry.screen)
      }
    }

    Spacer(Modifier.weight(1f))

    // A quiet card at the bottom: the study streak, in the serif.
    Column(
      Modifier
        .fillMaxWidth()
        .pressable({ viewModel.navigateTo(Screen.Progress) }) { glass(RoundedCornerShape(20.dp), glass) }
        .padding(14.dp)
    ) {
      Icon(Icons.Default.LocalFireDepartment, contentDescription = null, tint = glass.text, modifier = Modifier.size(18.dp))
      Spacer(Modifier.height(10.dp))
      Text("Study a little,\nevery day.", fontFamily = display, fontSize = 16.sp, lineHeight = 20.sp, color = glass.text)
      Spacer(Modifier.height(6.dp))
      Text(
        if (streak > 0) "$streak-day streak" else "Start your streak today",
        fontSize = 12.sp,
        color = glass.muted
      )
      Spacer(Modifier.height(10.dp))
      Box(Modifier.width(28.dp).height(1.5.dp).background(glass.text.copy(alpha = 0.5f)))
    }
  }
}

@Composable
private fun NavItem(
  entry: NavEntry,
  selected: Boolean,
  glass: GlassColors,
  badge: String? = null,
  onOpenFloating: (() -> Unit)? = null,
  onClick: () -> Unit
) {
  val shape = RoundedCornerShape(16.dp)
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp)
      .height(42.dp)
      .pressable(onClick) { then(if (selected) Modifier.glass(shape, glass, glass.selected) else Modifier.clip(shape)) }
      .padding(start = 14.dp, end = 8.dp)
  ) {
    Icon(entry.icon, contentDescription = null, tint = glass.text, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(12.dp))
    Text(entry.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = glass.text, modifier = Modifier.weight(1f), maxLines = 1)
    if (badge != null) {
      Box(
        Modifier.clip(CircleShape).background(glass.ink).padding(horizontal = 7.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
      ) {
        Text(badge, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = glass.onInk)
      }
      Spacer(Modifier.width(4.dp))
    }
    onOpenFloating?.let { openFloat ->
      Box(
        modifier = Modifier
          .size(22.dp)
          .clip(CircleShape)
          .clickable(onClick = openFloat),
        contentAlignment = Alignment.Center
      ) {
        Icon(Icons.Default.Add, contentDescription = "Open ${entry.label} as movable window", tint = glass.muted, modifier = Modifier.size(15.dp))
      }
    }
  }
}

@Composable
private fun PageHeader(
  viewModel: StudyPilotViewModel,
  current: Screen,
  glass: GlassColors,
  controls: (@Composable () -> Unit)?,
  sidebarExpanded: Boolean = true,
  onToggleSidebar: () -> Unit = {},
  layout: WorkspaceLayout = WorkspaceLayout.SINGLE,
  onSelectLayout: (WorkspaceLayout) -> Unit = {},
  onOpenFloating: ((Screen) -> Unit)? = null
) {
  // In a smaller window the page's controls move to their own row under the title, rather than being
  // squeezed until their labels wrap.
  androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    val showDate = maxWidth >= 680.dp
    if (controls != null && maxWidth < 760.dp) {
      Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeaderRow(viewModel, current, glass, null, sidebarExpanded, onToggleSidebar, layout, onSelectLayout, onOpenFloating, showDate)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { controls() }
      }
    } else {
      PageHeaderRow(viewModel, current, glass, controls, sidebarExpanded, onToggleSidebar, layout, onSelectLayout, onOpenFloating, showDate)
    }
  }
}

@Composable
private fun PageHeaderRow(
  viewModel: StudyPilotViewModel,
  current: Screen,
  glass: GlassColors,
  controls: (@Composable () -> Unit)?,
  sidebarExpanded: Boolean = true,
  onToggleSidebar: () -> Unit = {},
  layout: WorkspaceLayout = WorkspaceLayout.SINGLE,
  onSelectLayout: (WorkspaceLayout) -> Unit = {},
  onOpenFloating: ((Screen) -> Unit)? = null,
  showDate: Boolean = true
) {
  val user by viewModel.currentUser.collectAsState()
  val (title, subtitle) = pageTitle(current)
  var snapMenuOpen by remember { mutableStateOf(false) }
  // One fixed-height title row on every page (menu, title, the page's own controls, the right-hand
  // buttons, all centred on the same line), then the subtitle on one line under the title. The header
  // is the same height everywhere, so every page's content starts at the same place.
  Column(Modifier.fillMaxWidth()) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(HeaderRowHeight)) {
    // Slide button sits flush with the 16dp content edge and optically centered on the display title.
    Row(
      if (controls == null) Modifier.weight(1f) else Modifier.widthIn(max = 380.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      GlassCircleButton(
        icon = if (sidebarExpanded) Icons.Default.MenuOpen else Icons.Default.Menu,
        description = if (sidebarExpanded) "Hide sidebar" else "Show sidebar",
        glass = glass,
        size = 34.dp,
        modifier = Modifier.offset(y = 2.dp),
        onClick = onToggleSidebar
      )
      Spacer(Modifier.width(12.dp))
      Text(title, style = MaterialTheme.typography.displaySmall, color = glass.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    // A page's own controls (tabs, view switch, week navigation) use the free space beside the title.
    if (controls != null) {
      Spacer(Modifier.width(20.dp))
      Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { controls() }
      Spacer(Modifier.width(16.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      // Today's date, as a glass pill, when the page leaves room for it.
      if (controls == null && showDate) Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .height(36.dp)
          .glass(CircleShape, glass)
          .padding(horizontal = 14.dp)
      ) {
        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = glass.text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault()).format(Date()), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = glass.text)
      }
      if (onOpenFloating != null) {
        Box {
          GlassCircleButton(
            icon = Icons.Default.ViewColumn,
            description = "Snap layouts & movable windows",
            glass = glass,
            size = 36.dp,
            onClick = { snapMenuOpen = true }
          )
          SnapLayoutMenu(
            expanded = snapMenuOpen,
            currentLayout = layout,
            glass = glass,
            onDismiss = { snapMenuOpen = false },
            onSelectLayout = onSelectLayout,
            onOpenFloating = onOpenFloating
          )
        }
      }
      GlassCircleButton(
        icon = if (glass.dark) Icons.Default.LightMode else Icons.Default.DarkMode,
        description = if (glass.dark) "Light mode" else "Dark mode",
        glass = glass,
        size = 36.dp
      ) { viewModel.setThemeMode(if (glass.dark) "light" else "dark") }
      Box(
        Modifier
          .size(36.dp)
          .pressable({ viewModel.navigateTo(Screen.Settings) }) { glass(CircleShape, glass, if (current == Screen.Settings) glass.selected else glass.fill) },
        contentAlignment = Alignment.Center
      ) {
        Text(user.avatarInitials, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = glass.text)
      }
    }
  }
  if (subtitle.isNotBlank()) {
    Text(
      subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = glass.muted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = 46.dp)
    )
  }
  }
}

/** The header's title row: the display title, the page's tabs and the round buttons share this line. */
private val HeaderRowHeight = 44.dp

/** A round frosted icon button, like the ones along the top of the page. */
@Composable
fun GlassCircleButton(
  icon: ImageVector,
  description: String,
  glass: GlassColors,
  size: Dp = 40.dp,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  // Its label shows on hover: the first after a short wait, the next ones at once.
  com.example.ui.theme.Hint(description, modifier) {
    Box(
      Modifier
        .size(size)
        .pressable(onClick) { glass(CircleShape, glass) },
      contentAlignment = Alignment.Center
    ) {
      Icon(icon, contentDescription = description, tint = glass.text, modifier = Modifier.size(17.dp))
    }
  }
}

private fun pageTitle(screen: Screen): Pair<String, String> = when (screen) {
  Screen.Dashboard -> "Dashboard" to "What's on now, what's next, and what you've learned lately."
  Screen.Timetable -> "Timetable" to "Classes, study blocks and alarms, day by day."
  Screen.MyTopics -> "Subjects" to "What you've studied, filed under your subjects."
  Screen.WeekendQuizzes -> "Quizzes" to "Multiple choice from everything you've stored, new questions each time."
  Screen.Progress -> "Progress" to "What you've covered, how it's going, and what needs review."
  Screen.AiTutor -> "Tutor" to "Ask anything; answers draw on your own notes and chats."
  Screen.AiChatImport -> "Memory" to "Knowledge synced from connected apps, scanned files, and imported chats."
  Screen.Notes -> "Notes" to "Your own notes, your tutor's answers, and what your imported chats covered."
  Screen.Tasks -> "Tasks" to "Assignments, exams and to-dos."
  Screen.Settings -> "Settings" to "Profile, appearance, AI, and your phone."
  Screen.ActiveQuiz -> "Quiz" to ""
  Screen.Login -> "Sign in" to ""
}

/** Where a page can put controls into the desktop page header; null on the phone. */
val LocalHeaderControls = staticCompositionLocalOf<MutableState<(@Composable () -> Unit)?>?> { null }

/**
 * Shows [content] in the page header beside the title, on the desktop. Returns false when there's no
 * header to put it in (the phone), so the page draws the controls itself.
 */
@Composable
fun HeaderControls(content: @Composable () -> Unit): Boolean {
  val slot = LocalHeaderControls.current ?: return false
  val latest by rememberUpdatedState(content)
  DisposableEffect(slot) {
    slot.value = { latest() }
    onDispose { slot.value = null }
  }
  return true
}

/** The phone's page header in the glass style: the page title in the serif and round glass buttons. */
@Composable
fun GlassPhoneTopBar(viewModel: StudyPilotViewModel, current: Screen, showBack: Boolean, pendingTaskCount: Int) {
  val glass = LocalGlass.current ?: return
  val user by viewModel.currentUser.collectAsState()
  val (title, _) = pageTitle(current)
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .statusBarsPadding()
      .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp)
  ) {
    if (showBack) {
      GlassCircleButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", glass) { viewModel.navigateTo(Screen.Dashboard) }
      Spacer(Modifier.width(12.dp))
    }
    Text(
      title,
      style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp, lineHeight = 36.sp),
      color = glass.text,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f)
    )
    Box {
      GlassCircleButton(Icons.AutoMirrored.Filled.Assignment, "Tasks", glass) { viewModel.navigateTo(Screen.Tasks) }
      if (pendingTaskCount > 0 && current != Screen.Tasks) {
        Box(
          Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(glass.ink),
          contentAlignment = Alignment.Center
        ) {
          Text(if (pendingTaskCount > 9) "9+" else pendingTaskCount.toString(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = glass.onInk)
        }
      }
    }
    Spacer(Modifier.width(8.dp))
    Box(
      Modifier
        .size(40.dp)
        .pressable({ viewModel.navigateTo(Screen.Settings) }) { glass(CircleShape, glass, if (current == Screen.Settings) glass.selected else glass.fill) },
      contentAlignment = Alignment.Center
    ) {
      Text(user.avatarInitials, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = glass.text)
    }
  }
}

/** The phone's navigation: a floating glass bar with the selected page on a lighter pill. */
@Composable
fun GlassPhoneNavBar(items: List<Triple<Screen, String, ImageVector>>, current: Screen, onSelect: (Screen) -> Unit) {
  val glass = LocalGlass.current ?: return
  Box(
    Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp)
  ) {
    Row(
      Modifier
        .fillMaxWidth()
        .height(58.dp)
        .glass(RoundedCornerShape(29.dp), glass)
        .padding(6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      items.forEach { (screen, label, icon) ->
        val selected = screen == current
        Column(
          Modifier
            .weight(1f)
            .fillMaxHeight()
            .pressable({ onSelect(screen) }) {
              clip(RoundedCornerShape(23.dp)).then(if (selected) Modifier.background(glass.selected) else Modifier)
            },
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center
        ) {
          // Icons only; the label is still read out by screen readers.
          Icon(icon, contentDescription = label, tint = if (selected) glass.text else glass.muted, modifier = Modifier.size(26.dp).opticalSize(icon))
        }
      }
    }
  }
}
