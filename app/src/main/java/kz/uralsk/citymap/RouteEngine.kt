package kz.uralsk.citymap

import android.content.Context
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kz.uralsk.citymap.data.BusRouteInfo
import kz.uralsk.citymap.data.BusTripPlan
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.TransitStop
import kz.uralsk.citymap.data.UralskTransitCatalog
import org.json.JSONObject
import ru.dgis.sdk.coordinates.GeoPoint

internal enum class RouteTransportMode {
    WALK,
    CAR,
    BUS,
}

internal enum class ManeuverKind {
    DEPART,
    STRAIGHT,
    SLIGHT_LEFT,
    LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    UTURN,
    ROUNDABOUT,
    ARRIVE,
}

internal data class NavigationStep(
    val kind: ManeuverKind,
    val instruction: String,
    val streetName: String,
    val distanceMeters: Int,
    val location: GeoPoint,
    val bearingAfter: Double,
    val pointIndex: Int,
)

internal data class RouteProjection(
    val segmentIndex: Int,
    val snappedPoint: GeoPoint,
    val distanceFromRouteMeters: Int,
    val remainingMeters: Int,
    val bearingDegrees: Double,
)

internal data class WalkingRoute(
    val title: String,
    val points: List<GeoPoint>,
    val distanceMeters: Int,
    val durationMinutes: Int,
    val destination: Place? = null,
    val dgisUrl: String? = null,
    val usedOfflineGraph: Boolean = false,
    val streetSummary: String = "",
    val mode: RouteTransportMode = RouteTransportMode.WALK,
    val steps: List<NavigationStep> = emptyList(),
    val busTrip: BusTripPlan? = null,
    val busAlternatives: List<BusTripPlan> = emptyList(),
    val busRouteOverlay: BusRouteInfo? = null,
    val busRouteReverse: Boolean = false,
    val busStopsOnMap: List<TransitStop> = emptyList(),
)

internal object RouteEngine {
    val URALSK_CENTER = GeoPoint(51.2095, 51.3712)

    val centerWalkWaypoints = listOf(
        GeoPoint(51.2089, 51.3712), // Краеведческий музей
        GeoPoint(51.2135, 51.3708), // Площадь Абая
        GeoPoint(51.2055, 51.3715), // Областной драмтеатр
        GeoPoint(51.2028, 51.3728), // Музей Пушкина / Старый Уральск
    )

    val parkWalkWaypoints = listOf(
        GeoPoint(51.2145, 51.3516), // Вход в парк Кирова
        GeoPoint(51.2122, 51.3455), // Центральная аллея
        GeoPoint(51.2088, 51.3428), // Берег Чагана
    )

