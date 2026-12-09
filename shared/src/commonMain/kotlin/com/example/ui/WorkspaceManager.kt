package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.ui.theme.GlassColors
import com.example.ui.theme.LocalGlass
import com.example.ui.theme.dialogBackground
import com.example.ui.theme.glass
import com.example.ui.viewmodel.Screen
import kotlin.math.roundToInt

/** Windows 11-style snap layouts available inside the single StudyPilot workspace. */
enum class WorkspaceLayout(val paneCount: Int, val label: String) {
  SINGLE(1, "Single"),
  SPLIT_EVEN(2, "50 / 50"),
  SPLIT_WIDE(2, "65 / 35"),
  THREE_COLS(3, "3 Columns"),
  ONE_PLUS_TWO(3, "1 + 2 Split"),
  QUAD_GRID(4, "2 × 2 Grid")
}

data class FloatingTabWindow(
  val id: Int,
  val screen: Screen,
  val xPx: Float = 80f,
  val yPx: Float = 60f,
  val widthDp: Dp = 560.dp,
  val heightDp: Dp = 480.dp,
  val minimized: Boolean = false,
  val maximized: Boolean = false
)

val workspaceScreens: List<Pair<Screen, String>> = listOf(
  Screen.Dashboard to "Dashboard",
  Screen.Timetable to "Timetable",
  Screen.Notes to "Notes",
  Screen.MyTopics to "Subjects",
  Screen.WeekendQuizzes to "Quizzes",
  Screen.Progress to "Progress",
  Screen.AiTutor to "Tutor",
  Screen.AiChatImport to "Memory",
  Screen.Tasks to "Tasks",
  Screen.Settings to "Settings"
)

fun screenShortName(screen: Screen): String =
  workspaceScreens.firstOrNull { it.first == screen }?.second ?: screen.title

/**
 * Windows 11-style Snap Layout picker popup + "+ Floating window" trigger, shown in the header.
 */
@Composable
fun SnapLayoutMenu(
  expanded: Boolean,
  currentLayout: WorkspaceLayout,
  glass: GlassColors,
  onDismiss: () -> Unit,
  onSelectLayout: (WorkspaceLayout) -> Unit,
  onOpenFloating: (Screen) -> Unit
) {
  DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
    modifier = Modifier.background(dialogBackground(MaterialTheme.colorScheme.surface)).padding(8.dp)
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(304.dp).padding(6.dp)) {
      Text(
        "Snap layouts",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface
      )
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LayoutThumbnail(WorkspaceLayout.SINGLE, currentLayout == WorkspaceLayout.SINGLE, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.SINGLE); onDismiss()
        }
        LayoutThumbnail(WorkspaceLayout.SPLIT_EVEN, currentLayout == WorkspaceLayout.SPLIT_EVEN, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.SPLIT_EVEN); onDismiss()
        }
        LayoutThumbnail(WorkspaceLayout.SPLIT_WIDE, currentLayout == WorkspaceLayout.SPLIT_WIDE, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.SPLIT_WIDE); onDismiss()
        }
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LayoutThumbnail(WorkspaceLayout.THREE_COLS, currentLayout == WorkspaceLayout.THREE_COLS, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.THREE_COLS); onDismiss()
        }
        LayoutThumbnail(WorkspaceLayout.ONE_PLUS_TWO, currentLayout == WorkspaceLayout.ONE_PLUS_TWO, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.ONE_PLUS_TWO); onDismiss()
        }
        LayoutThumbnail(WorkspaceLayout.QUAD_GRID, currentLayout == WorkspaceLayout.QUAD_GRID, Modifier.weight(1f)) {
          onSelectLayout(WorkspaceLayout.QUAD_GRID); onDismiss()
        }
      }
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth().clickable {
          onOpenFloating(Screen.AiTutor)
          onDismiss()
        }
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("Open floating movable tab", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@Composable
private fun LayoutThumbnail(
  layout: WorkspaceLayout,
  selected: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
  val tileFill = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .border(1.5.dp, borderColor, RoundedCornerShape(10.dp))
      .clickable(onClick = onClick)
      .padding(6.dp)
  ) {
    Box(Modifier.fillMaxWidth().height(38.dp)) {
      val shape = RoundedCornerShape(4.dp)
      when (layout) {
        WorkspaceLayout.SINGLE -> Box(Modifier.fillMaxSize().background(tileFill, shape))
        WorkspaceLayout.SPLIT_EVEN -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
        }
        WorkspaceLayout.SPLIT_WIDE -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
          Box(Modifier.weight(0.65f).fillMaxHeight().background(tileFill, shape))
          Box(Modifier.weight(0.35f).fillMaxHeight().background(tileFill, shape))
        }
        WorkspaceLayout.THREE_COLS -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
        }
        WorkspaceLayout.ONE_PLUS_TWO -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
          Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().background(tileFill, shape))
            Box(Modifier.weight(1f).fillMaxWidth().background(tileFill, shape))
          }
        }
        WorkspaceLayout.QUAD_GRID -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
            Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          }
          Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
            Box(Modifier.weight(1f).fillMaxHeight().background(tileFill, shape))
          }
        }
      }
    }
    Text(layout.label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, maxLines = 1)
  }
}

