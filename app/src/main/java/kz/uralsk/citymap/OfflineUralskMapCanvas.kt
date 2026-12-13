package kz.uralsk.citymap

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.uralskBounds
import ru.dgis.sdk.coordinates.GeoPoint

@Stable
internal class OfflineMapState(
    initialLat: Double = 51.2110,
    initialLon: Double = 51.3712,
    initialZoom: Float = 13.7f,
) {
    var centerLat by mutableDoubleStateOf(initialLat)
    var centerLon by mutableDoubleStateOf(initialLon)
    var zoom by mutableFloatStateOf(initialZoom)

    fun zoomBy(delta: Float) {
        zoom = (zoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun focus(place: Place) {
        centerLat = place.latitude.coerceIn(MIN_LAT, MAX_LAT)
        centerLon = place.longitude.coerceIn(MIN_LON, MAX_LON)
        zoom = maxOf(zoom, 15.2f).coerceAtMost(MAX_ZOOM)
    }

    fun focusPoint(point: GeoPoint, targetZoom: Float = 15.0f) {
        centerLat = point.latitude.value.coerceIn(MIN_LAT, MAX_LAT)
        centerLon = point.longitude.value.coerceIn(MIN_LON, MAX_LON)
        zoom = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun focusPoints(points: List<GeoPoint>) {
        if (points.isEmpty()) return
        val minLat = points.minOf { it.latitude.value }
        val maxLat = points.maxOf { it.latitude.value }
        val minLon = points.minOf { it.longitude.value }
        val maxLon = points.maxOf { it.longitude.value }
        centerLat = ((minLat + maxLat) / 2.0).coerceIn(MIN_LAT, MAX_LAT)
        centerLon = ((minLon + maxLon) / 2.0).coerceIn(MIN_LON, MAX_LON)
        val span = maxOf(maxLat - minLat, (maxLon - minLon) * 0.65)
        zoom = when {
            span > 0.055 -> 12.2f
            span > 0.032 -> 13.0f
            span > 0.018 -> 13.8f
            span > 0.010 -> 14.5f
            else -> 15.2f
        }
    }

    fun moveToCity() {
        centerLat = 51.2125
        centerLon = 51.3712
        zoom = 13.1f
    }

    companion object {
        const val MIN_ZOOM = 10.2f
        const val MAX_ZOOM = 17.5f
        internal const val MIN_LAT = 51.05
        internal const val MAX_LAT = 51.33
        internal const val MIN_LON = 51.17
        internal const val MAX_LON = 51.58
    }
}

private val uralRiverCoords = listOf(
    51.2580 to 51.4250,
    51.2440 to 51.4165,
    51.2320 to 51.4040,
    51.2210 to 51.3945,
    51.2130 to 51.3885,
    51.2065 to 51.3854,
    51.2015 to 51.3824,
    51.1950 to 51.3812,
    51.1880 to 51.3745,
    51.1810 to 51.3620,
)

private val chaganRiverCoords = listOf(
    51.2420 to 51.3260,
    51.2290 to 51.3340,
    51.2185 to 51.3395,
    51.2110 to 51.3408,
    51.2054 to 51.3488,
    51.2010 to 51.3568,
    51.1970 to 51.3670,
    51.1948 to 51.3792,
)

private val kirovParkPolygon = listOf(
    51.2186 to 51.3526,
    51.2155 to 51.3540,
    51.2102 to 51.3512,
    51.2072 to 51.3452,
    51.2098 to 51.3414,
    51.2152 to 51.3422,
    51.2186 to 51.3478,
)

private val abaySquarePolygon = listOf(
    51.2143 to 51.3696,
    51.2143 to 51.3724,
    51.2127 to 51.3724,
    51.2127 to 51.3696,
)

private data class MapLabel(
    val lat: Double,
    val lon: Double,
    val text: String,
    val minZoom: Float = 12.4f,
    val isWater: Boolean = false,
)

private val mapLabels = listOf(
    MapLabel(51.2148, 51.3910, "р. Урал (Жайык)", minZoom = 10.5f, isWater = true),
    MapLabel(51.2165, 51.3375, "р. Чаган", minZoom = 11.2f, isWater = true),
    MapLabel(51.2134, 51.3472, "Парк им. Кирова", minZoom = 11.8f),
    MapLabel(51.2138, 51.3712, "пл. Абая", minZoom = 12.6f),
    MapLabel(51.2215, 51.3724, "пр. Н. Назарбаева", minZoom = 12.5f),
    MapLabel(51.2318, 51.3955, "пр. Абулхаир хана", minZoom = 12.5f),
    MapLabel(51.2374, 51.3755, "ЖД вокзал", minZoom = 12.0f),
    MapLabel(51.1982, 51.3749, "Старый Уральск", minZoom = 12.8f),
    MapLabel(51.2012, 51.3812, "Набережная Урала", minZoom = 13.2f),
    MapLabel(51.2144, 51.3612, "ул. Ескалиева", minZoom = 14.0f),
    MapLabel(51.2248, 51.3695, "ул. Курмангазы", minZoom = 14.0f),
    MapLabel(51.2192, 51.3690, "ул. М. Маметовой", minZoom = 14.2f),
    MapLabel(51.2055, 51.3718, "Драмтеатр", minZoom = 14.2f),
    // Пригородные посёлки и сёла агломерации Уральска
    MapLabel(51.1755, 51.3205, "Зачаганск", minZoom = 10.2f),
    MapLabel(51.1985, 51.2425, "Деркул", minZoom = 10.2f),
    MapLabel(51.1580, 51.2700, "Меловые горки", minZoom = 10.8f),
    MapLabel(51.0735, 51.2775, "Круглоозёрное", minZoom = 10.2f),
    MapLabel(51.0955, 51.3105, "Серебряково", minZoom = 10.6f),
    MapLabel(51.2490, 51.3250, "Мичуринское", minZoom = 10.6f),
    MapLabel(51.2855, 51.4555, "Желаево", minZoom = 10.4f),
    MapLabel(51.2980, 51.3800, "Новенькое", minZoom = 10.6f),
    MapLabel(51.1955, 51.5450, "Подстёпное", minZoom = 10.2f),
)

private val suburbHighways: List<List<Pair<Double, Double>>> = listOf(
    // Уральск -> Зачаганск -> Деркул
    listOf(51.2060 to 51.3510, 51.1945 to 51.3350, 51.1755 to 51.3205, 51.1860 to 51.2800, 51.1985 to 51.2425),
    // Зачаганск -> Меловые горки -> Круглоозёрное / Серебряково
    listOf(51.1755 to 51.3205, 51.1580 to 51.2700, 51.1200 to 51.2780, 51.0735 to 51.2775),
    listOf(51.1755 to 51.3205, 51.1320 to 51.3150, 51.0955 to 51.3105),
    // Уральск -> Мичуринское -> Новенькое
    listOf(51.2290 to 51.3520, 51.2490 to 51.3250, 51.2780 to 51.3550, 51.2980 to 51.3800),
    // Уральск -> Желаево
    listOf(51.2380 to 51.3960, 51.2620 to 51.4250, 51.2855 to 51.4555),
    // Уральск -> Подстёпное
    listOf(51.2240 to 51.4020, 51.2140 to 51.4580, 51.2040 to 51.5050, 51.1955 to 51.5450),
)

/**
 * Интерактивная офлайн векторная карта Уральска на Jetpack Compose Canvas.
 * Отрисовывает реки Урал и Чаган, парки, граф улиц центра Уральска,
 * маркеры мест из локальной БД SQLite, активный маршрут Дейкстры и GPS-точку.
 */
@Composable
internal fun OfflineUralskMapCanvas(
    state: OfflineMapState,
    places: List<Place>,
    selectedId: String?,
    activeRoute: WalkingRoute?,
    routeBadgeText: String?,
    userLocation: GeoPoint?,
    userHeadingDegrees: Float? = null,
    dark: Boolean,
    onSelectPlace: (Place) -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentPlaces by rememberUpdatedState(places)
    val currentOnSelect by rememberUpdatedState(onSelectPlace)
    val currentOnClear by rememberUpdatedState(onClearSelection)

    val nodeById = remember { DijkstraRouter.nodes.associateBy(GraphNode::id) }

    val landBg = if (dark) Color(0xFF142030) else Color(0xFFEDF2F7)
    val gridColor = if (dark) Color(0xFF1D2E42) else Color(0xFFDCE5EF)
    val parkFill = if (dark) Color(0xFF1A3A2E) else Color(0xFFC8EBD1)
    val parkStroke = if (dark) Color(0xFF285C46) else Color(0xFF9AD5AB)
    val riverColor = if (dark) Color(0xFF174E78) else Color(0xFF8CCCF4)
    val riverEdge = if (dark) Color(0xFF1E6396) else Color(0xFF6AB8EA)
    val streetCasing = if (dark) Color(0xFF0E1722) else Color(0xFFCBD5E1)
    val streetMinor = if (dark) Color(0xFF2A3E57) else Color(0xFFFFFFFF)
    val streetMajor = if (dark) Color(0xFF395576) else Color(0xFFFFF8E1)
    val routeHalo = if (dark) Color(0xCC062127) else Color(0xEEFFFFFF)
    val routeMain = if (dark) Color(0xFF1CF2F6) else Color(0xFF00B4D8)

    fun latToMercatorY(lat: Double): Double {
        val rad = lat * PI / 180.0
        return ln(tan(PI / 4.0 + rad / 2.0))
    }

    fun project(lat: Double, lon: Double, width: Float, height: Float): Offset {
        val scale = 256.0 * 2.0.pow(state.zoom.toDouble())
        val cx = (state.centerLon + 180.0) / 360.0 * scale
        val cy = (1.0 - latToMercatorY(state.centerLat) / PI) / 2.0 * scale
        val px = (lon + 180.0) / 360.0 * scale
        val py = (1.0 - latToMercatorY(lat) / PI) / 2.0 * scale
        return Offset(
            x = (width / 2f + (px - cx)).toFloat(),
            y = (height / 2f + (py - cy)).toFloat(),
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    if (gestureZoom != 1f && gestureZoom > 0f) {
                        val deltaZoom = (ln(gestureZoom.toDouble()) / ln(2.0)).toFloat()
                        state.zoom = (state.zoom + deltaZoom).coerceIn(
                            OfflineMapState.MIN_ZOOM,
                            OfflineMapState.MAX_ZOOM,
                        )
                    }
                    val scale = 256.0 * 2.0.pow(state.zoom.toDouble())
                    val degPerPxLon = 360.0 / scale
                    val degPerPxLat = degPerPxLon * cos(Math.toRadians(state.centerLat))
                    state.centerLon = (state.centerLon - pan.x * degPerPxLon).coerceIn(
                        OfflineMapState.MIN_LON,
                        OfflineMapState.MAX_LON,
                    )
                    state.centerLat = (state.centerLat + pan.y * degPerPxLat).coerceIn(
                        OfflineMapState.MIN_LAT,
                        OfflineMapState.MAX_LAT,
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { tapOffset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val hitRadius = 32.dp.toPx()
                    var closest: Place? = null
                    var closestDist = Float.MAX_VALUE
                    for (place in currentPlaces) {
                        val pos = project(place.latitude, place.longitude, w, h)
                        val d = hypot(pos.x - tapOffset.x, pos.y - tapOffset.y)
                        if (d < hitRadius && d < closestDist) {
                            closestDist = d
                            closest = place
                        }
                    }
                    if (closest != null) {
                        currentOnSelect(closest)
                    } else {
                        currentOnClear()
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height

        // 1. Фон земли
        drawRect(landBg)

        // 2. Тонкая картографическая координатная сетка
        val step = 0.015
        var latLine = OfflineMapState.MIN_LAT
        while (latLine <= OfflineMapState.MAX_LAT) {
            val y = project(latLine, state.centerLon, w, h).y
            if (y in -20f..(h + 20f)) {
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            latLine += step
        }
        var lonLine = OfflineMapState.MIN_LON
        while (lonLine <= OfflineMapState.MAX_LON) {
            val x = project(state.centerLat, lonLine, w, h).x
            if (x in -20f..(w + 20f)) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }
            lonLine += step
        }

        // 3. Парк им. Кирова и Площадь Абая
        fun drawPolygon(coords: List<Pair<Double, Double>>) {
            if (coords.size < 3) return
            val path = Path()
            coords.forEachIndexed { idx, (lat, lon) ->
                val p = project(lat, lon, w, h)
                if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close()
            drawPath(path, parkFill)
            drawPath(path, parkStroke, style = Stroke(width = 1.5.dp.toPx()))
        }
        drawPolygon(kirovParkPolygon)
        drawPolygon(abaySquarePolygon)

        // 4. Реки Урал и Чаган
        fun drawRiver(coords: List<Pair<Double, Double>>, widthDp: Float) {
            if (coords.size < 2) return
            val path = Path()
            coords.forEachIndexed { idx, (lat, lon) ->
                val p = project(lat, lon, w, h)
                if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            val zoomFactor = ((state.zoom - 11f) / 3f).coerceIn(0.6f, 2.2f)
            val strokePx = widthDp.dp.toPx() * zoomFactor
            drawPath(
                path,
                riverEdge,
                style = Stroke(width = strokePx + 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path,
                riverColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        drawRiver(uralRiverCoords, 18f)
        drawRiver(chaganRiverCoords, 10f)

        // 4.5. Выездные трассы в пригородные посёлки (Деркул, Зачаганск, Круглоозёрное, Подстёпное и др.)
        val zoomScale = ((state.zoom - 11.5f) / 3.5f).coerceIn(0.65f, 1.9f)
        val minorCasingPx = (5.2f * zoomScale).dp.toPx()
        val minorFillPx = (3.4f * zoomScale).dp.toPx()
        val majorCasingPx = (8.0f * zoomScale).dp.toPx()
        val majorFillPx = (5.6f * zoomScale).dp.toPx()

        for (road in suburbHighways) {
            if (road.size < 2) continue
            val roadPath = Path()
            road.forEachIndexed { idx, (lat, lon) ->
                val p = project(lat, lon, w, h)
                if (idx == 0) roadPath.moveTo(p.x, p.y) else roadPath.lineTo(p.x, p.y)
            }
            drawPath(
                roadPath,
                streetCasing,
                style = Stroke(width = majorCasingPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                roadPath,
                streetMajor,
                style = Stroke(width = majorFillPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 5. Реальная дорожная сеть Уральска (OpenStreetMap) из DijkstraRouter
        val majorOnly = state.zoom < 13.6f
        val latHalfSpan = 0.095 / 2.0.pow((state.zoom - 12.0).coerceAtLeast(0.0).toDouble())
        val lonHalfSpan = latHalfSpan * 1.8
        val minLat = state.centerLat - latHalfSpan
        val maxLat = state.centerLat + latHalfSpan
        val minLon = state.centerLon - lonHalfSpan
        val maxLon = state.centerLon + lonHalfSpan

        // Сначала обводка видимых улиц
        DijkstraRouter.forEachVisibleRoad(minLat, maxLat, minLon, maxLon, majorOnly) { lat1, lon1, lat2, lon2, isMajor ->
            val p1 = project(lat1, lon1, w, h)
            val p2 = project(lat2, lon2, w, h)
            drawLine(
                color = streetCasing,
                start = p1,
                end = p2,
                strokeWidth = if (isMajor) majorCasingPx else minorCasingPx,
                cap = StrokeCap.Round,
            )
        }
        // Затем внутренний цвет видимых улиц
        DijkstraRouter.forEachVisibleRoad(minLat, maxLat, minLon, maxLon, majorOnly) { lat1, lon1, lat2, lon2, isMajor ->
            val p1 = project(lat1, lon1, w, h)
            val p2 = project(lat2, lon2, w, h)
            drawLine(
                color = if (isMajor) streetMajor else streetMinor,
                start = p1,
                end = p2,
                strokeWidth = if (isMajor) majorFillPx else minorFillPx,
                cap = StrokeCap.Round,
            )
        }

        // 6. Активный пешеходный маршрут (Дейкстра)
        val route = activeRoute
        if (route != null && route.points.size >= 2) {
            val routePath = Path()
            route.points.forEachIndexed { idx, pt ->
                val p = project(pt.latitude.value, pt.longitude.value, w, h)
                if (idx == 0) routePath.moveTo(p.x, p.y) else routePath.lineTo(p.x, p.y)
            }
            drawPath(
                routePath,
                routeHalo,
                style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                routePath,
                routeMain,
                style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            val startPt = project(route.points.first().latitude.value, route.points.first().longitude.value, w, h)
            val endPt = project(route.points.last().latitude.value, route.points.last().longitude.value, w, h)
            drawCircle(Color.White, 8.dp.toPx(), startPt)
            drawCircle(routeMain, 5.5.dp.toPx(), startPt)
            drawCircle(Color.White, 10.dp.toPx(), endPt)
            drawCircle(routeMain, 7.dp.toPx(), endPt)
            drawCircle(Color.White, 2.5.dp.toPx(), endPt)

            // Остановки автобусного маршрута на схеме
            for (stop in route.busStopsOnMap) {
                val sp = project(stop.latitude, stop.longitude, w, h)
                drawCircle(Color.White, 6.5.dp.toPx(), sp)
                drawCircle(Color(0xFF2563EB), 4.5.dp.toPx(), sp)
            }

            if (!routeBadgeText.isNullOrBlank()) {
                val mid = route.points[route.points.size / 2]
                val midPx = project(mid.latitude.value, mid.longitude.value, w, h)
                val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (dark) android.graphics.Color.parseColor("#062127") else android.graphics.Color.parseColor("#042A36")
                    textSize = 11.5.dp.toPx()
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val textWidth = badgePaint.measureText(routeBadgeText)
                val padX = 10.dp.toPx()
                val pillW = textWidth + padX * 2
                val pillH = 24.dp.toPx()
                val topLeft = Offset(midPx.x - pillW / 2f, midPx.y - pillH - 8.dp.toPx())
                drawRoundRect(
                    color = if (dark) Color(0xFF1CF2F6) else Color(0xFF2BE4EE),
                    topLeft = topLeft,
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = topLeft,
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
                val baseline = topLeft.y + pillH / 2f - (badgePaint.descent() + badgePaint.ascent()) / 2f
                drawContext.canvas.nativeCanvas.drawText(routeBadgeText, midPx.x, baseline, badgePaint)
            }
        }

        // 7. Подписи улиц, рек и ориентиров
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11.dp.toPx()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val haloPaint = Paint(labelPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2.dp.toPx()
            color = if (dark) android.graphics.Color.parseColor("#CC142030") else android.graphics.Color.parseColor("#E6EDF2F7")
        }
        for (lbl in mapLabels) {
            if (state.zoom < lbl.minZoom) continue
            val p = project(lbl.lat, lbl.lon, w, h)
            if (p.x !in -60f..(w + 60f) || p.y !in -20f..(h + 20f)) continue
            labelPaint.color = when {
                lbl.isWater && dark -> android.graphics.Color.parseColor("#8ACCF8")
                lbl.isWater -> android.graphics.Color.parseColor("#1D6FA5")
                dark -> android.graphics.Color.parseColor("#C7D8EA")
                else -> android.graphics.Color.parseColor("#334155")
            }
            drawContext.canvas.nativeCanvas.drawText(lbl.text, p.x, p.y, haloPaint)
            drawContext.canvas.nativeCanvas.drawText(lbl.text, p.x, p.y, labelPaint)
        }

        // 8. Маркеры мест из локальной БД
        val sortedPlaces = places.sortedBy { it.id == selectedId }
        val pinNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) android.graphics.Color.WHITE else android.graphics.Color.parseColor("#0F172A")
            textSize = 11.5.dp.toPx()
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val pinHaloPaint = Paint(pinNamePaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5.dp.toPx()
            color = if (dark) android.graphics.Color.parseColor("#E60F172A") else android.graphics.Color.parseColor("#F0FFFFFF")
        }

        for (place in sortedPlaces) {
            val pos = project(place.latitude, place.longitude, w, h)
            if (pos.x !in -24f..(w + 24f) || pos.y !in -24f..(h + 24f)) continue
            val selected = place.id == selectedId
            val markerColor = Color(android.graphics.Color.parseColor(place.category.markerColor))
            val outerR = if (selected) 13.dp.toPx() else 8.dp.toPx()
            val innerR = if (selected) 10.dp.toPx() else 5.8.dp.toPx()
            if (selected) {
                drawCircle(markerColor.copy(alpha = 0.25f), 20.dp.toPx(), pos)
            }
            drawCircle(Color.White, outerR, pos)
            drawCircle(markerColor, innerR, pos)
            if (selected) {
                drawCircle(Color.White, 3.dp.toPx(), pos)
                val shortName = if (place.name.length > 26) place.name.take(25) + "…" else place.name
                val textY = pos.y - outerR - 6.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(shortName, pos.x, textY, pinHaloPaint)
                drawContext.canvas.nativeCanvas.drawText(shortName, pos.x, textY, pinNamePaint)
            }
        }

        // 9. Текущее положение пользователя (GPS) + луч компаса
        if (userLocation != null && uralskBounds.contains(userLocation)) {
            val userPx = project(userLocation.latitude.value, userLocation.longitude.value, w, h)
            if (userHeadingDegrees != null) {
                val beamR = 34.dp.toPx()
                drawArc(
                    color = Color(0x551D8CF8),
                    startAngle = userHeadingDegrees - 90f - 32f,
                    sweepAngle = 64f,
                    useCenter = true,
                    topLeft = Offset(userPx.x - beamR, userPx.y - beamR),
                    size = Size(beamR * 2f, beamR * 2f),
                )
            }
            drawCircle(Color(0x401D8CF8), 18.dp.toPx(), userPx)
            drawCircle(Color.White, 9.5.dp.toPx(), userPx)
            drawCircle(Color(0xFF1D8CF8), 6.5.dp.toPx(), userPx)
        }
    }
}
