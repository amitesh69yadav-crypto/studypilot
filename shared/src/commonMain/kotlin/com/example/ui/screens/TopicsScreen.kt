package com.example.ui.screens

import com.example.ui.theme.pressSqueeze
import com.example.ui.theme.entrance
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.widthIn
import com.example.platform.LocalPlatformActions
import com.example.platform.PlatformBackHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import com.example.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import com.example.ui.theme.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import com.example.ui.theme.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import com.example.ui.theme.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import com.example.ui.theme.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.StudyTopic
import com.example.data.model.Subject
import com.example.ui.components.EmptyState
import com.example.ui.components.MasteryBadge
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError
import com.example.ui.viewmodel.StudyPilotViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicsScreen(
  viewModel: StudyPilotViewModel,
  showAddDialogOnInit: Boolean = false
) {
  val topics by viewModel.topics.collectAsState()
  val subjects by viewModel.subjects.collectAsState()
  val isAiLoading by viewModel.isAiLoading.collectAsState()

  var searchQuery by remember { mutableStateOf("") }
  var selectedSubjectFilter by remember { mutableStateOf<Long?>(null) }
  var selectedMasteryFilter by remember { mutableStateOf<String?>(null) }
  // Subjects (the default) or every topic in one list; a subject opens to show its topics.
  var showAllTopics by remember { mutableStateOf(false) }
  var openSubjectId by remember { mutableStateOf<Long?>(null) }
  var showAddSubjectDialog by remember { mutableStateOf(false) }
  var pendingDeleteSubject by remember { mutableStateOf<SubjectGroup?>(null) }

  var showAddDialog by remember { mutableStateOf(showAddDialogOnInit) }
  var detailTopic by remember { mutableStateOf<StudyTopic?>(null) }

  val filteredTopics = topics.filter { topic ->
    val matchesSearch = searchQuery.isBlank() ||
      topic.title.contains(searchQuery, ignoreCase = true) ||
      topic.subjectName.contains(searchQuery, ignoreCase = true) ||
      topic.descriptionNotes.contains(searchQuery, ignoreCase = true)

    val matchesSubject = selectedSubjectFilter == null || topic.subjectId == selectedSubjectFilter
    val matchesMastery = selectedMasteryFilter == null || topic.masteryLevel.equals(selectedMasteryFilter, ignoreCase = true)

    matchesSearch && matchesSubject && matchesMastery
  }

  Scaffold(

    // The app's main Scaffold already applies system bar insets.

    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    floatingActionButton = {
      FloatingActionButton(
        onClick = { showAddDialog = true },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = CircleShape
      ) {
        Icon(Icons.Default.Add, contentDescription = "Record Topic")
      }
    }
  ) { padding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(padding)
    ) {
      val groups = remember(subjects, topics) { groupTopicsBySubject(subjects, topics) }
      val openGroup = openSubjectId?.let { id ->
        groups.firstOrNull { it.id == id } ?: if (id == SubjectGroup.GENERAL_ID) SubjectGroup.general(emptyList()) else null
      }
      PlatformBackHandler(enabled = openGroup != null) { openSubjectId = null }

      if (openGroup == null) {
        // On the desktop these sit in the page header beside the title.
        val viewSwitch: @Composable () -> Unit = {
          SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf(false to "Subjects", true to "All topics").forEachIndexed { index, (all, label) ->
              SegmentedButton(
                selected = showAllTopics == all,
                onClick = { showAllTopics = all },
                shape = SegmentedButtonDefaults.itemShape(index, 2)
              ) { Text(label) }
            }
          }
        }
        // In the PC header: the same pill switch as every other page's tabs.
        if (!com.example.ui.HeaderControls {
          com.example.ui.orbit.SegmentedPills(listOf("Subjects", "All topics"), if (showAllTopics) 1 else 0, com.example.ui.theme.LocalGlass.current!!) { showAllTopics = it == 1 }
        }) viewSwitch()
      }

      when {
        openGroup != null -> {
          SubjectHeader(
            group = openGroup,
            quizBusy = isAiLoading,
            onBack = { openSubjectId = null },
            onQuiz = { viewModel.startSubjectQuiz(openGroup.id, openGroup.name) },
            onAddTopic = { showAddDialog = true },
            onDelete = if (openGroup.id != SubjectGroup.GENERAL_ID) {
              { pendingDeleteSubject = openGroup }
            } else null,
            uploadButton = {
              UploadDocumentButton(
                viewModel = viewModel,
                presetSubject = if (openGroup.id == SubjectGroup.GENERAL_ID) "General" else openGroup.name,
                outlined = true,
                modifier = Modifier.heightIn(min = 48.dp)
              )
            }
          )
          if (openGroup.topics.isEmpty()) {
            EmptyState(
              icon = Icons.Default.Book,
              title = "No topics in ${openGroup.name} yet",
              description = "Upload slides or PDFs, or add what you covered in this course.",
              actionButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                  UploadDocumentButton(
                    viewModel = viewModel,
                    presetSubject = if (openGroup.id == SubjectGroup.GENERAL_ID) "General" else openGroup.name
                  )
                  OutlinedButton(onClick = { showAddDialog = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.pressSqueeze()) { Text("Add topic") }
                }
              }
            )
          } else {
            LazyColumn(
              modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              items(openGroup.topics, key = { it.id }) { topic ->
                TopicCard(topic = topic, onClick = { detailTopic = topic }, onDelete = { viewModel.deleteTopic(topic.id) })
              }
            }
          }
        }
        !showAllTopics -> SubjectsGrid(
          groups = groups,
          quizBusy = isAiLoading,
          onOpen = { openSubjectId = it.id },
          onQuiz = { viewModel.startSubjectQuiz(it.id, it.name) },
          onDeleteSubject = { pendingDeleteSubject = it },
          onAddSubject = { showAddSubjectDialog = true }
        )
        else -> {
          // Search Bar
          OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
              if (searchQuery.isNotBlank()) {
                com.example.ui.theme.Hint("Clear") { IconButton(onClick = { searchQuery = "" }, modifier = Modifier.pressSqueeze()) {
                  Icon(Icons.Default.Clear, contentDescription = "Clear")
                } }
              }
            },
            placeholder = { Text("Search topics, keywords, notes...") },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true
          )

          // Subject Filter Dropdown (replaces overflowing horizontal chips)
          val primaryColor = MaterialTheme.colorScheme.primary
          val subjectFilterOptions = remember(subjects, primaryColor) {
            listOf(com.example.ui.components.DropdownOption<Long?>(value = null, label = "All subjects")) +
              subjects.map { sub ->
                com.example.ui.components.DropdownOption<Long?>(
                  value = sub.id,
                  label = com.example.ui.components.formatSubjectLabel(sub.name, sub.code),
                  dotColor = com.example.platform.parseHexColor(sub.colorHex) ?: primaryColor
                )
              }
          }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.CenterStart
          ) {
            com.example.ui.components.FilterDropdownMenu(
              options = subjectFilterOptions,
              selectedValue = selectedSubjectFilter,
              onSelect = { selectedSubjectFilter = it },
              placeholder = "All subjects",
              isActive = selectedSubjectFilter != null,
              contentDescription = "Filter topics by subject"
            )
          }

          Spacer(modifier = Modifier.height(8.dp))

          if (filteredTopics.isEmpty()) {
            EmptyState(
              icon = Icons.Default.Book,
              title = "No topics found",
              description = "Add what you studied after each lecture.",
              actionButton = {
                Button(onClick = { showAddDialog = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.pressSqueeze()) {
                  Text("Add topic")
                }
              }
            )
          } else {
            LazyColumn(
              modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              items(filteredTopics, key = { it.id }) { topic ->
                TopicCard(
                  topic = topic,
                  onClick = { detailTopic = topic },
                  onDelete = { viewModel.deleteTopic(topic.id) }
                )
              }
            }
          }
        }
      }
    }
  }

  // Delete Subject confirmation dialog
  pendingDeleteSubject?.let { grp ->
    val targetSubject = subjects.firstOrNull { it.id == grp.id }
    if (targetSubject == null) {
      pendingDeleteSubject = null
    } else {
      AlertDialog(
        onDismissRequest = { pendingDeleteSubject = null },
        title = { Text("Delete ${targetSubject.name}?", fontWeight = FontWeight.Bold) },
        text = {
          Text(
            "This removes ${targetSubject.name} and its uploaded course files. Your own topics and notes stay under General.",
            style = MaterialTheme.typography.bodyMedium
          )
        },
        confirmButton = {
          Button(
            onClick = {
              viewModel.deleteSubject(targetSubject)
              if (openSubjectId == targetSubject.id) openSubjectId = null
              pendingDeleteSubject = null
            },
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError
            ),
            shape = RoundedCornerShape(10.dp), modifier = Modifier.pressSqueeze()
          ) { Text("Delete") }
        },
        dismissButton = {
          TextButton(onClick = { pendingDeleteSubject = null }, modifier = Modifier.pressSqueeze()) { Text("Cancel") }
        }, modifier = Modifier.entrance()
      )
    }
  }

  // Add Topic Dialog (3 input methods: Manual, Upload, Paste)
  if (showAddSubjectDialog) {
    AddSubjectDialog(
      onDismiss = { showAddSubjectDialog = false },
      onConfirm = { name, code ->
        viewModel.addSubject(name, code, SUBJECT_COLORS[subjects.size % SUBJECT_COLORS.size])
        showAddSubjectDialog = false
      }
    )
  }

  if (showAddDialog) {
    AddTopicDialog(
      subjects = subjects,
      initialSubjectId = openSubjectId,
      onDismiss = { showAddDialog = false },
      onConfirm = { subjectId, subjectName, title, notes, sourceType, fileName, generateQuestions ->
        viewModel.addTopic(
          subjectId = subjectId,
          subjectName = subjectName,
          title = title,
          descriptionNotes = notes,
          sourceType = sourceType,
          uploadedFileName = fileName,
          generateQuestionsImmediately = generateQuestions
        )
        showAddDialog = false
      }
    )
  }

  // Topic Details & Spaced Repetition Dialog
  detailTopic?.let { topic -> TopicDetailHost(viewModel, topic) { detailTopic = it } }

}

