package com.example.ui.screens

import com.example.ui.theme.pressSqueeze
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.docs.DocumentText
import com.example.data.docs.PptxVisualParser
import com.example.data.docs.decodeImageBitmap
import com.example.data.model.CourseDocument
import com.example.platform.LocalPlatformActions
import com.example.platform.PlatformActions
import com.example.ui.theme.Button
import com.example.ui.theme.OutlinedButton
import com.example.ui.theme.dialogBackground
import com.example.ui.viewmodel.StudyPilotViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Upload document": pick a PDF, PowerPoint, Excel, Word, or image file on PC, select specific
 * slides/sheets/pages in a split-pane preview, and scan into topics with $0 client-side parsing.
 */
@Composable
fun UploadDocumentButton(viewModel: StudyPilotViewModel, presetSubject: String? = null, modifier: Modifier = Modifier, outlined: Boolean = false) {
  val actions = LocalPlatformActions.current
  val scope = rememberCoroutineScope()
  var picked by remember { mutableStateOf<PlatformActions.PickedFile?>(null) }
  var picking by remember { mutableStateOf(false) }
  val pick = actions.pickDocument
  val onClick: () -> Unit = {
    if (!picking) {
      picking = true
      scope.launch {
        try {
          runCatching { pick?.invoke() }
            .onSuccess { if (it != null) picked = it }
            .onFailure { actions.showMessage(it.message ?: "Couldn't open that file") }
        } finally {
          picking = false
        }
      }
    }
  }
  if (pick == null) return
  if (outlined) OutlinedButton(onClick = onClick, enabled = !picking, modifier = (modifier).pressSqueeze(!picking)) { UploadLabel() }
  else Button(onClick = onClick, enabled = !picking, modifier = (modifier).pressSqueeze(!picking)) { UploadLabel() }

  picked?.let { file ->
    ChooseSubjectDialog(
      viewModel = viewModel,
      file = file,
      preset = presetSubject,
      onDismiss = { picked = null },
      onConfirm = { subject, selectedPages ->
        viewModel.uploadDocument(file.name, file.bytes, subject, selectedPages)
        picked = null
      }
    )
  }
}

@Composable
private fun UploadLabel() {
  Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
  Spacer(Modifier.width(6.dp))
  Text("Upload one", maxLines = 1)
}

/** Picks multiple files and auto-sorts Important study docs into matching subjects while skipping non-study files. */
@Composable
fun AutoImportDocumentsButton(viewModel: StudyPilotViewModel, presetSubject: String? = null, modifier: Modifier = Modifier) {
  val actions = LocalPlatformActions.current
  val scope = rememberCoroutineScope()
  val pickMulti = actions.pickMultipleDocuments ?: return
  var picking by remember { mutableStateOf(false) }
  Button(
    onClick = {
      if (!picking) {
        picking = true
        scope.launch {
          try {
            runCatching { pickMulti() }
              .onSuccess { list -> if (list.isNotEmpty()) viewModel.autoImportDocuments(list, hintSubject = presetSubject) }
              .onFailure { actions.showMessage(it.message ?: "Couldn't read selected files") }
          } finally {
            picking = false
          }
        }
      }
    },
    enabled = !picking,
    modifier = (modifier).pressSqueeze(!picking)
  ) {
    Icon(Icons.Default.DriveFolderUpload, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(if (picking) "Sorting…" else "Auto-import files", maxLines = 1)
  }
}

/** Picks an entire folder and auto-sorts its study files into subjects while skipping non-study clutter. */
@Composable
fun ImportFolderDocumentsButton(viewModel: StudyPilotViewModel, presetSubject: String? = null, modifier: Modifier = Modifier) {
  val actions = LocalPlatformActions.current
  val scope = rememberCoroutineScope()
  val pickFolder = actions.pickFolderDocuments ?: return
  var picking by remember { mutableStateOf(false) }
  OutlinedButton(
    onClick = {
      if (!picking) {
        picking = true
        scope.launch {
          try {
            runCatching { pickFolder() }
              .onSuccess { list -> if (list.isNotEmpty()) viewModel.autoImportDocuments(list, hintSubject = presetSubject) }
              .onFailure { actions.showMessage(it.message ?: "Couldn't scan that folder") }
          } finally {
            picking = false
          }
        }
      }
    },
    enabled = !picking,
    modifier = (modifier).pressSqueeze(!picking)
  ) {
    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(if (picking) "Scanning…" else "Import folder", maxLines = 1)
  }
}

/** Parses expressions like "1-3, 5, 8-10" into valid 1-based indices within [1, maxPage]. */
internal fun parsePageRangeSpec(spec: String, maxPage: Int): Set<Int> {
  if (maxPage <= 0 || spec.isBlank()) return emptySet()
  val out = linkedSetOf<Int>()
  for (token in spec.split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }) {
    if ('-' in token) {
      val parts = token.split('-', limit = 2)
      val start = parts[0].trim().toIntOrNull()
      val end = parts[1].trim().toIntOrNull()
      if (start != null && end != null) {
        val lo = minOf(start, end).coerceIn(1, maxPage)
        val hi = maxOf(start, end).coerceIn(1, maxPage)
        for (p in lo..hi) out += p
      }
    } else {
      token.toIntOrNull()?.takeIf { it in 1..maxPage }?.let { out += it }
    }
  }
  return out
}

/** Subject picker + large-screen PC split-pane slide/sheet/page range selector & live preview. */
@Composable
private fun ChooseSubjectDialog(
  viewModel: StudyPilotViewModel,
  file: PlatformActions.PickedFile,
  preset: String?,
  onDismiss: () -> Unit,
  onConfirm: (subject: String, selectedPages: Set<Int>?) -> Unit
) {
  val subjects by viewModel.subjects.collectAsState()
  val cleanPreset = preset?.trim()?.takeIf { it.isNotBlank() }
  val rawNames = listOf("General") + subjects.map { it.name.trim() }.filter { it.isNotBlank() && !it.equals("General", true) }
  val matchedPreset = cleanPreset?.let { p -> rawNames.firstOrNull { it.equals(p, ignoreCase = true) } } ?: cleanPreset
  val names = if (matchedPreset != null && rawNames.none { it.equals(matchedPreset, ignoreCase = true) }) {
    rawNames + matchedPreset
  } else rawNames
  SplitPaneDocumentDialog(
    subjectNames = names,
    file = file,
    preset = matchedPreset,
    onDismiss = onDismiss,
    onConfirm = onConfirm
  )
}

@Composable
internal fun SplitPaneDocumentDialog(
  subjectNames: List<String>,
  file: PlatformActions.PickedFile,
  preset: String? = null,
  initialRangeSpec: String? = null,
  initialFocusedPage: Int = 1,
  preExtractedPages: List<String>? = null,
  onDismiss: () -> Unit,
  onConfirm: (subject: String, selectedPages: Set<Int>?) -> Unit
) {
  val names = subjectNames.ifEmpty { listOf("General") }
  var chosen by remember { mutableStateOf(preset ?: "General") }
  var newName by remember { mutableStateOf("") }
  var creating by remember { mutableStateOf(false) }

  val docType = remember(file) { DocumentText.typeOf(file.name) ?: "pdf" }
  var extracting by remember(file) { mutableStateOf(preExtractedPages == null) }
  var pages by remember(file) { mutableStateOf(preExtractedPages ?: emptyList()) }
  var selectedPages by remember(file) {
    mutableStateOf(
      if (preExtractedPages != null && preExtractedPages.isNotEmpty()) {
        initialRangeSpec?.let { parsePageRangeSpec(it, preExtractedPages.size) }?.takeIf { it.isNotEmpty() }
          ?: (1..preExtractedPages.size).toSet()
      } else emptySet()
    )
  }
  var focusedPage by remember(file) { mutableIntStateOf(initialFocusedPage) }
  var rangeInput by remember(file) {
    mutableStateOf(
      initialRangeSpec
        ?: if (preExtractedPages != null && preExtractedPages.size > 1) "1-${preExtractedPages.size}" else ""
    )
  }

  LaunchedEffect(file) {
    if (preExtractedPages != null) return@LaunchedEffect
    extracting = true
    val extracted = withContext(Dispatchers.Default) {
      if (docType == "image") DocumentText.pagesWithOcr(file.bytes, docType)
      else DocumentText.pages(file.bytes, docType)
    }
    pages = extracted
    val initialSelected = initialRangeSpec?.let { parsePageRangeSpec(it, extracted.size) }?.takeIf { it.isNotEmpty() }
      ?: if (extracted.isNotEmpty()) (1..extracted.size).toSet() else emptySet()
    selectedPages = initialSelected
    focusedPage = initialFocusedPage.coerceIn(1, extracted.size.coerceAtLeast(1))
    rangeInput = initialRangeSpec ?: if (extracted.size > 1) "1-${extracted.size}" else ""
    extracting = false
  }

  val totalChars = remember(pages) { pages.sumOf { it.length.coerceAtLeast(80) } }
  val selectedChars = remember(pages, selectedPages) {
    selectedPages.sumOf { (pages.getOrNull(it - 1)?.length ?: 0).coerceAtLeast(80) }
  }
  val savedPct = if (pages.size > 1 && totalChars > 0 && selectedPages.size < pages.size) {
    (((totalChars - selectedChars) * 100) / totalChars).coerceIn(1, 99)
  } else 0
  val unitNoun = when (docType) {
    "pptx" -> "slides"
    "xlsx" -> "sheets"
    "docx" -> "sections"
    else -> "pages"
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
      val widePane = maxWidth >= 600.dp && pages.size > 1
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = dialogBackground(MaterialTheme.colorScheme.surface),
        tonalElevation = 6.dp,
        modifier = Modifier
          .widthIn(max = if (widePane) 920.dp else 500.dp)
          .fillMaxWidth()
          .heightIn(max = 700.dp)
      ) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(Modifier.weight(1f)) {
              Text("Add document to study", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
              Text(
                file.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = if (savedPct > 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
            ) {
              val badge = when {
                extracting -> "Reading locally…"
                pages.size <= 1 -> docType.uppercase()
                savedPct > 0 -> "${selectedPages.size}/${pages.size} $unitNoun · ~$savedPct% fewer tokens"
                else -> "${pages.size} $unitNoun"
              }
              Text(
                badge,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (savedPct > 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
              )
            }
          }

          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.weight(1f)) {
              Dropdown(
                label = "Subject",
                options = names.map { it to it } + (NEW_SUBJECT to "New subject…"),
                selected = if (creating) NEW_SUBJECT else chosen,
                onSelect = { key -> if (key == NEW_SUBJECT) creating = true else { creating = false; chosen = key; newName = "" } }
              )
            }
            if (creating) {
              OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                label = { Text("New subject name") },
                modifier = Modifier.weight(1f)
              )
            }
          }

          if (extracting) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
              Text("Extracting text on this device ($0 parsing cost)…", style = MaterialTheme.typography.bodySmall)
            }
          } else if (widePane) {
            HorizontalDivider()
            Row(
              modifier = Modifier.weight(1f, fill = false).heightIn(min = 260.dp, max = 420.dp).fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
              // Left pane: range input + selectable slide/sheet/page list
              Column(Modifier.weight(0.45f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  OutlinedTextField(
                    value = rangeInput,
                    onValueChange = {
                      rangeInput = it
                      val parsed = parsePageRangeSpec(it, pages.size)
                      if (parsed.isNotEmpty()) {
                        selectedPages = parsed
                        if (focusedPage !in parsed) focusedPage = parsed.first()
                      }
                    },
                    singleLine = true,
                    label = { Text("Select $unitNoun (e.g. 1-4, 7)") },
                    modifier = Modifier.weight(1f)
                  )
                  TextButton(onClick = {
                    selectedPages = (1..pages.size).toSet()
                    rangeInput = "1-${pages.size}"
                  }, modifier = Modifier.pressSqueeze()) { Text("All") }
                  TextButton(onClick = {
                    selectedPages = emptySet()
                    rangeInput = ""
                  }, modifier = Modifier.pressSqueeze()) { Text("None") }
                }

                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  itemsIndexed(pages) { idx, pageText ->
                    val pageNum = idx + 1
                    val isChecked = pageNum in selectedPages
                    val isFocused = pageNum == focusedPage
                    val label = DocumentText.unitLabel(docType, pageNum, pageText)
                    val snippet = pageText.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("[Sheet:") }
                      ?.trim()
                      ?: if (docType == "pdf") "Scanned / visual page (local OCR runs if selected)" else "Empty"
                    Surface(
                      shape = RoundedCornerShape(10.dp),
                      color = if (isFocused) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                      else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                      border = if (isFocused) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                      modifier = Modifier.fillMaxWidth().clickable { focusedPage = pageNum }
                    ) {
                      Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                      ) {
                        Checkbox(
                          checked = isChecked,
                          onCheckedChange = { checked ->
                            selectedPages = if (checked) selectedPages + pageNum else selectedPages - pageNum
                            focusedPage = pageNum
                          }
                        )
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                          Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                          Text(snippet, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                      }
                    }
                  }
                }
              }

              // Right pane: live preview of focused page/slide/sheet
              val previewIdx = (focusedPage - 1).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
              val previewText = pages.getOrNull(previewIdx).orEmpty()
              val previewLabel = DocumentText.unitLabel(docType, previewIdx + 1, previewText)
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.weight(0.55f).fillMaxHeight()
              ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(previewLabel, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    Text(
                      if (previewText.isBlank()) "0 chars" else "${previewText.length} chars · ~${(previewText.length / 4).coerceAtLeast(1)} tokens",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                  }
                  HorizontalDivider()
                  Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                      Text(
                        previewText.ifBlank {
                          if (docType == "pdf") "No embedded text on this page. On-device OCR (or cloud vision if needed) will read it only if selected."
                          else "No text found in this section."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (previewText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                      )
                    }
                  }
                }
              }
            }
          } else {
            // Single unit (1-page PDF/Doc/Sheet/Image) or compact width
            if (pages.size > 1) {
              OutlinedTextField(
                value = rangeInput,
                onValueChange = {
                  rangeInput = it
                  val parsed = parsePageRangeSpec(it, pages.size)
                  if (parsed.isNotEmpty()) selectedPages = parsed
                },
                singleLine = true,
                label = { Text("Select $unitNoun (e.g. 1-4, 7)") },
                modifier = Modifier.fillMaxWidth()
              )
            }
            val singleText = pages.firstOrNull().orEmpty()
            if (singleText.isNotBlank()) {
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
              ) {
                Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                  Text(singleText.take(1500), style = MaterialTheme.typography.bodySmall)
                }
              }
            } else {
              Text(
                if (docType == "image") "No text detected locally by OCR yet; cloud AI vision can read diagrams or handwriting if configured."
                else "The AI reads your selection into topics with study notes for quizzes and the tutor.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }

          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDismiss, modifier = Modifier.pressSqueeze()) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            Button(
              onClick = {
                val sub = if (creating) newName.trim().ifBlank { chosen } else chosen
                val subset = if (pages.size > 1 && selectedPages.size in 1 until pages.size) selectedPages.toSet() else null
                onConfirm(sub, subset)
              },
              enabled = !extracting && (!creating || newName.isNotBlank()) && (pages.isEmpty() || selectedPages.isNotEmpty()), modifier = Modifier.pressSqueeze()
            ) {
              Text(if (pages.size > 1 && selectedPages.size < pages.size) "Scan ${selectedPages.size} selected" else "Add & Scan")
            }
          }
        }
      }
    }
  }
}