/**
 * Renders 2–4 tiled panes with draggable horizontal and vertical split dividers.
 */
@Composable
fun TiledWorkspaceGrid(
  layout: WorkspaceLayout,
  paneScreens: List<Screen>,
  glass: GlassColors,
  onChangePaneScreen: (index: Int, screen: Screen) -> Unit,
  onSwapPanes: (a: Int, b: Int) -> Unit,
  onPopOutPane: (index: Int) -> Unit,
  onClosePane: (index: Int) -> Unit,
  renderScreen: @Composable (Screen) -> Unit,
  primaryContent: @Composable () -> Unit,
  modifier: Modifier = Modifier
) {
  val density = LocalDensity.current
  var splitX by remember(layout) { mutableFloatStateOf(if (layout == WorkspaceLayout.SPLIT_WIDE) 0.65f else 0.5f) }
  var splitX2 by remember(layout) { mutableFloatStateOf(0.5f) } // divides col 2 and col 3 in THREE_COLS
  var splitYLeft by remember(layout) { mutableFloatStateOf(0.5f) }
  var splitYRight by remember(layout) { mutableFloatStateOf(0.5f) }

  BoxWithConstraints(modifier.fillMaxSize()) {
    val wPx = with(density) { maxWidth.toPx().coerceAtLeast(400f) }
    val hPx = with(density) { maxHeight.toPx().coerceAtLeast(300f) }

    @Composable
    fun paneBox(idx: Int, isPrimary: Boolean, boxMod: Modifier) {
      val screen = paneScreens.getOrElse(idx) { Screen.Dashboard }
      val nextIdx = (idx + 1) % layout.paneCount
      TiledPaneFrame(
        screen = screen,
        paneIndex = idx,
        glass = glass,
        onSelectScreen = { onChangePaneScreen(idx, it) },
        onSwapNext = if (layout.paneCount > 1) { { onSwapPanes(idx, nextIdx) } } else null,
        onPopOut = { onPopOutPane(idx) },
        onClose = { onClosePane(idx) },
        modifier = boxMod
      ) {
        if (isPrimary) primaryContent() else renderScreen(screen)
      }
    }

    when (layout) {
      WorkspaceLayout.SINGLE -> {
        Box(Modifier.fillMaxSize()) { primaryContent() }
      }
      WorkspaceLayout.SPLIT_EVEN, WorkspaceLayout.SPLIT_WIDE -> {
        Row(Modifier.fillMaxSize()) {
          paneBox(0, true, Modifier.weight(splitX).fillMaxHeight())
          HorizontalDividerHandle(glass) { delta -> splitX = (splitX + delta / wPx).coerceIn(0.2f, 0.8f) }
          paneBox(1, false, Modifier.weight(1f - splitX).fillMaxHeight())
        }
      }
      WorkspaceLayout.THREE_COLS -> {
        var col1 by remember { mutableFloatStateOf(0.34f) }
        var col2 by remember { mutableFloatStateOf(0.33f) }
        val col3 = (1f - col1 - col2).coerceAtLeast(0.18f)
        Row(Modifier.fillMaxSize()) {
          paneBox(0, true, Modifier.weight(col1).fillMaxHeight())
          HorizontalDividerHandle(glass) { delta ->
            val d = delta / wPx
            val new1 = (col1 + d).coerceIn(0.18f, 1f - col3 - 0.18f)
            col2 = (col2 - (new1 - col1)).coerceAtLeast(0.18f)
            col1 = new1
          }
          paneBox(1, false, Modifier.weight(col2).fillMaxHeight())
          HorizontalDividerHandle(glass) { delta ->
            val d = delta / wPx
            col2 = (col2 + d).coerceIn(0.18f, 1f - col1 - 0.18f)
          }
          paneBox(2, false, Modifier.weight(col3).fillMaxHeight())
        }
      }
      WorkspaceLayout.ONE_PLUS_TWO -> {
        Row(Modifier.fillMaxSize()) {
          paneBox(0, true, Modifier.weight(splitX).fillMaxHeight())
          HorizontalDividerHandle(glass) { delta -> splitX = (splitX + delta / wPx).coerceIn(0.22f, 0.78f) }
          Column(Modifier.weight(1f - splitX).fillMaxHeight()) {
            paneBox(1, false, Modifier.weight(splitYRight).fillMaxWidth())
            VerticalDividerHandle(glass) { delta -> splitYRight = (splitYRight + delta / hPx).coerceIn(0.22f, 0.78f) }
            paneBox(2, false, Modifier.weight(1f - splitYRight).fillMaxWidth())
          }
        }
      }
      WorkspaceLayout.QUAD_GRID -> {
        Row(Modifier.fillMaxSize()) {
          Column(Modifier.weight(splitX).fillMaxHeight()) {
            paneBox(0, true, Modifier.weight(splitYLeft).fillMaxWidth())
            VerticalDividerHandle(glass) { delta -> splitYLeft = (splitYLeft + delta / hPx).coerceIn(0.22f, 0.78f) }
            paneBox(2, false, Modifier.weight(1f - splitYLeft).fillMaxWidth())
          }
          HorizontalDividerHandle(glass) { delta -> splitX = (splitX + delta / wPx).coerceIn(0.22f, 0.78f) }
          Column(Modifier.weight(1f - splitX).fillMaxHeight()) {
            paneBox(1, false, Modifier.weight(splitYRight).fillMaxWidth())
            VerticalDividerHandle(glass) { delta -> splitYRight = (splitYRight + delta / hPx).coerceIn(0.22f, 0.78f) }
            paneBox(3, false, Modifier.weight(1f - splitYRight).fillMaxWidth())
          }
        }
      }
    }
  }
}

