package app.hapi.companion.ui.glass

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.ui.theme.GlassMotion
import app.hapi.companion.ui.theme.aurora
import app.hapi.companion.ui.theme.hapi
import kotlin.math.min

// ── Ambient canvas ──────────────────────────────────────────────────────────

/**
 * The living aurora canvas. Four very soft light fields drift over a vertical
 * brand gradient; the drift is a `graphicsLayer` translation so animation only
 * invalidates the draw phase. Blur is used where the platform supports it
 * (Android 12+); older devices keep the radial gradients, which are soft
 * already, so the composition never depends on the effect.
 */
@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    content: @Composable BoxScope.() -> Unit = {},
) {
    // Respect "Remove animations" and battery-saver animation suppression:
    // the static canvas is the same palette and lighting, minus drift.
    val motion = animated && remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
    if (motion) {
        AnimatedAurora(modifier, content)
    } else {
        StaticAurora(modifier, content)
    }
}

@Composable
private fun AnimatedAurora(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val transition = rememberInfiniteTransition(label = "aurora")
    val driftA by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(36_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift-a",
    )
    val driftB by transition.animateFloat(
        initialValue = 1f,
        targetValue = -1f,
        animationSpec = infiniteRepeatable(tween(48_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift-b",
    )
    val driftC by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(58_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift-c",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "breathe",
    )
    AuroraCanvas(modifier, driftA, driftB, driftC, breathe, content)
}

@Composable
private fun StaticAurora(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    AuroraCanvas(modifier, 0f, 0f, 0f, 1f, content)
}

@Composable
private fun AuroraCanvas(
    modifier: Modifier,
    driftA: Float,
    driftB: Float,
    driftC: Float,
    breathe: Float,
    content: @Composable BoxScope.() -> Unit,
) {
    val a = MaterialTheme.aurora
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        // One full-canvas pass. Drawing each light as a child layer with
        // Modifier.blur lets the platform clip the blurred layer at its own
        // bounds on some devices — the observed vertical band/seam. Soft
        // multi-stop radial gradients are smooth without any layer copy, and
        // every orb shares one coordinate space, so no pane edge can appear.
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.verticalGradient(listOf(a.canvasTop, a.canvasMid, a.canvasBottom)))
            drawAuroraOrb(a.orbPrimary, 600.dp, w * 0.02f, h * -0.05f, driftA, breathe)
            drawAuroraOrb(a.orbSecondary, 500.dp, w * 0.62f, h * 0.02f, driftB, 1f)
            drawAuroraOrb(a.orbTertiary, 560.dp, w * 0.42f, h * 0.60f, driftC, breathe)
            drawAuroraOrb(a.orbWarm, 420.dp, w * -0.12f, h * 0.80f, driftB, 1f)
            drawRect(
                Brush.verticalGradient(
                    listOf(a.canvasSpotlight, Color.Transparent),
                    startY = 0f,
                    endY = h.toPx() * 0.16f,
                ),
            )
        }
        content()
    }
}