/** The loading screen while a quiz's questions are written: what it's for, how far, and a way out. */
@Composable
fun QuizPrepOverlay(viewModel: StudyPilotViewModel) {
  val prep by viewModel.quizPrep.collectAsState()
  val cloudFirst by viewModel.quizCloudFirst.collectAsState()
  val p = prep ?: return
  Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
    Card(
      shape = RoundedCornerShape(20.dp),
      colors = CardDefaults.cardColors(containerColor = dialogBackground(MaterialTheme.colorScheme.surface)),
      modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
    ) {
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Making your quiz", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
        Text(p.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (p.total > 0) {
          LinearProgressIndicator(progress = { p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
          Text(
            "${p.done} of ${p.total} topics ready" + if (p.current.isNotBlank() && p.done < p.total) " · ${p.current}" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
          )
        } else {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          Text("Choosing topics…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
          if (cloudFirst) "Questions are written by your API key's model when it's set." else "Questions are written by the AI chosen in Settings.",
          style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
          TextButton(onClick = { viewModel.cancelQuizPrep() }, modifier = Modifier.pressSqueeze()) { Text("Cancel") }
        }
      }
    }
  }
}

/** Beside "import a link": add a lecture PDF, slides or a Word file to a subject's knowledge. */
@Composable
fun UploadDocumentCard(viewModel: StudyPilotViewModel) {
  if (LocalPlatformActions.current.pickDocument == null) return
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Upload a document", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
      Text(
        "A lecture PDF, slides (.pptx) or a Word file. Choose its subject; the AI reads it into topics with notes for the tutor, and you can make a quiz from it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
      UploadDocumentButton(viewModel)
    }
  }
}

private const val NEW_SUBJECT = "\u0000new"

/**
 * A dropdown list: shows the chosen option in a field and opens a menu of [options] (key to label).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Dropdown(label: String, options: List<Pair<String, String>>, selected: String?, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  androidx.compose.material3.ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = modifier) {
    OutlinedTextField(
      value = options.firstOrNull { it.first == selected }?.second ?: "",
      onValueChange = {},
      readOnly = true,
      singleLine = true,
      label = { Text(label) },
      trailingIcon = { androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
      modifier = Modifier.fillMaxWidth().menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable)
    )
    ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      options.forEach { (key, text) ->
        androidx.compose.material3.DropdownMenuItem(
          text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          onClick = { onSelect(key); open = false }
        )
      }
    }
  }
}

private enum class PreviewMode { BOTH, ORIGINAL, TEXT }

/**
 * Persistent document preview overlay: opens [DocumentPreviewDialog] on top of any screen, or
 * collapses into a floating corner pill when minimized so the student can keep studying.
 */
@Composable
fun DocumentPreviewOverlay(viewModel: StudyPilotViewModel) {
  val doc by viewModel.previewDoc.collectAsState()
  val minimized by viewModel.previewMinimized.collectAsState()
  val page by viewModel.previewPage.collectAsState()
  val current = doc ?: return

  if (!minimized) {
    DocumentPreviewDialog(
      doc = current,
      initialPage = page,
      onPageChange = viewModel::setPreviewPage,
      onMinimize = viewModel::minimizePreview,
      onDismiss = viewModel::closePreview
    )
  } else {
    Box(
      modifier = Modifier.fillMaxSize().padding(20.dp),
      contentAlignment = Alignment.BottomEnd
    ) {
      Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier.clickable { viewModel.restorePreview() }
      ) {
        Row(
          modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
          Text(
            current.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp)
          )
          Text(
            "p.$page",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
          )
          Icon(Icons.Default.OpenInFull, contentDescription = "Restore preview", modifier = Modifier.size(16.dp))
          com.example.ui.theme.Hint("Close preview") { IconButton(onClick = viewModel::closePreview, modifier = Modifier.size(28.dp).pressSqueeze()) {
            Icon(Icons.Default.Close, contentDescription = "Close preview", modifier = Modifier.size(16.dp))
          } }
        }
      }
    }
  }
}

/**
 * In-app split-pane file preview for PC: renders PDF pages / images / PPTX slide cards visually
 * alongside extracted slide/sheet/page text without launching any external application.
 */
@Composable
fun DocumentPreviewDialog(
  doc: CourseDocument,
  initialPage: Int = 1,
  onPageChange: (Int) -> Unit = {},
  onMinimize: (() -> Unit)? = null,
  onDismiss: () -> Unit
) {
  var loading by remember(doc.id) { mutableStateOf(true) }
  var fileBytes by remember(doc.id) { mutableStateOf<ByteArray?>(null) }
  var pages by remember(doc.id) { mutableStateOf(doc.pages) }
  var focusedPage by remember(doc.id) { mutableIntStateOf(initialPage.coerceAtLeast(1)) }
  val isPdf = doc.fileType.equals("pdf", true)
  val isImage = doc.fileType.equals("image", true)
  val isPptx = doc.fileType.equals("pptx", true)
  val supportsVisual = isPdf || isImage || isPptx
  var previewMode by remember(doc.id) { mutableStateOf(if (supportsVisual) PreviewMode.BOTH else PreviewMode.TEXT) }
  var pageImage by remember(doc.id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
  var slideCard by remember(doc.id) { mutableStateOf<DocumentText.SlideVisual?>(null) }
  var slideBitmaps by remember(doc.id) { mutableStateOf<List<androidx.compose.ui.graphics.ImageBitmap?>>(emptyList()) }
  var renderingPage by remember(doc.id) { mutableStateOf(false) }
  var zoom by remember(doc.id) { mutableStateOf(1f) }
  val slideCache = remember(doc.id) { linkedMapOf<Int, Pair<DocumentText.SlideVisual?, List<androidx.compose.ui.graphics.ImageBitmap?>>>() }
  val pageImageCache = remember(doc.id) { linkedMapOf<Int, androidx.compose.ui.graphics.ImageBitmap>() }
  val ocrCheckedPages = remember(doc.id) { mutableSetOf<Int>() }

  LaunchedEffect(doc.id) {
    loading = true
    val loadedBytes = withContext(Dispatchers.IO) {
      doc.localPath.takeIf { it.isNotBlank() }?.let { java.io.File(it) }?.takeIf { it.isFile }?.readBytes()
    }
    fileBytes = loadedBytes
    if (pages.isEmpty() && loadedBytes != null) {
      pages = withContext(Dispatchers.Default) { DocumentText.pages(loadedBytes, doc.fileType) }
    }
    if (loadedBytes == null) previewMode = PreviewMode.TEXT
    loading = false
  }

  LaunchedEffect(doc.id, focusedPage, previewMode, fileBytes) {
    val bytes = fileBytes
    if (previewMode == PreviewMode.TEXT || bytes == null || !supportsVisual) {
      pageImage = null
      slideCard = null
      slideBitmaps = emptyList()
      return@LaunchedEffect
    }
    if (isPptx) {
      val cached = slideCache.remove(focusedPage)
      if (cached != null) {
        slideCache[focusedPage] = cached
        slideCard = cached.first
        slideBitmaps = cached.second
        pageImage = null
        renderingPage = false
        return@LaunchedEffect
      }
      renderingPage = true
      val parsed = withContext(Dispatchers.Default) { DocumentText.pptxSlideVisual(bytes, focusedPage) }
      val decoded = withContext(Dispatchers.Default) { parsed?.images?.map(::decodeImageBitmap).orEmpty() }
      if (slideCache.size >= 10) slideCache.keys.firstOrNull()?.let(slideCache::remove)
      slideCache[focusedPage] = parsed to decoded
      slideCard = parsed
      slideBitmaps = decoded
      pageImage = null
    } else {
      slideCard = null
      slideBitmaps = emptyList()
      val cached = pageImageCache.remove(focusedPage)
      if (cached != null) {
        pageImageCache[focusedPage] = cached
        pageImage = cached
        renderingPage = false
        return@LaunchedEffect
      }
      renderingPage = true
      val bitmap = withContext(Dispatchers.Default) {
        val pngBytes = if (isImage) bytes else DocumentText.renderPagesAsImages(bytes, listOf(focusedPage))[focusedPage]
        pngBytes?.let(::decodeImageBitmap)
      }
      if (bitmap != null) {
        if (pageImageCache.size >= 10) pageImageCache.keys.firstOrNull()?.let(pageImageCache::remove)
        pageImageCache[focusedPage] = bitmap
      }
      pageImage = bitmap
    }
    renderingPage = false
  }

  LaunchedEffect(doc.id, focusedPage, fileBytes) {
    val bytes = fileBytes ?: return@LaunchedEffect
    if (!isPdf || focusedPage in ocrCheckedPages) return@LaunchedEffect
    val idx = focusedPage - 1
    val cur = pages.getOrNull(idx).orEmpty()
    val upgraded = withContext(Dispatchers.Default) {
      DocumentText.enrichPdfPageWithOcr(bytes, focusedPage, cur)
    }
    ocrCheckedPages += focusedPage
    if (!upgraded.isNullOrBlank() && upgraded != cur && idx in pages.indices) {
      pages = pages.toMutableList().also { it[idx] = upgraded }
    }
  }

  val totalPages = maxOf(pages.size, doc.pageCount, 1)
  val unit = when (doc.fileType.lowercase()) {
    "pptx" -> "slide"
    "xlsx" -> "sheet"
    else -> "page"
  }
  var splitRatio by remember { mutableStateOf(0.56f) }
  val density = LocalDensity.current
  val scrollScope = rememberCoroutineScope()

  @OptIn(ExperimentalLayoutApi::class)
  val windowCard: @Composable (Modifier) -> Unit = { surfaceMod ->
    Surface(
      shape = RoundedCornerShape(16.dp),
      color = dialogBackground(MaterialTheme.colorScheme.surface),
      tonalElevation = 4.dp,
      shadowElevation = if (onMinimize != null) 2.dp else 16.dp,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = surfaceMod
    ) {
      Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer
          ) {
            Text(
              doc.fileType.uppercase(),
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
            )
          }
          Text(
            doc.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
          )
          if (supportsVisual && fileBytes != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
              PreviewModePill("Both", previewMode == PreviewMode.BOTH) { previewMode = PreviewMode.BOTH }
              PreviewModePill(if (isPptx) "Slide card" else "Original", previewMode == PreviewMode.ORIGINAL) { previewMode = PreviewMode.ORIGINAL }
              PreviewModePill("Text", previewMode == PreviewMode.TEXT) { previewMode = PreviewMode.TEXT }
            }
          }
          if (onMinimize != null) {
            TextButton(onClick = onMinimize, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze()) {
              Text("Minimize", maxLines = 1, softWrap = false)
            }
          }
          TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze()) {
            Text("Close", maxLines = 1, softWrap = false)
          }
        }

        if (loading) {
          Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
          }
        } else {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = dialogBackground(MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().weight(1f)
          ) {
            Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Text(
                  "${unit.replaceFirstChar { it.uppercase() }} $focusedPage / $totalPages",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false,
                  modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (totalPages > 1) {
                  TextButton(
                    onClick = { if (focusedPage > 1) { focusedPage--; onPageChange(focusedPage) } },
                    enabled = focusedPage > 1,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze(focusedPage > 1)
                  ) { Text("Prev", maxLines = 1, softWrap = false) }
                  TextButton(
                    onClick = { if (focusedPage < totalPages) { focusedPage++; onPageChange(focusedPage) } },
                    enabled = focusedPage < totalPages,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze(focusedPage < totalPages)
                  ) { Text("Next", maxLines = 1, softWrap = false) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                  onClick = { zoom = (zoom - 0.25f).coerceAtLeast(0.5f) },
                  enabled = zoom > 0.5f,
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze(zoom > 0.5f)
                ) { Text("−", maxLines = 1, softWrap = false) }
                TextButton(
                  onClick = { zoom = 1f },
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze()
                ) { Text("${(zoom * 100).toInt()}%", maxLines = 1, softWrap = false) }
                TextButton(
                  onClick = { zoom = (zoom + 0.25f).coerceAtMost(3f) },
                  enabled = zoom < 3f,
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.pressSqueeze(zoom < 3f)
                ) { Text("+", maxLines = 1, softWrap = false) }
              }
              HorizontalDivider()
              val hasVisual = supportsVisual && fileBytes != null && previewMode != PreviewMode.TEXT
              val hasText = previewMode != PreviewMode.ORIGINAL || !(supportsVisual && fileBytes != null)
              val pageText = pages.getOrNull(focusedPage - 1).orEmpty().trim()
              BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val areaPx = with(density) { maxWidth.toPx().coerceAtLeast(300f) }
                Row(Modifier.fillMaxSize()) {
                  if (hasVisual) {
                    Column(Modifier.weight(if (hasText) splitRatio else 1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      if (hasText) {
                        Text(
                          if (isPptx) "Slide card" else "Original",
                          style = MaterialTheme.typography.labelMedium,
                          fontWeight = FontWeight.SemiBold,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          maxLines = 1
                        )
                      }
                      BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val viewportW = maxWidth
                        val viewportH = maxHeight
                        val bmp = pageImage
                        val slide = slideCard
                        when {
                          renderingPage -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                          }
                          isPptx && slide != null -> {
                            val cardBaseW = minOf((viewportW - 12.dp), 760.dp).coerceAtLeast(300.dp)
                            ZoomablePanViewport(
                              panKey = Triple(doc.id, focusedPage, zoom),
                              scrollScope = scrollScope,
                              contentAlignment = Alignment.TopCenter,
                              modifier = Modifier.fillMaxSize()
                            ) {
                              PptxSlideCard(
                                slide = slide,
                                bitmaps = slideBitmaps,
                                zoom = zoom,
                                baseWidth = cardBaseW,
                                modifier = Modifier.padding(vertical = 4.dp)
                              )
                            }
                          }
                          bmp != null -> {
                            val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                            val fitW = minOf(viewportW, viewportH * aspect)
                            val fitH = fitW / aspect
                            ZoomablePanViewport(
                              panKey = Triple(doc.id, focusedPage, zoom),
                              scrollScope = scrollScope,
                              modifier = Modifier.fillMaxSize()
                            ) {
                              androidx.compose.foundation.Image(
                                bitmap = bmp,
                                contentDescription = "${doc.title} $unit $focusedPage",
                                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                                modifier = Modifier.width(fitW * zoom).height(fitH * zoom)
                              )
                            }
                          }
                          else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                              "Visual preview unavailable for this $unit.",
                              style = MaterialTheme.typography.bodySmall,
                              color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                          }
                        }
                      }
                    }
                  }
                  if (hasVisual && hasText) {
                    Box(
                      modifier = Modifier
                        .width(10.dp)
                        .fillMaxHeight()
                        .draggable(
                          orientation = Orientation.Horizontal,
                          state = rememberDraggableState { delta ->
                            splitRatio = (splitRatio + delta / areaPx).coerceIn(0.25f, 0.75f)
                          }
                        ),
                      contentAlignment = Alignment.Center
                    ) {
                      Box(Modifier.width(3.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp)))
                    }
                  }
                  if (hasText) {
                    Column(Modifier.weight(if (hasVisual) (1f - splitRatio) else 1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      if (hasVisual) {
                        Text(
                          "Extracted text (${pageText.length} chars)",
                          style = MaterialTheme.typography.labelMedium,
                          fontWeight = FontWeight.SemiBold,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          maxLines = 1
                        )
                      }
                      Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                        SelectionContainer {
                          Text(
                            pageText.ifBlank { "(No extracted text on this $unit yet — run Read again or view Original.)" },
                            style = MaterialTheme.typography.bodySmall.copy(
                              fontSize = MaterialTheme.typography.bodySmall.fontSize * zoom,
                              lineHeight = MaterialTheme.typography.bodySmall.lineHeight * zoom
                            )
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (onMinimize != null) {
    Box(Modifier.fillMaxSize().zIndex(80f)) {
      windowCard(Modifier.fillMaxSize())
    }
  } else {
    Dialog(
      onDismissRequest = onDismiss,
      properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
      windowCard(Modifier.widthIn(min = 560.dp, max = 1120.dp).fillMaxWidth(0.92f).heightIn(min = 440.dp, max = 760.dp))
    }
  }
}

@Composable
private fun PreviewModePill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit
) {
  Surface(
    shape = RoundedCornerShape(999.dp),
    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.clickable(onClick = onClick)
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
    )
  }
}

/** Drag-to-pan and synchronized scrollbar viewport shared by zoomed PDFs, images, and PPTX slides. */
@Composable
private fun ZoomablePanViewport(
  panKey: Any,
  scrollScope: kotlinx.coroutines.CoroutineScope,
  modifier: Modifier = Modifier,
  contentAlignment: Alignment = Alignment.Center,
  content: @Composable BoxScope.() -> Unit
) {
  val vScroll = rememberScrollState()
  val hScroll = rememberScrollState()
  Column(modifier) {
    Row(Modifier.weight(1f).fillMaxWidth()) {
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .pointerInput(panKey) {
            detectDragGestures { change, drag ->
              change.consume()
              scrollScope.launch {
                hScroll.scrollBy(-drag.x)
                vScroll.scrollBy(-drag.y)
              }
            }
          }
          .verticalScroll(vScroll)
          .horizontalScroll(hScroll),
        contentAlignment = contentAlignment,
        content = content
      )
      if (vScroll.maxValue > 0) {
        BoxWithConstraints(Modifier.width(10.dp).fillMaxHeight().padding(vertical = 4.dp)) {
          val trackH = maxHeight
          val maxV = vScroll.maxValue.toFloat().coerceAtLeast(1f)
          val thumbFrac = (trackH.value / (trackH.value + maxV)).coerceIn(0.18f, 0.85f)
          val thumbH = trackH * thumbFrac
          val travel = (trackH - thumbH).coerceAtLeast(1.dp)
          val topPad = travel * (vScroll.value / maxV)
          Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), CircleShape))
          Box(
            Modifier
              .padding(top = topPad)
              .fillMaxWidth()
              .height(thumbH)
              .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), CircleShape)
              .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                  val ratio = maxV / travel.value.coerceAtLeast(1f)
                  scrollScope.launch { vScroll.scrollBy(delta * ratio) }
                }
              )
          )
        }
      }
    }
    if (hScroll.maxValue > 0) {
      BoxWithConstraints(Modifier.fillMaxWidth().height(10.dp).padding(horizontal = 4.dp, vertical = 1.dp)) {
        val trackW = maxWidth
        val maxH = hScroll.maxValue.toFloat().coerceAtLeast(1f)
        val thumbFrac = (trackW.value / (trackW.value + maxH)).coerceIn(0.18f, 0.85f)
        val thumbW = trackW * thumbFrac
        val travel = (trackW - thumbW).coerceAtLeast(1.dp)
        val startPad = travel * (hScroll.value / maxH)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), CircleShape))
        Box(
          Modifier
            .padding(start = startPad)
            .width(thumbW)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), CircleShape)
            .draggable(
              orientation = Orientation.Horizontal,
              state = rememberDraggableState { delta ->
                val ratio = maxH / travel.value.coerceAtLeast(1f)
                scrollScope.launch { hScroll.scrollBy(delta * ratio) }
              }
            )
        )
      }
    }
  }
}

