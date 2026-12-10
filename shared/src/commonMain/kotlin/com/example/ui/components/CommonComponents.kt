package com.example.ui.components
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AlarmAdd
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.Dp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.ui.theme.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.PaletteCreamIvory
import com.example.ui.theme.PaletteDarkText
import com.example.ui.theme.PaletteDeepSage
import com.example.ui.theme.PaletteMediumSage
import com.example.ui.theme.PalettePaleCeladon
import com.example.ui.theme.PaletteMintFoam
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
fun AcademicHeader(
  title: String,
  subtitle: String? = null,
  modifier: Modifier = Modifier,
  action: @Composable (() -> Unit)? = null
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.headlineMedium.copy(
          fontWeight = FontWeight.Bold,
          letterSpacing = (-0.5).sp
        ),
        color = MaterialTheme.colorScheme.onBackground
      )
      if (!subtitle.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    }
    if (action != null) {
      Spacer(modifier = Modifier.width(12.dp))
      Box(contentAlignment = Alignment.CenterEnd) {
        action()
      }
    }
  }
}

@Composable
fun SectionHeader(
  title: String,
  modifier: Modifier = Modifier,
  actionText: String? = null,
  onActionClick: (() -> Unit)? = null
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      text = title,
      // Desktop: the larger, tightly tracked card-title style.
      style = if (com.example.ui.theme.LocalGlass.current != null) MaterialTheme.typography.titleLarge
              else MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier
        .weight(1f)
        .padding(end = 8.dp)
    )
    if (!actionText.isNullOrBlank() && onActionClick != null) {
      Text(
        text = actionText,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .clickable { onActionClick() }
          .padding(vertical = 2.dp)
      )
    }
  }
}

@Composable
fun StatCard(
  title: String,
  value: String,
  subtitle: String? = null,
  @Suppress("UNUSED_PARAMETER") icon: ImageVector,
  @Suppress("UNUSED_PARAMETER") iconTint: Color = MaterialTheme.colorScheme.primary,
  modifier: Modifier = Modifier
) {
  // Number first, then what it counts. Icon and tint are kept in the signature for callers.
  Card(
    modifier = modifier.defaultMinSize(minHeight = 96.dp),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 96.dp).padding(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center
    ) {
      Text(text = value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
      Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
      }
    }
  }
}

@Composable
fun MasteryBadge(
  level: String,
  modifier: Modifier = Modifier
) {
  val (bgColor, textColor, label) = when (level.uppercase()) {
    "MASTERED" -> Triple(EmeraldSuccess.copy(alpha = 0.16f), EmeraldSuccess, "Mastered")
    "FAMILIAR" -> Triple(CyanAccent.copy(alpha = 0.16f), CyanAccent, "Familiar")
    "STRUGGLING" -> Triple(RoseError.copy(alpha = 0.16f), RoseError, "Needs review")
    else -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, "Untested")
  }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(20.dp),
    color = bgColor
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
      color = textColor,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
    )
  }
}

@Composable
fun EmptyState(
  icon: ImageVector,
  title: String,
  description: String,
  actionButton: @Composable (() -> Unit)? = null,
  modifier: Modifier = Modifier
) {
  // On the desktop the empty state sits in the middle of the page rather than at its top.
  val centred = com.example.ui.theme.LocalGlass.current != null
  Column(
    modifier = modifier
      .then(if (centred) Modifier.fillMaxSize().padding(bottom = 56.dp) else Modifier)
      .fillMaxWidth()
      .padding(horizontal = 24.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = if (centred) Arrangement.Center else Arrangement.Top
  ) {
    Box(
      modifier = Modifier
        .size(64.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(32.dp)
      )
    }
    Spacer(modifier = Modifier.height(16.dp))
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      color = MaterialTheme.colorScheme.onSurface
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = description,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 16.dp)
    )
    if (actionButton != null) {
      Spacer(modifier = Modifier.height(16.dp))
      actionButton()
    }
  }
}

