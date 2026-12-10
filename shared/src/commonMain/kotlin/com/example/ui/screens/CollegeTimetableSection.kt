package com.example.ui.screens

import com.example.ui.theme.pressSqueeze
import com.example.ui.theme.shake
import com.example.ui.theme.entrance
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.example.platform.LocalPlatformActions
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.StudyTask
import com.example.data.model.TimetableSession
import com.example.ui.orbit.shiftDate
import com.example.ui.orbit.todayDate
import com.example.ui.orbit.weekOf
import com.example.ui.orbit.weekRangeLabel
import com.example.ui.theme.Button
import com.example.ui.theme.Card
import com.example.ui.theme.FilterChip
import com.example.ui.theme.OutlinedButton
import com.example.ui.viewmodel.StudyPilotViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal data class CollegeScheduleEntry(
  val id: String,
  val title: String,
  val subjectName: String,
  val kind: String, // LECTURE, EXAM, ASSIGNMENT, HOLIDAY
  val date: String,
  val timeRange: String,
  val location: String,
  val sourceLabel: String,
  val session: TimetableSession? = null,
  /** The same class at the same time listed under other subjects (a shared class, or two sources). */
  val twins: List<TimetableSession> = emptyList()
)

/** A class's day, start and name without its subtitle: the same key as StudyPilotRepository.classKey. */
internal fun classKeyOf(s: TimetableSession) = "${s.date}|${s.startTime}|${s.topic.substringBefore(" · ").trim().lowercase()}"

internal fun buildCollegeEntries(
  sessions: List<TimetableSession>,
  tasks: List<StudyTask>,
  today: String = todayDate()
): List<CollegeScheduleEntry> {
  val out = mutableListOf<CollegeScheduleEntry>()
  val seenKeys = HashSet<String>()

  for (s in sessions.filter { it.isCollegeEvent }) {
    val kind = s.eventKind.uppercase().ifBlank { "LECTURE" }
    val key = "${s.date}|$kind|${s.topic.trim().lowercase()}"
    seenKeys += key
    val timeText = when {
      kind == "HOLIDAY" || s.startTime.isBlank() -> "All day"
      s.endTime.isNotBlank() -> "${s.startTime} – ${s.endTime}"
      else -> s.startTime
    }
    val srcLabel = when (s.source.uppercase()) {
      "COLLEGE_CANVAS" -> "Canvas"
      "COLLEGE_CLASSROOM" -> "Classroom"
      "COLLEGE_MOODLE" -> "Moodle"
      "COLLEGE_ICS" -> "Calendar"
      "COLLEGE_UPLOAD" -> "Uploaded"
      else -> "College"
    }
    out += CollegeScheduleEntry(
      id = "s:${s.id}",
      title = s.topic.ifBlank { s.subjectName },
      subjectName = s.subjectName,
      kind = kind,
      date = s.date,
      timeRange = timeText,
      location = s.location,
      sourceLabel = srcLabel,
      session = s
    )
  }

  for (t in tasks.filter { !it.isCompleted && it.dueDate >= today }) {
    val kind = if (t.type.equals("EXAM", true)) "EXAM" else "ASSIGNMENT"
    val key = "${t.dueDate}|$kind|${t.title.trim().lowercase()}"
    if (seenKeys.add(key)) {
      out += CollegeScheduleEntry(
        id = "t:${t.id}",
        title = t.title,
        subjectName = t.subjectName,
        kind = kind,
        date = t.dueDate,
        timeRange = "Deadline",
        location = "",
        sourceLabel = "Tasks"
      )
    }
  }

  // Same name, day and start, different subtitle (subject): each one learns about the others.
  val lectures = sessions.filter { it.isCollegeEvent && it.eventKind.equals("LECTURE", true) && it.startTime.isNotBlank() }
  val byKey = lectures.groupBy { classKeyOf(it) }.filterValues { group -> group.map { it.subjectName.lowercase() }.distinct().size > 1 }
  val withTwins = out.map { e ->
    val s = e.session ?: return@map e
    val group = byKey[classKeyOf(s)] ?: return@map e
    e.copy(twins = group.filter { it.id != s.id && !it.subjectName.equals(s.subjectName, true) })
  }
  return withTwins.sortedWith(compareBy<CollegeScheduleEntry> { it.date }.thenBy { it.timeRange })
}