@Composable
internal fun PptxSlideCard(
  slide: DocumentText.SlideVisual,
  bitmaps: List<androidx.compose.ui.graphics.ImageBitmap?>,
  zoom: Float,
  baseWidth: androidx.compose.ui.unit.Dp = 680.dp,
  modifier: Modifier = Modifier
) {
  val slideInk = Color(0xFF1A1C19)
  val validBitmaps = bitmaps.filterNotNull()
  val cardWidth = (baseWidth * zoom).coerceAtLeast(220.dp)
  val cardPad = (20f * zoom).dp
  val cardInnerW = (cardWidth - cardPad * 2).coerceAtLeast(160.dp)
  Card(
    modifier = modifier.width(cardWidth),
    shape = RoundedCornerShape((14f * zoom).dp),
    colors = CardDefaults.cardColors(containerColor = Color(0xFFFCFCFA), contentColor = slideInk),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
  ) {
    Column(Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy((12f * zoom).dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((10f * zoom).dp)) {
        Surface(
          shape = RoundedCornerShape((6f * zoom).dp),
          color = MaterialTheme.colorScheme.primaryContainer
        ) {
          Text(
            "Slide ${slide.slideNumber}",
            style = MaterialTheme.typography.labelSmall.copy(
              fontSize = MaterialTheme.typography.labelSmall.fontSize * zoom,
              lineHeight = MaterialTheme.typography.labelSmall.lineHeight * zoom
            ),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = (8f * zoom).dp, vertical = (3f * zoom).dp)
          )
        }
        if (slide.title.isNotBlank()) {
          Text(
            slide.title,
            style = MaterialTheme.typography.titleMedium.copy(
              fontWeight = FontWeight.Bold,
              fontSize = MaterialTheme.typography.titleMedium.fontSize * zoom,
              lineHeight = MaterialTheme.typography.titleMedium.lineHeight * zoom
            ),
            color = slideInk,
            modifier = Modifier.weight(1f)
          )
        }
      }

      val hasDiagram = slide.isDiagram && slide.elements.isNotEmpty()
      if (slide.title.isNotBlank() && (slide.styledParagraphs.isNotEmpty() || slide.bullets.isNotEmpty() || hasDiagram || validBitmaps.isNotEmpty())) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
      }

      val renderBody: @Composable () -> Unit = {
        when {
          slide.styledParagraphs.isNotEmpty() -> {
            Column(verticalArrangement = Arrangement.spacedBy((6f * zoom).dp), modifier = Modifier.fillMaxWidth()) {
              slide.styledParagraphs.forEach { para ->
                FormattedSlideParagraphRow(
                  para = para,
                  zoom = zoom,
                  inkColor = slideInk
                )
              }
            }
          }
          slide.bullets.isNotEmpty() -> {
            Column(verticalArrangement = Arrangement.spacedBy((6f * zoom).dp)) {
              slide.bullets.forEach { line ->
                Text(
                  line,
                  style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize * zoom,
                    lineHeight = MaterialTheme.typography.bodyMedium.lineHeight * zoom
                  ),
                  color = slideInk
                )
              }
            }
          }
        }
      }

      val renderVisuals: @Composable () -> Unit = {
        if (hasDiagram) {
          val diagAspect = (slide.diagramWidthPt / slide.diagramHeightPt.coerceAtLeast(1f)).coerceIn(0.45f, 3.0f)
          val diagFrac = (slide.diagramWidthPt / slide.slideWidthPt.coerceAtLeast(100f)).coerceIn(0.24f, 0.98f)
          val fitW = cardInnerW * diagFrac
          Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DiagramSlideCanvas(
              slide = slide,
              bitmaps = bitmaps,
              targetWidth = fitW,
              aspectRatio = diagAspect
            )
          }
        } else if (validBitmaps.isNotEmpty()) {
          Column(
            verticalArrangement = Arrangement.spacedBy((10f * zoom).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
          ) {
            validBitmaps.forEachIndexed { idx, bmp ->
              val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
              val imgFrac = slide.imageWidthFracs.getOrElse(idx) { 0.52f }.coerceIn(0.22f, 0.92f)
              val imgW = cardInnerW * imgFrac
              androidx.compose.foundation.Image(
                bitmap = bmp,
                contentDescription = "Slide ${slide.slideNumber} image ${idx + 1}",
                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                modifier = Modifier
                  .width(imgW)
                  .aspectRatio(aspect)
              )
            }
          }
        }
      }

      if (slide.diagramAboveBody) {
        renderVisuals()
        renderBody()
      } else {
        renderBody()
        renderVisuals()
      }

      if (slide.title.isBlank() && slide.styledParagraphs.isEmpty() && slide.bullets.isEmpty() && !hasDiagram && validBitmaps.isEmpty()) {
        Text(
          "(Blank slide)",
          style = MaterialTheme.typography.bodySmall.copy(
            fontSize = MaterialTheme.typography.bodySmall.fontSize * zoom,
            lineHeight = MaterialTheme.typography.bodySmall.lineHeight * zoom
          ),
          color = Color(0xFF5F635E)
        )
      }

      if (slide.notes.isNotBlank()) {
        SlideSpeakerNotes(notes = slide.notes, zoom = zoom)
      }
    }
  }
}

@Composable
private fun SlideSpeakerNotes(notes: String, zoom: Float) {
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = Color(0xFFF1F2EE),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text("Speaker notes", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Color(0xFF5F635E))
      Text(
        notes,
        style = MaterialTheme.typography.bodySmall.copy(
          fontSize = MaterialTheme.typography.bodySmall.fontSize * zoom,
          lineHeight = MaterialTheme.typography.bodySmall.lineHeight * zoom
        ),
        color = Color(0xFF1A1C19)
      )
    }
  }
}

/** Adapts colors originally authored for dark slides so diagram lines/fills stay crisp on light cards. */
private fun adaptStrokeForLight(color: Color): Color {
  val lum = color.luminance()
  if (lum <= 0.48f) return color
  val r = color.red; val g = color.green; val b = color.blue
  val maxC = maxOf(r, g, b); val minC = minOf(r, g, b)
  val sat = if (maxC > 0f) (maxC - minC) / maxC else 0f
  return when {
    sat < 0.28f -> Color(0xFF2B3440) // white / pale gray / pale cream -> crisp charcoal
    r > 0.65f && g > 0.65f && b < 0.55f -> Color(0xFFB45309) // pale yellow -> rich amber
    b > 0.6f && g > 0.6f && r < 0.5f -> Color(0xFF0E7490) // pale cyan -> deep teal
    else -> {
      val k = (0.34f / lum.coerceAtLeast(0.48f)).coerceAtMost(0.58f)
      Color(r * k, g * k, b * k, color.alpha)
    }
  }
}

private fun adaptTextForLight(color: Color, containerFill: Color?, preserveOriginal: Boolean = false): Color {
  if (containerFill != null) {
    return if (containerFill.luminance() < 0.24f) {
      if (color.luminance() < 0.45f) Color.White else color
    } else {
      if (color.luminance() > 0.50f) Color(0xFF1A1C19) else color
    }
  }
  if (preserveOriginal) {
    return if (color.luminance() < 0.12f) Color.White else color
  }
  return if (color.luminance() > 0.45f) adaptStrokeForLight(color) else color
}

/**
 * Renders diagram clusters (network topologies, circuit schematics, WMF clip-art, bordered figures,
 * connectors with arrowheads, and node labels) on a transparent canvas so they blend seamlessly
 * into the white slide card.
 */
