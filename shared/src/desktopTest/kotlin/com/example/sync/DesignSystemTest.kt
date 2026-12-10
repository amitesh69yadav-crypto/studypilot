package com.example.sync

import com.example.ui.theme.DarkGlass
import com.example.ui.theme.LightGlass
import com.example.ui.theme.Motion
import com.example.ui.theme.SystemAccessibility
import com.example.ui.theme.forAccessibility
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Motion and materials follow Apple's guidance (apple-design skill) and the system's settings. */
class DesignSystemTest {
  @Test
  fun springResponsesMapToStiffness() {
    // A spring's response is its undamped period: stiffness = (2π / response)² for unit mass.
    assertEquals(246.7f, Motion.stiffness(0.4f), 0.5f)
    assertEquals(438.6f, Motion.stiffness(0.3f), 0.5f)
    assertTrue(Motion.stiffness(0.15f) > Motion.stiffness(0.3f), "press is the quickest")
  }

  @Test
  fun glassBecomesSolidOrHighContrastWhenAsked() {
    assertEquals(LightGlass, LightGlass.forAccessibility(SystemAccessibility()))
    val solid = LightGlass.forAccessibility(SystemAccessibility(reduceTransparency = true))
    assertEquals(LightGlass.frost, solid.fill)
    assertEquals(LightGlass.frost, solid.inset)
    val contrast = DarkGlass.forAccessibility(SystemAccessibility(increaseContrast = true))
    assertEquals(DarkGlass.frost, contrast.fill)
    assertTrue(contrast.rimTop.alpha > DarkGlass.rimTop.alpha, "a clear rim")
    assertTrue(contrast.muted.alpha > DarkGlass.muted.alpha || contrast.muted != DarkGlass.muted, "stronger secondary text")
  }
}
