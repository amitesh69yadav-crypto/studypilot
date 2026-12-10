package com.example.ui.screens

import com.example.ui.theme.pressSqueeze
import com.example.ui.theme.smoothHeight
import com.example.ui.theme.shake
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Smartphone
import com.example.ui.theme.Button
import androidx.compose.material3.ButtonDefaults
import com.example.ui.theme.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import com.example.ui.theme.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.example.ui.theme.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.example.ui.theme.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ai.AiSource
import com.example.data.ai.llm.DownloadState
import com.example.data.ai.llm.PhoneModel
import com.example.data.ai.llm.OnDeviceModels
import com.example.ui.theme.PaletteDeepSage
import com.example.ui.viewmodel.StudyPilotViewModel

/** Settings for where AI answers come from: a model on the phone, Ollama on a PC, or built-in answers. */
@Composable
fun AiSettingsCard(viewModel: StudyPilotViewModel) {
  val source by viewModel.aiSource.collectAsState()
  val activeLabel by viewModel.activeAiLabel.collectAsState()

  LaunchedEffect(Unit) { viewModel.refreshActiveAi() }

  Card(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp)
      .testTag("ai_settings_card"),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center
        ) {
          Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
          Text("AI", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
          Text("Answering with: $activeLabel", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
      }

      Spacer(Modifier.height(12.dp))
      // Quizzes and documents: the API key's model first (faster, better questions), or the choice below.
      val quizCloudFirst by viewModel.quizCloudFirst.collectAsState()
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
          Text("Quizzes use your API keys first", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
          Text(
            "Faster quizzes and better reading of uploaded documents. Off: quizzes use the AI chosen below.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        androidx.compose.material3.Switch(checked = quizCloudFirst, onCheckedChange = { viewModel.setQuizCloudFirst(it) })
      }
      Spacer(Modifier.height(12.dp))
      Text("Use", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
      val onDesktop = !viewModel.hasPhoneModels
      // The desktop has no phone model; there "PC" means the Ollama on this computer.
      AiSource.entries.filter { !onDesktop || it != AiSource.PHONE }.forEach { option ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
        ) {
          RadioButton(selected = source == option, onClick = { viewModel.setAiSource(option) })
          Column(Modifier.weight(1f)) {
            Text(option.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            val description = when {
              !onDesktop -> option.description
              option == AiSource.AUTO -> "The cloud model when it's set up, then Ollama on this computer, then built-in answers"
              option == AiSource.PC -> "Only Ollama on this computer"
              else -> option.description
            }
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }

      HorizontalDivider(Modifier.padding(vertical = 16.dp))
      CloudSection(viewModel)

      if (!onDesktop) {
        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        PhoneModelSection(viewModel)
      }

      HorizontalDivider(Modifier.padding(vertical = 16.dp))
      PcSection(viewModel)
    }
  }
}

/**
 * API keys for cloud chatbots: pick a provider (Groq is free), paste your own key. Keys stay on this
 * device only, so anyone you share the app with uses their own.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CloudSection(viewModel: StudyPilotViewModel) {
  val provider by viewModel.cloudProvider.collectAsState()
  val withKeys by viewModel.providersWithKeys.collectAsState()
  val key by viewModel.cloudKey.collectAsState()
  val model by viewModel.cloudModel.collectAsState()
  val baseUrl by viewModel.cloudBaseUrl.collectAsState()
  val status by viewModel.cloudStatus.collectAsState()
  val models by viewModel.cloudModels.collectAsState()
  val checking by viewModel.isCheckingCloud.collectAsState()
  val actions = com.example.platform.LocalPlatformActions.current

  var keyInput by remember(provider, key) { mutableStateOf(key) }
  var modelInput by remember(provider, model) { mutableStateOf(model) }
  var urlInput by remember(baseUrl) { mutableStateOf(baseUrl) }
  var showKey by remember { mutableStateOf(false) }
  var pickerOpen by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) { if (key.isNotBlank()) viewModel.checkCloud() }

  SectionTitle(Icons.Default.Key, "API keys", "Faster, more accurate answers, quizzes and document reading.")
  Text(
    "Paste an API key and you're done: the app recognises the provider, picks the models, and decides which key does what. Add more keys (from any provider, or several from the same one) to keep going when one reaches its free limit.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
  )
  Spacer(Modifier.height(8.dp))
  var newKey by remember { mutableStateOf("") }
  val detected = viewModel.providerOfKey(newKey)
  // Adding a key the app can't place shakes the field instead of doing nothing.
  val keyShake = com.example.ui.theme.rememberShake()
  val shakeScope = androidx.compose.runtime.rememberCoroutineScope()
  OutlinedTextField(
    value = newKey,
    onValueChange = { newKey = it.trim() },
    label = { Text("Paste an API key") },
    singleLine = true,
    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
    supportingText = {
      Text(
        when {
          newKey.isBlank() -> "Any supported provider; several keys of one provider are fine"
          detected != null -> "${detected.label} key"
          else -> "Unknown key: pick its provider under Advanced"
        }
      )
    },
    isError = newKey.isNotBlank() && detected == null,
    modifier = Modifier.fillMaxWidth().shake(keyShake)
  )
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Button(
      onClick = {
        if (detected == null) shakeScope.launch { keyShake.play() }
        else { viewModel.addApiKey(newKey); newKey = "" }
      },
      enabled = newKey.isNotBlank(),
      modifier = Modifier.pressSqueeze(newKey.isNotBlank())
    ) { Text("Add key") }
    // Where to get a key: every provider, with its cost note.
    var getOpen by remember { mutableStateOf(false) }
    Box {
      androidx.compose.material3.TextButton(onClick = { getOpen = true }) { Text("Get a key") }
      androidx.compose.material3.DropdownMenu(expanded = getOpen, onDismissRequest = { getOpen = false }) {
        com.example.data.ai.llm.CloudProvider.entries.filter { it.keyUrl.isNotBlank() }.forEach { option ->
          androidx.compose.material3.DropdownMenuItem(
            text = {
              Column {
                Text(option.label, fontWeight = FontWeight.SemiBold)
                Text(option.costNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            },
            onClick = { getOpen = false; actions.openUrl(option.keyUrl) }
          )
        }
      }
    }
  }
  var advanced by remember { mutableStateOf(false) }
  KeyJobs(viewModel, withKeys, advanced)
  Spacer(Modifier.height(8.dp))
  androidx.compose.material3.TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced" else "Advanced: provider, model and which key does what") }
  // Opens to its full height smoothly instead of snapping.
  Column(Modifier.smoothHeight()) {
      if (advanced) {

    androidx.compose.material3.ExposedDropdownMenuBox(expanded = pickerOpen, onExpandedChange = { pickerOpen = !pickerOpen }) {
      OutlinedTextField(
        value = provider.label + if (provider in withKeys) "  ✓" else "",
        onValueChange = {},
        readOnly = true,
        label = { Text("Provider") },
        trailingIcon = { androidx.compose.material3.ExposedDropdownMenuDefaults.TrailingIcon(expanded = pickerOpen) },
        modifier = Modifier.fillMaxWidth().menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable)
      )
      ExposedDropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
        com.example.data.ai.llm.CloudProvider.entries.forEach { option ->
          androidx.compose.material3.DropdownMenuItem(
            text = {
              Column {
                Text(option.label + if (option in withKeys) "  ✓ key saved" else "", fontWeight = FontWeight.SemiBold)
                Text(option.costNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            },
            onClick = {
              pickerOpen = false
              if (option != provider) viewModel.selectCloudProvider(option)
            }
          )
        }
      }
    }
    Text(provider.costNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    if (provider.keyUrl.isNotBlank()) {
      androidx.compose.material3.TextButton(onClick = { actions.openUrl(provider.keyUrl) }) { Text("Get a ${provider.label} key") }
    } else {
      Spacer(Modifier.height(6.dp))
    }

    if (provider == com.example.data.ai.llm.CloudProvider.CUSTOM) {
      OutlinedTextField(
        value = urlInput,
        onValueChange = { urlInput = it },
        label = { Text("API address") },
        placeholder = { Text("https://example.com/v1") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
      )
      Spacer(Modifier.height(6.dp))
    }
    OutlinedTextField(
      value = keyInput,
      onValueChange = { keyInput = it.trim() },
      label = { Text("${provider.label} API key") },
      singleLine = true,
      visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
      trailingIcon = {
        androidx.compose.material3.IconButton(onClick = { showKey = !showKey }) {
          Icon(if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = if (showKey) "Hide key" else "Show key")
        }
      },
      modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = modelInput,
      onValueChange = { modelInput = it },
      label = { Text("Model (blank = ${provider.preferredModels.firstOrNull() ?: "first available"})") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth()
    )
    if (models.isNotEmpty()) {
      Text(
        "Available: ${models.take(12).joinToString(", ")}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 3
      )
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Button(
        onClick = { viewModel.setCloudConfig(keyInput, modelInput, urlInput) },
        enabled = !checking && keyInput.isNotBlank(),
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary
        ), modifier = Modifier.pressSqueeze(!checking && keyInput.isNotBlank())
      ) { Text("Save and test") }
      if (key.isNotBlank()) {
        OutlinedButton(onClick = { viewModel.removeCloudKey() }, enabled = !checking, modifier = Modifier.pressSqueeze(!checking)) { Text("Remove key") }
      }
      if (checking) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    status?.let {
      Spacer(Modifier.height(6.dp))
      Text(it, style = MaterialTheme.typography.bodySmall)
    }
    }
  }
  Spacer(Modifier.height(8.dp))
  Row(verticalAlignment = Alignment.Top) {
    Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp).padding(top = 2.dp))
    Spacer(Modifier.width(6.dp))
    Text(
      "Your key stays on your devices: it's shared only with your paired phone or PC, encrypted, and never " +
        "backed up to the cloud or built into the app. Each key is sent only to its own provider.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant
    )
  }
}

@Composable
private fun PhoneModelSection(viewModel: StudyPilotViewModel) {
  val download by viewModel.phoneDownload.collectAsState()
  val installed by viewModel.phoneInstalled.collectAsState()
  val selected by viewModel.phoneSelected.collectAsState()
  val ram = remember { viewModel.deviceRamGb() }

  SectionTitle(Icons.Default.Smartphone, "On this phone", "Works offline. Downloaded once over Wi-Fi.")
  if (ram > 0) {
    Text("This phone has about $ram GB of RAM.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  Spacer(Modifier.height(8.dp))

  PhoneModel.entries.forEach { model ->
    val isInstalled = model in installed
    val running = (download as? DownloadState.Running)?.takeIf { it.model == model }
    val failed = (download as? DownloadState.Failed)?.takeIf { it.model == model }
    val tooBig = ram in 1 until model.minRamGb

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 4.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        .padding(12.dp)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(model.displayName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
          Text(
            "${OnDeviceModels.formatSize(model.sizeBytes)} · ${model.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          if (tooBig) {
            Text("May be too large for this phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          }
        }
        if (isInstalled) {
          FilterChip(
            selected = selected == model,
            onClick = { viewModel.selectPhoneModel(model) },
            label = { Text(if (selected == model) "In use" else "Use") },
            colors = FilterChipDefaults.filterChipColors()
          )
        }
      }

      when {
        running != null -> {
          Spacer(Modifier.height(8.dp))
          LinearProgressIndicator(progress = { running.fraction }, modifier = Modifier.fillMaxWidth())
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              "${OnDeviceModels.formatSize(running.bytes)} of ${OnDeviceModels.formatSize(model.sizeBytes)}. Keep the app open.",
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { viewModel.cancelPhoneDownload() }, modifier = Modifier.pressSqueeze()) { Text("Pause") }
          }
        }
        isInstalled -> {
          TextButton(onClick = { viewModel.deletePhoneModel(model) }, modifier = Modifier.pressSqueeze()) { Text("Delete") }
        }
        else -> {
          failed?.let {
            Text(it.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          }
          Spacer(Modifier.height(6.dp))
          OutlinedButton(
            onClick = { viewModel.downloadPhoneModel(model) },
            enabled = download !is DownloadState.Running, modifier = Modifier.pressSqueeze(download !is DownloadState.Running)
          ) { Text(if (failed != null) "Resume download" else "Download") }
        }
      }
    }
  }
}

@Composable
private fun PcSection(viewModel: StudyPilotViewModel) {
  val pcUrl by viewModel.pcUrl.collectAsState()
  val pcModel by viewModel.pcModel.collectAsState()
  val status by viewModel.pcStatus.collectAsState()
  val models by viewModel.pcModels.collectAsState()
  val checking by viewModel.isCheckingPc.collectAsState()

  var urlInput by remember(pcUrl) { mutableStateOf(pcUrl) }
  var modelInput by remember(pcModel) { mutableStateOf(pcModel) }

  LaunchedEffect(pcUrl) { if (pcUrl.isNotBlank()) viewModel.checkPc() }

  val onDesktop = !viewModel.hasPhoneModels
  if (onDesktop) {
    SectionTitle(Icons.Default.Computer, "Ollama", "Runs the tutor's model on this computer.")
  } else {
    SectionTitle(Icons.Default.Computer, "On your PC", "Much smarter answers when the phone is on the same Wi-Fi as your PC.")
  }
  Text(
    if (onDesktop) {
      "Install Ollama and run \"ollama pull qwen3:8b\" (plus \"ollama pull qwen3-vl:2b\" for offline handwriting & diagram reading)."
    } else {
      "Install Ollama on the PC, run \"ollama pull qwen3:8b\", and start it with OLLAMA_HOST=0.0.0.0 so the phone can reach it."
    },
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
  )
  Spacer(Modifier.height(8.dp))
  OutlinedTextField(
    value = urlInput,
    onValueChange = { urlInput = it },
    label = { Text("PC address") },
    placeholder = { Text("192.168.1.60") },
    singleLine = true,
    modifier = Modifier.fillMaxWidth()
  )
  Spacer(Modifier.height(6.dp))
  OutlinedTextField(
    value = modelInput,
    onValueChange = { modelInput = it },
    label = { Text("Model (blank = first installed)") },
    singleLine = true,
    modifier = Modifier.fillMaxWidth()
  )
  if (models.isNotEmpty()) {
    Text("On the PC: ${models.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  Spacer(Modifier.height(8.dp))
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Button(
      onClick = { viewModel.setPcConfig(urlInput, modelInput) },
      enabled = !checking,
      colors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
      ), modifier = Modifier.pressSqueeze(!checking)
    ) { Text("Save and test") }
    // Looking for a PC on the network only makes sense from the phone.
    if (!com.example.ui.theme.LocalIsDesktop.current) OutlinedButton(onClick = { viewModel.findPc() }, enabled = !checking, modifier = Modifier.pressSqueeze(!checking)) { Text("Find") }
    if (checking) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
  }
  status?.let {
    Spacer(Modifier.height(6.dp))
    Text(it, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun SectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
  }
  Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * The saved keys, one row each, and the jobs each does. The app picks on its own (Auto): the
 * fastest key for quizzes, one that reads PDFs itself for documents. Several keys of one provider
 * take turns: when one reaches its free limit the next takes over.
 */
@Composable
private fun KeyJobs(viewModel: StudyPilotViewModel, withKeys: Set<com.example.data.ai.llm.CloudProvider>, advanced: Boolean) {
  if (withKeys.isEmpty()) return
  val jobsByKey by viewModel.keyJobs.collectAsState()
  val picked by viewModel.jobProviders.collectAsState()
  val problems by viewModel.keyStatus.collectAsState()
  Spacer(Modifier.height(16.dp))
  Text("Your keys", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
  Spacer(Modifier.height(6.dp))
  val saved by viewModel.savedKeys.collectAsState()
  saved.forEach { (p, key) ->
    val sameProvider = saved.filter { it.first == p }
    val index = sameProvider.indexOfFirst { it.second == key }
    // A provider's first key does its jobs; the others stand in when it reaches its limit.
    val jobs = if (index == 0) jobsByKey[p].orEmpty() else emptyList()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
      Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Column(Modifier.weight(1f)) {
        Text(
          p.label + (if (sameProvider.size > 1) " · key ${index + 1}" else "") + " · …${key.takeLast(4)}" + if (p.readsPdf) " · reads PDFs" else "",
          style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold
        )
        Text(
          when {
            jobs.isNotEmpty() -> jobs.joinToString(", ") { it.label }
            index > 0 -> "Takes over when key $index reaches its limit"
            else -> "Backup when another key is busy"
          },
          style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (index == 0) problems[p]?.let { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
      }
      androidx.compose.material3.TextButton(onClick = { viewModel.removeApiKey(p, key) }) { Text("Remove") }
    }
  }
  if (advanced && withKeys.size > 1) {
    Spacer(Modifier.height(8.dp))
    com.example.data.ai.AiJob.entries.forEach { job ->
      val options = listOf("" to "Auto") + com.example.data.ai.llm.CloudProvider.entries.filter { it in withKeys }.map { it.name to it.label }
      Dropdown(
        label = job.label,
        options = options,
        selected = picked[job]?.name ?: "",
        onSelect = { name -> viewModel.setJobProvider(job, com.example.data.ai.llm.CloudProvider.entries.firstOrNull { it.name == name }) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
      )
    }
    if (picked[com.example.data.ai.AiJob.READ]?.readsPdf == false) {
      Text(
        "${picked[com.example.data.ai.AiJob.READ]!!.label} reads only a document's text; PDFs still go to a key that reads them whole when there is one.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
  }
}