    val embankmentWalkWaypoints = listOf(
        GeoPoint(51.2145, 51.3516), // Парк Кирова
        GeoPoint(51.1989, 51.3749), // Михайло-Архангельский собор
        GeoPoint(51.2016, 51.3809), // Набережная Урала
    )

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return (earthRadius * c).roundToInt()
    }

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Int =
        distanceMeters(a.latitude.value, a.longitude.value, b.latitude.value, b.longitude.value)

    fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latitude.value)
        val lat2 = Math.toRadians(to.latitude.value)
        val dLon = Math.toRadians(to.longitude.value - from.longitude.value)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return (deg + 360.0) % 360.0
    }

    fun estimateWalkingMinutes(distanceMeters: Int): Int =
        max(1, (distanceMeters / 75.0).roundToInt())

    fun estimateCarMinutes(distanceMeters: Int): Int =
        max(1, (distanceMeters / 450.0).roundToInt() + 1)

    fun estimateMinutes(distanceMeters: Int, mode: RouteTransportMode): Int = when (mode) {
        RouteTransportMode.WALK -> estimateWalkingMinutes(distanceMeters)
        RouteTransportMode.CAR -> estimateCarMinutes(distanceMeters)
        RouteTransportMode.BUS -> max(3, (distanceMeters / 300.0).roundToInt() + 4)
    }

    fun formatDistance(context: Context, distanceMeters: Int): String = when {
        distanceMeters < 100 -> context.getString(R.string.distance_m, max(10, (distanceMeters / 10) * 10))
        distanceMeters < 1000 -> context.getString(R.string.distance_m, ((distanceMeters + 25) / 50) * 50)
        else -> context.getString(R.string.distance_km, distanceMeters / 1000.0)
    }

    fun formatWalkSummary(context: Context, distanceMeters: Int, durationMinutes: Int): String {
        val dist = if (distanceMeters < 1000) {
            val rounded = ((distanceMeters + 25) / 50) * 50
            context.getString(R.string.distance_m, max(50, rounded))
        } else {
            context.getString(R.string.distance_km, distanceMeters / 1000.0)
        }
        val mins = context.getString(R.string.duration_min, max(1, durationMinutes))
        return "$dist • $mins"
    }

    fun formatPlaceWalkSummary(context: Context, from: GeoPoint, place: Place): String {
        val straight = distanceMeters(
            from.latitude.value,
            from.longitude.value,
            place.latitude,
            place.longitude,
        )
        val walking = (straight * 1.22).roundToInt()
        return formatWalkSummary(context, walking, estimateWalkingMinutes(walking))
    }

    /**
     * Проецирует текущую точку пользователя на полилинию маршрута и вычисляет
     * оставшееся расстояние, отклонение от маршрута и азимут текущего участка.
     */
    fun projectOnRoute(point: GeoPoint, routePoints: List<GeoPoint>): RouteProjection {
        if (routePoints.size < 2) {
            val fallback = routePoints.firstOrNull() ?: point
            return RouteProjection(0, fallback, distanceMeters(point, fallback), 0, 0.0)
        }
        val latRad = Math.toRadians(point.latitude.value)
        val metersPerLat = 111_320.0
        val metersPerLon = 111_320.0 * cos(latRad)

        var bestSeg = 0
        var bestT = 0.0
        var bestDistSq = Double.MAX_VALUE
        var bestSnapped = routePoints.first()

        for (i in 0 until routePoints.lastIndex) {
            val a = routePoints[i]
            val b = routePoints[i + 1]
            val ax = (a.longitude.value - point.longitude.value) * metersPerLon
            val ay = (a.latitude.value - point.latitude.value) * metersPerLat
            val bx = (b.longitude.value - point.longitude.value) * metersPerLon
            val by = (b.latitude.value - point.latitude.value) * metersPerLat
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq < 1e-6) 0.0 else (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val distSq = px * px + py * py
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestSeg = i
                bestT = t
                bestSnapped = GeoPoint(
                    a.latitude.value + (b.latitude.value - a.latitude.value) * t,
                    a.longitude.value + (b.longitude.value - a.longitude.value) * t,
                )
            }
        }

        // Оставшееся расстояние по маршруту от bestSnapped до финиша
        var remaining = distanceMeters(bestSnapped, routePoints[bestSeg + 1]).toDouble()
        for (i in (bestSeg + 1) until routePoints.lastIndex) {
            remaining += distanceMeters(routePoints[i], routePoints[i + 1])
        }
        val bearing = bearingDegrees(routePoints[bestSeg], routePoints[bestSeg + 1])
        return RouteProjection(
            segmentIndex = bestSeg,
            snappedPoint = bestSnapped,
            distanceFromRouteMeters = sqrt(bestDistSq).roundToInt(),
            remainingMeters = remaining.roundToInt(),
            bearingDegrees = bearing,
        )
    }

    /**
     * Вычисляет расстояние вдоль полилинии от текущей проекции до индекса манёвра.
     */
    fun distanceAlongRoute(
        projection: RouteProjection,
        targetPointIndex: Int,
        routePoints: List<GeoPoint>,
    ): Int {
        if (routePoints.size < 2) return 0
        val clampedTarget = targetPointIndex.coerceIn(0, routePoints.lastIndex)
        if (clampedTarget <= projection.segmentIndex) {
            return distanceMeters(projection.snappedPoint, routePoints[clampedTarget])
        }
        var total = distanceMeters(projection.snappedPoint, routePoints[projection.segmentIndex + 1])
        for (i in (projection.segmentIndex + 1) until clampedTarget) {
            total += distanceMeters(routePoints[i], routePoints[i + 1])
        }
        return total
    }

    suspend fun buildWalkingRoute(
        title: String,
        waypoints: List<GeoPoint>,
        destination: Place? = null,
        dgisUrl: String? = null,
        preferOffline: Boolean = false,
        mode: RouteTransportMode = RouteTransportMode.WALK,
        preferredBusNumber: String? = null,
    ): WalkingRoute = withContext(Dispatchers.IO) {
        if (waypoints.size < 2) {
            return@withContext WalkingRoute(title, waypoints, 0, 1, destination, dgisUrl, mode = mode)
        }
        if (mode == RouteTransportMode.BUS) {
            return@withContext buildBusTripRoute(
                title = title,
                from = waypoints.first(),
                to = waypoints.last(),
                destination = destination,
                dgisUrl = dgisUrl,
                preferOffline = preferOffline,
                preferredBusNumber = preferredBusNumber,
            )
        }
        if (!preferOffline) {
            val osrm = fetchOsrmRoute(waypoints, mode)
            if (osrm != null) {
                val steps = osrm.steps.ifEmpty {
                    generateStepsFromPolyline(osrm.points, emptyList(), mode)
                }
                return@withContext WalkingRoute(
                    title = title,
                    points = osrm.points,
                    distanceMeters = osrm.distanceMeters,
                    durationMinutes = osrm.durationMinutes,
                    destination = destination,
                    dgisUrl = dgisUrl,
                    usedOfflineGraph = false,
                    mode = mode,
                    steps = steps,
                )
            }
        }
        // Автономное построение маршрута по реальному дорожному графу Уральска (алгоритм Дейкстры)
        val dijkstra = DijkstraRouter.buildMultiStopPath(waypoints, carMode = mode == RouteTransportMode.CAR)
        val offlineDuration = if (mode == RouteTransportMode.CAR) {
            estimateCarMinutes(dijkstra.distanceMeters)
        } else {
            dijkstra.durationMinutes
        }
        val offlineSteps = generateStepsFromPolyline(
            points = dijkstra.points,
            streetNames = dijkstra.streetNames,
            mode = mode,
            segmentStreets = dijkstra.segmentStreets,
        )
        WalkingRoute(
            title = title,
            points = dijkstra.points,
            distanceMeters = dijkstra.distanceMeters,
            durationMinutes = offlineDuration,
            destination = destination,
            dgisUrl = dgisUrl,
            usedOfflineGraph = true,
            streetSummary = dijkstra.streetNames.take(4).joinToString(" → "),
            mode = mode,
            steps = offlineSteps,
        )
    }

    private fun buildBusTripRoute(
        title: String,
        from: GeoPoint,
        to: GeoPoint,
        destination: Place?,
        dgisUrl: String?,
        preferOffline: Boolean,
        preferredBusNumber: String?,
    ): WalkingRoute {
        val plans = UralskTransitCatalog.planBusTrips(from, to, maxResults = 4)
        val chosen = plans.firstOrNull { it.route.number == preferredBusNumber } ?: plans.firstOrNull()
        if (chosen == null) {
            val fallback = DijkstraRouter.buildMultiStopPath(listOf(from, to))
            return WalkingRoute(
                title = title,
                points = fallback.points,
                distanceMeters = fallback.distanceMeters,
                durationMinutes = fallback.durationMinutes,
                destination = destination,
                dgisUrl = dgisUrl,
                usedOfflineGraph = true,
                mode = RouteTransportMode.BUS,
                steps = generateStepsFromPolyline(fallback.points, fallback.streetNames, RouteTransportMode.WALK),
            )
        }

        val tripStops = chosen.allTripStops
        val realGeom = chosen.route.geometryForDirection(chosen.reverseDirection)
        val points = if (realGeom.size >= 2) {
            // Используем реальную трассу автобуса 2ГИС на участке от посадки до высадки
            val boardIdxOnGeom = findClosestPointIndex(chosen.boardStop.point, realGeom, 0)
            val alightIdxOnGeom = findClosestPointIndex(chosen.alightStop.point, realGeom, boardIdxOnGeom)
            val busSlice = if (alightIdxOnGeom > boardIdxOnGeom) {
                realGeom.subList(boardIdxOnGeom, alightIdxOnGeom + 1)
            } else {
                tripStops.map(TransitStop::point)
            }
            buildList {
                add(from)
                addAll(busSlice)
                add(to)
            }
        } else {
            val routeWaypoints = buildList {
                add(from)
                tripStops.forEach { add(it.point) }
                add(to)
            }
            val osrm = if (!preferOffline) fetchOsrmRoute(routeWaypoints, RouteTransportMode.CAR) else null
            osrm?.points ?: run {
                val offline = DijkstraRouter.buildMultiStopPath(routeWaypoints)
                if (offline.points.size >= 2) offline.points else routeWaypoints
            }
        }

        val steps = buildList {
            val boardIdx = findClosestPointIndex(chosen.boardStop.point, points, 0)
            add(
                NavigationStep(
                    kind = ManeuverKind.DEPART,
                    instruction = "Дойдите до ост. «${chosen.boardStop.name}»",
                    streetName = chosen.boardStop.name,
                    distanceMeters = chosen.walkToBoardMeters,
                    location = from,
                    bearingAfter = bearingDegrees(from, chosen.boardStop.point),
                    pointIndex = 0,
                ),
            )
            add(
                NavigationStep(
                    kind = ManeuverKind.STRAIGHT,
                    instruction = "Автобус №${chosen.route.number} (${chosen.directionName}) · ${chosen.stopsCount} ост.",
                    streetName = chosen.boardStop.name,
                    distanceMeters = chosen.rideMeters,
                    location = chosen.boardStop.point,
                    bearingAfter = bearingDegrees(chosen.boardStop.point, chosen.alightStop.point),
                    pointIndex = boardIdx,
                ),
            )
            val alightIdx = findClosestPointIndex(chosen.alightStop.point, points, boardIdx)
            add(
                NavigationStep(
                    kind = ManeuverKind.RIGHT,
                    instruction = "Выйдите на ост. «${chosen.alightStop.name}» и идите к цели",
                    streetName = chosen.alightStop.name,
                    distanceMeters = chosen.walkFromAlightMeters,
                    location = chosen.alightStop.point,
                    bearingAfter = bearingDegrees(chosen.alightStop.point, to),
                    pointIndex = alightIdx,
                ),
            )
            add(
                NavigationStep(
                    kind = ManeuverKind.ARRIVE,
                    instruction = "Вы прибыли: $title",
                    streetName = title,
                    distanceMeters = 0,
                    location = to,
                    bearingAfter = 0.0,
                    pointIndex = points.lastIndex,
                ),
            )
        }

        return WalkingRoute(
            title = title,
            points = points,
            distanceMeters = chosen.totalDistanceMeters,
            durationMinutes = chosen.totalMinutes,
            destination = destination,
            dgisUrl = dgisUrl,
            usedOfflineGraph = realGeom.size < 2 && preferOffline,
            streetSummary = "Автобус №${chosen.route.number} · ${chosen.boardStop.name} → ${chosen.alightStop.name}",
            mode = RouteTransportMode.BUS,
            steps = steps,
            busTrip = chosen,
            busAlternatives = plans,
            busStopsOnMap = tripStops,
        )
    }

    suspend fun buildBusLineRoute(
        busRoute: BusRouteInfo,
        reverse: Boolean = false,
        preferOffline: Boolean = false,
    ): WalkingRoute = withContext(Dispatchers.IO) {
        val orderedStops = busRoute.stopsForDirection(reverse)
        val realGeom = busRoute.geometryForDirection(reverse)
        var usedOffline = false
        val points = if (realGeom.size >= 2) {
            realGeom
        } else {
            val waypoints = orderedStops.map(TransitStop::point)
            val osrm = if (!preferOffline) fetchOsrmRoute(waypoints, RouteTransportMode.CAR) else null
            if (osrm != null) {
                osrm.points
            } else {
                usedOffline = true
                val dijkstra = DijkstraRouter.buildMultiStopPath(waypoints)
                if (dijkstra.points.size >= 2) dijkstra.points else waypoints
            }
        }
        var totalMeters = 0
        for (i in 0 until points.lastIndex) {
            totalMeters += distanceMeters(points[i], points[i + 1])
        }
        val durationMin = max(8, (totalMeters / 310.0).roundToInt() + orderedStops.size)
        val steps = orderedStops.mapIndexed { idx, stop ->
            val pIdx = findClosestPointIndex(stop.point, points, 0)
            NavigationStep(
                kind = when (idx) {
                    0 -> ManeuverKind.DEPART
                    orderedStops.lastIndex -> ManeuverKind.ARRIVE
                    else -> ManeuverKind.STRAIGHT
                },
                instruction = if (idx == orderedStops.lastIndex) {
                    "Конечная: ${stop.name}"
                } else {
                    "Остановка: ${stop.name}"
                },
                streetName = stop.name,
                distanceMeters = if (idx < orderedStops.lastIndex) {
                    distanceMeters(stop.point, orderedStops[idx + 1].point)
                } else {
                    0
                },
                location = stop.point,
                bearingAfter = if (idx < orderedStops.lastIndex) {
                    bearingDegrees(stop.point, orderedStops[idx + 1].point)
                } else {
                    0.0
                },
                pointIndex = pIdx,
            )
        }
        WalkingRoute(
            title = "Автобус №${busRoute.number} · ${busRoute.directionLabel(reverse)}",
            points = points,
            distanceMeters = max(500, totalMeters),
            durationMinutes = durationMin,
            usedOfflineGraph = usedOffline,
            streetSummary = "${orderedStops.first().name} → ${orderedStops.last().name}",
            mode = RouteTransportMode.BUS,
            steps = steps,
            busRouteOverlay = busRoute,
            busRouteReverse = reverse,
            busStopsOnMap = orderedStops,
        )
    }

    private data class OsrmResult(
        val points: List<GeoPoint>,
        val distanceMeters: Int,
        val durationMinutes: Int,
        val steps: List<NavigationStep>,
    )

    private fun fetchOsrmRoute(waypoints: List<GeoPoint>, mode: RouteTransportMode): OsrmResult? {
        val coords = waypoints.joinToString(";") { point ->
            String.format(Locale.US, "%.6f,%.6f", point.longitude.value, point.latitude.value)
        }
        val endpoints = when (mode) {
            RouteTransportMode.WALK -> listOf(
                "https://routing.openstreetmap.de/routed-foot/route/v1/foot/$coords?overview=full&geometries=geojson&steps=true",
                "https://router.project-osrm.org/route/v1/foot/$coords?overview=full&geometries=geojson&steps=true",
            )
            RouteTransportMode.CAR, RouteTransportMode.BUS -> listOf(
                "https://routing.openstreetmap.de/routed-car/route/v1/driving/$coords?overview=full&geometries=geojson&steps=true",
                "https://router.project-osrm.org/route/v1/driving/$coords?overview=full&geometries=geojson&steps=true",
            )
        }
        for (endpoint in endpoints) {
            val result = tryEndpoint(endpoint, mode)
            if (result != null) return result
        }
        return null
    }

    private fun tryEndpoint(endpoint: String, mode: RouteTransportMode): OsrmResult? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WaylyUralsk/1.0 (Android)")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val routes = json.optJSONArray("routes") ?: return null
            if (routes.length() == 0) return null
            val route = routes.getJSONObject(0)
            val distance = route.optDouble("distance", 0.0).roundToInt()
            val durationSec = route.optDouble("duration", 0.0)
            val coordinates = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
            if (coordinates.length() < 2) return null
            val points = buildList(coordinates.length()) {
                for (i in 0 until coordinates.length()) {
                    val pair = coordinates.optJSONArray(i) ?: continue
                    if (pair.length() < 2) continue
                    val lon = pair.optDouble(0, Double.NaN)
                    val lat = pair.optDouble(1, Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) add(GeoPoint(lat, lon))
                }
            }
            if (points.size < 2) return null
            val minutes = max(1, (durationSec / 60.0).roundToInt().takeIf { it > 0 } ?: estimateMinutes(distance, mode))
            val parsedSteps = parseOsrmSteps(route, points)
            OsrmResult(points, max(50, distance), minutes, parsedSteps)
        } catch (error: Exception) {
            Log.d("RouteEngine", "OSRM route unavailable (${error.javaClass.simpleName})")
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseOsrmSteps(routeObj: JSONObject, points: List<GeoPoint>): List<NavigationStep> {
        val legs = routeObj.optJSONArray("legs") ?: return emptyList()
        val stepsOut = mutableListOf<NavigationStep>()
        var searchFromIdx = 0

        for (legIdx in 0 until legs.length()) {
            val leg = legs.optJSONObject(legIdx) ?: continue
            val stepsArr = leg.optJSONArray("steps") ?: continue
            for (sIdx in 0 until stepsArr.length()) {
                val step = stepsArr.optJSONObject(sIdx) ?: continue
                val maneuver = step.optJSONObject("maneuver") ?: continue
                val locArr = maneuver.optJSONArray("location") ?: continue
                if (locArr.length() < 2) continue
                val lon = locArr.optDouble(0, Double.NaN)
                val lat = locArr.optDouble(1, Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                val loc = GeoPoint(lat, lon)
                val type = maneuver.optString("type", "").lowercase(Locale.US)
                val modifier = maneuver.optString("modifier", "").lowercase(Locale.US)
                val exit = maneuver.optInt("exit", 0)
                val bearingAfter = maneuver.optDouble("bearing_after", 0.0)
                val dist = step.optDouble("distance", 0.0).roundToInt()
                val rawName = step.optString("name", "").trim()
                val street = if (rawName.equals("null", ignoreCase = true)) "" else rawName

                val kind = mapOsrmManeuver(type, modifier)
                val instruction = buildRussianInstruction(kind, street, exit)
                val nearestIdx = findClosestPointIndex(loc, points, searchFromIdx)
                searchFromIdx = nearestIdx

                // Пропускаем лишние промежуточные "depart" при multi-leg кроме самого первого
                if (kind == ManeuverKind.DEPART && stepsOut.isNotEmpty()) continue

                stepsOut += NavigationStep(
                    kind = kind,
                    instruction = instruction,
                    streetName = street,
                    distanceMeters = dist,
                    location = loc,
                    bearingAfter = bearingAfter,
                    pointIndex = nearestIdx,
                )
            }
        }
        return stepsOut
    }

    private fun findClosestPointIndex(target: GeoPoint, points: List<GeoPoint>, startIndex: Int): Int {
        if (points.isEmpty()) return 0
        var bestIdx = startIndex.coerceIn(0, points.lastIndex)
        var bestDist = Int.MAX_VALUE
        for (i in bestIdx..points.lastIndex) {
            val d = distanceMeters(target, points[i])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            } else if (bestDist < 12 && d > bestDist + 80) {
                break
            }
        }
        return bestIdx
    }

    private fun mapOsrmManeuver(type: String, modifier: String): ManeuverKind = when (type) {
        "depart" -> ManeuverKind.DEPART
        "arrive" -> ManeuverKind.ARRIVE
        "roundabout", "rotary", "roundabout turn" -> ManeuverKind.ROUNDABOUT
        else -> when (modifier) {
            "left" -> ManeuverKind.LEFT
            "slight left" -> ManeuverKind.SLIGHT_LEFT
            "sharp left" -> ManeuverKind.SHARP_LEFT
            "right" -> ManeuverKind.RIGHT
            "slight right" -> ManeuverKind.SLIGHT_RIGHT
            "sharp right" -> ManeuverKind.SHARP_RIGHT
            "uturn" -> ManeuverKind.UTURN
            else -> ManeuverKind.STRAIGHT
        }
    }

    private fun buildRussianInstruction(kind: ManeuverKind, street: String, exit: Int): String {
        val onto = if (street.isNotBlank()) " на $street" else ""
        val along = if (street.isNotBlank()) " по $street" else ""
        return when (kind) {
            ManeuverKind.DEPART -> if (street.isNotBlank()) "Начните движение по $street" else "Начните движение прямо"
            ManeuverKind.STRAIGHT -> "Двигайтесь прямо$along"
            ManeuverKind.SLIGHT_LEFT -> "Держитесь левее$onto"
            ManeuverKind.LEFT -> "Поверните налево$onto"
            ManeuverKind.SHARP_LEFT -> "Резкий поворот налево$onto"
            ManeuverKind.SLIGHT_RIGHT -> "Держитесь правее$onto"
            ManeuverKind.RIGHT -> "Поверните направо$onto"
            ManeuverKind.SHARP_RIGHT -> "Резкий поворот направо$onto"
            ManeuverKind.UTURN -> "Выполните разворот$onto"
            ManeuverKind.ROUNDABOUT -> if (exit > 0) "На кольце — $exit-й съезд$onto" else "Проедьте кольцо$onto"
            ManeuverKind.ARRIVE -> "Пункт назначения рядом"
        }
    }

    /**
     * Генерирует пошаговые манёвры из геометрии маршрута (для офлайн-графа Дейкстры).
     */
    private fun generateStepsFromPolyline(
        points: List<GeoPoint>,
        streetNames: List<String>,
        mode: RouteTransportMode,
        segmentStreets: List<String> = emptyList(),
    ): List<NavigationStep> {
        if (points.size < 2) return emptyList()
        val steps = mutableListOf<NavigationStep>()
        val firstBearing = bearingDegrees(points[0], points[1])
        val firstStreet = segmentStreets.firstOrNull { it.isNotBlank() } ?: streetNames.firstOrNull().orEmpty()
        steps += NavigationStep(
            kind = ManeuverKind.DEPART,
            instruction = buildRussianInstruction(ManeuverKind.DEPART, firstStreet, 0),
            streetName = firstStreet,
            distanceMeters = distanceMeters(points[0], points[1]),
            location = points[0],
            bearingAfter = firstBearing,
            pointIndex = 0,
        )

        var lastTurnIdx = 0
        for (i in 1 until points.lastIndex) {
            val b1 = bearingDegrees(points[i - 1], points[i])
            val b2 = bearingDegrees(points[i], points[i + 1])
            var delta = (b2 - b1 + 540.0) % 360.0 - 180.0
            if (delta == -180.0) delta = 180.0
            val absDelta = kotlin.math.abs(delta)
            if (absDelta < 32.0) continue
            val segSinceLast = distanceMeters(points[lastTurnIdx], points[i])
            if (segSinceLast < (if (mode == RouteTransportMode.CAR) 45 else 25)) continue

            val kind = when {
                absDelta >= 145.0 -> ManeuverKind.UTURN
                delta <= -110.0 -> ManeuverKind.SHARP_LEFT
                delta <= -45.0 -> ManeuverKind.LEFT
                delta < -32.0 -> ManeuverKind.SLIGHT_LEFT
                delta >= 110.0 -> ManeuverKind.SHARP_RIGHT
                delta >= 45.0 -> ManeuverKind.RIGHT
                else -> ManeuverKind.SLIGHT_RIGHT
            }
            val street = segmentStreets.getOrNull(i)?.takeIf(String::isNotBlank)
                ?: segmentStreets.getOrNull(i + 1)?.takeIf(String::isNotBlank)
                ?: ""
            steps += NavigationStep(
                kind = kind,
                instruction = buildRussianInstruction(kind, street, 0),
                streetName = street,
                distanceMeters = distanceMeters(points[i], points[i + 1]),
                location = points[i],
                bearingAfter = b2,
                pointIndex = i,
            )
            lastTurnIdx = i
        }

        val end = points.last()
        val endBearing = bearingDegrees(points[points.lastIndex - 1], end)
        steps += NavigationStep(
            kind = ManeuverKind.ARRIVE,
            instruction = "Вы прибыли в пункт назначения",
            streetName = segmentStreets.lastOrNull { it.isNotBlank() } ?: streetNames.lastOrNull().orEmpty(),
            distanceMeters = 0,
            location = end,
            bearingAfter = endBearing,
            pointIndex = points.lastIndex,
        )
        return steps
    }
}
