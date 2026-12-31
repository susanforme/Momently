package app.momently

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.momently.resources.Res
import app.momently.resources.sakura_tree
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val Sway = CubicBezierEasing(.42f, 0f, .58f, 1f)

// Remove the watercolor paper before screening the blossoms onto a dark background.
private val NightInk = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .35f, -1.15f, 0f, 0f, 204f,
    0f, -.55f, 0f, 0f, 140.25f,
    0f, -.7f, 0f, 0f, 178.5f,
    0f, 0f, 0f, 1f, 0f,
)))

@Composable
internal fun SakuraBackdrop(modifier: Modifier) {
    val still = LocalReducedMotion.current
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    BoxWithConstraints(modifier.clipToBounds()) {
        val mobile = maxWidth < 768.dp
        val width = if (mobile) minOf(280.dp, maxWidth) else minOf(620.dp, maxWidth * .56f)
        val petals = remember(maxWidth, maxHeight) { Petals(mobile, maxWidth.value, maxHeight.value) }
        if (!still) LaunchedEffect(petals) {
            var previous = withInfiniteAnimationFrameNanos { it }
            while (true) {
                val now = withInfiniteAnimationFrameNanos { it }
                val seconds = (now - previous).coerceIn(0L, 100_000_000L) / 1_000_000_000f
                previous = now
                petals.advance(seconds * 60f)
            }
        }
        Image(
            painterResource(Res.drawable.sakura_tree), contentDescription = null,
            contentScale = ContentScale.FillBounds,
            colorFilter = if (dark) NightInk else null,
            modifier = Modifier.align(Alignment.BottomEnd)
                .absoluteOffset(if (mobile) 0.dp else (-16).dp, if (mobile) (-96).dp else 8.dp)
                .requiredSize(width, width * (1278f / 1230f))
                .graphicsLayer {
                    scaleX = -1f
                    transformOrigin = TransformOrigin(.5f, 1f)
                    rotationZ = petals.swayAngle
                    alpha = if (dark) .45f else if (mobile) .65f else .75f
                    blendMode = if (dark) BlendMode.Screen else BlendMode.Multiply
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithCache {
                    val origin = Offset(size.width * .65f, size.height * .6f)
                    val ratio = origin.y / origin.x
                    val fade = Brush.radialGradient(
                        (if (mobile) .60f else .62f) to Color.Black, .98f to Color.Transparent,
                        center = origin, radius = origin.x * 1.414214f,
                    )
                    onDrawWithContent {
                        drawContent()
                        scale(1f, ratio, origin) {
                            drawRect(fade, topLeft = Offset(0f, origin.y - origin.x),
                                size = Size(size.width, origin.x * 2), blendMode = BlendMode.DstIn)
                        }
                    }
                },
        )
        Canvas(Modifier.matchParentSize().graphicsLayer()) {
            scale(density, density, Offset.Zero) { petals.draw(this) }
        }
    }
}

private val PetalColors = listOf(Color(0xFFFDBFC8), Color(0xFFF7DCDF), Color(0xFFE87A90))
private val Blossom = Path().apply {
    moveTo(0f, .55f)
    cubicTo(-.75f, .25f, -.7f, -.55f, -.16f, -.65f)
    lineTo(0f, -.38f)
    lineTo(.16f, -.65f)
    cubicTo(.7f, -.55f, .75f, .25f, 0f, .55f)
    close()
}

private class Petals(val mobile: Boolean, val width: Float, val height: Float) {
    private val count = if (mobile) 12 else 24
    // Only the tree layer and petal draw pass observe this state.
    private var tick by mutableFloatStateOf(0f)
    val swayAngle: Float get() {
        val phase = (tick / (9f * 60f)) % 1f
        return -1.1f * Sway.transform(1f - abs(2f * phase - 1f))
    }

    private inner class Petal(i: Int) {
        var x = (i * 173 + 67) % 100 / 100f * width
        var y = (i * 97 + 31) % 100 / 100f * height
        val size = if (mobile) 7.5f + i % 4 * 1.4f else 8.5f + i % 5 * 1.6f
        val fall = if (mobile) .45f + i % 4 * .16f else .48f + i % 4 * .18f
        val drift = if (mobile) .24f + i % 3 * .14f else .28f + i % 3 * .16f
        val sway = if (mobile) .36f + i % 4 * .1f else .42f + i % 4 * .12f
        val frequency = .014f + (i + 1f) / count * .008f
        val offset = i * .9f
        val angle = (i * 37 % 360).toFloat()
        val spin = (if (i % 2 == 0) 1 else -1) * (.009f + i % 3 * .004f) * 180f / PI.toFloat()
        val flip = i * .7f
        val speed = .018f + i % 3 * .006f
        val tint = PetalColors[i % PetalColors.size].copy(alpha = .42f + i % 4 * .07f)
    }
    private val items = Array(count) { Petal(it) }

    fun advance(frames: Float) {
        val time = tick + frames
        for (p in items) {
            p.y += p.fall * frames
            p.x += (sin(time * p.frequency + p.offset) * p.sway - p.drift) * frames
            if (p.y > height + 24 || p.x < -24) {
                if (Random.nextFloat() > .35f) {
                    p.x = width - if (mobile) 20 + Random.nextFloat() * 200 else 40 + Random.nextFloat() * 440
                    p.y = height - if (mobile) 180 + Random.nextFloat() * 180 else 220 + Random.nextFloat() * 280
                } else {
                    p.x = Random.nextFloat() * (width + if (mobile) 40 else 60)
                    p.y = -20f
                }
            }
        }
        tick = time
    }

    fun draw(scope: DrawScope) = with(scope) {
        val time = tick
        for (p in items) {
            withTransform({
                translate(p.x, p.y)
                rotate(p.angle + time * p.spin, Offset.Zero)
                scale(p.size, p.size * (.55f + .45f * cos(p.flip + time * p.speed)), Offset.Zero)
            }) { drawPath(Blossom, p.tint) }
        }
    }
}
