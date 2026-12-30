package dev.lelonio.square.ui.jam

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.fill.Play
import com.adamglin.phosphoricons.regular.Plus
import dev.lelonio.square.data.CatalogPlaylist
import dev.lelonio.square.playback.jam.JamTrack
import dev.lelonio.square.ui.components.Artwork
import dev.lelonio.square.ui.glass.LiquidButton
import dev.lelonio.square.ui.glass.backdrop.Backdrop
import dev.lelonio.square.ui.glass.shapes.ContinuousCapsule
import dev.lelonio.square.ui.player.GlassFilm
import dev.lelonio.square.ui.player.GlassSurface
import dev.lelonio.square.ui.theme.Accent
import dev.lelonio.square.ui.theme.Ink
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class TiltDirection { Left, Right }

data class DepthCarouselItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val badge: String = "",
    val track: JamTrack? = null,
    val playlist: CatalogPlaylist? = null,
)

/**
 * 3D perspective depth stack carousel styled in Square's Liquid Glass for
 * browsing everyone's suggested songs and playlists inside a Jam.
 *
 * Mirrors the DepthCarousel model:
 * `depth=220, spread=90, tilt=22, tiltDirection=Right, perspective=1400,
 *  visibleCards=4, falloff=0.2, blur=6, autoplay=true, loop=true`.
 */
@Composable
fun DepthCarousel(
    items: List<DepthCarouselItem>,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    depth: Float = 220f,
    spread: Float = 90f,
    tilt: Float = 22f,
    tiltDirection: TiltDirection = TiltDirection.Right,
    perspective: Float = 1400f,
    visibleCards: Int = 4,
    falloff: Float = 0.2f,
    blur: Float = 6f,
    autoplay: Boolean = true,
    loop: Boolean = true,
    cardWidth: Dp = 224.dp,
    cardHeight: Dp = 276.dp,
    onPrimaryAction: (DepthCarouselItem) -> Unit,
    onQueueAction: ((DepthCarouselItem) -> Unit)? = null,
) {
    if (items.isEmpty()) return

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val position = remember(items.size) { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }

    fun clampOrWrapIndex(raw: Float): Float =
        if (loop) raw else raw.coerceIn(0f, (items.size - 1).coerceAtLeast(0).toFloat())

    fun settleTo(target: Float) {
        scope.launch {
            position.animateTo(
                clampOrWrapIndex(target),
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    LaunchedEffect(items.size, autoplay, loop, dragging) {
        if (!autoplay || items.size <= 1 || dragging) return@LaunchedEffect
        while (isActive) {
            delay(3_400L)
            if (dragging) continue
            val next = if (loop) {
                (position.value.roundToInt() + 1).toFloat()
            } else {
                val cur = position.value.roundToInt()
                if (cur >= items.lastIndex) 0f else (cur + 1).toFloat()
            }
            position.animateTo(
                next,
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessLow,
                ),
            )
        }
    }

    val count = items.size
    val maxSlots = visibleCards.coerceIn(1, count)
    val tiltSign = if (tiltDirection == TiltDirection.Right) 1f else -1f
    val cameraDist = (perspective / 110f).coerceIn(8f, 32f) * density
    val spreadScale = (spread / 90f) * 56f
    val depthScaleFactor = (depth / 220f)

    // Render back-to-front so layering and depth blur stay natural.
    val activeFloat = position.value
    val baseIndex = activeFloat.roundToInt()
    val slots = remember(maxSlots, count) {
        if (count == 1) listOf(0) else ((maxSlots - 1) downTo 0).toList()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight + 28.dp)
            .pointerInput(count, loop) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = {
                        dragging = false
                        settleTo(position.value.roundToInt().toFloat())
                    },
                    onDragCancel = {
                        dragging = false
                        settleTo(position.value.roundToInt().toFloat())
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        if (count <= 1) return@detectHorizontalDragGestures
                        val delta = -dragAmount / (spreadScale * density * 2.1f)
                        scope.launch {
                            position.snapTo(clampOrWrapIndex(position.value + delta))
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        slots.forEach { slot ->
            val rawIndex = baseIndex + slot
            if (!loop && (rawIndex < 0 || rawIndex >= count)) return@forEach
            val itemIndex = ((rawIndex % count) + count) % count
            val item = items[itemIndex]
            val step = (rawIndex - activeFloat)
            val absStep = abs(step)

            val scale = (1f - absStep * (falloff * 0.55f) * depthScaleFactor).coerceIn(0.55f, 1f)
            val cardAlpha = (1f - absStep * falloff).coerceIn(0.18f, 1f)
            val translateX = step * spreadScale * density * 0.92f * tiltSign
            val rotation = if (absStep < 0.02f) 0f else (-tiltSign * tilt * (absStep.coerceAtMost(1.3f) * 0.65f))
            val blurDp = if (absStep > 0.15f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (absStep * blur * 0.45f).coerceIn(0f, 14f).dp
            } else {
                0.dp
            }
            val isFront = slot == 0 && absStep < 0.35f

            Box(
                modifier = Modifier
                    .zIndex((maxSlots - absStep).coerceAtLeast(0f))
                    .graphicsLayer {
                        cameraDistance = cameraDist
                        translationX = translateX
                        scaleX = scale
                        scaleY = scale
                        rotationY = rotation
                        alpha = cardAlpha
                    }
                    .then(if (blurDp > 0.dp) Modifier.blur(blurDp) else Modifier)
                    .size(width = cardWidth, height = cardHeight),
            ) {
                val shape = RoundedCornerShape(26.dp)
                GlassSurface(
                    backdrop = backdrop,
                    shape = shape,
                    surfaceColor = GlassFilm,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = if (isFront) 0.30f else 0.14f),
                            shape = shape,
                        )
                        .clickable {
                            if (isFront) {
                                onPrimaryAction(item)
                            } else {
                                settleTo(rawIndex.toFloat())
                            }
                        },
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Artwork(
                            url = item.artworkUrl,
                            title = item.title,
                            modifier = Modifier.fillMaxSize(),
                            corner = 26.dp,
                            decodeSize = 320.dp,
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Black.copy(alpha = 0.08f),
                                        0.48f to Color.Black.copy(alpha = 0.25f),
                                        1f to Color.Black.copy(alpha = 0.84f),
                                    ),
                                ),
                        )

                        if (item.badge.isNotBlank()) {
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp)
                                    .clip(ContinuousCapsule())
                                    .background(Color.Black.copy(alpha = 0.42f))
                                    .border(
                                        width = 0.75.dp,
                                        color = Color.White.copy(alpha = 0.26f),
                                        shape = ContinuousCapsule(),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = item.badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Column(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (isFront) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    LiquidButton(
                                        onClick = { onPrimaryAction(item) },
                                        backdrop = backdrop,
                                        tint = Accent,
                                        contentHeight = 36.dp,
                                        contentPadding = 12.dp,
                                        flat = true,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            PhosphorIcons.Fill.Play,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            if (item.track != null) "Play" else "Open",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                        )
                                    }
                                    if (item.track != null && onQueueAction != null) {
                                        LiquidButton(
                                            onClick = { onQueueAction(item) },
                                            backdrop = backdrop,
                                            surfaceColor = Color.White.copy(alpha = 0.16f),
                                            contentHeight = 36.dp,
                                            contentPadding = 12.dp,
                                            flat = true,
                                        ) {
                                            Icon(
                                                PhosphorIcons.Regular.Plus,
                                                contentDescription = null,
                                                tint = Ink,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                "Jam",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