private fun kindColor(kind: String): Color = when (kind) {
  "HOLIDAY" -> Color(0xFFD97706)
  "EXAM" -> Color(0xFFE11D48)
  "ASSIGNMENT" -> Color(0xFF7C3AED)
  else -> Color(0xFF2563EB)
}

/**
 * Full College Timetable tab inside Timetable:
 * - Interactive **1 Month** (default) or **1 Week** Calendar Preview with every date from Canvas /
 *   Classroom / Moodle / feeds (lectures, exams, submissions, holidays) highlighted on its date.
 * - **Merge with my schedule** toggle and **Build study plan on top** planner.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollegeTimetableView(
  viewModel: StudyPilotViewModel,
  sessions: List<TimetableSession>,
  tasks: List<StudyTask>,
  selectedDate: String,
  onOpenConnections: () -> Unit,
  onOpenSession: (TimetableSession) -> Unit
) {
  val merged by viewModel.mergeCollegeTimetable.collectAsState()
  val conn by viewModel.connections.collectAsState()
  val classChoices by viewModel.classChoices.collectAsState()
  val actions = LocalPlatformActions.current
  val scope = rememberCoroutineScope()
  var pickingTimetables by remember { mutableStateOf(false) }
  var showPasteDialog by remember { mutableStateOf(false) }
  var pastedTimetableText by remember { mutableStateOf("") }

  // Automatically check Canvas / connected apps for class updates when opening the College Calendar preview.
  LaunchedEffect(conn.hasAny, conn.classroomEnabled) {
    viewModel.refreshCollegeTimetableIfConnected()
  }

  val today = remember { todayDate() }
  val allEntries = remember(sessions, tasks, today) { buildCollegeEntries(sessions, tasks, today) }
  var filterIndex by remember { mutableIntStateOf(0) }
  val filters = listOf("All", "Lectures", "Exams", "Due", "Holidays")

  // 0 = 1 Month preview (default), 1 = 1 Week preview
  var previewMode by remember { mutableIntStateOf(0) }
  var anchorDate by remember(selectedDate) { mutableStateOf(selectedDate.ifBlank { today }) }
  var pickedDay by remember { mutableStateOf<String?>(null) }

  val currentMonthPrefix = anchorDate.take(7) // yyyy-MM
  val currentWeekDates = remember(anchorDate) { weekOf(anchorDate) }

  val categoryFiltered = remember(allEntries, filterIndex) {
    when (filterIndex) {
      1 -> allEntries.filter { it.kind == "LECTURE" }
      2 -> allEntries.filter { it.kind == "EXAM" }
      3 -> allEntries.filter { it.kind == "ASSIGNMENT" }
      4 -> allEntries.filter { it.kind == "HOLIDAY" }
      else -> allEntries
    }
  }

  val rangeEntries = remember(categoryFiltered, previewMode, currentMonthPrefix, currentWeekDates, pickedDay) {
    val day = pickedDay
    when {
      day != null -> categoryFiltered.filter { it.date == day }
      previewMode == 0 -> categoryFiltered.filter { it.date.startsWith(currentMonthPrefix) }
      else -> categoryFiltered.filter { it.date in currentWeekDates }
    }
  }

  val byDate = remember(allEntries) { allEntries.groupBy { it.date } }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
      ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
              Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
              contentAlignment = Alignment.Center
            ) {
              Icon(Icons.Default.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
              Text("College Calendar", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
              Text(
                if (allEntries.isEmpty()) "Connect Canvas, Classroom, Moodle, or a calendar feed to auto-build your calendar."
                else "${allEntries.count { it.kind == "LECTURE" }} lectures · ${allEntries.count { it.kind == "EXAM" }} exams · ${allEntries.count { it.kind == "ASSIGNMENT" }} due · ${allEntries.count { it.kind == "HOLIDAY" }} holidays",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }

          Surface(
            shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(Modifier.weight(1f)) {
                Text("Merge with my schedule", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(
                  if (merged) "College classes, exams, submissions & holidays overlay your Week & Day timetable."
                  else "Kept separate so you can view your personal plan cleanly.",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              Spacer(Modifier.width(8.dp))
              Switch(checked = merged, onCheckedChange = { viewModel.setMergeCollegeTimetable(it) })
            }
          }

          // Every lecture comes from the university's own timetable: its calendar link (.ics) brings
          // each class with its room, and changes and cancellations follow on every sync.
          TimetableLinkBox(conn.calendarFeeds, conn.busy, onAdd = { viewModel.addCalendarFeed(it) }, onRemove = { viewModel.removeCalendarFeed(it) })

          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
              onClick = {
                val planDates = if (previewMode == 0) monthDatesFor(anchorDate) else currentWeekDates
                viewModel.planStudyAroundCollege(planDates)
              },
              shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)), modifier = Modifier.pressSqueeze()
            ) {
              Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Build study plan on top", maxLines = 1)
            }
            actions.pickTimetableDocuments?.let { pickTimetables ->
              OutlinedButton(
                onClick = {
                  if (!pickingTimetables) {
                    pickingTimetables = true
                    scope.launch {
                      try {
                        runCatching { pickTimetables() }
                          .onSuccess { list -> if (list.isNotEmpty()) viewModel.uploadTimetableDocuments(list) }
                          .onFailure { actions.showMessage(it.message ?: "Couldn't read timetable files") }
                      } finally {
                        pickingTimetables = false
                      }
                    }
                  }
                },
                enabled = !pickingTimetables,
                shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)), modifier = Modifier.pressSqueeze(!pickingTimetables)
              ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (pickingTimetables) "Importing…" else "Upload timetable", maxLines = 1)
              }
            }
            OutlinedButton(
              onClick = { showPasteDialog = true },
              shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)), modifier = Modifier.pressSqueeze()
            ) {
              Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Paste CSV / text", maxLines = 1)
            }
            if (conn.hasAny || conn.classroomEnabled) {
              OutlinedButton(
                onClick = { viewModel.importConnections() },
                enabled = !conn.busy,
                shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)), modifier = Modifier.pressSqueeze(!conn.busy)
              ) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (conn.busy) "Updating…" else "Sync apps", maxLines = 1)
              }
            } else {
              OutlinedButton(onClick = onOpenConnections, shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)), modifier = Modifier.pressSqueeze()) {
                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Connect Canvas / Classroom", maxLines = 1)
              }
            }
          }
          if (conn.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
        }
      }
    }

    // 1-Month (default) / 1-Week Interactive Calendar Preview
    item {
      CollegeCalendarPreviewCard(
        previewMode = previewMode,
        anchorDate = anchorDate,
        today = today,
        pickedDay = pickedDay,
        entriesByDate = byDate,
        onModeChange = {
          previewMode = it
          pickedDay = null
        },
        onPrev = {
          pickedDay = null
          anchorDate = if (previewMode == 0) shiftMonth(anchorDate, -1) else shiftDate(anchorDate, -7)
        },
        onNext = {
          pickedDay = null
          anchorDate = if (previewMode == 0) shiftMonth(anchorDate, 1) else shiftDate(anchorDate, 7)
        },
        onToday = {
          pickedDay = null
          anchorDate = today
        },
        onPickDay = { d ->
          pickedDay = if (pickedDay == d) null else d
        }
      )
    }

    item {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
          filters.forEachIndexed { idx, label ->
            val scopeList = when {
              pickedDay != null -> allEntries.filter { it.date == pickedDay }
              previewMode == 0 -> allEntries.filter { it.date.startsWith(currentMonthPrefix) }
              else -> allEntries.filter { it.date in currentWeekDates }
            }
            val count = when (idx) {
              1 -> scopeList.count { it.kind == "LECTURE" }
              2 -> scopeList.count { it.kind == "EXAM" }
              3 -> scopeList.count { it.kind == "ASSIGNMENT" }
              4 -> scopeList.count { it.kind == "HOLIDAY" }
              else -> scopeList.size
            }
            FilterChip(
              selected = filterIndex == idx,
              onClick = { filterIndex = idx },
              label = { Text("$label ($count)", maxLines = 1) }
            )
          }
        }
        if (pickedDay != null) {
          TextButton(onClick = { pickedDay = null }, modifier = Modifier.pressSqueeze()) {
            Text(if (previewMode == 0) "Whole month" else "Whole week", fontSize = 11.5.sp)
          }
        }
      }
    }

    if (rangeEntries.isEmpty()) {
      item {
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
          Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text(
              if (pickedDay != null) "No college events on $pickedDay"
              else "No college events in this ${if (previewMode == 0) "month" else "week"}",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
              "Once Canvas, Google Classroom, Moodle, or a university calendar feed is connected, all exam, lecture, assignment, and holiday dates appear on the calendar.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center
            )
          }
        }
      }
    } else {
      items(rangeEntries, key = { it.id }) { item ->
        CollegeEntryCard(
          entry = item,
          onClick = { item.session?.let(onOpenSession) },
          choice = item.session?.let { classChoices[classKeyOf(it)] },
          onChoose = { subject -> item.session?.let { viewModel.chooseClassSubject(it, subject) } }
        )
      }
    }
  }

  if (showPasteDialog) {
    AlertDialog(
      onDismissRequest = { showPasteDialog = false },
      title = { Text("Paste timetable (CSV, ICS, HTML or text)") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            "Paste a TimeEdit CSV export, Excel table, iCalendar (.ics) text, or date/time schedule lines.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          OutlinedTextField(
            value = pastedTimetableText,
            onValueChange = { pastedTimetableText = it },
            placeholder = { Text("Week,Weekdag,Start datum,Starttijd,...") },
            minLines = 6,
            maxLines = 12,
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            viewModel.uploadTimetableText(pastedTimetableText)
            pastedTimetableText = ""
            showPasteDialog = false
          },
          enabled = pastedTimetableText.isNotBlank(), modifier = Modifier.pressSqueeze(pastedTimetableText.isNotBlank())
        ) {
          Text("Import")
        }
      },
      dismissButton = {
        TextButton(onClick = { showPasteDialog = false }, modifier = Modifier.pressSqueeze()) { Text("Cancel") }
      }, modifier = Modifier.entrance()
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollegeCalendarPreviewCard(
  previewMode: Int,
  anchorDate: String,
  today: String,
  pickedDay: String?,
  entriesByDate: Map<String, List<CollegeScheduleEntry>>,
  onModeChange: (Int) -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onToday: () -> Unit,
  onPickDay: (String) -> Unit
) {
  val monthTitle = remember(anchorDate) { formatMonthYear(anchorDate) }
  val weekDays = remember(anchorDate) { weekOf(anchorDate) }
  val rangeLabel = if (previewMode == 0) monthTitle else weekRangeLabel(weekDays)
  val monthCells = remember(anchorDate) { buildMonthGridCells(anchorDate) }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
  ) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          com.example.ui.theme.Hint("Previous") { IconButton(onClick = onPrev, modifier = Modifier.size(32.dp).pressSqueeze()) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous")
          } }
          Text(rangeLabel, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
          com.example.ui.theme.Hint("Next") { IconButton(onClick = onNext, modifier = Modifier.size(32.dp).pressSqueeze()) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Next")
          } }
          if ((previewMode == 0 && anchorDate.take(7) != today.take(7)) || (previewMode == 1 && today !in weekDays)) {
            TextButton(onClick = onToday, modifier = Modifier.pressSqueeze()) { Text("Today", fontSize = 11.5.sp) }
          }
        }
        SingleChoiceSegmentedButtonRow {
          listOf("1 Month", "1 Week").forEachIndexed { idx, label ->
            SegmentedButton(
              selected = previewMode == idx,
              onClick = { onModeChange(idx) },
              shape = SegmentedButtonDefaults.itemShape(idx, 2)
            ) { Text(label, fontSize = 11.5.sp, maxLines = 1) }
          }
        }
      }

      // Legend
      FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("LECTURE" to "Lecture", "EXAM" to "Exam", "ASSIGNMENT" to "Due", "HOLIDAY" to "Holiday").forEach { (kind, label) ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(kindColor(kind)))
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }

      // Weekday header
      Row(Modifier.fillMaxWidth()) {
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { d ->
          Text(
            d,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f)
          )
        }
      }

      val rows: List<List<String?>> = if (previewMode == 0) monthCells.chunked(7) else listOf(weekDays)
      rows.forEach { rowDates ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          rowDates.forEach { date ->
            if (date == null) {
              Spacer(Modifier.weight(1f).height(52.dp))
            } else {
              val dayEntries = entriesByDate[date].orEmpty()
              val isSelected = pickedDay == date
              val isToday = date == today
              val hasHoliday = dayEntries.any { it.kind == "HOLIDAY" }
              val hasExam = dayEntries.any { it.kind == "EXAM" }
              val bg = when {
                isSelected -> MaterialTheme.colorScheme.primaryContainer
                hasHoliday -> Color(0xFFD97706).copy(alpha = 0.14f)
                hasExam -> Color(0xFFE11D48).copy(alpha = 0.10f)
                isToday -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
              }
              Column(
                modifier = Modifier
                  .weight(1f)
                  .height(if (previewMode == 0) 56.dp else 72.dp)
                  .clip(RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 14.dp)))
                  .background(bg)
                  .then(
                    if (isSelected || isToday) Modifier.border(
                      width = if (isSelected) 1.5.dp else 1.dp,
                      color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                      shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 14.dp))
                    ) else Modifier
                  )
                  .clickable { onPickDay(date) }
                  .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  date.takeLast(2).trimStart('0'),
                  fontSize = 11.5.sp,
                  fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
                  color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                if (dayEntries.isNotEmpty()) {
                  val kinds = dayEntries.map { it.kind }.distinct().take(4)
                  Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    kinds.forEach { k ->
                      Box(Modifier.size(6.dp).clip(CircleShape).background(kindColor(k)))
                    }
                  }
                  if (previewMode == 1 || dayEntries.size == 1) {
                    Text(
                      dayEntries.first().title,
                      fontSize = 9.sp,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                  } else {
                    Text(
                      "${dayEntries.size} items",
                      fontSize = 9.sp,
                      maxLines = 1,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                  }
                } else {
                  Spacer(Modifier.height(6.dp))
                }
              }
            }
          }
        }
      }
    }
  }
}

private fun formatMonthYear(ymd: String): String = runCatching {
  val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
  val outFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
  outFmt.format(inFmt.parse(ymd)!!)
}.getOrDefault(ymd.take(7))

private fun shiftMonth(ymd: String, delta: Int): String = runCatching {
  val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
  val cal = Calendar.getInstance().apply {
    time = fmt.parse(ymd)!!
    set(Calendar.DAY_OF_MONTH, 1)
    add(Calendar.MONTH, delta)
  }
  fmt.format(cal.time)
}.getOrDefault(ymd)

internal fun monthDatesFor(ymd: String): List<String> = runCatching {
  val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
  val cal = Calendar.getInstance().apply {
    time = fmt.parse(ymd)!!
    set(Calendar.DAY_OF_MONTH, 1)
  }
  val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
  (1..maxDay).map { day ->
    cal.set(Calendar.DAY_OF_MONTH, day)
    fmt.format(cal.time)
  }
}.getOrDefault(listOf(ymd))

internal fun buildMonthGridCells(ymd: String): List<String?> = runCatching {
  val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
  val cal = Calendar.getInstance().apply {
    time = fmt.parse(ymd)!!
    set(Calendar.DAY_OF_MONTH, 1)
  }
  val firstOffset = (cal.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
  val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
  val cells = MutableList<String?>(firstOffset) { null }
  for (d in 1..maxDay) {
    cal.set(Calendar.DAY_OF_MONTH, d)
    cells += fmt.format(cal.time)
  }
  while (cells.size % 7 != 0) cells += null
  cells
}.getOrDefault(listOf(ymd))

@Composable
private fun CollegeEntryCard(
  entry: CollegeScheduleEntry,
  onClick: () -> Unit,
  /** What the student chose for this class if it's listed twice: a subject, "BOTH", or null (not yet). */
  choice: String? = null,
  onChoose: (String) -> Unit = {}
) {
  val tint = kindColor(entry.kind)
  val (icon, tagText) = when (entry.kind) {
    "HOLIDAY" -> Icons.Default.Celebration to "Holiday"
    "EXAM" -> Icons.Default.Quiz to "Exam"
    "ASSIGNMENT" -> Icons.AutoMirrored.Filled.Assignment to "Submission"
    else -> Icons.Default.School to "Lecture"
  }
  Card(
    modifier = Modifier.fillMaxWidth().then(if (entry.session != null) Modifier.clickable(onClick = onClick) else Modifier),
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, tint.copy(alpha = 0.25f))
  ) {
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(36.dp).clip(RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp, innerHeight = 36.dp))).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = tagText, tint = tint, modifier = Modifier.size(18.dp))
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Surface(shape = RoundedCornerShape(6.dp), color = tint.copy(alpha = 0.15f)) {
            Text(tagText, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tint, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
          }
          Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(entry.sourceLabel, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
          }
        }
        Text(entry.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val details = listOfNotNull(
          entry.subjectName.takeIf { it.isNotBlank() && !it.equals("Holiday", true) },
          entry.date,
          entry.timeRange.takeIf { it.isNotBlank() },
          entry.location.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        Text(details, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // Listed again under another subject: keep it here only, or keep both.
        if (entry.twins.isNotEmpty() && choice != "BOTH") {
          Text(
            "Same class also listed under " + entry.twins.map { it.subjectName }.distinct().joinToString(" and "),
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.padding(top = 2.dp)
          )
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onChoose(entry.subjectName) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.pressSqueeze()) {
              Text("Keep only under ${entry.subjectName.substringBefore(" - ")}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { onChoose("BOTH") }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.pressSqueeze()) {
              Text("Keep both", fontSize = 12.sp)
            }
          }
        }
      }
    }
  }
}

