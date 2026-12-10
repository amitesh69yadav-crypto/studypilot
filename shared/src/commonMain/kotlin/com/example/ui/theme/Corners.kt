package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min

/**
 * Concentric corners: a rounded shape inside another shares its centre of curvature, so the gap
 * between them stays even around the corner. For any outer radius R and any gap g between the two
 * edges (the container's border plus its padding):
 *
 * 1. Share the centre: inner radius = R − g, while that is at least half of R.
 * 2. Count the border: g includes the border; in Compose a `.border()` sits inside the padding
 *    measured from the outer edge, so the padding already holds it, but a border drawn outside the
 *    padding must be added to [inset].
 * 3. The exception: subtraction alone ends in a square button inside a round card. So never go
 *    below half of R; from 1.25 R the two corners no longer read as one shape, and the inner one
 *    eases back to its own radius ([ownRadius]), which it reaches when the gap is twice R.
 *
 * Finally it is never rounder than a pill: at most half the inner element's height.
 */
fun concentricRadius(outer: Dp, inset: Dp, innerHeight: Dp = Dp.Unspecified, ownRadius: Dp = outer): Dp {
  val r = outer.value
  val g = inset.value.coerceAtLeast(0f)
  val half = r / 2
  val own = ownRadius.value
  val radius = when {
    r <= 0f -> 0f
    g <= half -> r - g
    g <= r * 1.25f -> half
    g >= r * 2f -> own
    else -> half + (own - half) * (g - r * 1.25f) / (r * 0.75f)
  }.coerceAtLeast(0f).dp
  return if (innerHeight == Dp.Unspecified) radius else min(radius, innerHeight / 2)
}

/** The rounded container around the current content: its corner radius and how far in the content sits. */
data class CornerContext(val radius: Dp, val inset: Dp)

val LocalCorner = compositionLocalOf<CornerContext?> { null }

/**
 * Content inside a rounded container of [radius], [padding] in from its edge (plus [border]).
 * Rounded things inside use [concentricShape] and fit its corners; a container inside another can
 * leave out [radius] to take the concentric one.
 */
@Composable
fun ConcentricContainer(
  padding: Dp,
  radius: Dp? = null,
  border: Dp = 0.dp,
  content: @Composable () -> Unit
) {
  val own = radius ?: LocalCorner.current?.let { concentricRadius(it.radius, it.inset) } ?: 16.dp
  CompositionLocalProvider(LocalCorner provides CornerContext(own, padding + border), content = content)
}

/** The radius for a rounded element right inside the current container ([extraInset] further in). */
@Composable
fun concentricRadiusHere(extraInset: Dp = 0.dp, innerHeight: Dp = Dp.Unspecified, fallback: Dp = 12.dp): Dp {
  val c = LocalCorner.current ?: return if (innerHeight == Dp.Unspecified) fallback else min(fallback, innerHeight / 2)
  return concentricRadius(c.radius, c.inset + extraInset, innerHeight)
}

/** A [RoundedCornerShape] that fits the current container's corners; see [concentricRadius]. */
@Composable
fun concentricShape(extraInset: Dp = 0.dp, innerHeight: Dp = Dp.Unspecified, fallback: Dp = 12.dp): Shape =
  RoundedCornerShape(concentricRadiusHere(extraInset, innerHeight, fallback))