@Composable
internal fun DiagramSlideCanvas(
  slide: DocumentText.SlideVisual,
  bitmaps: List<androidx.compose.ui.graphics.ImageBitmap?>,
  targetWidth: androidx.compose.ui.unit.Dp,
  aspectRatio: Float
) {
  val preserveOriginal = slide.preserveOriginalColors
  val defaultInk = if (preserveOriginal) Color.White else Color(0xFF1A1C19)
  val slideHeight = targetWidth / aspectRatio
  val scale = (targetWidth.value / slide.diagramWidthPt.coerceAtLeast(100f)).coerceIn(0.25f, 4.5f)

  Box(modifier = Modifier.width(targetWidth).height(slideHeight)) {
    slide.elements.forEach { el ->
      when (el) {
        is DocumentText.SlideElement.ImageBox -> {
          val bmp = bitmaps.getOrNull(el.imageIndex)
          if (bmp != null) {
            val xDp = targetWidth * el.xFrac
            val yDp = slideHeight * el.yFrac
            val wDp = (targetWidth * el.wFrac).coerceAtLeast(4.dp)
            val hDp = (slideHeight * el.hFrac).coerceAtLeast(4.dp)
            val strokeCol = el.strokeArgb?.let { if (preserveOriginal) Color(it) else adaptStrokeForLight(Color(it)) }
            Box(
              modifier = Modifier
                .offset(x = xDp, y = yDp)
                .then(
                  if (el.rotDeg != 0f || el.flipH || el.flipV) {
                    Modifier.graphicsLayer {
                      if (el.rotDeg != 0f) rotationZ = el.rotDeg
                      scaleX = if (el.flipH) -1f else 1f
                      scaleY = if (el.flipV) -1f else 1f
                    }
                  } else Modifier
                )
                .width(wDp)
                .height(hDp)
            ) {
              androidx.compose.foundation.Image(
                bitmap = bmp,
                contentDescription = "Slide ${slide.slideNumber} diagram image",
                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
              )
              if (strokeCol != null) {
                Canvas(Modifier.fillMaxSize()) {
                  drawRect(
                    color = strokeCol,
                    style = Stroke(width = (el.strokeWidthPt * scale * density).coerceAtLeast(1f))
                  )
                }
              }
            }
          }
        }
        is DocumentText.SlideElement.ConnectorBox -> {
          Canvas(Modifier.fillMaxSize()) {
            drawDiagramConnector(el, size.width, size.height, scale * density, preserveOriginal)
          }
        }
        is DocumentText.SlideElement.TextBox -> {
          val hasGeom = el.fillArgb != null || el.gradientStops.isNotEmpty() || el.strokeArgb != null ||
            el.customPaths.isNotEmpty() || el.shapeType in PptxVisualParser.DIAGRAM_PRSTS
          if (hasGeom) {
            Canvas(Modifier.fillMaxSize()) {
              drawDiagramShape(el, size.width, size.height, scale * density, preserveOriginal)
            }
          }
          if (el.paragraphs.isNotEmpty()) {
            val boxFill = el.fillArgb?.let(::Color)
            val xDp = targetWidth * el.xFrac
            val yDp = slideHeight * el.yFrac
            val wDp = (targetWidth * el.wFrac).coerceAtLeast(14.dp)
            val hDp = (slideHeight * el.hFrac).coerceAtLeast(8.dp)
            val hasBoxContainer = el.fillArgb != null || el.strokeArgb != null
            val isCompactGridCell = hasBoxContainer && el.wFrac < 0.08f && el.hFrac < 0.08f
            val totalChars = el.paragraphs.sumOf { p -> p.runs.sumOf { it.text.length } }
            val hasNewline = el.paragraphs.any { p -> p.runs.any { it.text.contains('\n') } }
            val isUnboxedShortLabel = !hasBoxContainer &&
              el.shapeType == "rect" && el.paragraphs.size == 1 && !hasNewline &&
              totalChars <= 24 && !isCompactGridCell
            val lineCount = el.paragraphs.sumOf { p -> (p.runs.sumOf { it.text.count { ch -> ch == '\n' } } + 1) }.coerceAtLeast(1)
            val weightedLines = el.paragraphs.sumOf { p ->
              (p.runs.sumOf { it.text.count { ch -> ch == '\n' } } + 1).toDouble() * p.lineSpacingPct.toDouble()
            }.toFloat().coerceAtLeast(1f)
            val maxParaLnSpc = el.paragraphs.maxOfOrNull { it.lineSpacingPct } ?: 1.06f
            val hasScriptOffset = el.paragraphs.any { p -> p.runs.any { kotlin.math.abs(it.baselinePct) > 5f } }
            val vArr = when {
              el.verticalAlign == "ctr" ||
                (hasBoxContainer && (el.shapeType in setOf("ellipse", "borderCallout1", "roundRect") || lineCount == 1)) -> Arrangement.Center
              el.verticalAlign == "b" -> Arrangement.Bottom
              else -> Arrangement.Top
            }
            val boxFontScale = when {
              el.shapeType == "ellipse" && el.fillArgb != null -> 0.80f
              isCompactGridCell -> 0.78f
              !hasBoxContainer && lineCount == 1 -> 1.0f
              !hasBoxContainer && maxParaLnSpc >= 1.35f -> 0.98f
              else -> 0.90f
            }
            val lineFitFactor = if (hasScriptOffset) 1.42f else 1.28f
            val lineFitCapSp = when {
              isCompactGridCell -> (hDp.value * 0.56f).coerceAtLeast(5.0f)
              hasBoxContainer -> (hDp.value / (lineCount * lineFitFactor)).coerceAtLeast(5.2f)
              el.paragraphs.size >= 4 -> (hDp.value / weightedLines).coerceAtLeast(5.5f)
              else -> 48f
            }
            val singlePara = if (!hasBoxContainer && el.paragraphs.size == 1 && !hasNewline) el.paragraphs.first() else null
            val wideGapChunks = if (
              singlePara != null && singlePara.bullet.isNullOrBlank() &&
              (singlePara.align == "l" || singlePara.align.isBlank())
            ) splitParagraphAtWideGaps(singlePara.runs) else null

            val hPad = if (isCompactGridCell) (0.5f * scale).dp else (2f * scale).dp
            val vPad = if (isCompactGridCell || el.hFrac < 0.08f) 0.dp else (1f * scale).dp
            val sizeModifier = if (isUnboxedShortLabel && wideGapChunks == null) {
              Modifier.widthIn(min = wDp).heightIn(min = hDp)
            } else {
              Modifier.width(wDp).heightIn(min = hDp)
            }
            Column(
              verticalArrangement = vArr,
              horizontalAlignment = if (el.paragraphs.firstOrNull()?.align == "ctr") Alignment.CenterHorizontally else Alignment.Start,
              modifier = Modifier
                .offset(x = xDp, y = yDp)
                .then(if (el.rotDeg != 0f) Modifier.graphicsLayer { rotationZ = el.rotDeg } else Modifier)
                .then(sizeModifier)
                .padding(horizontal = hPad, vertical = vPad)
            ) {
              val uniformUnbulleted = el.paragraphs.size > 1 &&
                el.paragraphs.none { it.isSpacer } &&
                el.paragraphs.all { it.bullet.isNullOrBlank() && it.level == 0 && kotlin.math.abs(it.lineSpacingPct - el.paragraphs.first().lineSpacingPct) < 0.05f } &&
                el.paragraphs.map { it.align }.distinct().size == 1
              val renderParagraphs = if (uniformUnbulleted) {
                listOf(
                  DocumentText.SlideParagraph(
                    level = 0,
                    align = el.paragraphs.first().align,
                    lineSpacingPct = el.paragraphs.first().lineSpacingPct,
                    runs = el.paragraphs.flatMapIndexed { idx, p ->
                      if (idx == 0) p.runs else listOf(DocumentText.SlideRun("\n", fontSizePt = p.runs.firstOrNull()?.fontSizePt ?: 14f)) + p.runs
                    }
                  )
                )
              } else el.paragraphs

              if (wideGapChunks != null && wideGapChunks.size >= 2 && singlePara != null) {
                val maxPt = singlePara.runs.maxOfOrNull { it.fontSizePt } ?: 14f
                val effectivePt = (maxPt * scale * boxFontScale).coerceAtMost(lineFitCapSp).coerceIn(5.0f, 46f)
                val lineStyle = TextStyle(
                  fontSize = effectivePt.sp,
                  lineHeight = (effectivePt * singlePara.lineSpacingPct).coerceIn(5.5f, 84f).sp,
                  lineHeightStyle = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.Both)
                )
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  wideGapChunks.forEachIndexed { idx, (chunkRuns, gapAfter) ->
                    val chunkAnnotated = buildAnnotatedString {
                      chunkRuns.forEach { run ->
                        val isSuper = run.baselinePct > 5f
                        val isSub = run.baselinePct < -5f
                        val fPt = if (isSuper || isSub) run.fontSizePt * 0.72f else run.fontSizePt
                        withStyle(
                          SpanStyle(
                            color = run.colorArgb?.let { adaptTextForLight(Color(it), boxFill, preserveOriginal) } ?: defaultInk,
                            fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                            fontSize = (fPt * scale * boxFontScale).coerceAtMost(lineFitCapSp).coerceIn(5.0f, 46f).sp,
                            baselineShift = when {
                              isSuper -> BaselineShift.Superscript
                              isSub -> BaselineShift.Subscript
                              else -> null
                            }
                          )
                        ) { append(run.text) }
                      }
                    }
                    Text(text = chunkAnnotated, style = lineStyle, maxLines = 1, softWrap = false)
                    if (idx < wideGapChunks.lastIndex) {
                      Spacer(Modifier.weight(gapAfter.coerceAtLeast(1).toFloat()))
                    }
                  }
                }
              } else renderParagraphs.forEach { para ->
                val textAlign = when (para.align) {
                  "ctr" -> TextAlign.Center
                  "r" -> TextAlign.End
                  "just" -> TextAlign.Justify
                  else -> TextAlign.Start
                }
                val maxPt = para.runs.maxOfOrNull { it.fontSizePt } ?: 14f
                val effectivePt = (maxPt * scale * boxFontScale).coerceAtMost(lineFitCapSp).coerceIn(5.0f, 46f)
                val annotated = buildAnnotatedString {
                  if (!para.bullet.isNullOrBlank()) {
                    withStyle(
                      SpanStyle(
                        color = para.bulletColorArgb?.let { adaptTextForLight(Color(it), boxFill, preserveOriginal) } ?: defaultInk,
                        fontSize = ((para.runs.firstOrNull()?.fontSizePt ?: 14f) * scale * boxFontScale)
                          .coerceAtMost(lineFitCapSp).coerceIn(5.0f, 46f).sp
                      )
                    ) {
                      append(para.bullet)
                      append("  ")
                    }
                  }
                  para.runs.forEach { run ->
                    val isSuper = run.baselinePct > 5f
                    val isSub = run.baselinePct < -5f
                    val fPt = if (isSuper || isSub) run.fontSizePt * 0.72f else run.fontSizePt
                    withStyle(
                      SpanStyle(
                        color = run.colorArgb?.let { adaptTextForLight(Color(it), boxFill, preserveOriginal) } ?: defaultInk,
                        fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                        fontSize = (fPt * scale * boxFontScale).coerceAtMost(lineFitCapSp).coerceIn(5.0f, 46f).sp,
                        baselineShift = when {
                          isSuper -> BaselineShift.Superscript
                          isSub -> BaselineShift.Subscript
                          else -> null
                        }
                      )
                    ) {
                      append(run.text.replace("\t", "    "))
                    }
                  }
                }
                val indentDp = ((para.level * 12f) * scale).dp
                val singleLineCell = isUnboxedShortLabel || (isCompactGridCell && !annotated.text.contains('\n') && annotated.text.length <= 6)
                val trimMode = if (para.isSpacer || para.lineSpacingPct > 1.25f) LineHeightStyle.Trim.None else LineHeightStyle.Trim.Both
                Text(
                  text = annotated,
                  textAlign = textAlign,
                  maxLines = if (singleLineCell) 1 else Int.MAX_VALUE,
                  softWrap = !singleLineCell,
                  style = TextStyle(
                    fontSize = effectivePt.sp,
                    lineHeight = (effectivePt * para.lineSpacingPct).coerceIn(5.5f, 84f).sp,
                    lineHeightStyle = LineHeightStyle(
                      alignment = LineHeightStyle.Alignment.Center,
                      trim = trimMode
                    )
                  ),
                  modifier = (if (isUnboxedShortLabel) Modifier else Modifier.fillMaxWidth()).padding(start = indentDp)
                )
              }
            }
          }
        }
      }
    }
  }
}

private fun transformShapePoint(
  lx: Float,
  ly: Float,
  x0: Float,
  y0: Float,
  w: Float,
  h: Float,
  flipH: Boolean,
  flipV: Boolean,
  rotDeg: Float
): Offset {
  val fx = (if (flipH) w - lx else lx) - w * 0.5f
  val fy = (if (flipV) h - ly else ly) - h * 0.5f
  val rad = (rotDeg * PI / 180.0)
  val c = cos(rad).toFloat()
  val s = sin(rad).toFloat()
  return Offset(
    x = x0 + w * 0.5f + fx * c - fy * s,
    y = y0 + h * 0.5f + fx * s + fy * c
  )
}

private val WIDE_GAP_REGEX = Regex(" {4,}|\t+")

private fun splitParagraphAtWideGaps(runs: List<DocumentText.SlideRun>): List<Pair<List<DocumentText.SlideRun>, Int>>? {
  val fullText = runs.joinToString("") { it.text }
  val matches = WIDE_GAP_REGEX.findAll(fullText).toList()
  if (matches.isEmpty()) return null

  val chunks = mutableListOf<Pair<List<DocumentText.SlideRun>, Int>>()
  var runIdx = 0
  var charInRun = 0

  fun takeRange(start: Int, end: Int, cursorPos: Int): List<DocumentText.SlideRun> {
    var pos = cursorPos
    val out = mutableListOf<DocumentText.SlideRun>()
    while (runIdx < runs.size && pos < end) {
      val r = runs[runIdx]
      val rem = r.text.length - charInRun
      val take = minOf(rem, end - pos)
      if (pos >= start && take > 0) {
        out += r.copy(text = r.text.substring(charInRun, charInRun + take))
      }
      charInRun += take
      pos += take
      if (charInRun >= r.text.length) {
        runIdx++
        charInRun = 0
      }
    }
    return out
  }

  var cursor = 0
  for (m in matches) {
    val segRuns = takeRange(cursor, m.range.first, cursor)
    cursor = m.range.first
    // Advance past separator gap
    takeRange(m.range.last + 1, m.range.last + 1, cursor)
    cursor = m.range.last + 1
    // Count effective gap weight
    val gapWeight = m.value.sumOf { if (it == '\t') 4 else 1 }.coerceAtLeast(4)
    if (segRuns.isNotEmpty() && segRuns.any { it.text.isNotEmpty() }) {
      chunks += segRuns to gapWeight
    }
  }
  if (cursor < fullText.length) {
    val tailRuns = takeRange(cursor, fullText.length, cursor)
    if (tailRuns.isNotEmpty() && tailRuns.any { it.text.isNotEmpty() }) {
      chunks += tailRuns to 0
    }
  }
  return if (chunks.size >= 2) chunks else null
}

private fun arrowLengthForStroke(strokePx: Float): Float = (strokePx * 3.4f).coerceIn(6f, 24f)

private fun retractPointToward(tip: Offset, toward: Offset, dist: Float): Offset {
  val dx = toward.x - tip.x
  val dy = toward.y - tip.y
  val len = hypot(dx, dy)
  if (len < 0.001f) return tip
  val step = minOf(dist, len * 0.45f)
  return Offset(tip.x + (dx / len) * step, tip.y + (dy / len) * step)
}

private fun DrawScope.drawArrowHead(tip: Offset, fromDirTarget: Offset, color: Color, strokePx: Float) {
  val dx = tip.x - fromDirTarget.x
  val dy = tip.y - fromDirTarget.y
  val len = hypot(dx, dy)
  if (len < 0.001f) return
  val ux = dx / len
  val uy = dy / len
  val arrowLen = arrowLengthForStroke(strokePx)
  val arrowHalf = arrowLen * 0.45f
  val baseX = tip.x - ux * arrowLen
  val baseY = tip.y - uy * arrowLen
  val path = Path().apply {
    moveTo(tip.x, tip.y)
    lineTo(baseX - uy * arrowHalf, baseY + ux * arrowHalf)
    lineTo(baseX + uy * arrowHalf, baseY - ux * arrowHalf)
    close()
  }
  drawPath(path, color = color)
}

private fun DrawScope.drawDiagramConnector(
  cxn: DocumentText.SlideElement.ConnectorBox,
  canvasW: Float,
  canvasH: Float,
  pxPerPt: Float,
  preserveOriginal: Boolean = false
) {
  val strokeColor = cxn.strokeArgb?.let { if (preserveOriginal) Color(it) else adaptStrokeForLight(Color(it)) } ?: return
  val strokePx = (cxn.strokeWidthPt * pxPerPt).coerceAtLeast(1.4f)
  val x0 = cxn.xFrac * canvasW
  val y0 = cxn.yFrac * canvasH
  val w = cxn.wFrac * canvasW
  val h = cxn.hFrac * canvasH

  fun pt(lx: Float, ly: Float) = transformShapePoint(lx, ly, x0, y0, w, h, cxn.flipH, cxn.flipV, cxn.rotDeg)

  val pStart = pt(0f, 0f)
  val pEnd = pt(w, h)
  val hasAnyArrow = cxn.headArrow != null || cxn.tailArrow != null
  val effect = if (cxn.dashed) PathEffect.dashPathEffect(floatArrayOf(strokePx * 3f, strokePx * 2f)) else null
  val strokeStyle = Stroke(
    width = strokePx,
    cap = if (hasAnyArrow) StrokeCap.Butt else StrokeCap.Round,
    join = StrokeJoin.Round,
    pathEffect = effect
  )
  val pullback = arrowLengthForStroke(strokePx) * 0.65f

  val path = Path()
  var headRef = pEnd
  var tailRef = pStart
  when (cxn.shapeType) {
    "curvedConnector3", "curvedConnector4", "curvedConnector5" -> {
      val midX = w * cxn.adj1
      val midY = h * 0.5f
      val c1 = pt(midX, 0f)
      val mid = pt(midX, midY)
      val c2 = pt(midX, h)
      headRef = when {
        hypot(c1.x - pStart.x, c1.y - pStart.y) >= 1f -> c1
        hypot(mid.x - pStart.x, mid.y - pStart.y) >= 1f -> mid
        else -> pEnd
      }
      tailRef = when {
        hypot(c2.x - pEnd.x, c2.y - pEnd.y) >= 1f -> c2
        hypot(mid.x - pEnd.x, mid.y - pEnd.y) >= 1f -> mid
        else -> pStart
      }
      val drawStart = if (cxn.headArrow != null) retractPointToward(pStart, headRef, pullback) else pStart
      val drawEnd = if (cxn.tailArrow != null) retractPointToward(pEnd, tailRef, pullback) else pEnd
      path.moveTo(drawStart.x, drawStart.y)
      path.quadraticTo(c1.x, c1.y, mid.x, mid.y)
      path.quadraticTo(c2.x, c2.y, drawEnd.x, drawEnd.y)
    }
    "curvedConnector2" -> {
      val corner = pt(w, 0f)
      val cp1 = pt(w * 0.5523f, 0f)
      val cp2 = pt(w, h * 0.4477f)
      headRef = if (hypot(corner.x - pStart.x, corner.y - pStart.y) >= 1f) corner else pEnd
      tailRef = if (hypot(corner.x - pEnd.x, corner.y - pEnd.y) >= 1f) corner else pStart
      val drawStart = if (cxn.headArrow != null) retractPointToward(pStart, headRef, pullback) else pStart
      val drawEnd = if (cxn.tailArrow != null) retractPointToward(pEnd, tailRef, pullback) else pEnd
      path.moveTo(drawStart.x, drawStart.y)
      path.cubicTo(cp1.x, cp1.y, cp2.x, cp2.y, drawEnd.x, drawEnd.y)
    }
    "bentConnector2" -> {
      val corner = pt(w, 0f)
      headRef = if (hypot(corner.x - pStart.x, corner.y - pStart.y) >= 1f) corner else pEnd
      tailRef = if (hypot(corner.x - pEnd.x, corner.y - pEnd.y) >= 1f) corner else pStart
      val drawStart = if (cxn.headArrow != null) retractPointToward(pStart, headRef, pullback) else pStart
      val drawEnd = if (cxn.tailArrow != null) retractPointToward(pEnd, tailRef, pullback) else pEnd
      path.moveTo(drawStart.x, drawStart.y)
      path.lineTo(corner.x, corner.y)
      path.lineTo(drawEnd.x, drawEnd.y)
    }
    "bentConnector3", "bentConnector4", "bentConnector5" -> {
      val midX = w * cxn.adj1
      val pA = pt(midX, 0f)
      val pB = pt(midX, h)
      headRef = if (hypot(pA.x - pStart.x, pA.y - pStart.y) >= 1f) pA else pB
      tailRef = if (hypot(pB.x - pEnd.x, pB.y - pEnd.y) >= 1f) pB else pA
      val drawStart = if (cxn.headArrow != null) retractPointToward(pStart, headRef, pullback) else pStart
      val drawEnd = if (cxn.tailArrow != null) retractPointToward(pEnd, tailRef, pullback) else pEnd
      path.moveTo(drawStart.x, drawStart.y)
      path.lineTo(pA.x, pA.y)
      path.lineTo(pB.x, pB.y)
      path.lineTo(drawEnd.x, drawEnd.y)
    }
    else -> {
      val drawStart = if (cxn.headArrow != null) retractPointToward(pStart, pEnd, pullback) else pStart
      val drawEnd = if (cxn.tailArrow != null) retractPointToward(pEnd, pStart, pullback) else pEnd
      path.moveTo(drawStart.x, drawStart.y)
      path.lineTo(drawEnd.x, drawEnd.y)
    }
  }
  drawPath(path, color = strokeColor, style = strokeStyle)
  if (cxn.headArrow != null) drawArrowHead(pStart, headRef, strokeColor, strokePx)
  if (cxn.tailArrow != null) drawArrowHead(pEnd, tailRef, strokeColor, strokePx)
}