/** Soft aurora light field drawn in the shared canvas (no per-orb layer). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAuroraOrb(
    color: Color,
    diameter: Dp,
    offsetX: Dp,
    offsetY: Dp,
    drift: Float,
    alpha: Float,
) {
    val half = diameter.toPx() * 0.5f
    val radius = half * 1.08f
    val center = Offset(
        x = offsetX.toPx() + half + drift * 26.dp.toPx(),
        y = offsetY.toPx() + half + drift * 18.dp.toPx(),
    )
    val tint = color.copy(alpha = (color.alpha * alpha).coerceIn(0f, 1f))
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to tint,
                0.34f to tint.copy(alpha = tint.alpha * 0.72f),
                0.62f to tint.copy(alpha = tint.alpha * 0.32f),
                0.84f to tint.copy(alpha = tint.alpha * 0.10f),
                1f to Color.Transparent,
            ),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

// ── Glass surfaces ──────────────────────────────────────────────────────────

/**
 * One piece of frosted glass: a translucent vertical fill, a size-relative
 * tint wash, a bright specular top edge, a prismatic bottom rim and
 * (optionally) an accent glow that lives *inside* the silhouette.
 *
 * Every decorative layer is drawn inside the clip established by [shape], so
 * nothing can spill outside the rounded outline (the composer previously
 * drew its glow as an oversized unclipped rounded rectangle that leaked
 * under the card toward the navigation bar). All gradients are sized relative
 * to the surface, never fixed pixels, so no layer edge can cut through a
 * card of any size. `GlassSurface` never blurs what is *behind* it — Android
 * has no cheap backdrop-blur primitive — but the aurora canvas is already
 * soft, and the layered fill + rim + sheen read as frosted glass at every
 * scroll position without a per-frame layer copy.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    fill: Brush? = null,
    border: Brush? = null,
    shadow: Boolean = true,
    glow: Boolean = false,
    tint: Boolean = true,
    /**
     * The 1dp top specular line. The composer disables it: when the IME lifts
     * the card, that line reads as a stray horizontal hairline; the border,
     * wash and bloom still carry the glass edge.
     */
    topHighlight: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val a = MaterialTheme.aurora
    val actualBorder = border ?: Brush.linearGradient(
        listOf(a.rimTop, a.rimTop.copy(alpha = (a.rimTop.alpha * 0.55f)), a.rimBottom),
        start = Offset.Zero,
        end = Offset.Infinite,
    )
    Box(
        modifier
            .then(
                if (shadow) {
                    Modifier.shadow(26.dp, shape, clip = false, ambientColor = a.glassShadow, spotColor = a.glassShadow)
                } else {
                    Modifier
                },
            ),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(
            Modifier
                // The clip comes first: fill, tint, glow, rim and sheen are all
                // painted inside the rounded silhouette and cannot bleed.
                .clip(shape)
                .drawWithCache {
                    val base = fill ?: Brush.verticalGradient(
                        listOf(a.glassTop, a.glassBottom),
                        startY = 0f,
                        endY = size.height,
                    )
                    // A gentle brand wash from the top-left, faded out well
                    // inside the surface; sized to the card so the edge of the
                    // wash is never a fixed-pixel seam through the content.
                    val tintWash = if (tint) {
                        Brush.linearGradient(
                            listOf(
                                a.glassTint.copy(alpha = a.glassTint.alpha * 0.8f),
                                a.glassTint.copy(alpha = a.glassTint.alpha * 0.30f),
                                Color.Transparent,
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width * 0.75f, size.height * 0.55f),
                        )
                    } else {
                        null
                    }
                    // The accent glow reads as light caught in the lower rim of
                    // the glass — anchored inside the bottom edge and fully
                    // faded before mid-height, so it never forms a rectangle.
                    val glowWash = if (glow) {
                        Brush.radialGradient(
                            listOf(
                                a.glow.copy(alpha = a.glow.alpha * 0.60f),
                                a.glow.copy(alpha = a.glow.alpha * 0.18f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.5f, size.height * 1.02f),
                            radius = (size.width * 0.62f).coerceAtLeast(size.height * 0.55f),
                        )
                    } else {
                        null
                    }
                    onDrawBehind {
                        drawRect(base)
                        tintWash?.let { drawRect(it) }
                        glowWash?.let { drawRect(it) }
                    }
                }
                .border(1.dp, actualBorder, shape)
                .drawGlassSheen(a.specular, topHighlight),
            content = content,
        )
        }
    }
}

/**
 * The sheen: a bright hairline hugging the top rim plus one short, very
 * low-alpha light wash and a soft top-left bloom. Every field fades smoothly
 * to transparent well inside the surface and none reaches the middle of the
 * card, so no horizontal seam can appear through the writing area; drawn
 * after content but at low alpha, so text stays untouched.
 */
private fun Modifier.drawGlassSheen(specular: Color, topHighlight: Boolean): Modifier = drawWithContent {
    drawContent()
    if (topHighlight) {
        val inset = size.width * 0.10f
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, specular, Color.Transparent),
                startX = inset,
                endX = size.width - inset,
            ),
            start = Offset(inset, 0.7.dp.toPx()),
            end = Offset(size.width - inset, 0.7.dp.toPx()),
            strokeWidth = 1.2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    // Vertical wash: brightest at the rim and fully gone before the first
    // third. The gentle stops keep the fade continuous instead of banding
    // into a visible horizontal boundary on wide-gamut panels.
    drawRect(
        brush = Brush.verticalGradient(
            0f to specular.copy(alpha = 0.055f),
            0.16f to specular.copy(alpha = 0.022f),
            0.34f to Color.Transparent,
            1f to Color.Transparent,
        ),
    )
    // Soft top-left bloom, sized relative to the surface and fully faded at
    // its edge. A radial field has no straight boundary to band against.
    drawRect(
        brush = Brush.radialGradient(
            0f to specular.copy(alpha = 0.045f),
            0.55f to specular.copy(alpha = 0.012f),
            1f to Color.Transparent,
            center = Offset(size.width * 0.18f, 0f),
            radius = size.width.coerceAtLeast(size.height) * 0.9f,
        ),
    )
}

// ── Controls ────────────────────────────────────────────────────────────────

