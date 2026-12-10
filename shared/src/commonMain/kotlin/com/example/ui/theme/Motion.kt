package com.example.ui.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.PI

/**
 * What the system asks of the interface (Windows Settings > Accessibility, Android's developer and
 * accessibility options): less motion, less see-through glass, more contrast.
 */
data class SystemAccessibility(
  /** "Animation effects" off / "Remove animations": no sliding, scaling or springing, short fades only. */
  val reduceMotion: Boolean = false,
  /** "Transparency effects" off: solid surfaces instead of frosted glass. */
  val reduceTransparency: Boolean = false,
  /** High contrast: near-solid surfaces with a clear border and stronger secondary text. */
  val increaseContrast: Boolean = false
)

val LocalSystemAccessibility = staticCompositionLocalOf { SystemAccessibility() }

/**
 * The app's motion, in Apple's terms: a spring's damping ratio (1 = no overshoot) and response (how
 * quickly it gets there, in seconds; not a duration). Springs start from wherever the value is now,
 * so any of these can be interrupted and reversed mid-way without a jump.
 */
object Motion {
  /** Compose's spring stiffness for a response in seconds (unit mass). */
  fun stiffness(response: Float): Float = ((2 * PI / response) * (2 * PI / response)).toFloat()

  fun <T> spring(response: Float = 0.4f, damping: Float = 1f): AnimationSpec<T> =
    androidx.compose.animation.core.spring(dampingRatio = damping, stiffness = stiffness(response))

  /** Moving or resizing something (a panel, the sidebar, a page arriving): no bounce. */
  fun <T> move(): AnimationSpec<T> = spring(response = 0.4f)

  /** A sheet or drawer: quicker. */
  fun <T> sheet(): AnimationSpec<T> = spring(response = 0.3f)

  /** Press feedback: lands almost at once and lets go just as smoothly. */
  fun <T> press(): AnimationSpec<T> = spring(response = 0.15f)

  /** Hover and focus tints. */
  fun <T> tint(): AnimationSpec<T> = spring(response = 0.25f)

  /** With reduced motion: a short cross-fade, the gentle stand-in for movement. */
  fun <T> fade(): AnimationSpec<T> = tween(200)
}

/** [spec] normally; a short fade when the system asks for less motion. */
@Composable
fun <T> motion(spec: AnimationSpec<T>): AnimationSpec<T> =
  if (LocalSystemAccessibility.current.reduceMotion) Motion.fade() else spec