private fun DrawScope.drawDiagramShape(
  box: DocumentText.SlideElement.TextBox,
  canvasW: Float,
  canvasH: Float,
  pxPerPt: Float,
  preserveOriginal: Boolean = false
) {
  val x0 = box.xFrac * canvasW
  val y0 = box.yFrac * canvasH
  val w = box.wFrac * canvasW
  val h = box.hFrac * canvasH
  val fillColor = box.fillArgb?.let(::Color)
  val fillBrush = if (box.gradientStops.size >= 2) {
    val stops = box.gradientStops.map { it.posFrac.coerceIn(0f, 1f) to Color(it.colorArgb) }.toTypedArray()
    if (box.gradientRadial) {
      Brush.radialGradient(
        colorStops = stops,
        center = Offset(x0 + w * 0.5f, y0 + h * 0.5f),
        radius = (maxOf(w, h) * 0.5f).coerceAtLeast(1f)
      )
    } else {
      val rad = box.gradientAngleDeg * PI / 180.0
      val dx = (cos(rad).toFloat() * w * 0.5f)
      val dy = (sin(rad).toFloat() * h * 0.5f)
      Brush.linearGradient(
        colorStops = stops,
        start = Offset(x0 + w * 0.5f - dx, y0 + h * 0.5f - dy),
        end = Offset(x0 + w * 0.5f + dx, y0 + h * 0.5f + dy)
      )
    }
  } else null
  val strokeColor = box.strokeArgb?.let { if (preserveOriginal) Color(it) else adaptStrokeForLight(Color(it)) }
  val strokePx = (box.strokeWidthPt * pxPerPt).coerceAtLeast(1.2f)
  val effect = if (box.dashed) PathEffect.dashPathEffect(floatArrayOf(strokePx * 3f, strokePx * 2f)) else null
  val strokeStyle = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)

  fun pt(lx: Float, ly: Float) = transformShapePoint(lx, ly, x0, y0, w, h, box.flipH, box.flipV, box.rotDeg)

  fun fillAndStroke(path: Path, doFill: Boolean = true, doStroke: Boolean = true) {
    if (doFill) {
      if (fillBrush != null) drawPath(path, brush = fillBrush)
      else if (fillColor != null) drawPath(path, color = fillColor)
    }
    if (doStroke && strokeColor != null) drawPath(path, color = strokeColor, style = strokeStyle)
  }

  if (box.customPaths.isNotEmpty()) {
    box.customPaths.forEach { cp ->
      val path = Path()
      val sx = w / cp.width.coerceAtLeast(1f)
      val sy = h / cp.height.coerceAtLeast(1f)
      cp.ops.forEach { op ->
        when (op) {
          is DocumentText.SlidePathOp.MoveTo -> pt(op.x * sx, op.y * sy).let { path.moveTo(it.x, it.y) }
          is DocumentText.SlidePathOp.LineTo -> pt(op.x * sx, op.y * sy).let { path.lineTo(it.x, it.y) }
          is DocumentText.SlidePathOp.QuadTo -> {
            val c = pt(op.cx * sx, op.cy * sy)
            val e = pt(op.x * sx, op.y * sy)
            path.quadraticTo(c.x, c.y, e.x, e.y)
          }
          is DocumentText.SlidePathOp.CubicTo -> {
            val c1 = pt(op.c1x * sx, op.c1y * sy)
            val c2 = pt(op.c2x * sx, op.c2y * sy)
            val e = pt(op.x * sx, op.y * sy)
            path.cubicTo(c1.x, c1.y, c2.x, c2.y, e.x, e.y)
          }
          DocumentText.SlidePathOp.Close -> path.close()
        }
      }
      fillAndStroke(path, doFill = cp.fill, doStroke = cp.stroke)
    }
    return
  }

  fun withBoxTransform(block: DrawScope.() -> Unit) {
    if (box.rotDeg != 0f || box.flipH || box.flipV) {
      val pivot = Offset(x0 + w * 0.5f, y0 + h * 0.5f)
      withTransform({
        if (box.rotDeg != 0f) rotate(box.rotDeg, pivot)
        if (box.flipH || box.flipV) scale(if (box.flipH) -1f else 1f, if (box.flipV) -1f else 1f, pivot)
      }) {
        block()
      }
    } else {
      block()
    }
  }

  when (box.shapeType) {
    "line", "straightConnector1" -> if (strokeColor != null) {
      val p0 = pt(0f, 0f)
      val p1 = pt(w, h)
      val pullback = arrowLengthForStroke(strokePx) * 0.65f
      val drawStart = if (box.headArrow != null) retractPointToward(p0, p1, pullback) else p0
      val drawEnd = if (box.tailArrow != null) retractPointToward(p1, p0, pullback) else p1
      val cap = if (box.headArrow != null || box.tailArrow != null) StrokeCap.Butt else StrokeCap.Round
      drawLine(strokeColor, drawStart, drawEnd, strokeWidth = strokePx, cap = cap, pathEffect = effect)
      if (box.headArrow != null) drawArrowHead(p0, p1, strokeColor, strokePx)
      if (box.tailArrow != null) drawArrowHead(p1, p0, strokeColor, strokePx)
    }
    "ellipse", "flowChartConnector" -> withBoxTransform {
      if (fillBrush != null) drawOval(brush = fillBrush, topLeft = Offset(x0, y0), size = Size(w, h))
      else if (fillColor != null) drawOval(fillColor, topLeft = Offset(x0, y0), size = Size(w, h))
      if (strokeColor != null) drawOval(strokeColor, topLeft = Offset(x0, y0), size = Size(w, h), style = strokeStyle)
    }
    "roundRect" -> withBoxTransform {
      val r = (minOf(w, h) * (box.adj1 ?: 0.1667f)).coerceIn(0f, minOf(w, h) * 0.5f)
      if (fillBrush != null) drawRoundRect(brush = fillBrush, topLeft = Offset(x0, y0), size = Size(w, h), cornerRadius = CornerRadius(r, r))
      else if (fillColor != null) drawRoundRect(fillColor, topLeft = Offset(x0, y0), size = Size(w, h), cornerRadius = CornerRadius(r, r))
      if (strokeColor != null) drawRoundRect(strokeColor, topLeft = Offset(x0, y0), size = Size(w, h), cornerRadius = CornerRadius(r, r), style = strokeStyle)
    }
    "cube" -> {
      val d = (minOf(w, h) * (box.adj1 ?: 0.25f)).coerceIn(2f, minOf(w, h) * 0.88f)
      val front = buildPolyPath(listOf(pt(0f, d), pt(w - d, d), pt(w - d, h), pt(0f, h)))
      val topFace = buildPolyPath(listOf(pt(0f, d), pt(d, 0f), pt(w, 0f), pt(w - d, d)))
      val sideFace = buildPolyPath(listOf(pt(w - d, d), pt(w, 0f), pt(w, h - d), pt(w - d, h)))
      if (fillColor != null) {
        drawPath(front, color = fillColor)
        drawPath(topFace, color = tintShapeColor(fillColor, 0.22f))
        drawPath(sideFace, color = shadeShapeColor(fillColor, 0.78f))
      } else if (fillBrush != null) {
        drawPath(front, brush = fillBrush); drawPath(topFace, brush = fillBrush); drawPath(sideFace, brush = fillBrush)
      }
      if (strokeColor != null) {
        drawPath(front, color = strokeColor, style = strokeStyle)
        drawPath(topFace, color = strokeColor, style = strokeStyle)
        drawPath(sideFace, color = strokeColor, style = strokeStyle)
      }
    }
    "cloud", "cloudCallout" -> {
      fillAndStroke(buildCloudPath(w, h, ::pt))
      if (box.shapeType == "cloudCallout") {
        val tipX = w * (0.5f + (box.adj1 ?: -0.25f)).coerceIn(-0.4f, 1.4f)
        val tipY = h * (0.5f + (box.adj2 ?: 0.65f)).coerceIn(-0.4f, 1.5f)
        val startX = w * 0.35f; val startY = h * 0.78f
        listOf(0.38f to 0.14f, 0.66f to 0.10f, 0.90f to 0.06f).forEach { (t, rFrac) ->
          val cx = startX + (tipX - startX) * t
          val cy = startY + (tipY - startY) * t
          val r = minOf(w, h) * rFrac
          val bubble = buildEllipsePolygonPath(cx, cy, r, r * 0.8f, ::pt)
          fillAndStroke(bubble)
        }
      }
    }
    "wedgeRectCallout", "wedgeRoundRectCallout", "wedgeEllipseCallout" -> {
      val path = buildWedgeCalloutPath(box.shapeType, w, h, box.adj1, box.adj2, ::pt)
      fillAndStroke(path)
    }
    "borderCallout1", "borderCallout2", "borderCallout3",
    "accentCallout1", "accentCallout2", "accentCallout3",
    "callout1", "callout2", "callout3" -> {
      if (box.shapeType.startsWith("borderCallout") || box.shapeType.startsWith("accentCallout")) {
        withBoxTransform {
          if (fillBrush != null) drawRect(brush = fillBrush, topLeft = Offset(x0, y0), size = Size(w, h))
          else if (fillColor != null) drawRect(fillColor, topLeft = Offset(x0, y0), size = Size(w, h))
          if (strokeColor != null) drawRect(strokeColor, topLeft = Offset(x0, y0), size = Size(w, h), style = strokeStyle)
        }
      }
      if (strokeColor != null) {
        val tipY = box.adj1; val tipX = box.adj2; val baseY = box.adj3; val baseX = box.adj4
        if (tipX != null && tipY != null && baseX != null && baseY != null) {
          if (box.shapeType.startsWith("accentCallout")) {
            val accentX = if (baseX < 0.5f) 0f else w
            drawLine(strokeColor, pt(accentX, 0f), pt(accentX, h), strokeWidth = strokePx, cap = StrokeCap.Round, pathEffect = effect)
          }
          drawLine(strokeColor, pt(w * baseX, h * baseY), pt(w * tipX, h * tipY), strokeWidth = strokePx, cap = StrokeCap.Round, pathEffect = effect)
        }
      }
    }
    else -> {
      val custom = buildPresetGeometryPath(box, w, h, ::pt)
      if (custom != null) {
        drawPresetGeometry(box, custom, x0, y0, w, h, ::pt, fillColor, fillBrush, strokeColor, strokeStyle, ::withBoxTransform, ::fillAndStroke)
      } else withBoxTransform {
        if (fillBrush != null) drawRect(brush = fillBrush, topLeft = Offset(x0, y0), size = Size(w, h))
        else if (fillColor != null) drawRect(fillColor, topLeft = Offset(x0, y0), size = Size(w, h))
        if (strokeColor != null) drawRect(strokeColor, topLeft = Offset(x0, y0), size = Size(w, h), style = strokeStyle)
      }
    }
  }
}

private fun tintShapeColor(c: Color, f: Float) = Color(
  red = c.red + (1f - c.red) * f,
  green = c.green + (1f - c.green) * f,
  blue = c.blue + (1f - c.blue) * f,
  alpha = c.alpha
)

private fun shadeShapeColor(c: Color, f: Float) = Color(
  red = c.red * f, green = c.green * f, blue = c.blue * f, alpha = c.alpha
)

private fun buildPolyPath(pts: List<Offset>): Path = Path().apply {
  if (pts.isEmpty()) return@apply
  moveTo(pts[0].x, pts[0].y)
  for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
  close()
}

private fun buildEllipsePolygonPath(cx: Float, cy: Float, rx: Float, ry: Float, pt: (Float, Float) -> Offset, steps: Int = 24): Path {
  val pts = List(steps) { i ->
    val a = (2.0 * PI * i / steps)
    pt(cx + cos(a).toFloat() * rx, cy + sin(a).toFloat() * ry)
  }
  return buildPolyPath(pts)
}

private fun buildCloudPath(w: Float, h: Float, pt: (Float, Float) -> Offset): Path = Path().apply {
  fun p(nx: Float, ny: Float) = pt(w * nx, h * ny)
  fun c(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
    val p1 = p(x1, y1); val p2 = p(x2, y2); val p3 = p(x3, y3)
    cubicTo(p1.x, p1.y, p2.x, p2.y, p3.x, p3.y)
  }
  val s = p(0.09f, 0.37f)
  moveTo(s.x, s.y)
  c(0.05f, 0.21f, 0.20f, 0.10f, 0.30f, 0.17f)
  c(0.35f, 0.05f, 0.50f, 0.04f, 0.55f, 0.13f)
  c(0.62f, 0.02f, 0.78f, 0.05f, 0.80f, 0.18f)
  c(0.92f, 0.17f, 0.99f, 0.29f, 0.93f, 0.42f)
  c(1.00f, 0.51f, 0.97f, 0.71f, 0.83f, 0.73f)
  c(0.84f, 0.88f, 0.67f, 0.96f, 0.55f, 0.87f)
  c(0.50f, 1.00f, 0.30f, 0.99f, 0.25f, 0.85f)
  c(0.11f, 0.91f, 0.01f, 0.79f, 0.07f, 0.64f)
  c(0.00f, 0.56f, 0.00f, 0.41f, 0.09f, 0.37f)
  close()
}