@Composable
fun MobileClockAlarmCard(
  activeAlarmsCount: Int,
  onQuickAlarmClick: () -> Unit,
  onTestAlarmSoundClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  Card(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text("Alarms", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface)
      Text(
        text = when (activeAlarmsCount) {
          0 -> "None on"
          1 -> "1 on"
          else -> "$activeAlarmsCount on"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
      Spacer(modifier = Modifier.height(12.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        com.example.ui.theme.Button(
          onClick = onQuickAlarmClick,
          colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
          ),
          shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)),
          modifier = Modifier.weight(1f).heightIn(min = 44.dp)
        ) {
          Text("Quick alarm", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
        com.example.ui.theme.OutlinedButton(
          onClick = onTestAlarmSoundClick,
          colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
          border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          shape = RoundedCornerShape(com.example.ui.theme.concentricRadius(16.dp, 16.dp)),
          modifier = Modifier.weight(1f).heightIn(min = 44.dp)
        ) {
          Text("Test sound", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickMobileAlarmDialog(
  onDismiss: () -> Unit,
  onConfirm: (subjectName: String, topic: String, delayMinutes: Int, customTime: String?) -> Unit
) {
  var subjectName by remember { mutableStateOf("Study") }
  var topic by remember { mutableStateOf("Study session") }
  var selectedPresetMinutes by remember { mutableStateOf(1) }
  var isCustomTime by remember { mutableStateOf(false) }
  var customTimeInput by remember { mutableStateOf("") }

  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = com.example.ui.theme.dialogBackground(MaterialTheme.colorScheme.surface),
    shape = RoundedCornerShape(20.dp),
    title = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Default.AlarmAdd,
            contentDescription = "Set Quick Alarm",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
          )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
          text = "Set alarm",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface
        )
      }
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Text(
          text = "Pick when the alarm rings.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
          text = "Rings in",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface
        )

        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          listOf(1 to "1 min", 2 to "2 min", 5 to "5 min", 10 to "10 min", 30 to "30 min").forEach { (mins, label) ->
            val selected = !isCustomTime && selectedPresetMinutes == mins
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
              border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
              modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clickable {
                  isCustomTime = false
                  selectedPresetMinutes = mins
                }
            ) {
              Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                  text = label,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  softWrap = false,
                  textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
              }
            }
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .clickable { isCustomTime = !isCustomTime }
        ) {
          androidx.compose.material3.RadioButton(
            selected = isCustomTime,
            onClick = { isCustomTime = true }
          )
          Text(
            text = "Or set an exact time",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
          )
        }

        if (isCustomTime) {
          TimeScrollPickerField(
            label = "Exact Alarm Time",
            timeValue = customTimeInput.ifBlank { "09:00" },
            onTimeChange = { customTimeInput = it },
            modifier = Modifier.fillMaxWidth()
          )
        }

        androidx.compose.material3.OutlinedTextField(
          value = subjectName,
          onValueChange = { subjectName = it },
          label = { Text("Subject") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )

        androidx.compose.material3.OutlinedTextField(
          value = topic,
          onValueChange = { topic = it },
          label = { Text("Note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      com.example.ui.theme.Button(
        onClick = {
          onConfirm(
            subjectName,
            topic,
            selectedPresetMinutes,
            if (isCustomTime) customTimeInput else null
          )
          onDismiss()
        },
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        shape = RoundedCornerShape(10.dp)
      ) {
        Text("Set alarm now", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      androidx.compose.material3.TextButton(onClick = onDismiss) {
        Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  )
}


fun formatTo12Hour(timeStr: String): String {
  if (timeStr.isBlank()) return ""
  val trimmed = timeStr.trim()
  if (trimmed.equals("now", ignoreCase = true)) return "Now"
  if (trimmed.uppercase().contains("AM") || trimmed.uppercase().contains("PM")) {
    val isPm = trimmed.uppercase().contains("PM")
    val cleanDigits = trimmed.replace("AM", "", true).replace("PM", "", true).trim()
    val parts = cleanDigits.split(":")
    if (parts.size >= 2) {
      val h = parts[0].toIntOrNull() ?: return trimmed
      val m = parts[1].take(2).toIntOrNull() ?: 0
      val h12 = if (h == 0) 12 else if (h > 12) h - 12 else h
      return String.format("%d:%02d %s", h12, m, if (isPm) "PM" else "AM")
    }
    return trimmed
  }
  val parts = trimmed.split(":")
  if (parts.size >= 2) {
    val h = parts[0].toIntOrNull() ?: return trimmed
    val m = parts[1].take(2).toIntOrNull() ?: 0
    val isPm = h >= 12
    val h12 = when {
      h == 0 -> 12
      h > 12 -> h - 12
      else -> h
    }
    return String.format("%d:%02d %s", h12, m, if (isPm) "PM" else "AM")
  }
  return trimmed
}

fun formatTimeRange(startTime: String, endTime: String): String {
  val startFormatted = formatTo12Hour(startTime)
  val endFormatted = formatTo12Hour(endTime)
  return if (endFormatted.isBlank()) startFormatted else "$startFormatted - $endFormatted"
}

@Composable
fun TimeScrollPickerField(
  label: String,
  timeValue: String,
  onTimeChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  emptyText: String = "Select Time",
  allowClear: Boolean = false
) {
  var showPicker by remember { mutableStateOf(false) }

  androidx.compose.material3.Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = modifier.clip(RoundedCornerShape(10.dp)).clickable { showPicker = true }
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
      Text(
        text = label,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Spacer(modifier = Modifier.height(2.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = if (timeValue.isNotBlank()) formatTo12Hour(timeValue) else emptyText,
          fontSize = if (timeValue.isNotBlank()) 15.sp else 12.sp,
          fontWeight = if (timeValue.isNotBlank()) FontWeight.Bold else FontWeight.Medium,
          color = if (timeValue.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f)
        )
        if (allowClear && timeValue.isNotBlank()) {
          Spacer(modifier = Modifier.width(4.dp))
          Box(
            modifier = Modifier
              .size(28.dp)
              .clip(CircleShape)
              .clickable { onTimeChange("") },
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = "Clear $label",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(16.dp)
            )
          }
        } else {
          Icon(
            imageVector = androidx.compose.material.icons.Icons.Default.Schedule,
            contentDescription = "Scroll Time Picker",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
          )
        }
      }
    }
  }

  if (showPicker) {
    TimeWheelScrollerDialog(
      title = "Scroll to Select $label",
      initialTimeStr = timeValue,
      allowClear = allowClear,
      onClear = {
        onTimeChange("")
        showPicker = false
      },
      onDismiss = { showPicker = false },
      onConfirm = { newTime ->
        onTimeChange(newTime)
        showPicker = false
      }
    )
  }
}

@Composable
fun TimeWheelScrollerDialog(
  title: String,
  initialTimeStr: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
  allowClear: Boolean = false,
  onClear: (() -> Unit)? = null
) {
  var initH = 10
  var initM = 0
  var initPeriod = "AM"

  try {
    val cleaned = initialTimeStr.trim()
    if (cleaned.contains(":")) {
      val parts = cleaned.split(":")
      var h = parts[0].toIntOrNull() ?: 10
      val m = parts[1].take(2).toIntOrNull() ?: 0
      initM = m
      if (cleaned.uppercase().contains("PM") || h >= 12) {
        initPeriod = "PM"
        if (h > 12) h -= 12
      } else {
        initPeriod = "AM"
      }
      if (h == 0) h = 12
      initH = h
    }
  } catch (_: Exception) {}

  var selectedHour by remember { mutableStateOf(initH) }
  var selectedMinute by remember { mutableStateOf((initM / 5) * 5 % 60) }
  var selectedPeriod by remember { mutableStateOf(initPeriod) }

  val hoursList = (1..12).toList()
  val minutesList = listOf(0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55)

  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = androidx.compose.material.icons.Icons.Default.Schedule,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = title,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface
        )
      }
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        androidx.compose.material3.Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier = Modifier.padding(vertical = 8.dp)
        ) {
          Text(
            text = "${String.format("%02d", selectedHour)}:${String.format("%02d", selectedMinute)} $selectedPeriod",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
          )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(8.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f)
          ) {
            Text("HOUR", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(4.dp))
            androidx.compose.foundation.lazy.LazyColumn(
              modifier = Modifier.fillMaxSize(),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              items(hoursList.size) { idx ->
                val h = hoursList[idx]
                val isSelected = h == selectedHour
                androidx.compose.material3.Surface(
                  shape = RoundedCornerShape(8.dp),
                  color = if (isSelected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                  modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(8.dp)).clickable { selectedHour = h }
                ) {
                  Text(
                    text = String.format("%02d", h),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp)
                  )
                }
              }
            }
          }

          Text(":", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)

          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f)
          ) {
            Text("MINUTE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(4.dp))
            androidx.compose.foundation.lazy.LazyColumn(
              modifier = Modifier.fillMaxSize(),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              items(minutesList.size) { idx ->
                val m = minutesList[idx]
                val isSelected = m == selectedMinute
                androidx.compose.material3.Surface(
                  shape = RoundedCornerShape(8.dp),
                  color = if (isSelected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                  modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(8.dp)).clickable { selectedMinute = m }
                ) {
                  Text(
                    text = String.format("%02d", m),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp)
                  )
                }
              }
            }
          }

          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.weight(1f)
          ) {
            Text("PERIOD", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(8.dp))
            listOf("AM", "PM").forEach { p ->
              val isSelected = p == selectedPeriod
              androidx.compose.material3.Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                modifier = Modifier
                  .fillMaxWidth(0.85f)
                  .padding(vertical = 4.dp)
                  .clip(RoundedCornerShape(8.dp)).clickable { selectedPeriod = p }
              ) {
                Text(
                  text = p,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                  textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                  modifier = Modifier.padding(vertical = 8.dp)
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      com.example.ui.theme.Button(
        onClick = {
          var h24 = selectedHour % 12
          if (selectedPeriod == "PM") h24 += 12
          val formatted = String.format("%02d:%02d", h24, selectedMinute)
          onConfirm(formatted)
        },
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        shape = RoundedCornerShape(10.dp)
      ) {
        Text("Confirm time", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (allowClear && onClear != null) {
          androidx.compose.material3.TextButton(onClick = onClear) {
            Text("Clear", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
          }
        }
        androidx.compose.material3.TextButton(onClick = onDismiss) {
          Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    },
    containerColor = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(16.dp)
  )
}

/** "1 topic", "3 topics": a count with its noun in the right number. */
fun countOf(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"

/** Formats a subject name with its code only when the code isn't already inside the name. */
fun formatSubjectLabel(name: String, code: String = ""): String {
  val cleanName = name.trim()
  val cleanCode = code.trim()
  return if (cleanCode.isBlank() || cleanName.contains(cleanCode, ignoreCase = true)) cleanName
  else "$cleanName ($cleanCode)"
}

data class DropdownOption<T>(
  val value: T,
  val label: String,
  val dotColor: Color? = null
)

/** Compact pill dropdown menu that replaces long horizontal filter sliders. */
@Composable
fun <T> FilterDropdownMenu(
  options: List<DropdownOption<T>>,
  selectedValue: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
  placeholder: String = "All",
  isActive: Boolean = false,
  prefix: String? = null,
  maxLabelWidth: Dp = 280.dp,
  contentDescription: String = "Filter options"
) {
  var expanded by remember { mutableStateOf(false) }
  val selected = options.firstOrNull { it.value == selectedValue }
  val primaryColor = MaterialTheme.colorScheme.primary
  val accentColor = selected?.dotColor ?: primaryColor
  val highlighted = isActive || selected?.dotColor != null
  val displayText = buildString {
    if (!prefix.isNullOrBlank()) append(prefix).append(": ")
    append(selected?.label ?: placeholder)
  }
  Box(modifier = modifier) {
    Surface(
      shape = CircleShape,
      color = if (highlighted) accentColor.copy(alpha = 0.16f)
      else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
      border = BorderStroke(
        1.dp,
        if (highlighted) accentColor.copy(alpha = 0.5f)
        else MaterialTheme.colorScheme.outlineVariant
      ),
      modifier = Modifier.clip(CircleShape).clickable { expanded = true }
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        selected?.dotColor?.let { dot ->
          Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        }
        Text(
          text = displayText,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.widthIn(max = maxLabelWidth)
        )
        Icon(
          imageVector = Icons.Default.KeyboardArrowDown,
          contentDescription = contentDescription,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(16.dp)
        )
      }
    }
    DropdownMenu(
      expanded = expanded,
      onDismissRequest = { expanded = false }
    ) {
      options.forEach { option ->
        val isSelected = option.value == selectedValue
        DropdownMenuItem(
          leadingIcon = option.dotColor?.let { dot ->
            { Box(Modifier.size(9.dp).clip(CircleShape).background(dot)) }
          },
          text = {
            Text(
              text = option.label,
              fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          },
          trailingIcon = {
            if (isSelected) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
          },
          onClick = {
            onSelect(option.value)
            expanded = false
          }
        )
      }
    }
  }
}