@Composable
fun TopicCard(
  topic: StudyTopic,
  onClick: () -> Unit,
  onDelete: () -> Unit
) {
  Card(
    onClick = onClick,
    modifier = Modifier
      .fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalAlignment = Alignment.Top
    ) {

      Column(modifier = Modifier.weight(1f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            modifier = Modifier
              .weight(1f, fill = false)
              .padding(end = 8.dp)
          ) {
            Text(
              text = topic.subjectName,
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
          }

          Row(verticalAlignment = Alignment.CenterVertically) {
            MasteryBadge(level = topic.masteryLevel)
            com.example.ui.theme.Hint("Delete") { IconButton(onClick = onDelete, modifier = Modifier.size(44.dp).pressSqueeze()) {
              Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            } }
          }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = topic.title,
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = notesPreview(topic.descriptionNotes),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Studied ${friendlyDate(topic.dateStudied)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
              .weight(1f)
              .padding(end = 8.dp)
          )
          Text(
            text = "Review ${friendlyDate(topic.nextRevisionDate)}",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTopicDialog(
  subjects: List<Subject>,
  /** Subject to start with: an opened subject, [SubjectGroup.GENERAL_ID] for none, or null for the first. */
  initialSubjectId: Long? = null,
  onDismiss: () -> Unit,
  onConfirm: (Long, String, String, String, String, String?, Boolean) -> Unit
) {
  var selectedTab by remember { mutableIntStateOf(0) } // 0: Manual, 1: Upload Materials, 2: Paste Lecture Notes
  var selectedSubject by remember {
    mutableStateOf(if (initialSubjectId == null) subjects.firstOrNull() else subjects.firstOrNull { it.id == initialSubjectId })
  }
  var title by remember { mutableStateOf("") }
  var manualNotes by remember { mutableStateOf("") }
  var pastedNotes by remember { mutableStateOf("") }
  var uploadedFileName by remember { mutableStateOf<String?>(null) }
  var uploadedFileContent by remember { mutableStateOf("") }
  var uploadError by remember { mutableStateOf<String?>(null) }
  var readingUpload by remember { mutableStateOf(false) }
  var generateQuestionsImmediate by remember { mutableStateOf(true) }
  val actions = LocalPlatformActions.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()

  var expandedDropdown by remember { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add topic", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        val visibleTabs = if (actions.pickDocument != null) {
          listOf(0 to "Manual", 1 to "Upload", 2 to "Paste")
        } else {
          listOf(0 to "Manual", 2 to "Paste")
        }
        TabRow(
          selectedTabIndex = visibleTabs.indexOfFirst { it.first == selectedTab }.coerceAtLeast(0),
          containerColor = MaterialTheme.colorScheme.surfaceVariant,
          contentColor = MaterialTheme.colorScheme.primary
        ) {
          visibleTabs.forEach { (tabId, label) ->
            Tab(
              selected = selectedTab == tabId,
              onClick = { selectedTab = tabId },
              text = { Text(label, fontSize = 12.sp, fontWeight = if (selectedTab == tabId) FontWeight.Bold else FontWeight.Normal) }
            )
          }
        }

        // Subject selector
        ExposedDropdownMenuBox(
          expanded = expandedDropdown,
          onExpandedChange = { expandedDropdown = !expandedDropdown }
        ) {
          OutlinedTextField(
            value = selectedSubject?.name ?: "General (no subject)",
            onValueChange = {},
            readOnly = true,
            label = { Text("Subject") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedDropdown) },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
              .fillMaxWidth()
              .menuAnchor(MenuAnchorType.PrimaryNotEditable)
          )
          ExposedDropdownMenu(
            expanded = expandedDropdown,
            onDismissRequest = { expandedDropdown = false }
          ) {
            subjects.forEach { sub ->
              DropdownMenuItem(
                text = { Text("${sub.code}: ${sub.name}") },
                onClick = {
                  selectedSubject = sub
                  expandedDropdown = false
                }
              )
            }
            DropdownMenuItem(
              text = { Text("General (no subject)") },
              onClick = {
                selectedSubject = null
                expandedDropdown = false
              }
            )
          }
        }

        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Topic (e.g. Graph Algorithms)") },
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.fillMaxWidth(),
          singleLine = true
        )

        when (selectedTab) {
          0 -> {
            OutlinedTextField(
              value = manualNotes,
              onValueChange = { manualNotes = it },
              label = { Text("Notes") },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth(),
              minLines = 3,
              maxLines = 5
            )
          }
          1 -> {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .padding(16.dp),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              Icon(Icons.Default.UploadFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = uploadedFileName ?: "Attach PDF, PowerPoint (.pptx) or Word (.docx)",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )
              uploadError?.let { err ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
              }
              Spacer(modifier = Modifier.height(8.dp))
              val pick = actions.pickDocument
              if (pick != null) {
                Button(
                  enabled = !readingUpload,
                  onClick = {
                    scope.launch {
                      uploadError = null
                      readingUpload = true
                      try {
                        val picked = runCatching { pick.invoke() }.getOrElse {
                          uploadError = it.message ?: "Couldn't read that file"
                          return@launch
                        } ?: return@launch
                        val docType = com.example.data.docs.DocumentText.typeOf(picked.name)
                        if (docType == null) {
                          uploadError = "Only PDF, PowerPoint (.pptx), Word (.docx), Excel (.xlsx), or images are supported."
                          return@launch
                        }
                        val extracted = withContext(Dispatchers.Default) {
                          val fast = com.example.data.docs.DocumentText.pages(picked.bytes, docType).joinToString("\n\n").trim()
                          if (fast.isNotBlank()) fast
                          else com.example.data.docs.DocumentText.pagesWithOcr(picked.bytes, docType).joinToString("\n\n").trim()
                        }
                        if (extracted.isBlank()) {
                          uploadError = "No selectable text found (use Upload document inside the subject or Notes to scan visual/image PDFs)."
                          return@launch
                        }
                        uploadedFileName = picked.name
                        uploadedFileContent = extracted.take(15_000)
                        if (title.isBlank()) title = picked.name.substringBeforeLast('.')
                      } finally {
                        readingUpload = false
                      }
                    }
                  },
                  shape = RoundedCornerShape(10.dp), modifier = Modifier.pressSqueeze(!readingUpload)
                ) {
                  if (readingUpload) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Reading…")
                  } else {
                    Text(if (uploadedFileName == null) "Choose File" else "Change File")
                  }
                }
              } else {
                Text(
                  "File picker unavailable on this platform. Use the Paste tab instead.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          }
          2 -> {
            OutlinedTextField(
              value = pastedNotes,
              onValueChange = { pastedNotes = it },
              label = { Text("Paste notes or slide text") },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth(),
              minLines = 4,
              maxLines = 6
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (title.isNotBlank()) {
            val subName = selectedSubject?.name ?: "General"
            val subId = selectedSubject?.id ?: SubjectGroup.GENERAL_ID
            val (notes, type, fileName) = when (selectedTab) {
              0 -> Triple(manualNotes.ifBlank { "Studied core concepts of $title." }, "MANUAL", null)
              1 -> Triple(uploadedFileContent.ifBlank { "Uploaded slides on $title." }, "UPLOAD", uploadedFileName)
              else -> Triple(pastedNotes.ifBlank { "Pasted notes on $title." }, "PASTED", null)
            }
            onConfirm(subId, subName, title, notes, type, fileName, generateQuestionsImmediate)
          }
        },
        shape = RoundedCornerShape(10.dp), modifier = Modifier.pressSqueeze()
      ) {
        Text("Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.pressSqueeze()) {
        Text("Cancel")
      }
    }, modifier = Modifier.entrance()
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicDetailDialog(
  topic: StudyTopic,
  subjects: List<Subject> = emptyList(),
  onMoveToSubject: (Subject?) -> Unit = {},
  isAiLoading: Boolean,
  onDismiss: () -> Unit,
  onSummarizeAi: () -> Unit,
  onUpdateMastery: (String) -> Unit,
  onAskTutor: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(topic.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        MasteryBadge(level = topic.masteryLevel)
      }
    },
    text = {
      LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        item {
          Text(
            text = "Recorded ${friendlyDate(topic.dateStudied)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }

        item {
          var expanded by remember { mutableStateOf(false) }
          val current = subjects.firstOrNull { it.id == topic.subjectId }
          ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
            OutlinedTextField(
              value = current?.name ?: "General (no subject)",
              onValueChange = {},
              readOnly = true,
              label = { Text("Subject") },
              trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable)
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
              subjects.forEach { sub ->
                DropdownMenuItem(
                  text = { Text(sub.name) },
                  onClick = {
                    expanded = false
                    if (sub.id != topic.subjectId) onMoveToSubject(sub)
                  }
                )
              }
              DropdownMenuItem(
                text = { Text("General (no subject)") },
                onClick = {
                  expanded = false
                  if (current != null) onMoveToSubject(null)
                }
              )
            }
          }
        }

        item {
          Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              Text("Lecture notes", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
              Spacer(modifier = Modifier.height(4.dp))
              LectureNotes(topic.descriptionNotes)
            }
          }
        }

        // Spaced Repetition Stats Card
        item {
          Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              Text("Spaced repetition schedule", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                "Review " + if (topic.repetitionIntervalDays <= 1) "every day" else "every ${topic.repetitionIntervalDays} days",
                style = MaterialTheme.typography.bodySmall
              )
              if (topic.nextRevisionDate.isNotBlank()) Text("Next review ${friendlyDate(topic.nextRevisionDate)}", style = MaterialTheme.typography.bodySmall)
              Text(
                if (topic.timesTested == 0) "Not tested yet"
                else "Tested ${com.example.ui.components.countOf(topic.timesTested, "time")}, ${topic.timesCorrect} right",
                style = MaterialTheme.typography.bodySmall
              )
            }
          }
        }

        // AI Summary if available
        if (!topic.aiSummary.isNullOrBlank()) {
          item {
            Card(
              shape = RoundedCornerShape(12.dp),
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f))
            ) {
              Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("AI summary", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(modifier = Modifier.height(8.dp))
                com.example.ui.components.FormattedTutorResponse(topic.aiSummary)
              }
            }
          }
        }

        // AI Summarize Action Button: only until the topic has a summary.
        if (topic.aiSummary.isNullOrBlank()) item {
          Button(
            onClick = onSummarizeAi,
            enabled = !isAiLoading,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().pressSqueeze(!isAiLoading)
          ) {
            if (isAiLoading) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Summarizing...")
            } else {
              Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("Summarize with AI")
            }
          }
        }

        // Ask AI Tutor Action Button
        item {
          OutlinedButton(
            onClick = onAskTutor,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().pressSqueeze()
          ) {
            Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Ask the tutor about this")
          }
        }

        // Manual Spaced Repetition Overrides
        item {
          Column {
            Text("Set mastery", style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              OutlinedButton(
                onClick = { onUpdateMastery("MASTERED") },
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).pressSqueeze()
              ) {
                Text("Understood", fontSize = 11.sp, color = EmeraldSuccess, maxLines = 1, softWrap = false)
              }
              OutlinedButton(
                onClick = { onUpdateMastery("STRUGGLING") },
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).pressSqueeze()
              ) {
                Text("Needs review", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.pressSqueeze()) {
        Text("Done")
      }
    }, modifier = Modifier.entrance()
  )
}

/** The topic details dialog, shared by the Topics page and the Today page's Recent list. */
@Composable
fun TopicDetailHost(viewModel: StudyPilotViewModel, topic: StudyTopic, onTopic: (StudyTopic?) -> Unit) {
  val subjects by viewModel.subjects.collectAsState()
  val isAiLoading by viewModel.isAiLoading.collectAsState()

    TopicDetailDialog(
      topic = topic,
      subjects = subjects,
      onMoveToSubject = { subject ->
        viewModel.moveTopicToSubject(topic, subject)
        onTopic(topic.copy(subjectId = subject?.id ?: SubjectGroup.GENERAL_ID, subjectName = subject?.name ?: "General"))
      },
      isAiLoading = isAiLoading,
      onDismiss = { onTopic(null) },
      onSummarizeAi = {
        viewModel.summarizeAndSaveTopic(topic) { onTopic(it) }
      },
      onUpdateMastery = { newMastery ->
        viewModel.updateTopicMastery(topic, newMastery)
        onTopic(topic.copy(masteryLevel = newMastery))
      },
      onAskTutor = {
        onTopic(null)
        viewModel.openTutorForSubject(topic.subjectId, "Can you explain '${topic.title}' from ${topic.subjectName} in detail?")
      }
    )
}

/** "2026-11-28" as "Nov 28", or as it is when it isn't a date. */
private fun friendlyDate(date: String): String = runCatching {
  val parsed = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(date)!!
  java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(parsed)
}.getOrDefault(date)

/**
 * Notes as they were saved, often question-and-answer pairs from an imported chat ("Q: … A: …") with
 * Markdown in the answers. Each question becomes a bold heading and each answer is rendered as
 * formatted text: headings, bold, lists and code.
 */
@Composable
private fun LectureNotes(notes: String) {
  val parts = remember(notes) { splitQuestionsAndAnswers(notes) }
  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    parts.forEachIndexed { i, (question, answer) ->
      if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (question != null) {
          Text(question, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
        }
        if (answer.isNotBlank()) com.example.ui.components.FormattedTutorResponse(answer)
      }
    }
  }
}