private fun buildWedgeCalloutPath(
  shapeType: String, w: Float, h: Float, adj1: Float?, adj2: Float?, pt: (Float, Float) -> Offset
): Path {
  val tipX = w * (0.5f + (adj1 ?: -0.20f)).coerceIn(-0.6f, 1.6f)
  val tipY = h * (0.5f + (adj2 ?: 0.68f)).coerceIn(-0.6f, 1.7f)
  if (shapeType == "wedgeEllipseCallout") {
    val tipAngle = kotlin.math.atan2((tipY - h * 0.5f).toDouble(), (tipX - w * 0.5f).toDouble())
    val delta = 0.16
    return Path().apply {
      val steps = 40
      for (i in 0..steps) {
        val a = (tipAngle + delta) + (2.0 * PI - 2.0 * delta) * i / steps
        val p = pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat()))
        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
      }
      val t = pt(tipX, tipY); lineTo(t.x, t.y)
      close()
    }
  }
  val r = if (shapeType == "wedgeRoundRectCallout") minOf(w, h) * 0.14f else 0f
  val dx = tipX - w * 0.5f; val dy = tipY - h * 0.5f
  // Attach triangular wedge on the nearest side
  val side = when {
    kotlin.math.abs(dy) / h.coerceAtLeast(1f) >= kotlin.math.abs(dx) / w.coerceAtLeast(1f) -> if (dy >= 0f) 2 else 0
    dx >= 0f -> 1
    else -> 3
  }
  return Path().apply {
    fun mv(x: Float, y: Float) { val p = pt(x, y); moveTo(p.x, p.y) }
    fun ln(x: Float, y: Float) { val p = pt(x, y); lineTo(p.x, p.y) }
    fun qd(cx: Float, cy: Float, x: Float, y: Float) { val c = pt(cx, cy); val e = pt(x, y); quadraticTo(c.x, c.y, e.x, e.y) }
    mv(r, 0f)
    if (side == 0) {
      val b0 = (w * 0.42f).coerceIn(r, w - r - 8f); val b1 = (w * 0.58f).coerceIn(b0 + 4f, w - r)
      ln(b0, 0f); ln(tipX, tipY); ln(b1, 0f)
    }
    ln(w - r, 0f); if (r > 0f) qd(w, 0f, w, r)
    if (side == 1) {
      val b0 = (h * 0.40f).coerceIn(r, h - r - 8f); val b1 = (h * 0.60f).coerceIn(b0 + 4f, h - r)
      ln(w, b0); ln(tipX, tipY); ln(w, b1)
    }
    ln(w, h - r); if (r > 0f) qd(w, h, w - r, h)
    if (side == 2) {
      val b1 = (w * 0.58f).coerceIn(r + 8f, w - r); val b0 = (w * 0.42f).coerceIn(r, b1 - 4f)
      ln(b1, h); ln(tipX, tipY); ln(b0, h)
    }
    ln(r, h); if (r > 0f) qd(0f, h, 0f, h - r)
    if (side == 3) {
      val b1 = (h * 0.60f).coerceIn(r + 8f, h - r); val b0 = (h * 0.40f).coerceIn(r, b1 - 4f)
      ln(0f, b1); ln(tipX, tipY); ln(0f, b0)
    }
    ln(0f, r); if (r > 0f) qd(0f, 0f, r, 0f)
    close()
  }
}

private enum class SpecialPresetDraw { NONE, ARCHED_CAN, FOLDED_CORNER, PREDEF_PROC, INTERNAL_STORAGE, OPEN_ARC, DOUBLE_RING }
private data class PresetPathSpec(val paths: List<Path>, val special: SpecialPresetDraw = SpecialPresetDraw.NONE)

private fun DrawScope.drawPresetGeometry(
  box: DocumentText.SlideElement.TextBox,
  spec: PresetPathSpec,
  x0: Float, y0: Float, w: Float, h: Float,
  pt: (Float, Float) -> Offset,
  fillColor: Color?, fillBrush: Brush?, strokeColor: Color?, strokeStyle: Stroke,
  withBoxTransform: (DrawScope.() -> Unit) -> Unit,
  fillAndStroke: (Path, Boolean, Boolean) -> Unit
) {
  when (spec.special) {
    SpecialPresetDraw.OPEN_ARC -> if (strokeColor != null) {
      val sDeg = ((box.adj1 ?: 2.70f) * 100_000f) / 60_000f
      val eDeg = ((box.adj2 ?: 0f) * 100_000f) / 60_000f
      var sweep = eDeg - sDeg
      if (sweep <= 0f) sweep += 360f
      withBoxTransform {
        drawArc(
          color = strokeColor, startAngle = sDeg, sweepAngle = sweep, useCenter = false,
          topLeft = Offset(x0, y0), size = Size(w, h), style = strokeStyle
        )
      }
    }
    SpecialPresetDraw.DOUBLE_RING -> {
      fillAndStroke(spec.paths[0], true, true)
      if (strokeColor != null) spec.paths.drop(1).forEach { drawPath(it, color = strokeColor, style = strokeStyle) }
    }
    SpecialPresetDraw.ARCHED_CAN -> {
      val capH = (minOf(w, h) * (box.adj1 ?: 0.25f) * 0.5f).coerceIn(3f, h * 0.35f)
      val body = spec.paths[0]
      val topOval = buildEllipsePolygonPath(w * 0.5f, capH, w * 0.5f, capH, pt)
      if (fillColor != null) {
        drawPath(body, color = fillColor)
        drawPath(topOval, color = tintShapeColor(fillColor, 0.20f))
      } else if (fillBrush != null) {
        drawPath(body, brush = fillBrush); drawPath(topOval, brush = fillBrush)
      }
      if (strokeColor != null) {
        drawPath(body, color = strokeColor, style = strokeStyle)
        drawPath(topOval, color = strokeColor, style = strokeStyle)
      }
    }
    SpecialPresetDraw.FOLDED_CORNER -> {
      fillAndStroke(spec.paths[0], true, true)
      if (spec.paths.size > 1) {
        if (fillColor != null) drawPath(spec.paths[1], color = shadeShapeColor(fillColor, 0.80f))
        if (strokeColor != null) drawPath(spec.paths[1], color = strokeColor, style = strokeStyle)
      }
    }
    SpecialPresetDraw.PREDEF_PROC, SpecialPresetDraw.INTERNAL_STORAGE -> {
      fillAndStroke(spec.paths[0], true, true)
      if (strokeColor != null) spec.paths.drop(1).forEach { drawPath(it, color = strokeColor, style = strokeStyle) }
    }
    SpecialPresetDraw.NONE -> spec.paths.forEach { fillAndStroke(it, true, true) }
  }
}