/**
 * Compact Dashboard card with mini-tabs (Upcoming, Exams, Due, Holidays), a quick Merge switch,
 * and a shortcut into the College Calendar.
 */
@Composable
fun DashboardCollegeCard(
  viewModel: StudyPilotViewModel,
  sessions: List<TimetableSession>,
  tasks: List<StudyTask>,
  onOpenCollegeTimetable: () -> Unit,
  onOpenConnections: () -> Unit
) {
  val merged by viewModel.mergeCollegeTimetable.collectAsState()
  val today = remember { todayDate() }
  val upcoming = remember(sessions, tasks, today) {
    buildCollegeEntries(sessions, tasks, today).filter { it.date >= today }
  }
  var miniTab by remember { mutableIntStateOf(0) }
  val tabNames = listOf("Upcoming", "Exams", "Due", "Holidays")
  val list = remember(upcoming, miniTab) {
    when (miniTab) {
      1 -> upcoming.filter { it.kind == "EXAM" }
      2 -> upcoming.filter { it.kind == "ASSIGNMENT" }
      3 -> upcoming.filter { it.kind == "HOLIDAY" }
      else -> upcoming
    }
  }

  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    shape = RoundedCornerShape(14.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
  ) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("College Calendar", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
        Surface(
          shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp)),
          color = if (merged) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.clip(RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp))).clickable { viewModel.setMergeCollegeTimetable(!merged) }
        ) {
          Text(
            if (merged) "Merged" else "Separate",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (merged) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
          )
        }
        TextButton(onClick = if (upcoming.isEmpty()) onOpenConnections else onOpenCollegeTimetable, modifier = Modifier.pressSqueeze()) {
          Text(if (upcoming.isEmpty()) "Connect" else "Open", fontSize = 12.sp)
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        tabNames.forEachIndexed { idx, label ->
          val active = miniTab == idx
          Surface(
            shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp)),
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp))).clickable { miniTab = idx }
          ) {
            Text(
              label,
              fontSize = 11.sp,
              fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
              color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(vertical = 5.dp, horizontal = 6.dp)
            )
          }
        }
      }

      if (list.isEmpty()) {
        Text(
          if (upcoming.isEmpty()) "No synced college classes, exams, or holidays yet."
          else "No upcoming ${tabNames[miniTab].lowercase()} scheduled.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      } else {
        list.take(3).forEach { entry ->
          val dotColor = kindColor(entry.kind)
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(com.example.ui.theme.concentricRadius(14.dp, 14.dp))).clickable(onClick = onOpenCollegeTimetable).padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Text(entry.title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text("${entry.date.takeLast(5)} · ${entry.timeRange}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          }
        }
      }
    }
  }
}

