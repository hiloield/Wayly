package kz.uralsk.citymap

import android.speech.tts.TextToSpeech
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kz.uralsk.citymap.data.uralskBounds
import ru.dgis.sdk.coordinates.GeoPoint

private val NavGreenTop = Color(0xFF0E9F57)
private val NavGreenDeep = Color(0xFF0A7D43)
private val NavGreenSub = Color(0xFF086335)
private val NavAccentCyan = Color(0xFF14B8A6)
private val NavExitRed = Color(0xFFDC2626)

@Composable
internal fun WaylyNavigatorOverlay(
    route: WalkingRoute,
    cityMap: UralskMap,
    offlineMapState: OfflineMapState,
    isOfflineCanvas: Boolean,
    liveLocation: LiveLocation?,
    fallbackStartPoint: GeoPoint,
    onReroute: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val routePoints = route.points
    val steps = route.steps

    var followCamera by remember(route) { mutableStateOf(true) }
    var voiceEnabled by remember { mutableStateOf(true) }
    var is3dTilt by remember { mutableStateOf(true) }
    var lastSpokenStepKey by remember(route) { mutableStateOf("") }
    var arrived by remember(route) { mutableStateOf(false) }
    var zoomTick by remember { mutableIntStateOf(0) }

    // Инициализация голосового помощника (TTS)
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val locale = Locale.forLanguageTag("ru-RU")
                val res = engine?.setLanguage(locale)
                if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsReady = true
                }
            }
        }
        engine
    }

    fun speak(text: String) {
        if (!voiceEnabled || !ttsReady || text.isBlank()) return
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "wayly_nav_${System.currentTimeMillis()}")
        } catch (_: Exception) {
            // Игнорируем сбои TTS на устройствах без голосового движка
        }
    }

    DisposableEffect(Unit) {
        cityMap.onUserCameraDrag = {
            followCamera = false
        }
        onDispose {
            cityMap.onUserCameraDrag = {}
            try {
                tts.stop()
                tts.shutdown()
            } catch (_: Exception) {
                // Ignore cleanup
            }
        }
    }

    val validLiveLocation = liveLocation?.takeIf { uralskBounds.contains(it.point) }

    val activePoint = validLiveLocation?.point ?: routePoints.firstOrNull() ?: fallbackStartPoint

    val projection = remember(activePoint, routePoints) {
        RouteEngine.projectOnRoute(activePoint, routePoints)
    }

    val effectiveBearing = when {
        validLiveLocation?.bearing != null && (validLiveLocation.speedMps ?: 0f) > 1.2f ->
            validLiveLocation.bearing.toDouble()
        else -> projection.bearingDegrees
    }

    val displayPoint = if (projection.distanceFromRouteMeters <= 35) projection.snappedPoint else activePoint
    val remainingMeters = projection.remainingMeters
    val totalMeters = max(route.distanceMeters, 1)
    val progressFraction = (1f - (remainingMeters.toFloat() / totalMeters.toFloat())).coerceIn(0f, 1f)
    val remainingMinutes = if (remainingMeters <= 25 && projection.distanceFromRouteMeters <= 45) {
        0
    } else {
        RouteEngine.estimateMinutes(remainingMeters, route.mode)
    }
    val offRoute = validLiveLocation != null && projection.distanceFromRouteMeters > 65

    // Определение текущего и следующего манёвра
    val activeStepIndex = remember(projection.segmentIndex, steps) {
        if (steps.isEmpty()) {
            -1
        } else {
            val nextIdx = steps.indexOfFirst { it.pointIndex > projection.segmentIndex }
            when {
                nextIdx == -1 -> steps.lastIndex
                nextIdx == 0 && steps.size > 1 && projection.segmentIndex == 0 -> 1
                else -> nextIdx
            }
        }
    }
    val currentStep = steps.getOrNull(activeStepIndex)
    val nextStep = steps.getOrNull(activeStepIndex + 1)
    val distanceToTurn = remember(projection, currentStep, routePoints) {
        if (currentStep == null) {
            remainingMeters
        } else {
            RouteEngine.distanceAlongRoute(projection, currentStep.pointIndex, routePoints)
        }
    }

    // Проверка прибытия (только по реальному GPS рядом с финишем)
    LaunchedEffect(remainingMeters, projection.distanceFromRouteMeters) {
        if (
            remainingMeters <= 25 &&
            projection.distanceFromRouteMeters <= 45 &&
            routePoints.size >= 2 &&
            validLiveLocation != null
        ) {
            arrived = true
        }
    }

    // Голосовое сопровождение при старте, приближении к повороту и прибытии
    val startPrompt = stringResource(R.string.nav_route_started)
    val arrivedPrompt = stringResource(R.string.nav_arrived_title)
    LaunchedEffect(route, ttsReady) {
        if (ttsReady && lastSpokenStepKey.isEmpty()) {
            lastSpokenStepKey = "start"
            val firstInstruction = currentStep?.instruction
            speak(if (!firstInstruction.isNullOrBlank()) "$startPrompt $firstInstruction" else startPrompt)
        }
    }
    LaunchedEffect(activeStepIndex, distanceToTurn, arrived, voiceEnabled) {
        if (arrived) {
            if (lastSpokenStepKey != "arrived") {
                lastSpokenStepKey = "arrived"
                speak(arrivedPrompt)
            }
            return@LaunchedEffect
        }
        val step = currentStep ?: return@LaunchedEffect
        val bucket = when {
            distanceToTurn <= 35 -> "now"
            distanceToTurn <= 120 -> "soon"
            else -> "far"
        }
        val key = "${activeStepIndex}_$bucket"
        if (key != lastSpokenStepKey && (bucket == "now" || bucket == "soon")) {
            lastSpokenStepKey = key
            val distText = if (bucket == "soon") "Через ${RouteEngine.formatDistance(context, distanceToTurn)} " else ""
            speak("$distText${step.instruction}")
        }
    }

    // Обновление 3D-стрелки и камеры следования на карте 2GIS / офлайн-карте
    LaunchedEffect(displayPoint, effectiveBearing, followCamera, is3dTilt, zoomTick, isOfflineCanvas) {
        cityMap.setNavigationMarker(displayPoint, effectiveBearing)
        if (followCamera) {
            if (isOfflineCanvas) {
                offlineMapState.focusPoint(displayPoint, 16.0f)
            } else {
                val targetZoom = if (route.mode == RouteTransportMode.CAR) 17.2f else 17.8f
                val targetTilt = if (is3dTilt) 48f else 0f
                cityMap.setNavigationCamera(
                    point = displayPoint,
                    bearingDeg = effectiveBearing,
                    zoom = targetZoom,
                    tiltDeg = targetTilt,
                    animateMs = 550L,
                )
            }
        }
    }

    val etaLabel = remember(remainingMinutes) {
        val etaMillis = System.currentTimeMillis() + remainingMinutes * 60_000L
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(etaMillis))
    }
    val speedKmh = validLiveLocation?.speedMps?.let { (it * 3.6f).roundToInt().coerceAtLeast(0) } ?: 0

    Box(modifier.fillMaxSize()) {
        // 1. ВЕРХНЯЯ ПАНЕЛЬ МАНЁВРОВ (как в 2GIS Навигаторе)
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 8.dp,
                color = NavGreenTop,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.horizontalGradient(listOf(NavGreenTop, NavGreenDeep)))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            ManeuverArrowIcon(
                                kind = if (arrived) ManeuverKind.ARRIVE else (currentStep?.kind ?: ManeuverKind.STRAIGHT),
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (arrived) {
                                    stringResource(R.string.nav_arrived_title)
                                } else {
                                    RouteEngine.formatDistance(context, distanceToTurn)
                                },
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                            )
                            Text(
                                text = if (arrived) {
                                    route.title
                                } else {
                                    currentStep?.instruction ?: route.title
                                },
                                color = Color.White.copy(alpha = 0.94f),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Полоска "Затем: ..." для следующего манёвра
                    if (!arrived && nextStep != null) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(NavGreenSub)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.nav_then),
                                color = Color.White.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            ManeuverArrowIcon(
                                kind = nextStep.kind,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                nextStep.instruction,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Баннер отклонения от маршрута с кнопкой "Перестроить"
            AnimatedVisibility(visible = offRoute && !arrived, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFD97706),
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            stringResource(R.string.nav_off_route),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = onReroute,
                            shape = CircleShape,
                            color = Color.White,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = Color(0xFFB45309),
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    stringResource(R.string.nav_reroute),
                                    color = Color(0xFFB45309),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. ЛЕВАЯ ПАНЕЛЬ: зум + / - (как на основном экране)
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NavCircleButton(label = "+") {
                if (isOfflineCanvas) offlineMapState.zoomBy(0.8f) else cityMap.zoomBy(1f)
            }
            NavCircleButton(label = "−") {
                if (isOfflineCanvas) offlineMapState.zoomBy(-0.8f) else cityMap.zoomBy(-1f)
            }
        }

        // 3. ПРАВАЯ ПАНЕЛЬ: Компас, Звук, 2D/3D наклон, Демо-движение, Центрировать
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            // Живой компас навигатора (показывает север в реальном времени)
            if (!isOfflineCanvas) {
                Surface(
                    onClick = {
                        if (followCamera) {
                            followCamera = false
                            cityMap.resetOrientation()
                        } else {
                            followCamera = true
                            zoomTick++
                        }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                ) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        CompassNeedleIcon(
                            bearingDegrees = cityMap.bearingDegrees,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }

            // Кнопка озвучки (TTS)
            Surface(
                onClick = { voiceEnabled = !voiceEnabled },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 4.dp,
            ) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (voiceEnabled) "🔊" else "🔇",
                        fontSize = 18.sp,
                    )
                }
            }

            // Переключатель 3D / 2D камеры
            if (!isOfflineCanvas) {
                Surface(
                    onClick = {
                        is3dTilt = !is3dTilt
                        followCamera = true
                        zoomTick++
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                ) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (is3dTilt) "3D" else "2D",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Кнопка "Вернуться к маршруту" (когда пользователь сдвинул карту пальцем)
            AnimatedVisibility(visible = !followCamera, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    onClick = {
                        followCamera = true
                        zoomTick++
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_my_location),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            stringResource(R.string.nav_recenter),
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // 4. НИЖНЯЯ ПАНЕЛЬ ТЕЛЕМЕТРИИ (время, расстояние, ETA, скорость, Завершить)
        Surface(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 10.dp,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinearProgressIndicator(
                    progress = { if (arrived) 1f else progressFraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = NavGreenTop,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Бейдж скорости (как в 2GIS)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                speedKmh.toString(),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(R.string.nav_speed_unit),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // Время, расстояние, прибытие
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (arrived) {
                            Text(
                                stringResource(R.string.nav_arrived_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = NavGreenTop,
                            )
                            Text(
                                route.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    stringResource(R.string.duration_min, max(1, remainingMinutes)),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = NavGreenTop,
                                )
                                Text(
                                    "· ${RouteEngine.formatDistance(context, remainingMeters)}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Text(
                                "${stringResource(R.string.nav_eta_prefix, etaLabel)} · ${
                                    stringResource(
                                        when (route.mode) {
                                            RouteTransportMode.CAR -> R.string.nav_mode_car
                                            RouteTransportMode.BUS -> R.string.nav_mode_bus
                                            RouteTransportMode.WALK -> R.string.nav_mode_walk
                                        },
                                    )
                                }",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Кнопка "Завершить" / "Готово"
                    Button(
                        onClick = onExit,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (arrived) NavGreenTop else NavExitRed,
                            contentColor = Color.White,
                        ),
                    ) {
                        if (!arrived) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            stringResource(if (arrived) R.string.nav_done else R.string.nav_stop),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavCircleButton(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * Чёткая векторная стрелка манёвра в стиле 2GIS Навигатора.
 */
@Composable
internal fun ManeuverArrowIcon(
    kind: ManeuverKind,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val strokePx = w * 0.13f
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            ManeuverKind.ARRIVE -> {
                // Флаг/метка финиша
                drawCircle(tint, radius = w * 0.28f, center = Offset(w * 0.5f, h * 0.42f), style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.5f, h * 0.42f))
                drawLine(tint, Offset(w * 0.5f, h * 0.70f), Offset(w * 0.5f, h * 0.88f), strokeWidth = strokePx, cap = StrokeCap.Round)
            }
            ManeuverKind.DEPART, ManeuverKind.STRAIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.86f)
                    lineTo(w * 0.5f, h * 0.18f)
                    moveTo(w * 0.28f, h * 0.40f)
                    lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.72f, h * 0.40f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.86f)
                    lineTo(w * 0.30f, h * 0.46f)
                    quadraticTo(w * 0.30f, h * 0.32f, w * 0.44f, h * 0.32f)
                    lineTo(w * 0.80f, h * 0.32f)
                    moveTo(w * 0.62f, h * 0.15f)
                    lineTo(w * 0.82f, h * 0.32f)
                    lineTo(w * 0.62f, h * 0.49f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.70f, h * 0.86f)
                    lineTo(w * 0.70f, h * 0.46f)
                    quadraticTo(w * 0.70f, h * 0.32f, w * 0.56f, h * 0.32f)
                    lineTo(w * 0.20f, h * 0.32f)
                    moveTo(w * 0.38f, h * 0.15f)
                    lineTo(w * 0.18f, h * 0.32f)
                    lineTo(w * 0.38f, h * 0.49f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.SLIGHT_RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.36f, h * 0.86f)
                    lineTo(w * 0.36f, h * 0.54f)
                    lineTo(w * 0.72f, h * 0.18f)
                    moveTo(w * 0.48f, h * 0.18f)
                    lineTo(w * 0.74f, h * 0.16f)
                    lineTo(w * 0.72f, h * 0.42f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.SLIGHT_LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.64f, h * 0.86f)
                    lineTo(w * 0.64f, h * 0.54f)
                    lineTo(w * 0.28f, h * 0.18f)
                    moveTo(w * 0.52f, h * 0.18f)
                    lineTo(w * 0.26f, h * 0.16f)
                    lineTo(w * 0.28f, h * 0.42f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.SHARP_RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.30f, h * 0.84f)
                    lineTo(w * 0.30f, h * 0.26f)
                    lineTo(w * 0.76f, h * 0.62f)
                    moveTo(w * 0.76f, h * 0.38f)
                    lineTo(w * 0.78f, h * 0.64f)
                    lineTo(w * 0.52f, h * 0.66f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.SHARP_LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.70f, h * 0.84f)
                    lineTo(w * 0.70f, h * 0.26f)
                    lineTo(w * 0.24f, h * 0.62f)
                    moveTo(w * 0.24f, h * 0.38f)
                    lineTo(w * 0.22f, h * 0.64f)
                    lineTo(w * 0.48f, h * 0.66f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.UTURN -> {
                val p = Path().apply {
                    moveTo(w * 0.68f, h * 0.84f)
                    lineTo(w * 0.68f, h * 0.36f)
                    cubicTo(w * 0.68f, h * 0.14f, w * 0.32f, h * 0.14f, w * 0.32f, h * 0.36f)
                    lineTo(w * 0.32f, h * 0.72f)
                    moveTo(w * 0.16f, h * 0.56f)
                    lineTo(w * 0.32f, h * 0.74f)
                    lineTo(w * 0.48f, h * 0.56f)
                }
                drawPath(p, tint, style = stroke)
            }
            ManeuverKind.ROUNDABOUT -> {
                drawArc(
                    color = tint,
                    startAngle = 110f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(w * 0.24f, h * 0.24f),
                    size = Size(w * 0.52f, h * 0.52f),
                    style = stroke,
                )
                val p = Path().apply {
                    moveTo(w * 0.5f, h * 0.24f)
                    lineTo(w * 0.5f, h * 0.10f)
                    moveTo(w * 0.36f, h * 0.20f)
                    lineTo(w * 0.5f, h * 0.08f)
                    lineTo(w * 0.64f, h * 0.20f)
                }
                drawPath(p, tint, style = stroke)
            }
        }
    }
}