private fun buildPresetGeometryPath(
  box: DocumentText.SlideElement.TextBox, w: Float, h: Float, pt: (Float, Float) -> Offset
): PresetPathSpec? {
  val t = box.shapeType
  // Regular stars
  STAR_SPIKES[t]?.let { spikes ->
    val defaultAdj = when { spikes <= 5 -> 0.19f; spikes <= 8 -> 0.22f; else -> 0.15f }
    val innerFrac = (1f - (box.adj1 ?: defaultAdj) * 2f).coerceIn(0.20f, 0.90f)
    val pts = List(spikes * 2) { i ->
      val a = -PI * 0.5 + (2.0 * PI * i / (spikes * 2))
      val r = if (i % 2 == 0) 0.5f else 0.5f * innerFrac
      pt(w * (0.5f + cos(a).toFloat() * r), h * (0.5f + sin(a).toFloat() * r))
    }
    return PresetPathSpec(listOf(buildPolyPath(pts)))
  }
  // Irregular seals / explosions
  if (t == "irregularSeal1" || t == "irregularSeal2") {
    val n = if (t == "irregularSeal1") 24 else 28
    val pts = List(n) { i ->
      val a = -PI * 0.5 + (2.0 * PI * i / n)
      val r = if (i % 2 == 0) (if (i % 4 == 0) 0.50f else 0.43f) else (if (i % 4 == 1) 0.28f else 0.33f)
      pt(w * (0.5f + cos(a).toFloat() * r), h * (0.5f + sin(a).toFloat() * r))
    }
    return PresetPathSpec(listOf(buildPolyPath(pts)))
  }
  val singlePath: Path? = when (t) {
    "triangle", "flowChartExtract" -> buildPolyPath(listOf(pt(w * (box.adj1 ?: 0.5f).coerceIn(0f, 1f), 0f), pt(w, h), pt(0f, h)))
    "flowChartMerge" -> buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w * 0.5f, h)))
    "rtTriangle" -> buildPolyPath(listOf(pt(0f, 0f), pt(w, h), pt(0f, h)))
    "diamond", "flowChartDecision" -> buildPolyPath(listOf(pt(w * 0.5f, 0f), pt(w, h * 0.5f), pt(w * 0.5f, h), pt(0f, h * 0.5f)))
    "parallelogram", "flowChartInputOutput" -> {
      val a = (box.adj1 ?: 0.25f).coerceIn(0f, 0.48f)
      buildPolyPath(listOf(pt(w * a, 0f), pt(w, 0f), pt(w * (1f - a), h), pt(0f, h)))
    }
    "trapezoid" -> {
      val a = (box.adj1 ?: 0.25f).coerceIn(0f, 0.48f)
      buildPolyPath(listOf(pt(w * a, 0f), pt(w * (1f - a), 0f), pt(w, h), pt(0f, h)))
    }
    "flowChartManualOperation" -> {
      val a = 0.2f
      buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w * (1f - a), h), pt(w * a, h)))
    }
    "flowChartManualInput" -> buildPolyPath(listOf(pt(0f, h * 0.22f), pt(w, 0f), pt(w, h), pt(0f, h)))
    "flowChartPunchedCard" -> buildPolyPath(listOf(pt(w * 0.2f, 0f), pt(w, 0f), pt(w, h), pt(0f, h), pt(0f, h * 0.2f)))
    "flowChartOffpageConnector" -> buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h * 0.72f), pt(w * 0.5f, h), pt(0f, h * 0.72f)))
    "pentagon" -> buildPolyPath(List(5) { i -> val a = -PI * 0.5 + 2.0 * PI * i / 5; pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat())) })
    "hexagon", "flowChartPreparation" -> {
      val a = (box.adj1 ?: 0.25f).coerceIn(0.05f, 0.45f)
      buildPolyPath(listOf(pt(w * a, 0f), pt(w * (1f - a), 0f), pt(w, h * 0.5f), pt(w * (1f - a), h), pt(w * a, h), pt(0f, h * 0.5f)))
    }
    "heptagon" -> buildPolyPath(List(7) { i -> val a = -PI * 0.5 + 2.0 * PI * i / 7; pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat())) })
    "octagon" -> {
      val a = (box.adj1 ?: 0.2929f).coerceIn(0.05f, 0.45f)
      buildPolyPath(listOf(pt(w * a, 0f), pt(w * (1f - a), 0f), pt(w, h * a), pt(w, h * (1f - a)), pt(w * (1f - a), h), pt(w * a, h), pt(0f, h * (1f - a)), pt(0f, h * a)))
    }
    "decagon" -> buildPolyPath(List(10) { i -> val a = 2.0 * PI * i / 10; pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat())) })
    "dodecagon" -> buildPolyPath(List(12) { i -> val a = 2.0 * PI * i / 12; pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat())) })
    "homePlate" -> {
      val tip = (minOf(w, h) * (box.adj1 ?: 0.5f)).coerceIn(2f, w * 0.75f)
      buildPolyPath(listOf(pt(0f, 0f), pt(w - tip, 0f), pt(w, h * 0.5f), pt(w - tip, h), pt(0f, h)))
    }
    "chevron" -> {
      val tip = (minOf(w, h) * (box.adj1 ?: 0.5f)).coerceIn(2f, w * 0.6f)
      buildPolyPath(listOf(pt(0f, 0f), pt(w - tip, 0f), pt(w, h * 0.5f), pt(w - tip, h), pt(0f, h), pt(tip, h * 0.5f)))
    }
    "notchedRightArrow" -> {
      val sh = ((box.adj1 ?: 0.5f) * 0.5f).coerceIn(0.1f, 0.45f)
      val hl = (minOf(w, h) * (box.adj2 ?: 0.5f)).coerceIn(4f, w * 0.75f)
      val notch = (w - hl) * 0.25f
      buildPolyPath(listOf(
        pt(0f, h * (0.5f - sh)), pt(w - hl, h * (0.5f - sh)), pt(w - hl, 0f),
        pt(w, h * 0.5f), pt(w - hl, h), pt(w - hl, h * (0.5f + sh)),
        pt(0f, h * (0.5f + sh)), pt(notch, h * 0.5f)
      ))
    }
    "rightArrow", "leftArrow", "upArrow", "downArrow", "leftRightArrow", "upDownArrow",
    "leftRightUpArrow", "quadArrow", "leftUpArrow", "bentArrow", "bentUpArrow", "uturnArrow",
    "curvedRightArrow", "curvedLeftArrow", "curvedUpArrow", "curvedDownArrow", "circularArrow", "swooshArrow" ->
      buildBlockArrowPath(t, w, h, box.adj1, box.adj2, pt)
    "plus", "mathPlus" -> {
      val s = (minOf(w, h) * (box.adj1 ?: 0.25f)).coerceIn(2f, minOf(w, h) * 0.45f)
      val a = (w - s) * 0.5f; val b = (h - s) * 0.5f
      buildPolyPath(listOf(pt(a, 0f), pt(w - a, 0f), pt(w - a, b), pt(w, b), pt(w, h - b), pt(w - a, h - b), pt(w - a, h), pt(a, h), pt(a, h - b), pt(0f, h - b), pt(0f, b), pt(a, b)))
    }
    "mathMinus" -> buildPolyPath(listOf(pt(w * 0.1f, h * 0.4f), pt(w * 0.9f, h * 0.4f), pt(w * 0.9f, h * 0.6f), pt(w * 0.1f, h * 0.6f)))
    "mathMultiply" -> {
      val t2 = 0.14f
      buildPolyPath(listOf(
        pt(w * 0.2f, h * 0.1f), pt(w * 0.5f, h * (0.5f - t2)), pt(w * 0.8f, h * 0.1f), pt(w * 0.9f, h * 0.2f),
        pt(w * (0.5f + t2), h * 0.5f), pt(w * 0.9f, h * 0.8f), pt(w * 0.8f, h * 0.9f), pt(w * 0.5f, h * (0.5f + t2)),
        pt(w * 0.2f, h * 0.9f), pt(w * 0.1f, h * 0.8f), pt(w * (0.5f - t2), h * 0.5f), pt(w * 0.1f, h * 0.2f)
      ))
    }
    "lightningBolt" -> buildPolyPath(listOf(
      pt(w * 0.39f, 0f), pt(0f, h * 0.22f), pt(w * 0.34f, h * 0.44f), pt(w * 0.21f, h * 0.50f),
      pt(w * 0.58f, h * 0.71f), pt(w * 0.44f, h * 0.77f), pt(w, h), pt(w * 0.68f, h * 0.69f),
      pt(w * 0.80f, h * 0.63f), pt(w * 0.50f, h * 0.42f), pt(w * 0.62f, h * 0.37f)
    ))
    "heart" -> Path().apply {
      val b = pt(w * 0.5f, h); val m = pt(w * 0.5f, h * 0.28f)
      moveTo(m.x, m.y)
      val c1 = pt(w * 0.35f, 0f); val c2 = pt(0f, h * 0.05f); val l = pt(0f, h * 0.36f)
      cubicTo(c1.x, c1.y, c2.x, c2.y, l.x, l.y)
      val c3 = pt(0f, h * 0.66f); val c4 = pt(w * 0.34f, h * 0.84f)
      cubicTo(c3.x, c3.y, c4.x, c4.y, b.x, b.y)
      val c5 = pt(w * 0.66f, h * 0.84f); val c6 = pt(w, h * 0.66f); val r = pt(w, h * 0.36f)
      cubicTo(c5.x, c5.y, c6.x, c6.y, r.x, r.y)
      val c7 = pt(w, h * 0.05f); val c8 = pt(w * 0.65f, 0f)
      cubicTo(c7.x, c7.y, c8.x, c8.y, m.x, m.y)
      close()
    }
    "teardrop" -> Path().apply {
      val tr = pt(w, 0f); val r = pt(w, h * 0.5f); val b = pt(w * 0.5f, h); val l = pt(0f, h * 0.5f); val top = pt(w * 0.5f, 0f)
      moveTo(top.x, top.y)
      val c1 = pt(w * 0.8f, 0f); cubicTo(c1.x, c1.y, tr.x, tr.y, tr.x, tr.y)
      cubicTo(tr.x, tr.y, r.x, r.y, r.x, r.y)
      val c2 = pt(w, h * 0.78f); val c3 = pt(w * 0.78f, h); cubicTo(c2.x, c2.y, c3.x, c3.y, b.x, b.y)
      val c4 = pt(w * 0.22f, h); val c5 = pt(0f, h * 0.78f); cubicTo(c4.x, c4.y, c5.x, c5.y, l.x, l.y)
      val c6 = pt(0f, h * 0.22f); val c7 = pt(w * 0.22f, 0f); cubicTo(c6.x, c6.y, c7.x, c7.y, top.x, top.y)
      close()
    }
    "moon" -> Path().apply {
      val top = pt(w * 0.65f, 0f); val bot = pt(w * 0.65f, h)
      moveTo(top.x, top.y)
      val o1 = pt(w * 0.05f, h * 0.05f); val o2 = pt(w * 0.05f, h * 0.95f)
      cubicTo(o1.x, o1.y, o2.x, o2.y, bot.x, bot.y)
      val i1 = pt(w * 0.38f, h * 0.80f); val i2 = pt(w * 0.38f, h * 0.20f)
      cubicTo(i1.x, i1.y, i2.x, i2.y, top.x, top.y)
      close()
    }
    "donut" -> Path().apply {
      fillType = PathFillType.EvenOdd
      val r = (box.adj1 ?: 0.25f).coerceIn(0.05f, 0.45f)
      addPath(buildEllipsePolygonPath(w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f, pt, 32))
      addPath(buildEllipsePolygonPath(w * 0.5f, h * 0.5f, w * (0.5f - r), h * (0.5f - r), pt, 32))
    }
    "frame" -> {
      val f = (minOf(w, h) * (box.adj1 ?: 0.125f)).coerceIn(2f, minOf(w, h) * 0.45f)
      Path().apply {
        fillType = PathFillType.EvenOdd
        addPath(buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h), pt(0f, h))))
        addPath(buildPolyPath(listOf(pt(f, f), pt(w - f, f), pt(w - f, h - f), pt(f, h - f))))
      }
    }
    "halfFrame" -> {
      val fw = (minOf(w, h) * (box.adj1 ?: 0.33f)).coerceIn(2f, w * 0.8f)
      val fh = (minOf(w, h) * (box.adj2 ?: 0.33f)).coerceIn(2f, h * 0.8f)
      buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w - fh, fh), pt(fw, fh), pt(fw, h - fh), pt(0f, h)))
    }
    "corner" -> {
      val tW = (minOf(w, h) * (box.adj1 ?: 0.2f)).coerceIn(2f, w * 0.8f)
      val tH = (minOf(w, h) * (box.adj2 ?: 0.2f)).coerceIn(2f, h * 0.8f)
      buildPolyPath(listOf(pt(0f, 0f), pt(tW, 0f), pt(tW, h - tH), pt(w, h - tH), pt(w, h), pt(0f, h)))
    }
    "diagStripe" -> {
      val d = (minOf(w, h) * (box.adj1 ?: 0.5f)).coerceIn(2f, minOf(w, h))
      buildPolyPath(listOf(pt(0f, d), pt(d, 0f), pt(w, 0f), pt(0f, h)))
    }
    "round1Rect", "round2SameRect", "round2DiagRect", "snip1Rect", "snip2SameRect", "snip2DiagRect", "snipRoundRect", "plaque", "bevel" ->
      buildCornerRectPath(t, w, h, box.adj1, box.adj2, pt)
    "flowChartTerminator", "flowChartAlternateProcess" -> {
      val rx = if (t == "flowChartTerminator") minOf(w * 0.5f, h * 0.5f) else minOf(w, h) * 0.22f
      buildRoundRectPolyPath(w, h, rx, pt)
    }
    "flowChartDelay" -> Path().apply {
      val r = minOf(w * 0.5f, h * 0.5f)
      val tl = pt(0f, 0f); val tc = pt(w - r, 0f); val bc = pt(w - r, h); val bl = pt(0f, h)
      moveTo(tl.x, tl.y); lineTo(tc.x, tc.y)
      val c1 = pt(w + r * 0.25f, 0f); val c2 = pt(w + r * 0.25f, h)
      cubicTo(c1.x, c1.y, c2.x, c2.y, bc.x, bc.y)
      lineTo(bl.x, bl.y); close()
    }
    "flowChartDocument", "flowChartMultidocument", "wave", "doubleWave" -> Path().apply {
      val topY = if (t == "wave" || t == "doubleWave") h * 0.14f else 0f
      val tl = pt(0f, topY); val tr = pt(w, topY); val br = pt(w, h * 0.85f)
      moveTo(tl.x, tl.y); lineTo(tr.x, tr.y); lineTo(br.x, br.y)
      val c1 = pt(w * 0.65f, h * 0.68f); val c2 = pt(w * 0.35f, h * 1.04f); val bl = pt(0f, h * 0.85f)
      cubicTo(c1.x, c1.y, c2.x, c2.y, bl.x, bl.y); close()
    }
    "flowChartDisplay" -> buildPolyPath(listOf(pt(w * 0.2f, 0f), pt(w * 0.82f, 0f), pt(w, h * 0.5f), pt(w * 0.82f, h), pt(w * 0.2f, h), pt(0f, h * 0.5f)))
    "flowChartCollate" -> buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(0f, h), pt(w, h)))
    "flowChartSort" -> buildPolyPath(listOf(pt(w * 0.5f, 0f), pt(w, h * 0.5f), pt(w * 0.5f, h), pt(0f, h * 0.5f)))
    "leftBracket", "rightBracket", "bracketPair", "leftBrace", "rightBrace", "bracePair" ->
      buildBracketBracePath(t, w, h, pt)
    "pie", "pieWedge", "chord", "blockArc" -> buildSectorOrArcPath(t, w, h, box.adj1, box.adj2, pt)
    "sun" -> buildSunPath(w, h, pt)
    "smileyFace" -> buildEllipsePolygonPath(w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f, pt, 32)
    "ribbon", "ribbon2", "horizontalScroll", "verticalScroll" ->
      buildPolyPath(listOf(pt(0f, h * 0.12f), pt(w, h * 0.12f), pt(w, h * 0.88f), pt(0f, h * 0.88f)))
    "flowChartProcess" -> buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h), pt(0f, h)))
    else -> null
  }
  if (singlePath != null) return PresetPathSpec(listOf(singlePath))

  return when (t) {
    "arc" -> PresetPathSpec(emptyList(), SpecialPresetDraw.OPEN_ARC)
    "can", "flowChartMagneticDisk", "flowChartDirectAccessStorage", "flowChartOnlineStorage", "flowChartMagneticDrum" -> {
      val capH = (minOf(w, h) * (box.adj1 ?: 0.25f) * 0.5f).coerceIn(3f, h * 0.35f)
      val body = Path().apply {
        val lTop = pt(0f, capH); val rTop = pt(w, capH); val rBot = pt(w, h - capH); val lBot = pt(0f, h - capH)
        moveTo(lTop.x, lTop.y); lineTo(rTop.x, rTop.y); lineTo(rBot.x, rBot.y)
        val c1 = pt(w, h); val c2 = pt(0f, h)
        cubicTo(c1.x, c1.y, c2.x, c2.y, lBot.x, lBot.y); close()
      }
      PresetPathSpec(listOf(body), SpecialPresetDraw.ARCHED_CAN)
    }
    "foldedCorner" -> {
      val f = (minOf(w, h) * (box.adj1 ?: 0.1667f)).coerceIn(4f, minOf(w, h) * 0.45f)
      val body = buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h - f), pt(w - f, h), pt(0f, h)))
      val fold = buildPolyPath(listOf(pt(w, h - f), pt(w - f, h - f), pt(w - f, h)))
      PresetPathSpec(listOf(body, fold), SpecialPresetDraw.FOLDED_CORNER)
    }
    "flowChartPredefinedProcess" -> {
      val rect = buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h), pt(0f, h)))
      val l = Path().apply { val a = pt(w * 0.14f, 0f); val b = pt(w * 0.14f, h); moveTo(a.x, a.y); lineTo(b.x, b.y) }
      val r = Path().apply { val a = pt(w * 0.86f, 0f); val b = pt(w * 0.86f, h); moveTo(a.x, a.y); lineTo(b.x, b.y) }
      PresetPathSpec(listOf(rect, l, r), SpecialPresetDraw.PREDEF_PROC)
    }
    "flowChartInternalStorage" -> {
      val rect = buildPolyPath(listOf(pt(0f, 0f), pt(w, 0f), pt(w, h), pt(0f, h)))
      val v = Path().apply { val a = pt(w * 0.16f, 0f); val b = pt(w * 0.16f, h); moveTo(a.x, a.y); lineTo(b.x, b.y) }
      val hz = Path().apply { val a = pt(0f, h * 0.18f); val b = pt(w, h * 0.18f); moveTo(a.x, a.y); lineTo(b.x, b.y) }
      PresetPathSpec(listOf(rect, v, hz), SpecialPresetDraw.INTERNAL_STORAGE)
    }
    "flowChartSummingJunction", "flowChartOr", "noSmoking" -> {
      val circle = buildEllipsePolygonPath(w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f, pt, 32)
      val extras = if (t == "flowChartOr") {
        listOf(
          Path().apply { val a = pt(w * 0.5f, 0f); val b = pt(w * 0.5f, h); moveTo(a.x, a.y); lineTo(b.x, b.y) },
          Path().apply { val a = pt(0f, h * 0.5f); val b = pt(w, h * 0.5f); moveTo(a.x, a.y); lineTo(b.x, b.y) }
        )
      } else {
        val d = 0.3535f
        val l1 = Path().apply { val a = pt(w * (0.5f - d), h * (0.5f - d)); val b = pt(w * (0.5f + d), h * (0.5f + d)); moveTo(a.x, a.y); lineTo(b.x, b.y) }
        if (t == "noSmoking") listOf(l1) else listOf(l1, Path().apply { val a = pt(w * (0.5f + d), h * (0.5f - d)); val b = pt(w * (0.5f - d), h * (0.5f + d)); moveTo(a.x, a.y); lineTo(b.x, b.y) })
      }
      PresetPathSpec(listOf(circle) + extras, SpecialPresetDraw.DOUBLE_RING)
    }
    "flowChartMagneticTape", "flowChartOfflineStorage", "flowChartPunchedTape" -> {
      val circle = buildEllipsePolygonPath(w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f, pt, 32)
      val tail = Path().apply { val a = pt(w * 0.5f, h); val b = pt(w, h); moveTo(a.x, a.y); lineTo(b.x, b.y) }
      PresetPathSpec(listOf(circle, tail), SpecialPresetDraw.DOUBLE_RING)
    }
    "stripedRightArrow" -> {
      val sh = ((box.adj1 ?: 0.5f) * 0.5f).coerceIn(0.1f, 0.45f)
      val hl = (minOf(w, h) * (box.adj2 ?: 0.5f)).coerceIn(4f, w * 0.72f)
      val sx = w * 0.24f
      val s1 = buildPolyPath(listOf(pt(0f, h * (0.5f - sh)), pt(w * 0.08f, h * (0.5f - sh)), pt(w * 0.08f, h * (0.5f + sh)), pt(0f, h * (0.5f + sh))))
      val s2 = buildPolyPath(listOf(pt(w * 0.13f, h * (0.5f - sh)), pt(w * 0.20f, h * (0.5f - sh)), pt(w * 0.20f, h * (0.5f + sh)), pt(w * 0.13f, h * (0.5f + sh))))
      val main = buildPolyPath(listOf(pt(sx, h * (0.5f - sh)), pt(w - hl, h * (0.5f - sh)), pt(w - hl, 0f), pt(w, h * 0.5f), pt(w - hl, h), pt(w - hl, h * (0.5f + sh)), pt(sx, h * (0.5f + sh))))
      PresetPathSpec(listOf(s1, s2, main))
    }
    else -> null
  }
}

private val STAR_SPIKES = mapOf(
  "star4" to 4, "star5" to 5, "star6" to 6, "star7" to 7, "star8" to 8,
  "star10" to 10, "star12" to 12, "star16" to 16, "star24" to 24, "star32" to 32
)

private fun buildRoundRectPolyPath(w: Float, h: Float, r: Float, pt: (Float, Float) -> Offset): Path = Path().apply {
  val rr = r.coerceIn(0f, minOf(w, h) * 0.5f)
  fun mv(x: Float, y: Float) { val p = pt(x, y); moveTo(p.x, p.y) }
  fun ln(x: Float, y: Float) { val p = pt(x, y); lineTo(p.x, p.y) }
  fun qd(cx: Float, cy: Float, x: Float, y: Float) { val c = pt(cx, cy); val e = pt(x, y); quadraticTo(c.x, c.y, e.x, e.y) }
  mv(rr, 0f); ln(w - rr, 0f); qd(w, 0f, w, rr)
  ln(w, h - rr); qd(w, h, w - rr, h)
  ln(rr, h); qd(0f, h, 0f, h - rr)
  ln(0f, rr); qd(0f, 0f, rr, 0f); close()
}

private fun buildCornerRectPath(t: String, w: Float, h: Float, adj1: Float?, adj2: Float?, pt: (Float, Float) -> Offset): Path {
  val m = minOf(w, h)
  val c1 = (m * (adj1 ?: 0.1667f)).coerceIn(0f, m * 0.5f)
  val c2 = (m * (adj2 ?: 0f)).coerceIn(0f, m * 0.5f)
  return when (t) {
    "bevel" -> buildPolyPath(listOf(pt(c1, 0f), pt(w - c1, 0f), pt(w, c1), pt(w, h - c1), pt(w - c1, h), pt(c1, h), pt(0f, h - c1), pt(0f, c1)))
    "snip1Rect" -> buildPolyPath(listOf(pt(0f, 0f), pt(w - c1, 0f), pt(w, c1), pt(w, h), pt(0f, h)))
    "snip2SameRect" -> buildPolyPath(listOf(pt(c1, 0f), pt(w - c1, 0f), pt(w, c1), pt(w, h - c2), pt(w - c2, h), pt(c2, h), pt(0f, h - c2), pt(0f, c1)))
    "snip2DiagRect", "snipRoundRect" -> buildPolyPath(listOf(pt(c1, 0f), pt(w - c2, 0f), pt(w, c2), pt(w, h - c1), pt(w - c1, h), pt(c2, h), pt(0f, h - c2), pt(0f, c1)))
    else -> buildRoundRectPolyPath(w, h, c1.coerceAtLeast(m * 0.14f), pt)
  }
}