/**
 * The university timetable's calendar link (.ics / webcal). With one connected, every lecture,
 * tutorial and lab is on the calendar with its room; without, only what Canvas or Moodle mention.
 */
@Composable
private fun TimetableLinkBox(feeds: List<String>, busy: Boolean, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
  var link by remember { mutableStateOf("") }
  // Inside the College card (radius 16, padding 16); the box's own content sits 12dp in.
  val boxRadius = com.example.ui.theme.concentricRadius(16.dp, 16.dp)
  val linkShake = com.example.ui.theme.rememberShake()
  val linkScope = rememberCoroutineScope()
  Surface(
    shape = RoundedCornerShape(boxRadius),
    color = if (feeds.isEmpty()) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(
          if (feeds.isEmpty()) "Add your lecture timetable" else "Lecture timetable connected",
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
      }
      if (feeds.isEmpty()) {
        Text(
          "Canvas only knows deadlines and some dates. To see every lecture, tutorial and lab with its room, paste your " +
            "university timetable's calendar link: on the timetable website, look for Export, Subscribe, iCal or .ics.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
      feeds.forEach { url ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            url.substringAfter("://").substringBefore('/'),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.weight(1f),
            maxLines = 1
          )
          TextButton(onClick = { onRemove(url) }, modifier = Modifier.pressSqueeze()) { Text("Remove") }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = link,
          onValueChange = { link = it.trim() },
          singleLine = true,
          placeholder = { Text(if (feeds.isEmpty()) "https://…/timetable.ics or webcal://…" else "Another calendar link") },
          modifier = Modifier.weight(1f).shake(linkShake)
        )
        val validLink = Regex("(?i)^(https?|webcals?)://\\S+$").matches(link)
        Button(
          // Something that isn't a link shakes the field instead of leaving the button dead.
          onClick = { if (validLink) { onAdd(link); link = "" } else linkScope.launch { linkShake.play() } },
          enabled = !busy && link.isNotBlank(),
          shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(boxRadius, 10.dp)), modifier = Modifier.pressSqueeze(!busy && link.isNotBlank())
        ) { Text(if (busy) "Importing…" else "Add") }
      }
    }
  }
}