@Composable
private fun HorizontalDividerHandle(glass: GlassColors, onDrag: (Float) -> Unit) {
  Box(
    modifier = Modifier
      .width(8.dp)
      .fillMaxHeight()
      .draggable(orientation = Orientation.Horizontal, state = rememberDraggableState(onDrag)),
    contentAlignment = Alignment.Center
  ) {
    Box(Modifier.width(3.dp).height(40.dp).clip(CircleShape).background(glass.text.copy(alpha = 0.25f)))
  }
}

@Composable
private fun VerticalDividerHandle(glass: GlassColors, onDrag: (Float) -> Unit) {
  Box(
    modifier = Modifier
      .height(8.dp)
      .fillMaxWidth()
      .draggable(orientation = Orientation.Vertical, state = rememberDraggableState(onDrag)),
    contentAlignment = Alignment.Center
  ) {
    Box(Modifier.height(3.dp).width(40.dp).clip(CircleShape).background(glass.text.copy(alpha = 0.25f)))
  }
}

@Composable
private fun TiledPaneFrame(
  screen: Screen,
  paneIndex: Int,
  glass: GlassColors,
  onSelectScreen: (Screen) -> Unit,
  onSwapNext: (() -> Unit)?,
  onPopOut: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit
) {
  var pickerOpen by remember { mutableStateOf(false) }
  Column(
    modifier = modifier
      .glass(RoundedCornerShape(16.dp), glass)
      .padding(6.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Box {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable { pickerOpen = true }
            .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
          Text(
            screenShortName(screen),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimary
          )
          Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Switch tab", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
        }
        DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
          workspaceScreens.forEach { (tab, label) ->
            DropdownMenuItem(
              text = { Text(label, fontWeight = if (tab == screen) FontWeight.Bold else FontWeight.Normal) },
              onClick = { onSelectScreen(tab); pickerOpen = false }
            )
          }
        }
      }
      Spacer(Modifier.weight(1f))
      onSwapNext?.let { swap ->
        PaneIconButton(Icons.Default.SwapHoriz, "Swap with next pane", glass, swap)
      }
      PaneIconButton(Icons.AutoMirrored.Filled.OpenInNew, "Detach to floating window", glass, onPopOut)
      PaneIconButton(Icons.Default.Close, "Close pane", glass, onClose)
    }
    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
      CompositionLocalProvider(LocalHeaderControls provides null) {
        content()
      }
    }
  }
}

