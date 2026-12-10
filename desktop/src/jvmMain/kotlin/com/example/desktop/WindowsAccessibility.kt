package com.example.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.example.ui.theme.SystemAccessibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Windows' own accessibility switches (Settings > Accessibility > Visual effects, and Contrast
 * themes), read from the current user's registry: "Animation effects", "Transparency effects" and
 * High contrast. Off Windows, or when they can't be read, nothing is changed.
 */
object WindowsAccessibility {
  private fun value(key: String, name: String): String? = runCatching {
    val p = ProcessBuilder("reg", "query", key, "/v", name).redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText()
    if (!p.waitFor(3, TimeUnit.SECONDS)) { p.destroy(); return null }
    out.lines().firstOrNull { it.trim().startsWith(name) }?.trim()?.split(Regex("\\s+"))?.lastOrNull()
  }.getOrNull()

  fun read(): SystemAccessibility {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return SystemAccessibility()
    // "Animation effects" off sets this to 0 (with the other animation switches).
    val animate = value("HKCU\\Control Panel\\Desktop\\WindowMetrics", "MinAnimate")
    val transparency = value("HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "EnableTransparency")
    // HCF_HIGHCONTRASTON is the lowest bit of the flags.
    val contrast = value("HKCU\\Control Panel\\Accessibility\\HighContrast", "Flags")?.toIntOrNull()
    return SystemAccessibility(
      reduceMotion = animate == "0",
      reduceTransparency = transparency == "0x0" || transparency == "0",
      increaseContrast = contrast != null && contrast and 1 == 1
    )
  }
}

/** The Windows settings, re-read now and then so a change in Settings reaches the app without a restart. */
@Composable
fun rememberWindowsAccessibility(): SystemAccessibility {
  val state = remember { mutableStateOf(SystemAccessibility()) }
  LaunchedEffect(Unit) {
    while (true) {
      state.value = withContext(Dispatchers.IO) { WindowsAccessibility.read() }
      delay(20_000)
    }
  }
  return state.value
}
