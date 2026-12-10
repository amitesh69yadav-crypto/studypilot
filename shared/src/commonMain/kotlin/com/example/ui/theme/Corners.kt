package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min

/**
 * Concentric corners: a rounded shape inside another shares its centre of curvature, so the gap
 * between them stays even around the corner. Three steps, for any radius, padding and border:
 *
 * 1. Concentric: inner radius = outer radius − (padding + border).
 * 2. Roomy padding: subtraction alone would leave a nearly square button in a rounded card once
 *    the padding approaches the radius. Below half the outer radius the shared centre can't be seen
 *    any more, so keep half the outer radius: the inner shape still reads as the same family.
 * 3. Size: never more than half the inner element's height (a pill is as round as it gets).
 */
fun concentricRadius(outer: Dp, inset: Dp, innerHeight: Dp = Dp.Unspecified): Dp {
  val concentric = outer - inset
  val floor = outer / 2
  val radius = max(concentric, floor).coerceAtLeast(0.dp)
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