@Composable
private fun PaneIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  description: String,
  glass: GlassColors,
  onClick: () -> Unit
) {
  Box(
    modifier = Modifier.size(26.dp).clip(CircleShape).background(glass.fill).clickable(onClick = onClick),
    contentAlignment = Alignment.Center
  ) {
    Icon(icon, contentDescription = description, tint = glass.text, modifier = Modifier.size(15.dp))
  }
}

/**
 * Floating movable & resizable tab windows hosted inside the single desktop workspace.
 */
@Composable
fun FloatingWindowsLayer(
  windows: List<FloatingTabWindow>,
  onUpdate: (FloatingTabWindow) -> Unit,
  onBringToFront: (Int) -> Unit,
  onClose: (Int) -> Unit,
  renderScreen: @Composable (Screen) -> Unit
) {
  val glass = LocalGlass.current ?: return
  val density = LocalDensity.current
  val minimizedWindows = windows.filter { it.minimized }
  val openWindows = windows.filterNot { it.minimized }

  BoxWithConstraints(Modifier.fillMaxSize()) {
    val maxW = maxWidth
    val maxH = maxHeight

    openWindows.forEachIndexed { orderIdx, win ->
      key(win.id) {
        val currentWin by rememberUpdatedState(win)
        val latestOnUpdate by rememberUpdatedState(onUpdate)
        val latestOnBring by rememberUpdatedState(onBringToFront)
        var tabMenuOpen by remember { mutableStateOf(false) }
        val maxAllowedW = (maxW - 12.dp).coerceAtLeast(300.dp)
        val maxAllowedH = (maxH - 12.dp).coerceAtLeast(240.dp)
        val winModifier = if (win.maximized) {
          Modifier.fillMaxSize().padding(8.dp).zIndex(10f + orderIdx)
        } else {
          Modifier
            .offset { IntOffset(win.xPx.roundToInt(), win.yPx.roundToInt()) }
            .width(win.widthDp.coerceIn(300.dp, maxAllowedW))
            .height(win.heightDp.coerceIn(240.dp, maxAllowedH))
            .zIndex(10f + orderIdx)
        }

        Surface(
          shape = RoundedCornerShape(16.dp),
          color = dialogBackground(MaterialTheme.colorScheme.surface),
          shadowElevation = 14.dp,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = winModifier.pointerInput(win.id) {
            awaitPointerEventScope {
              while (true) {
                val ev = awaitPointerEvent()
                if (ev.type == PointerEventType.Press) latestOnBring(currentWin.id)
              }
            }
          }
        ) {
          Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
              // Draggable window title bar
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                  .pointerInput(win.id, win.maximized) {
                    if (!win.maximized) {
                      detectDragGestures { change, drag ->
                        change.consume()
                        val w = currentWin
                        latestOnBring(w.id)
                        latestOnUpdate(
                          w.copy(
                            xPx = (w.xPx + drag.x).coerceAtLeast(0f),
                            yPx = (w.yPx + drag.y).coerceAtLeast(0f)
                          )
                        )
                      }
                    }
                  }
                  .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Icon(Icons.Default.DragIndicator, contentDescription = "Move window", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Box {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                      .clip(CircleShape)
                      .background(MaterialTheme.colorScheme.primary)
                      .clickable { tabMenuOpen = true }
                      .padding(horizontal = 10.dp, vertical = 4.dp)
                  ) {
                    Text(
                      screenShortName(win.screen),
                      fontSize = 12.sp,
                      fontWeight = FontWeight.SemiBold,
                      color = MaterialTheme.colorScheme.onPrimary
                    )
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Pick tab", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                  }
                  DropdownMenu(expanded = tabMenuOpen, onDismissRequest = { tabMenuOpen = false }) {
                    workspaceScreens.forEach { (tab, label) ->
                      DropdownMenuItem(
                        text = { Text(label, fontWeight = if (tab == win.screen) FontWeight.Bold else FontWeight.Normal) },
                        onClick = { latestOnUpdate(currentWin.copy(screen = tab)); tabMenuOpen = false }
                      )
                    }
                  }
                }
                Spacer(Modifier.weight(1f))
                PaneIconButton(Icons.Default.Remove, "Minimize", glass) {
                  latestOnUpdate(currentWin.copy(minimized = true))
                }
                PaneIconButton(
                  if (win.maximized) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                  if (win.maximized) "Restore size" else "Maximize",
                  glass
                ) {
                  latestOnUpdate(currentWin.copy(maximized = !currentWin.maximized))
                }
                PaneIconButton(Icons.Default.Close, "Close", glass) {
                  onClose(currentWin.id)
                }
              }

              Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).clipToBounds()) {
                CompositionLocalProvider(LocalHeaderControls provides null) {
                  renderScreen(win.screen)
                }
              }
            }

            if (!win.maximized) {
              // Right-edge resize handle
              Box(
                modifier = Modifier
                  .align(Alignment.CenterEnd)
                  .width(8.dp)
                  .fillMaxHeight()
                  .padding(vertical = 28.dp)
                  .pointerInput(win.id) {
                    detectDragGestures { change, drag ->
                      change.consume()
                      val w = currentWin
                      val dx = with(density) { drag.x.toDp() }
                      latestOnUpdate(w.copy(widthDp = (w.widthDp + dx).coerceIn(300.dp, maxAllowedW)))
                    }
                  }
              )
              // Bottom-edge resize handle
              Box(
                modifier = Modifier
                  .align(Alignment.BottomCenter)
                  .fillMaxWidth()
                  .height(8.dp)
                  .padding(horizontal = 28.dp)
                  .pointerInput(win.id) {
                    detectDragGestures { change, drag ->
                      change.consume()
                      val w = currentWin
                      val dy = with(density) { drag.y.toDp() }
                      latestOnUpdate(w.copy(heightDp = (w.heightDp + dy).coerceIn(240.dp, maxAllowedH)))
                    }
                  }
              )
              // Bottom-right corner resize grip
              Box(
                modifier = Modifier
                  .align(Alignment.BottomEnd)
                  .size(28.dp)
                  .pointerInput(win.id) {
                    detectDragGestures { change, drag ->
                      change.consume()
                      val w = currentWin
                      val dx = with(density) { drag.x.toDp() }
                      val dy = with(density) { drag.y.toDp() }
                      latestOnUpdate(
                        w.copy(
                          widthDp = (w.widthDp + dx).coerceIn(300.dp, maxAllowedW),
                          heightDp = (w.heightDp + dy).coerceIn(240.dp, maxAllowedH)
                        )
                      )
                    }
                  },
                contentAlignment = Alignment.BottomEnd
              ) {
                Text("◢", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f), modifier = Modifier.padding(4.dp))
              }
            }
          }
        }
      }
    }

    if (minimizedWindows.isNotEmpty()) {
      Row(
        modifier = Modifier.align(Alignment.BottomStart).padding(16.dp).zIndex(50f),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        minimizedWindows.forEach { win ->
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shadowElevation = 6.dp,
            modifier = Modifier.clickable { onUpdate(win.copy(minimized = false)); onBringToFront(win.id) }
          ) {
            Row(
              modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(screenShortName(win.screen), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
              Box(Modifier.size(22.dp).clip(CircleShape).clickable { onClose(win.id) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(14.dp))
              }
            }
          }
        }
      }
    }
  }
}
