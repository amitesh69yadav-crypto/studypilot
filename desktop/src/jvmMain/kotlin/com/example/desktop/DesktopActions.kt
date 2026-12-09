package com.example.desktop

import com.example.data.model.TimetableSession
import com.example.data.schedule.ScheduleLogic
import com.example.platform.PlatformActions
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.net.URI

/** Browser, clipboard and messages on the PC. Google sign-in stays on the phone. */
class DesktopActions : PlatformActions {

  private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
  /** Short messages for the window's snackbar. */
  val messages: SharedFlow<String> = _messages

  override val pickDocument: (suspend () -> PlatformActions.PickedFile?) = suspend {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Add a document (PDF, PowerPoint, Excel, Word or Image)", java.awt.FileDialog.LOAD).apply {
        file = "*.pdf;*.pptx;*.xlsx;*.docx;*.png;*.jpg;*.jpeg;*.webp" // Windows shows this as the filter
        setFilenameFilter { _, name -> isSupportedDoc(name) }
        isVisible = true
      }
      val name = dialog.file ?: return@withContext null
      val file = java.io.File(dialog.directory, name)
      if (file.length() > 60L * 1024 * 1024) throw IllegalArgumentException("That file is over 60 MB.")
      PlatformActions.PickedFile(file.name, file.readBytes())
    }
  }

  override val pickMultipleDocuments: (suspend () -> List<PlatformActions.PickedFile>) = suspend {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Select multiple files to auto-sort by subject", java.awt.FileDialog.LOAD).apply {
        isMultipleMode = true
        file = "*.pdf;*.pptx;*.xlsx;*.docx;*.png;*.jpg;*.jpeg;*.webp"
        setFilenameFilter { _, name -> isSupportedDoc(name) }
        isVisible = true
      }
      val selected = dialog.files.orEmpty().toList()
      selected
        .filter { it.isFile && isSupportedDoc(it.name) && it.length() <= 60L * 1024 * 1024 }
        .take(50)
        .map { PlatformActions.PickedFile(it.name, it.readBytes()) }
    }
  }

  override val pickFolderDocuments: (suspend () -> List<PlatformActions.PickedFile>) = suspend {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      var chosenDir: java.io.File? = null
      javax.swing.SwingUtilities.invokeAndWait {
        val chooser = javax.swing.JFileChooser().apply {
          dialogTitle = "Choose a folder of course files to auto-sort"
          fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
          isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
          chosenDir = chooser.selectedFile
        }
      }
      val root = chosenDir ?: return@withContext emptyList()
      root.walkTopDown()
        .maxDepth(3)
        .filter { it.isFile && !it.name.startsWith(".") && isSupportedDoc(it.name) && it.length() in 1L..(60L * 1024 * 1024) }
        .take(50)
        .map { PlatformActions.PickedFile(it.name, it.readBytes()) }
        .toList()
    }
  }

  override val pickTimetableDocuments: (suspend () -> List<PlatformActions.PickedFile>) = suspend {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      var selected: List<java.io.File> = emptyList()
      javax.swing.SwingUtilities.invokeAndWait {
        runCatching { javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName()) }
        val chooser = javax.swing.JFileChooser().apply {
          dialogTitle = "Upload timetable files (CSV, ICS, PDF, Excel, Word, HTML or Image)"
          isMultiSelectionEnabled = true
          fileSelectionMode = javax.swing.JFileChooser.FILES_ONLY
          isAcceptAllFileFilterUsed = true
          fileFilter = javax.swing.filechooser.FileNameExtensionFilter(
            "Timetable files (CSV, ICS, PDF, Excel, Word, HTML, Images)",
            "pdf", "docx", "xlsx", "xls", "pptx", "ics", "ical", "csv", "tsv", "tab", "txt", "html", "htm",
            "png", "jpg", "jpeg", "webp"
          )
        }
        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
          selected = chooser.selectedFiles.orEmpty().toList().ifEmpty { listOfNotNull(chooser.selectedFile) }
        }
      }
      selected
        .filter { it.isFile && isSupportedTimetableFile(it.name) && it.length() <= 60L * 1024 * 1024 }
        .take(30)
        .map { PlatformActions.PickedFile(it.name, it.readBytes()) }
    }
  }

  private fun isSupportedTimetableFile(name: String): Boolean {
    if (isSupportedDoc(name)) return true
    val lower = name.lowercase()
    return lower.endsWith(".ics") || lower.endsWith(".ical") || lower.endsWith(".csv") ||
      lower.endsWith(".tsv") || lower.endsWith(".tab") || lower.endsWith(".xls") ||
      lower.endsWith(".txt") || lower.endsWith(".html") || lower.endsWith(".htm")
  }

  private fun isSupportedDoc(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".pdf") || lower.endsWith(".pptx") || lower.endsWith(".xlsx") ||
      lower.endsWith(".docx") || lower.endsWith(".png") || lower.endsWith(".jpg") ||
      lower.endsWith(".jpeg") || lower.endsWith(".webp")
  }

  override fun openFile(path: String) {
    val file = java.io.File(path)
    if (!file.isFile) {
      showMessage("That file isn't on this PC any more. Import from Canvas again to get it back.")
      return
    }
    showMessage("Files open inside StudyPilot's in-app preview.")
  }

  override fun openUrl(url: String) {
    try {
      Desktop.getDesktop().browse(URI(url))
    } catch (_: Exception) {
      showMessage("Could not open $url")
    }
  }

  override fun copyText(text: String, confirmation: String?) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    confirmation?.let { showMessage(it) }
  }

  override fun showMessage(message: String) {
    _messages.tryEmit(message)
  }

  override fun addToCalendar(session: TimetableSession) = openUrl(ScheduleLogic.getGoogleCalendarWebUrl(session))

  /** Asks where to save with the Windows Save dialog, writes the file, then opens it. */
  override fun saveFile(fileName: String, mimeType: String, bytes: ByteArray) {
    val dialog = java.awt.FileDialog(null as java.awt.Frame?, "Save report", java.awt.FileDialog.SAVE).apply {
      directory = System.getProperty("user.home") + java.io.File.separator + "Documents"
      file = fileName
      isVisible = true
    }
    val name = dialog.file ?: return
    val ext = fileName.substringAfterLast('.', "")
    val target = java.io.File(dialog.directory, if (ext.isNotEmpty() && !name.endsWith(".$ext", ignoreCase = true)) "$name.$ext" else name)
    try {
      target.writeBytes(bytes)
      showMessage("Saved ${target.name}")
      runCatching { Desktop.getDesktop().open(target) }
    } catch (e: Exception) {
      showMessage("Couldn't save the file: ${e.message ?: "unknown error"}")
    }
  }

  override val googleSignIn: (suspend () -> PlatformActions.GoogleAccount?)? = null
}
