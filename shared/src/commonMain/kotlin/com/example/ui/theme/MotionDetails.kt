package com.example.ui.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import kotlin.time.TimeSource

/*
 * Small motion details. Each one is a single modifier or wrapper, follows the system's
 * reduce-motion setting, and moves things with transforms (scale, translation, alpha in the graphics
 * layer) rather than layout, so an animation never re-measures or repaints the screen around it.
 */

private fun <T> springOf(response: Float, damping: Float = 1f): SpringSpec<T> =
  androidx.compose.animation.core.spring(dampingRatio = damping, stiffness = Motion.stiffness(response))

// ---- Entrances: arrive from 97%, never from nothing ------------------------------------------------

/** Something appearing (a dialog, a snackbar, a hint) grows in from 97% and fades in; never from 0. */
@Composable
fun Modifier.entrance(): Modifier {
  val reduce = LocalSystemAccessibility.current.reduceMotion
  val shown = remember { Animatable(0f) }
  LaunchedEffect(Unit) { shown.animateTo(1f, if (reduce) tween(200) else springOf(0.3f)) }
  return graphicsLayer {
    alpha = shown.value.coerceIn(0f, 1f)
    if (!reduce) {
      val s = ENTRANCE_SCALE + (1f - ENTRANCE_SCALE) * shown.value
      scaleX = s
      scaleY = s
    }
  }
}

const val ENTRANCE_SCALE = 0.97f

// ---- Press feedback: a tiny squeeze ----------------------------------------------------------------

const val PRESS_SCALE = 0.97f

/**
 * Squeezes the element to 97% while a finger or the mouse is down on it, springing back on release
 * or when the touch turns into a scroll. Works on any component (Material buttons included): it only
 * watches the pointer and never takes the click.
 */
@Composable
fun Modifier.pressSqueeze(enabled: Boolean = true): Modifier {
  if (!enabled || LocalSystemAccessibility.current.reduceMotion) return this
  var pressed by remember { mutableStateOf(false) }
  val scale by animateFloatAsState(if (pressed) PRESS_SCALE else 1f, springOf(0.15f), label = "squeeze")
  return this
    .graphicsLayer {
      scaleX = scale
      scaleY = scale
    }
    .pointerInput(Unit) {
      awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        pressed = true
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Final)
          // Someone else moved it (a list scrolling): not a press any more.
          if (event.changes.any { it.isConsumed && it.positionChange() != androidx.compose.ui.geometry.Offset.Zero }) pressed = false
          if (event.changes.none { it.pressed }) break
        }
        pressed = false
      }
    }
}

// ---- Shake on error ----------------------------------------------------------------------------

/** A shake for a field or a choice that was wrong: 0, −10, 10, −6, 6, −3, 0 dp over 360 ms. */
class Shake internal constructor(private val enabled: Boolean) {
  internal val x = Animatable(0f)

  suspend fun play() {
    if (!enabled) return
    x.snapTo(0f)
    x.animateTo(0f, keyframes {
      durationMillis = SHAKE_MILLIS
      -10f at 60
      10f at 120
      -6f at 180
      6f at 240
      -3f at 300
    })
  }
}

const val SHAKE_MILLIS = 360
val SHAKE_STEPS = listOf(0f, -10f, 10f, -6f, 6f, -3f, 0f)

@Composable
fun rememberShake(): Shake {
  val reduce = LocalSystemAccessibility.current.reduceMotion
  return remember(reduce) { Shake(!reduce) }
}

/** Moves with [shake] (a translation, so nothing around it re-lays out). */
fun Modifier.shake(shake: Shake): Modifier = graphicsLayer { translationX = shake.x.value * density }

/** Shakes once each time [error] changes to something other than null (an error message, a wrong answer). */
@Composable
fun Modifier.shakeOn(error: Any?): Modifier {
  val shake = rememberShake()
  LaunchedEffect(error) { if (error != null && error != false) shake.play() }
  return shake(shake)
}

// ---- Directional slides ------------------------------------------------------------------------

