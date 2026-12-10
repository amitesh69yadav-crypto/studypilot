package com.example.sync

import com.example.ui.theme.DarkGlass
import com.example.ui.theme.LightGlass
import com.example.ui.theme.Motion
import com.example.ui.theme.SystemAccessibility
import com.example.ui.theme.forAccessibility
import androidx.compose.ui.unit.dp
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
  fun motionDetailsFollowTheReel() {
    // 01 and 02: arrive from 97% and squeeze to 97%, never from nothing.
    assertEquals(0.97f, com.example.ui.theme.ENTRANCE_SCALE)
    assertEquals(0.97f, com.example.ui.theme.PRESS_SCALE)
    // 03: shake 0, -10, 10, -6, 6, -3, 0 over 360 ms.
    assertEquals(listOf(0f, -10f, 10f, -6f, 6f, -3f, 0f), com.example.ui.theme.SHAKE_STEPS)
    assertEquals(360, com.example.ui.theme.SHAKE_MILLIS)
  }

  @Test
  fun rubberBandResistsMoreTheFurtherItGoes() {
    val rb = { over: Float -> com.example.ui.theme.rubberBand(over, 100f) }
    assertEquals(0f, rb(0f))
    assertTrue(rb(10f) in 4f..10f, "follows at first")
    assertTrue(rb(200f) - rb(100f) < rb(100f) - rb(0f), "resists more further out")
    assertTrue(rb(1_000_000f) < 100f, "never past its dimension")
    assertEquals(-rb(50f), rb(-50f), "the same both ways")
  }

  @Test
  fun onlyTheFirstHintWaits() {
    val t = com.example.ui.theme.HintTiming
    t.open = 0
    t.lastClosed = null
    assertEquals(t.HINT_DELAY_MS, t.delayNow(), "first hint waits")
    t.open = 1
    assertEquals(0L, t.delayNow(), "another while one is open: at once")
    t.open = 0
    t.lastClosed = kotlin.time.TimeSource.Monotonic.markNow()
    assertEquals(0L, t.delayNow(), "right after one closed: at once")
    t.lastClosed = null
  }

  @Test
  fun nestedCornersAreConcentric() {
    fun r(outer: Int, inset: Float, height: Float? = null, own: Int? = null) =
      com.example.ui.theme.concentricRadius(
        outer.dp, inset.dp, height?.dp ?: androidx.compose.ui.unit.Dp.Unspecified, own?.dp ?: outer.dp
      ).value
    // The curve from the video, for a card of radius 12 holding a button of its own radius 12.
    // 1. Share the centre: 12 − gap.
    assertEquals(12f, r(12, 0f))
    assertEquals(8f, r(12, 4f))
    assertEquals(7f, r(12, 1f + 4f), "the border counts as part of the gap")
    // 3. Never below half the card's radius...
    assertEquals(6f, r(12, 6f))
    assertEquals(6f, r(12, 11f))
    assertEquals(6f, r(12, 15f))
    // ...then ease back to the button's own radius, reached at twice the card's radius.
    assertEquals(9f, r(12, 19.5f))
    assertEquals(12f, r(12, 24f))
    assertEquals(12f, r(12, 40f))
    assertEquals(7f, r(12, 19.5f, own = 8), "eases towards whatever its own radius is")
    // Never rounder than a pill.
    assertEquals(5f, r(12, 4f, height = 10f))
    assertEquals(7f, r(14, 14f, height = 36f))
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