/** A circular glass control (top bars, composer tools). 44dp visual / 48dp touch. */
@Composable
fun GlassIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
) {
    val a = MaterialTheme.aurora
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size + 6.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .shadow(12.dp, CircleShape, clip = false, ambientColor = a.glassShadow, spotColor = a.glassShadow)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(a.glassTop, a.glassBottom)))
                .border(1.dp, Brush.linearGradient(listOf(a.rimTop, a.rimBottom)), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = tint ?: MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.92f else 0.38f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** A vector-icon variant for the few places that use Material icons. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
) {
    val a = MaterialTheme.aurora
    Box(
        modifier
            .size(size + 6.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .shadow(12.dp, CircleShape, clip = false, ambientColor = a.glassShadow, spotColor = a.glassShadow)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(a.glassTop, a.glassBottom)))
                .border(1.dp, Brush.linearGradient(listOf(a.rimTop, a.rimBottom)), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.92f else 0.38f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * The single high-emphasis action shape: a saturated brand gradient with a
 * specular crown and a soft glow. Text/icon ink is chosen for AA contrast.
 */
@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIconRes: Int? = null,
    contentColor: Color = Color.White,
) {
    val a = MaterialTheme.aurora
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = GlassMotion.spring,
        label = "button-scale",
    )
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .heightIn(min = 52.dp)
            .shadow(
                elevation = if (enabled) 20.dp else 0.dp,
                shape = RoundedCornerShape(18.dp),
                clip = false,
                ambientColor = a.brandStart.copy(alpha = 0.55f),
                spotColor = a.brandStart.copy(alpha = 0.55f),
            )
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (enabled) {
                    Brush.linearGradient(listOf(a.brandStart, a.brandEnd))
                } else {
                    Brush.linearGradient(listOf(a.chipFill, a.chipFill))
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .drawWithContent {
                drawContent()
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                    ),
                    start = Offset(size.width * 0.06f, 0.8.dp.toPx()),
                    end = Offset(size.width * 0.94f, 0.8.dp.toPx()),
                    strokeWidth = 1.2.dp.toPx(),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                        endY = size.height * 0.55f,
                    ),
                )
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leadingIconRes != null) {
                Icon(
                    painter = painterResource(leadingIconRes),
                    contentDescription = null,
                    tint = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                color = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A compact glass pill used for the model/effort capsule and secondary chips.
 * Selected pills gain an accent wash and rim.
 */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val a = MaterialTheme.aurora
    val shape = CircleShape
    val base = modifier.heightIn(min = 36.dp)
    val clickable = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Box(
        base
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (selected) listOf(a.selectionFill, a.selectionFill.copy(alpha = a.selectionFill.alpha * 0.5f))
                    else listOf(a.chipFill, a.chipFill.copy(alpha = a.chipFill.alpha * 0.6f)),
                ),
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    if (selected) listOf(a.selectionRim, a.rimBottom) else listOf(a.chipRim, a.rimBottom),
                ),
                shape,
            )
            .then(clickable)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        content()
    }
}

/** A small dot that marks selection without relying on color alone. */
@Composable
fun SelectionDot(color: Color = MaterialTheme.colorScheme.primary, size: Dp = 8.dp) {
    val radius = with(LocalDensity.current) { size.toPx() * 0.75f }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), color), radius = radius)),
    )
}

// ── Brand mark ──────────────────────────────────────────────────────────────

/**
 * The assistant mark: a four-point spark with concave sides, lit by the brand
 * gradient with a soft halo and a thin orbit. Purely decorative; it never
 * carries meaning that isn't also in text.
 */
@Composable
fun AssistantMark(size: Dp = 40.dp, modifier: Modifier = Modifier, halo: Boolean = true) {
    val a = MaterialTheme.aurora
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val r = this.size.minDimension * 0.34f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        if (halo) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(a.brandMid.copy(alpha = 0.34f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = this.size.minDimension * 0.52f,
                ),
                radius = this.size.minDimension * 0.52f,
                center = Offset(cx, cy),
            )
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(a.brandStart.copy(alpha = 0.0f), a.brandStart.copy(alpha = 0.55f), a.brandEnd.copy(alpha = 0.0f)),
                ),
                radius = this.size.minDimension * 0.46f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.1.dp.toPx()),
            )
        }
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadraticBezierTo(cx + r * 0.12f, cy - r * 0.12f, cx + r, cy)
            quadraticBezierTo(cx + r * 0.12f, cy + r * 0.12f, cx, cy + r)
            quadraticBezierTo(cx - r * 0.12f, cy + r * 0.12f, cx - r, cy)
            quadraticBezierTo(cx - r * 0.12f, cy - r * 0.12f, cx, cy - r)
            close()
        }
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                listOf(Color.White, a.brandMid, a.brandEnd),
                start = Offset(cx - r, cy - r),
                end = Offset(cx + r, cy + r),
            ),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = min(r * 0.14f, 3.dp.toPx()),
            center = Offset(cx - r * 0.22f, cy - r * 0.22f),
        )
    }
}

/** A hairline separator that brightens toward the center. */
@Composable
fun GlassDivider(modifier: Modifier = Modifier, color: Color? = null) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, color ?: MaterialTheme.aurora.hairline, Color.Transparent),
                ),
            ),
    )
}