/**
 * Swaps [target]'s content by sliding the way the user is going: forward slides in from the right,
 * back from the left (a stepper, the next question, the next day, a tab further along). [forward]
 * says whether moving from one state to the other is forwards.
 */
@Composable
fun <S> SlideSwitch(
  target: S,
  forward: (from: S, to: S) -> Boolean,
  modifier: Modifier = Modifier,
  content: @Composable (S) -> Unit
) {
  val reduce = LocalSystemAccessibility.current.reduceMotion
  AnimatedContent(
    targetState = target,
    modifier = modifier,
    transitionSpec = { slideSpec(reduce, forward(initialState, targetState)) },
    label = "slide"
  ) { content(it) }
}

/** [SlideSwitch] for ordered states (indices, dates written as yyyy-MM-dd). */
@Composable
fun <S : Comparable<S>> SlideSwitch(target: S, modifier: Modifier = Modifier, content: @Composable (S) -> Unit) =
  SlideSwitch(target, { a, b -> b > a }, modifier, content)

private fun <S> AnimatedContentTransitionScope<S>.slideSpec(reduce: Boolean, forward: Boolean): ContentTransform {
  if (reduce) return (fadeIn(tween(200)) togetherWith fadeOut(tween(200))).using(SizeTransform(clip = false))
  val dir = if (forward) 1 else -1
  // A short travel (a fifth of the width) with a fade reads as direction without throwing the page around.
  return (
    slideInHorizontally(springOf(0.4f)) { w -> dir * w / 5 } + fadeIn(springOf(0.3f)) togetherWith
      slideOutHorizontally(springOf(0.4f)) { w -> -dir * w / 5 } + fadeOut(springOf(0.2f))
    ).using(SizeTransform(clip = false))
}

// ---- Smooth height -----------------------------------------------------------------------------

/** Anything that opens or closes (show more, advanced options, an expanded card) grows to its new height instead of snapping. */
@Composable
fun Modifier.smoothHeight(): Modifier =
  if (LocalSystemAccessibility.current.reduceMotion) this else animateContentSize(springOf(0.4f))

// ---- Hints (tooltips): wait for the first, then instant ----------------------------------------

/**
 * Shared by every hint: the first one waits [HINT_DELAY_MS] so passing the mouse over the toolbar
 * doesn't flash labels; once one is showing (or just closed), the next shows at once.
 */
object HintTiming {
  const val HINT_DELAY_MS = 500L
  /** How long after a hint closes the next one still skips the wait. */
  const val SKIP_WINDOW_MS = 600L
  internal var open = 0
  internal var lastClosed: TimeSource.Monotonic.ValueTimeMark? = null

  fun delayNow(): Long {
    val recent = lastClosed?.let { it.elapsedNow().inWholeMilliseconds < SKIP_WINDOW_MS } == true
    return if (open > 0 || recent) 0L else HINT_DELAY_MS
  }
}

/** Where hints are drawn: an overlay over the window's content, so a hint never takes the mouse away from what it describes. */
class HintLayerState {
  internal var current by mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect>?>(null)
  internal var origin = androidx.compose.ui.geometry.Offset.Zero
  /** The window the layer draws in; an element in a dialog or another window has its own and gets no hint. */
  internal var root: androidx.compose.ui.layout.LayoutCoordinates? = null
}

val LocalHintLayer = androidx.compose.runtime.staticCompositionLocalOf<HintLayerState?> { null }

