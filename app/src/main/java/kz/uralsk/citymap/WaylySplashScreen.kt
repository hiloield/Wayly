package kz.uralsk.citymap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WaylyNavy = Color(0xFF0F172A)
private val WaylyNavyDeep = Color(0xFF090F1E)
private val WaylyTeal = Color(0xFF5EEAD4)
private val WaylyCoral = Color(0xFFFB7C5C)

/**
 * Красивый анимированный экран запуска Wayly:
 * плавно прорисовывает фирменный маршрут из avatar_routes.svg, зажигает точки маршрута
 * с пульсацией финишной коралловой точки, проявляет название Wayly и растворяется в карту.
 */
@Composable
internal fun WaylySplashOverlay(onFinished: () -> Unit) {
    val lineProgress = remember { Animatable(0f) }
    val pulseProgress = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val titleOffsetY = remember { Animatable(18f) }
    val cardScale = remember { Animatable(0.88f) }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        launch {
            cardScale.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        }
        launch {
            lineProgress.animateTo(1f, tween(760, easing = FastOutSlowInEasing))
        }
        launch {
            delay(260)
            titleAlpha.animateTo(1f, tween(450, easing = FastOutSlowInEasing))
        }
        launch {
            delay(260)
            titleOffsetY.animateTo(0f, tween(450, easing = FastOutSlowInEasing))
        }
        launch {
            delay(560)
            pulseProgress.animateTo(1f, tween(520, easing = LinearEasing))
        }
        delay(1320)
        overlayAlpha.animateTo(0f, tween(340, easing = FastOutSlowInEasing))
        onFinished()
    }

    Box(
        Modifier
            .fillMaxSize()
            .alpha(overlayAlpha.value)
            .background(
                Brush.verticalGradient(
                    listOf(WaylyNavy, WaylyNavyDeep),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Мягкое декоративное свечение за логотипом
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(WaylyTeal.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.42f, size.height * 0.44f),
                    radius = size.minDimension * 0.48f,
                ),
                center = Offset(size.width * 0.42f, size.height * 0.44f),
                radius = size.minDimension * 0.48f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(WaylyCoral.copy(alpha = 0.11f), Color.Transparent),
                    center = Offset(size.width * 0.62f, size.height * 0.39f),
                    radius = size.minDimension * 0.36f,
                ),
                center = Offset(size.width * 0.62f, size.height * 0.39f),
                radius = size.minDimension * 0.36f,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                modifier = Modifier
                    .size(132.dp)
                    .scale(cardScale.value),
                shape = RoundedCornerShape(32.dp),
                color = WaylyNavy,
                shadowElevation = 18.dp,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val sx = size.width / 150f
                    val sy = size.height / 150f
                    fun pt(x: Float, y: Float) = Offset(x * sx, y * sy)

                    val p0 = pt(35f, 105f)
                    val p1 = pt(61f, 69f)
                    val p2 = pt(91f, 87f)
                    val p3 = pt(115f, 45f)

                    val fullPath = Path().apply {
                        moveTo(p0.x, p0.y)
                        lineTo(p1.x, p1.y)
                        lineTo(p2.x, p2.y)
                        lineTo(p3.x, p3.y)
                    }
                    val measure = PathMeasure().apply { setPath(fullPath, false) }
                    val animatedPath = Path()
                    measure.getSegment(0f, measure.length * lineProgress.value, animatedPath, true)

                    // Тонкая рамка карточки
                    drawRoundRect(
                        color = WaylyTeal.copy(alpha = 0.16f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(32.dp.toPx()),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )

                    // Анимированный путь маршрута Wayly
                    drawPath(
                        path = animatedPath,
                        color = WaylyTeal,
                        style = Stroke(
                            width = 5f * sx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )

                    // Стартовая белая точка
                    val s0 = (lineProgress.value / 0.18f).coerceIn(0f, 1f)
                    if (s0 > 0f) {
                        drawCircle(Color.White, radius = 9f * sx * s0, center = p0)
                    }

                    // Промежуточная точка 1
                    val s1 = ((lineProgress.value - 0.28f) / 0.22f).coerceIn(0f, 1f)
                    if (s1 > 0f) {
                        drawCircle(WaylyTeal, radius = 7f * sx * s1, center = p1)
                    }

                    // Промежуточная точка 2
                    val s2 = ((lineProgress.value - 0.56f) / 0.22f).coerceIn(0f, 1f)
                    if (s2 > 0f) {
                        drawCircle(WaylyTeal, radius = 7f * sx * s2, center = p2)
                    }

                    // Финишная коралловая точка + пульсирующее кольцо
                    val s3 = ((lineProgress.value - 0.78f) / 0.22f).coerceIn(0f, 1f)
                    if (s3 > 0f) {
                        val ringRadius = (16f + pulseProgress.value * 9f) * sx
                        val ringAlpha = (0.55f * (1f - pulseProgress.value * 0.45f)).coerceIn(0.15f, 0.55f)
                        drawCircle(
                            color = WaylyCoral.copy(alpha = ringAlpha * s3),
                            radius = ringRadius,
                            center = p3,
                            style = Stroke(width = 2.2f * sx),
                        )
                        drawCircle(WaylyCoral, radius = 10f * sx * s3, center = p3)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Text(
                text = stringResource(R.string.app_name),
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp,
                modifier = Modifier
                    .alpha(titleAlpha.value)
                    .offset(y = titleOffsetY.value.dp),
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.wayly_tagline),
                color = WaylyTeal.copy(alpha = 0.86f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.4.sp,
                modifier = Modifier
                    .alpha(titleAlpha.value)
                    .offset(y = titleOffsetY.value.dp),
            )
        }
    }
}