private fun buildBlockArrowPath(
  t: String, w: Float, h: Float, adj1: Float?, adj2: Float?, pt: (Float, Float) -> Offset
): Path {
  val sh = ((adj1 ?: 0.5f) * 0.5f).coerceIn(0.1f, 0.45f)
  val hl = (minOf(w, h) * (adj2 ?: 0.5f)).coerceIn(4f, maxOf(w, h) * 0.85f)
  val pts: List<Offset> = when (t) {
    "rightArrow" -> {
      val sx = (w - hl).coerceAtLeast(w * 0.15f)
      listOf(pt(0f, h * (0.5f - sh)), pt(sx, h * (0.5f - sh)), pt(sx, 0f), pt(w, h * 0.5f), pt(sx, h), pt(sx, h * (0.5f + sh)), pt(0f, h * (0.5f + sh)))
    }
    "leftArrow" -> {
      val sx = hl.coerceAtMost(w * 0.85f)
      listOf(pt(w, h * (0.5f - sh)), pt(sx, h * (0.5f - sh)), pt(sx, 0f), pt(0f, h * 0.5f), pt(sx, h), pt(sx, h * (0.5f + sh)), pt(w, h * (0.5f + sh)))
    }
    "downArrow" -> {
      val sy = (h - hl).coerceAtLeast(h * 0.15f)
      listOf(pt(w * (0.5f - sh), 0f), pt(w * (0.5f + sh), 0f), pt(w * (0.5f + sh), sy), pt(w, sy), pt(w * 0.5f, h), pt(0f, sy), pt(w * (0.5f - sh), sy))
    }
    "upArrow" -> {
      val sy = hl.coerceAtMost(h * 0.85f)
      listOf(pt(w * 0.5f, 0f), pt(w, sy), pt(w * (0.5f + sh), sy), pt(w * (0.5f + sh), h), pt(w * (0.5f - sh), h), pt(w * (0.5f - sh), sy), pt(0f, sy))
    }
    "leftRightArrow" -> {
      val sx = hl.coerceAtMost(w * 0.42f)
      listOf(pt(0f, h * 0.5f), pt(sx, 0f), pt(sx, h * (0.5f - sh)), pt(w - sx, h * (0.5f - sh)), pt(w - sx, 0f), pt(w, h * 0.5f), pt(w - sx, h), pt(w - sx, h * (0.5f + sh)), pt(sx, h * (0.5f + sh)), pt(sx, h))
    }
    "upDownArrow" -> {
      val sy = hl.coerceAtMost(h * 0.42f)
      listOf(pt(w * 0.5f, 0f), pt(w, sy), pt(w * (0.5f + sh), sy), pt(w * (0.5f + sh), h - sy), pt(w, h - sy), pt(w * 0.5f, h), pt(0f, h - sy), pt(w * (0.5f - sh), h - sy), pt(w * (0.5f - sh), sy), pt(0f, sy))
    }
    "curvedArrow", "curvedRightArrow" -> {
      val stemW = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(0f, h), pt(0f, stemW * 0.6f), pt(w - hd, stemW * 0.6f), pt(w - hd, 0f), pt(w, stemW * 1.1f), pt(w - hd, stemW * 2.2f), pt(w - hd, stemW * 1.6f), pt(stemW, stemW * 1.6f), pt(stemW, h))
    }
    "curvedLeftArrow" -> {
      val stemW = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(w, h), pt(w, stemW * 0.6f), pt(hd, stemW * 0.6f), pt(hd, 0f), pt(0f, stemW * 1.1f), pt(hd, stemW * 2.2f), pt(hd, stemW * 1.6f), pt(w - stemW, stemW * 1.6f), pt(w - stemW, h))
    }
    "curvedUpArrow" -> {
      val stem = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(0f, h), pt(w - stem * 1.6f, h), pt(w - stem * 1.6f, hd), pt(w - stem * 2.2f, hd), pt(w - stem * 1.1f, 0f), pt(w, hd), pt(w - stem * 0.6f, hd), pt(w - stem * 0.6f, h - stem), pt(0f, h - stem))
    }
    "curvedDownArrow" -> {
      val stem = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(0f, 0f), pt(w - stem * 0.6f, 0f), pt(w - stem * 0.6f, h - hd), pt(w, h - hd), pt(w - stem * 1.1f, h), pt(w - stem * 2.2f, h - hd), pt(w - stem * 1.6f, h - hd), pt(w - stem * 1.6f, stem), pt(0f, stem))
    }
    "leftUpArrow" -> {
      val s = minOf(w, h) * 0.16f; val hd = minOf(w, h) * 0.28f
      listOf(pt(w - s, 0f), pt(w, hd), pt(w - s * 0.5f, hd), pt(w - s * 0.5f, h - s * 0.5f), pt(hd, h - s * 0.5f), pt(hd, h), pt(0f, h - s), pt(hd, h - s * 2f), pt(hd, h - s * 1.5f), pt(w - s * 1.5f, h - s * 1.5f), pt(w - s * 1.5f, hd), pt(w - s * 2f, hd))
    }
    "leftRightUpArrow" -> {
      val s = minOf(w, h) * 0.15f; val hd = minOf(w, h) * 0.26f
      listOf(pt(w * 0.5f, 0f), pt(w * 0.5f + hd * 0.8f, hd), pt(w * 0.5f + s, hd), pt(w * 0.5f + s, h - s * 2f), pt(w - hd, h - s * 2f), pt(w - hd, h - hd * 1.4f), pt(w, h - s), pt(w - hd, h), pt(w - hd, h - s * 0.5f), pt(hd, h - s * 0.5f), pt(hd, h), pt(0f, h - s), pt(hd, h - hd * 1.4f), pt(hd, h - s * 2f), pt(w * 0.5f - s, h - s * 2f), pt(w * 0.5f - s, hd), pt(w * 0.5f - hd * 0.8f, hd))
    }
    "circularArrow" -> {
      val s = minOf(w, h) * 0.20f
      listOf(pt(w * 0.2f, h * 0.8f), pt(0f, h * 0.5f), pt(w * 0.2f, h * 0.15f), pt(w * 0.7f, 0f), pt(w * 0.9f, h * 0.35f), pt(w, h * 0.35f), pt(w * 0.82f, h * 0.62f), pt(w * 0.64f, h * 0.35f), pt(w * 0.74f, h * 0.35f), pt(w * 0.60f, h * 0.16f), pt(w * 0.30f, h * 0.26f), pt(s, h * 0.5f), pt(w * 0.32f, h * 0.72f))
    }
    "bentArrow" -> {
      val stemW = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(0f, h), pt(0f, stemW * 0.6f), pt(w - hd, stemW * 0.6f), pt(w - hd, 0f), pt(w, stemW * 1.1f), pt(w - hd, stemW * 2.2f), pt(w - hd, stemW * 1.6f), pt(stemW, stemW * 1.6f), pt(stemW, h))
    }
    "bentUpArrow" -> {
      val stem = minOf(w, h) * 0.28f; val hd = minOf(w, h) * 0.36f
      listOf(pt(0f, h), pt(w - stem, h), pt(w - stem, hd), pt(w, hd), pt(w - stem * 0.5f, 0f), pt(w - stem * 2f, hd), pt(w - stem * 1.4f, hd), pt(w - stem * 1.4f, h - stem), pt(0f, h - stem))
    }
    "uturnArrow" -> {
      val s = minOf(w, h) * 0.22f
      listOf(pt(0f, h), pt(0f, h * 0.35f), pt(w * 0.5f, 0f), pt(w - s * 0.6f, h * 0.35f), pt(w - s * 0.6f, h * 0.6f), pt(w, h * 0.6f), pt(w - s, h * 0.85f), pt(w - s * 2f, h * 0.6f), pt(w - s * 1.4f, h * 0.6f), pt(w - s * 1.4f, h * 0.35f), pt(s, h * 0.35f), pt(s, h))
    }
    "quadArrow" -> {
      val s = minOf(w, h) * 0.14f; val h1 = minOf(w, h) * 0.25f
      listOf(
        pt(w * 0.5f, 0f), pt(w * 0.5f + h1 * 0.8f, h1), pt(w * 0.5f + s, h1), pt(w * 0.5f + s, h * 0.5f - s),
        pt(w - h1, h * 0.5f - s), pt(w - h1, h * 0.5f - h1 * 0.8f), pt(w, h * 0.5f),
        pt(w - h1, h * 0.5f + h1 * 0.8f), pt(w - h1, h * 0.5f + s), pt(w * 0.5f + s, h * 0.5f + s),
        pt(w * 0.5f + s, h - h1), pt(w * 0.5f + h1 * 0.8f, h - h1), pt(w * 0.5f, h),
        pt(w * 0.5f - h1 * 0.8f, h - h1), pt(w * 0.5f - s, h - h1), pt(w * 0.5f - s, h * 0.5f + s),
        pt(h1, h * 0.5f + s), pt(h1, h * 0.5f + h1 * 0.8f), pt(0f, h * 0.5f),
        pt(h1, h * 0.5f - h1 * 0.8f), pt(h1, h * 0.5f - s), pt(w * 0.5f - s, h * 0.5f - s),
        pt(w * 0.5f - s, h1), pt(w * 0.5f - h1 * 0.8f, h1)
      )
    }
    else -> {
      val sx = (w - hl).coerceAtLeast(w * 0.15f)
      listOf(pt(0f, h * (0.5f - sh)), pt(sx, h * (0.5f - sh)), pt(sx, 0f), pt(w, h * 0.5f), pt(sx, h), pt(sx, h * (0.5f + sh)), pt(0f, h * (0.5f + sh)))
    }
  }
  return buildPolyPath(pts)
}

private fun buildBracketBracePath(t: String, w: Float, h: Float, pt: (Float, Float) -> Offset): Path {
  fun addBracket(left: Boolean, path: Path) {
    val edge = if (left) 0f else w; val hook = if (left) minOf(w * 0.28f, h * 0.14f) else w - minOf(w * 0.28f, h * 0.14f)
    val a = pt(hook, 0f); val b = pt(edge, 0f); val c = pt(edge, h); val d = pt(hook, h)
    path.moveTo(a.x, a.y); path.lineTo(b.x, b.y); path.lineTo(c.x, c.y); path.lineTo(d.x, d.y)
  }
  fun addBrace(left: Boolean, path: Path) {
    val outer = if (left) 0f else w; val inner = if (left) minOf(w * 0.35f, h * 0.15f) else w - minOf(w * 0.35f, h * 0.15f)
    val midX = (outer + inner) * 0.5f
    val p0 = pt(inner, 0f); val p0m = pt(midX, 0f); val p1 = pt(midX, h * 0.45f)
    val tip = pt(outer, h * 0.5f); val p2 = pt(midX, h * 0.55f); val p3m = pt(midX, h); val p3 = pt(inner, h)
    path.moveTo(p0.x, p0.y); path.lineTo(p0m.x, p0m.y); path.lineTo(p1.x, p1.y); path.lineTo(tip.x, tip.y); path.lineTo(p2.x, p2.y); path.lineTo(p3m.x, p3m.y); path.lineTo(p3.x, p3.y)
  }
  return Path().apply {
    when (t) {
      "leftBracket" -> addBracket(true, this)
      "rightBracket" -> addBracket(false, this)
      "bracketPair" -> { addBracket(true, this); addBracket(false, this) }
      "leftBrace" -> addBrace(true, this)
      "rightBrace" -> addBrace(false, this)
      else -> { addBrace(true, this); addBrace(false, this) }
    }
  }
}

private fun buildSectorOrArcPath(t: String, w: Float, h: Float, adj1: Float?, adj2: Float?, pt: (Float, Float) -> Offset): Path {
  val sDeg = if (adj1 != null) ((adj1 * 100_000f) / 60_000f) else 0f
  val eDeg = if (adj2 != null) ((adj2 * 100_000f) / 60_000f) else if (t == "pieWedge") 90f else 270f
  val sRad = sDeg * PI / 180.0
  var sweepDeg = eDeg - sDeg; if (sweepDeg <= 0f) sweepDeg += 360f
  val steps = 28
  val pts = mutableListOf<Offset>()
  if (t == "pie" || t == "pieWedge") pts += pt(w * 0.5f, h * 0.5f)
  for (i in 0..steps) {
    val a = sRad + (sweepDeg * PI / 180.0) * i / steps
    pts += pt(w * (0.5f + 0.5f * cos(a).toFloat()), h * (0.5f + 0.5f * sin(a).toFloat()))
  }
  if (t == "blockArc") {
    val ir = 0.25f
    for (i in steps downTo 0) {
      val a = sRad + (sweepDeg * PI / 180.0) * i / steps
      pts += pt(w * (0.5f + (0.5f - ir) * cos(a).toFloat()), h * (0.5f + (0.5f - ir) * sin(a).toFloat()))
    }
  }
  return buildPolyPath(pts)
}

private fun buildSunPath(w: Float, h: Float, pt: (Float, Float) -> Offset): Path {
  val rays = 8
  val pts = List(rays * 2) { i ->
    val a = -PI * 0.5 + 2.0 * PI * i / (rays * 2)
    val r = if (i % 2 == 0) 0.50f else 0.30f
    pt(w * (0.5f + r * cos(a).toFloat()), h * (0.5f + r * sin(a).toFloat()))
  }
  return buildPolyPath(pts)
}

@Composable
private fun FormattedSlideParagraphRow(
  para: DocumentText.SlideParagraph,
  zoom: Float,
  inkColor: Color
) {
  val baseBodySize = MaterialTheme.typography.bodyMedium.fontSize.value
  val baseLineHeight = MaterialTheme.typography.bodyMedium.lineHeight.value
  val textAlign = when (para.align) {
    "ctr" -> TextAlign.Center
    "r" -> TextAlign.End
    "just" -> TextAlign.Justify
    else -> TextAlign.Start
  }
  val indentDp = ((para.level * 18f) * zoom).dp
  val normalRuns = para.runs.filter { kotlin.math.abs(it.baselinePct) <= 5f }
  val siblingPt = normalRuns.maxOfOrNull { it.fontSizePt } ?: para.runs.firstOrNull()?.fontSizePt ?: 20f
  val siblingRelScale = (siblingPt / 20f).coerceIn(0.85f, 1.35f)
  val scaledLineHeight = (baseLineHeight * zoom * siblingRelScale).sp

  val annotated = buildAnnotatedString {
    para.runs.forEach { run ->
      val isSuper = run.baselinePct > 5f
      val isSub = run.baselinePct < -5f
      val relScale = if (isSuper || isSub) {
        siblingRelScale * 0.72f
      } else {
        (run.fontSizePt / 20f).coerceIn(0.85f, 1.35f)
      }
      withStyle(
        SpanStyle(
          color = inkColor,
          fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
          fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
          fontSize = (baseBodySize * zoom * relScale).sp,
          baselineShift = when {
            isSuper -> BaselineShift.Superscript
            isSub -> BaselineShift.Subscript
            else -> null
          }
        )
      ) {
        append(run.text.replace("\t", "    "))
      }
    }
  }
  val firstBold = para.runs.firstOrNull()?.bold == true
  val firstRelScale = ((para.runs.firstOrNull()?.fontSizePt ?: siblingPt) / 20f).coerceIn(0.85f, 1.35f)
  val bodyStyle = MaterialTheme.typography.bodyMedium.copy(
    fontSize = (baseBodySize * zoom * firstRelScale).sp,
    lineHeight = scaledLineHeight
  )
  if (!para.bullet.isNullOrBlank()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = indentDp)
    ) {
      Text(
        text = para.bullet,
        style = bodyStyle.copy(fontWeight = if (firstBold) FontWeight.Bold else FontWeight.Normal),
        color = inkColor,
        modifier = Modifier
          .alignByBaseline()
          .widthIn(min = (18f * zoom).dp)
          .padding(end = (4f * zoom).dp)
      )
      Text(
        text = annotated,
        style = bodyStyle,
        textAlign = textAlign,
        modifier = Modifier.weight(1f).alignByBaseline()
      )
    }
  } else {
    Text(
      text = annotated,
      style = bodyStyle,
      textAlign = textAlign,
      modifier = Modifier.fillMaxWidth().padding(start = indentDp)
    )
  }
}