/** Hosts the [Hint]s inside [content] (the desktop window). Without it, hints simply don't show. */
@Composable
fun HintLayer(content: @Composable () -> Unit) {
  val state = remember { HintLayerState() }
  Box(
    Modifier.onGloballyPositioned {
      state.origin = it.boundsInRoot().topLeft
      state.root = it.findRootCoordinates()
    },
    propagateMinConstraints = true
  ) {
    androidx.compose.runtime.CompositionLocalProvider(LocalHintLayer provides state) { content() }
    val shown = state.current
    if (shown != null) {
      val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
      androidx.compose.ui.layout.Layout(
        content = {
          androidx.compose.runtime.key(shown) {
            Text(
              shown.first,
              fontSize = 12.sp,
              color = MaterialTheme.colorScheme.inverseOnSurface,
              maxLines = 1,
              modifier = Modifier
                .entrance()
                .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f), RoundedCornerShape(8.dp))
                .padding(horizontal = 9.dp, vertical = 5.dp)
            )
          }
        },
        modifier = Modifier.matchParentSize()
      ) { measurables, constraints ->
        val bubble = measurables.first().measure(androidx.compose.ui.unit.Constraints())
        layout(constraints.maxWidth, constraints.maxHeight) {
          val anchor = shown.second.translate(-state.origin)
          val pos = hintPosition(
            IntRect(anchor.left.toInt(), anchor.top.toInt(), anchor.right.toInt(), anchor.bottom.toInt()),
            IntSize(constraints.maxWidth, constraints.maxHeight),
            IntSize(bubble.width, bubble.height),
            gap
          )
          bubble.place(pos.x, pos.y)
        }
      }
    }
  }
}

/** Shows [label] in a small bubble under [content] while the mouse rests on it. */
@Composable
fun Hint(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val layer = LocalHintLayer.current
  if (layer == null) {
    Box(modifier, propagateMinConstraints = true) { content() }
    return
  }
  var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
  var sameWindow by remember { mutableStateOf(true) }
  val scope = rememberCoroutineScope()
  var pending by remember { mutableStateOf<Job?>(null) }
  var clicked by remember { mutableStateOf(false) }
  fun showing() = layer.current?.first == label && layer.current?.second == bounds
  fun hide() {
    pending?.cancel()
    if (showing()) {
      layer.current = null
      HintTiming.open = 0
      HintTiming.lastClosed = TimeSource.Monotonic.markNow()
    }
  }
  Box(
    modifier
      .onGloballyPositioned {
        bounds = it.boundsInRoot()
        sameWindow = it.findRootCoordinates() === layer.root
      }
      .pointerInput(label) {
        awaitPointerEventScope {
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
              // Only a resting mouse (not a finger, not mid-click, not right after a click) opens it.
              PointerEventType.Enter, PointerEventType.Move -> if (
                sameWindow && !showing() && !clicked && pending?.isActive != true &&
                event.changes.all { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse && !it.pressed }
              ) {
                pending = scope.launch {
                  delay(HintTiming.delayNow())
                  layer.current = label to bounds
                  HintTiming.open = 1
                }
              }
              PointerEventType.Exit -> { hide(); clicked = false }
              PointerEventType.Press -> { hide(); clicked = true }
            }
          }
        }
      },
    propagateMinConstraints = true
  ) {
    content()
  }
  androidx.compose.runtime.DisposableEffect(Unit) { onDispose { hide() } }
}

/** Under the element, centred, kept inside the window; above it if there's no room below. */
internal fun hintPosition(anchor: IntRect, window: IntSize, bubble: IntSize, gap: Int): IntOffset {
  val x = (anchor.left + (anchor.width - bubble.width) / 2)
    .coerceIn(4, (window.width - bubble.width - 4).coerceAtLeast(4))
  val below = anchor.bottom + gap
  val y = if (below + bubble.height <= window.height) below else anchor.top - gap - bubble.height
  return IntOffset(x, y)
}

// ---- Rubber banding ----------------------------------------------------------------------------

/**
 * How far something dragged [over] pixels past its edge actually moves: it follows at first, then
 * resists more the further it goes, never beyond [dimension]. (The formula iOS scroll views use.)
 */
fun rubberBand(over: Float, dimension: Float, coefficient: Float = 0.55f): Float {
  if (over == 0f || dimension <= 0f) return 0f
  val d = abs(over)
  return sign(over) * (1f - 1f / (d * coefficient / dimension + 1f)) * dimension
}

/** The spring a released drag settles with, keeping the speed it was let go at (pass that as the initial velocity). */
fun <T> releaseSpring(): SpringSpec<T> = springOf(0.35f, damping = 0.86f)