/** Splits notes into (question, answer) pairs on lines starting "Q:"; plain notes come back as one part. */
private fun splitQuestionsAndAnswers(notes: String): List<Pair<String?, String>> {
  val parts = mutableListOf<Pair<String?, StringBuilder>>()
  for (line in notes.lines()) {
    val trimmed = line.trimStart()
    when {
      trimmed.startsWith("Q:", ignoreCase = false) -> parts += trimmed.removePrefix("Q:").trim().replaceFirstChar { it.uppercase() } to StringBuilder()
      else -> {
        if (parts.isEmpty()) parts += null to StringBuilder()
        val text = if (trimmed.startsWith("A:")) trimmed.removePrefix("A:").trimStart() else line
        parts.last().second.appendLine(text)
      }
    }
  }
  return parts.map { (q, a) -> q to a.toString().trim() }.filter { it.first != null || it.second.isNotBlank() }
}

/** A one-glance line from the notes: no "Q:"/"A:" labels or Markdown marks, cut at about 120 characters. */
private fun notesPreview(notes: String): String {
  val plain = notes.lines()
    .map { it.trim().removePrefix("Q:").removePrefix("A:").trim().trimStart('#', '*', '-', ' ').replace("**", "").replace("__", "") }
    .filter { it.isNotBlank() }
    .joinToString(" · ")
  return if (plain.length > 120) plain.take(118).trimEnd() + "…" else plain
}
