package kz.uralsk.citymap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.PlaceCategory
import kz.uralsk.citymap.data.uralskBounds
import kz.uralsk.citymap.data.uralskCityViewportBounds
import ru.dgis.sdk.Color as DgisColor
import ru.dgis.sdk.Context as DgisContext
import ru.dgis.sdk.DgisObjectId
import ru.dgis.sdk.Duration
import ru.dgis.sdk.coordinates.Bearing
import ru.dgis.sdk.coordinates.GeoPoint
import ru.dgis.sdk.coordinates.Latitude
import ru.dgis.sdk.coordinates.Longitude
import ru.dgis.sdk.geometry.ComplexGeometry
import ru.dgis.sdk.geometry.GeoPointWithElevation
import ru.dgis.sdk.geometry.PointGeometry
import ru.dgis.sdk.map.CameraAnimationType
import ru.dgis.sdk.map.CameraChangeReason
import ru.dgis.sdk.map.CameraPosition
import ru.dgis.sdk.map.CameraState
import ru.dgis.sdk.map.CameraZoomRestrictions
import ru.dgis.sdk.map.DefaultMapControllerViewModel
import ru.dgis.sdk.map.DgisMapObject
import ru.dgis.sdk.map.DgisSource
import ru.dgis.sdk.map.Fixed
import ru.dgis.sdk.map.Image
import ru.dgis.sdk.map.LogicalPixel
import ru.dgis.sdk.map.Map as DgisMap
import ru.dgis.sdk.map.MapAppearance
import ru.dgis.sdk.map.MapControllerOptions
import ru.dgis.sdk.map.MapDataLoadingState
import ru.dgis.sdk.map.MapDirection
import ru.dgis.sdk.map.MapObjectManager
import ru.dgis.sdk.map.MapRenderMode
import ru.dgis.sdk.map.MapRenderOptions
import ru.dgis.sdk.map.MapTheme
import ru.dgis.sdk.map.MapView
import ru.dgis.sdk.map.Marker
import ru.dgis.sdk.map.MarkerOptions
import ru.dgis.sdk.map.Polyline
import ru.dgis.sdk.map.PolylineOptions
import ru.dgis.sdk.map.SimpleMapObject
import ru.dgis.sdk.map.Tilt
import ru.dgis.sdk.map.ZIndex
import ru.dgis.sdk.map.Zoom
import ru.dgis.sdk.map.awaitController
import ru.dgis.sdk.map.calcPosition
import ru.dgis.sdk.map.imageFromBitmap
import ru.dgis.sdk.platform.HttpCacheManager

internal sealed interface MapTapTarget {
    data class MarkerPlace(val placeId: String) : MapTapTarget
    data class DirectoryMapObject(val objectId: DgisObjectId, val point: GeoPoint) : MapTapTarget
    data object Empty : MapTapTarget
}

internal class UralskMap(
    private val activity: ComponentActivity,
    private val sdkContext: DgisContext,
    savedState: Bundle? = null,
    dark: Boolean = false,
) : DefaultLifecycleObserver {
    val view = MapView(activity, MapRenderOptions(renderMode = MapRenderMode.TEXTURE))
    var loadFailed by mutableStateOf(false)
        private set
    var dataLoading by mutableStateOf(false)
        private set
    var isPreloadingTiles by mutableStateOf(false)
        private set
    var zoomLevel by mutableStateOf<Float?>(null)
        private set
    var bearingDegrees by mutableFloatStateOf(0f)
        private set
    var tiltDegrees by mutableFloatStateOf(0f)
        private set
    var onMapTapped: (MapTapTarget) -> Unit = {}
    var onUserCameraDrag: () -> Unit = {}

    private var darkMap = dark
    private var currentDataLoadDeferred: CompletableDeferred<Unit>? = null

    private var controllerModel: DefaultMapControllerViewModel? = null
    private var loadJob: Job? = null
    private var disconnectObservers: () -> Unit = {}
    private var map: DgisMap? = null
    private var markerManager: MapObjectManager? = null
    private var overlayManager: MapObjectManager? = null
    private var highlightedSource: DgisSource? = null
    private var highlightedObjectId: DgisObjectId? = null
    private val markerImages = mutableMapOf<PlaceCategory, Image>()
    private var userLocationImage: Image? = null
    private var userLocationBeamImage: Image? = null
    private var navArrowImage: Image? = null
    private var routePointImage: Image? = null
    private var busStopDotImage: Image? = null
    private var directionChevronImage: Image? = null
    private var places: List<Place> = emptyList()
    private var selectedId: String? = null
    private var filtered = false
    private var markersVisible = false
    private var pendingFocus: Place? = null
    private var userLocation: GeoPoint? = null
    private var userHeadingDeg: Float? = null
    private var lastHeadingRenderMs: Long = 0L
    private var isCameraBusy: Boolean = false
    private var lastCameraBusyMs: Long = 0L
    private var lastTapMs: Long = 0L
    private var navPoint: GeoPoint? = null
    private var navBearingDeg: Double = 0.0
    private var activeRoute: WalkingRoute? = null
    private var activeRouteLabel: String? = null
    private var initialPosition = savedState?.getDoubleArray(CAMERA_STATE_KEY)
        ?.takeIf { it.size == 3 }
        ?.let { CameraPosition(GeoPoint(it[0], it[1]), Zoom(it[2].toFloat())) }
        ?: CameraPosition(INITIAL_CENTER, Zoom(13.3f))

    init {
        activity.lifecycle.addObserver(this)
        reload()
    }

    fun saveState(outState: Bundle) {
        val position = map?.camera?.position ?: initialPosition
        outState.putDoubleArray(
            CAMERA_STATE_KEY,
            doubleArrayOf(position.point.latitude.value, position.point.longitude.value, position.zoom.value.toDouble()),
        )
    }

    fun reload() {
        initialPosition = map?.camera?.position ?: initialPosition
        releaseMap()
        loadFailed = false
        loadJob = activity.lifecycleScope.launch {
            try {
                val model = DefaultMapControllerViewModel(
                    sdkContext,
                    MapControllerOptions(
                        position = initialPosition,
                        zoomRestrictions = CameraZoomRestrictions(minZoom = Zoom(MIN_ZOOM), maxZoom = Zoom(MAX_ZOOM)),
                        mapAppearance = mapAppearance(),
                    ),
                )
                controllerModel = model
                view.setMapControllerViewModel(model)

                val controller = withTimeoutOrNull(MAP_TIMEOUT_MS) { model.awaitController() }
                    ?: error("Map controller did not start")
                val readyMap = controller.map
                map = readyMap
                readyMap.appearance = mapAppearance()
                zoomLevel = readyMap.camera.position.zoom.value
                bearingDegrees = readyMap.camera.position.bearing.value.toFloat()
                tiltDegrees = readyMap.camera.position.tilt.value
                markerManager = MapObjectManager(readyMap)
                overlayManager = MapObjectManager(readyMap)
                // Вращение (ROTATION) и 3D-наклон (TILT) карты включены как в 2GIS.
                // Защита от мискликов: игнорируем случайные тапы сразу после движения/зума карты
                // и не открываем мелкие безымянные дома на дальнем масштабе.
                val tapConnection = controller.renderedObjectObserver.objectTapped.connect { objects ->
                    if (isPreloadingTiles) return@connect
                    val now = System.currentTimeMillis()
                    if (isCameraBusy || now - lastCameraBusyMs < 280L || now - lastTapMs < 260L) {
                        return@connect
                    }
                    lastTapMs = now
                    val markerId = objects.firstNotNullOfOrNull { it.item.item.userData as? String }
                    if (markerId != null) {
                        clearHighlight()
                        onMapTapped(MapTapTarget.MarkerPlace(markerId))
                        return@connect
                    }
                    val currentZoom = readyMap.camera.position.zoom.value
                    val dgisHit = objects.firstOrNull { it.item.item is DgisMapObject }
                    if (dgisHit != null && currentZoom >= 14.3f) {
                        val mapObj = dgisHit.item.item as DgisMapObject
                        val point = GeoPoint(
                            dgisHit.closestMapPoint.latitude,
                            dgisHit.closestMapPoint.longitude,
                        )
                        highlightObject(dgisHit.item.source as? DgisSource, mapObj.id)
                        onMapTapped(MapTapTarget.DirectoryMapObject(mapObj.id, point))
                        return@connect
                    }
                    clearHighlight()
                    onMapTapped(MapTapTarget.Empty)
                }
                val cameraConnection = readyMap.camera.changed.connect { change ->
                    if (isPreloadingTiles) return@connect
                    if (CameraChangeReason.STATE in change.changeReasons) {
                        val busy = readyMap.camera.state == CameraState.BUSY
                        if (busy) {
                            isCameraBusy = true
                            lastCameraBusyMs = System.currentTimeMillis()
                            onUserCameraDrag()
                        } else if (isCameraBusy) {
                            isCameraBusy = false
                            lastCameraBusyMs = System.currentTimeMillis()
                        }
                    }
                    if (CameraChangeReason.POSITION !in change.changeReasons) return@connect
                    val position = readyMap.camera.position
                    zoomLevel = position.zoom.value
                    bearingDegrees = position.bearing.value.toFloat()
                    tiltDegrees = position.tilt.value
                    val point = position.point
                    if (!uralskBounds.contains(point)) {
                        readyMap.camera.position = CameraPosition(
                            boundedPoint(point.latitude.value, point.longitude.value),
                            position.zoom,
                            position.tilt,
                            position.bearing,
                        )
                    }
                    if (markersVisible != shouldShowMarkers(position.zoom.value)) updateMarkers()
                }
                val loadingConnection = readyMap.dataLoadingStateChannel.connect { state ->
                    dataLoading = (state == MapDataLoadingState.LOADING)
                    if (state == MapDataLoadingState.LOADED) {
                        loadFailed = false
                        currentDataLoadDeferred?.complete(Unit)
                    }
                }
                disconnectObservers = {
                    tapConnection.close()
                    cameraConnection.close()
                    loadingConnection.close()
                }

                // Контроллер 2GIS успешно запущен: не сбрасываем живую карту по таймеру
                // во время просмотра/перемещения пользователем на медленной сети.
                loadFailed = false
                updateMarkers()
                updateOverlays()
                pendingFocus?.let(::focus)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("UralskMap", "Unable to start map: ${error.javaClass.simpleName}")
                loadFailed = true
            }
        }
    }

    private fun highlightObject(source: DgisSource?, objectId: DgisObjectId) {
        clearHighlight()
        if (source != null) {
            try {
                source.setHighlighted(listOf(objectId), true)
                highlightedSource = source
                highlightedObjectId = objectId
            } catch (_: Exception) {
                // Ignore if source does not support highlighting
            }
        }
    }

    fun clearHighlight() {
        val prevSource = highlightedSource
        val prevId = highlightedObjectId
        if (prevSource != null && prevId != null) {
            try {
                prevSource.setHighlighted(listOf(prevId), false)
            } catch (_: Exception) {
                // Ignore cleanup failure
            }
        }
        highlightedSource = null
        highlightedObjectId = null
    }

    fun setDarkTheme(dark: Boolean) {
        if (darkMap == dark) return
        darkMap = dark
        map?.appearance = mapAppearance()
        updateOverlays()
    }

    fun cacheSizeBytes(): Long = try {
        HttpCacheManager.get(sdkContext)?.currentSize ?: 0L
    } catch (_: Exception) {
        0L
    }

    /**
     * Проходит по сетке районов Уральска на обзорном и детальном масштабах,
     * чтобы 2GIS SDK записал векторные тайлы всего города в постоянный дисковый кэш.
     */
    suspend fun preloadUralskTiles(
        onProgress: (done: Int, total: Int, cacheBytes: Long) -> Unit,
    ): Boolean {
        val readyMap = map ?: return false
        if (isPreloadingTiles) return false
        val savedPosition = readyMap.camera.position
        val waypoints = buildList {
            // 1. Обзор всего Уральска
            add(INITIAL_CENTER to 11.8f)
            // 2. 4 городских квадранта
            add(GeoPoint(51.185, 51.320) to 13.2f)
            add(GeoPoint(51.185, 51.425) to 13.2f)
            add(GeoPoint(51.240, 51.320) to 13.2f)
            add(GeoPoint(51.240, 51.425) to 13.2f)
            // 3. Детальная сетка 4×4 по всем основным районам Уральска
            val lats = listOf(51.170, 51.198, 51.226, 51.254)
            val lons = listOf(51.300, 51.348, 51.396, 51.444)
            for (lat in lats) {
                for (lon in lons) {
                    add(GeoPoint(lat, lon) to 15.0f)
                }
            }
        }
        isPreloadingTiles = true
        try {
            onProgress(0, waypoints.size, cacheSizeBytes())
            for ((index, pair) in waypoints.withIndex()) {
                val (point, targetZoom) = pair
                val waiter = CompletableDeferred<Unit>()
                currentDataLoadDeferred = waiter
                readyMap.camera.position = CameraPosition(
                    point,
                    Zoom(targetZoom),
                    Tilt(0f),
                    Bearing(0.0),
                )
                delay(160L)
                withTimeoutOrNull(2_000L) { waiter.await() }
                delay(140L)
                onProgress(index + 1, waypoints.size, cacheSizeBytes())
            }
            return true
        } finally {
            currentDataLoadDeferred = null
            isPreloadingTiles = false
            readyMap.camera.position = savedPosition
            zoomLevel = savedPosition.zoom.value
            bearingDegrees = savedPosition.bearing.value.toFloat()
            tiltDegrees = savedPosition.tilt.value
        }
    }

    private fun mapAppearance() = MapAppearance(
        Fixed(if (darkMap) MapTheme.defaultDarkTheme else MapTheme.defaultTheme),
    )

    fun zoomBy(delta: Float) {
        val camera = map?.camera ?: return
        val position = camera.position
        val zoom = (position.zoom.value + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
        camera.position = CameraPosition(position.point, Zoom(zoom), position.tilt, position.bearing)
        zoomLevel = zoom
    }

    fun showPlaces(newPlaces: List<Place>, newSelectedId: String?, isFiltered: Boolean) {
        if (places == newPlaces && selectedId == newSelectedId && filtered == isFiltered) return
        places = newPlaces
        selectedId = newSelectedId
        filtered = isFiltered
        updateMarkers()
    }

    fun setUserLocation(point: GeoPoint?) {
        userLocation = point
        updateOverlays()
    }

    fun setUserHeading(headingDeg: Float?) {
        val prev = userHeadingDeg
        if (headingDeg == null) {
            if (prev != null) {
                userHeadingDeg = null
                updateOverlays()
            }
            return
        }
        val normalized = ((headingDeg % 360f) + 360f) % 360f
        val now = System.currentTimeMillis()
        val delta = if (prev == null) 360f else kotlin.math.abs(((normalized - prev + 540f) % 360f) - 180f)
        if (delta >= 3f && (now - lastHeadingRenderMs >= 110L || prev == null)) {
            userHeadingDeg = normalized
            lastHeadingRenderMs = now
            if (userLocation != null && navPoint == null) {
                updateOverlays()
            }
        }
    }

    fun setCompassFollowCamera(
        point: GeoPoint,
        headingDeg: Float,
        tiltDeg: Float = 38f,
    ) {
        val camera = map?.camera ?: return
        val currentZoom = camera.position.zoom.value.coerceAtLeast(16.0f).coerceAtMost(MAX_ZOOM)
        val normalizedBearing = ((headingDeg.toDouble() % 360.0) + 360.0) % 360.0
        camera.move(
            CameraPosition(
                boundedPoint(point.latitude.value, point.longitude.value),
                Zoom(currentZoom),
                Tilt(tiltDeg.coerceIn(0f, 55f)),
                Bearing(normalizedBearing),
            ),
            Duration.ofMilliseconds(220L),
            CameraAnimationType.LINEAR,
        )
    }

    fun toggle3dTiltPreview() {
        val camera = map?.camera ?: return
        val pos = camera.position
        val nextTilt = if (pos.tilt.value > 15f) 0f else 42f
        val nextZoom = if (nextTilt > 0f) pos.zoom.value.coerceAtLeast(15.8f) else pos.zoom.value
        camera.move(
            CameraPosition(pos.point, Zoom(nextZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)), Tilt(nextTilt), pos.bearing),
            Duration.ofMilliseconds(400L),
            CameraAnimationType.DEFAULT,
        )
    }

    fun showRoute(route: WalkingRoute?, badgeText: String?, fitCamera: Boolean = true) {
        activeRoute = route
        activeRouteLabel = badgeText
        updateOverlays()
        if (fitCamera && route != null && route.points.size >= 2) {
            focusPoints(route.points)
        }
    }

    fun focus(place: Place) {
        val currentMap = map
        if (currentMap == null) {
            pendingFocus = place
            return
        }
        pendingFocus = null
        val targetZoom = maxOf(currentMap.camera.position.zoom.value, 16f).coerceAtMost(18f)
        currentMap.camera.move(CameraPosition(boundedPoint(place.latitude, place.longitude), Zoom(targetZoom)))
    }

    fun focusPoint(point: GeoPoint, zoom: Float = 15.5f) {
        pendingFocus = null
        val currentMap = map ?: return
        currentMap.camera.move(
            CameraPosition(boundedPoint(point.latitude.value, point.longitude.value), Zoom(zoom)),
        )
    }

    private fun focusPoints(points: List<GeoPoint>) {
        val camera = map?.camera ?: return
        val bounded = points.map { boundedPoint(it.latitude.value, it.longitude.value) }
        val minLat = bounded.minOf { it.latitude.value }
        val maxLat = bounded.maxOf { it.latitude.value }
        val minLon = bounded.minOf { it.longitude.value }
        val maxLon = bounded.maxOf { it.longitude.value }
        val latPad = ((maxLat - minLat) * 0.25).coerceAtLeast(0.003)
        val lonPad = ((maxLon - minLon) * 0.25).coerceAtLeast(0.004)
        val bounds = ComplexGeometry(
            listOf(
                PointGeometry(boundedPoint(minLat - latPad, minLon - lonPad)),
                PointGeometry(boundedPoint(maxLat + latPad, maxLon + lonPad)),
            ),
        )
        camera.move(calcPosition(camera, bounds))
    }

    fun resetOrientation() {
        val camera = map?.camera ?: return
        val pos = camera.position
        camera.move(
            CameraPosition(pos.point, pos.zoom, Tilt(0f), Bearing(0.0)),
            Duration.ofMilliseconds(400L),
            CameraAnimationType.DEFAULT,
        )
    }

    fun setNavigationMarker(point: GeoPoint?, bearingDeg: Double) {
        navPoint = point
        navBearingDeg = bearingDeg
        updateOverlays()
    }

    fun setNavigationCamera(
        point: GeoPoint,
        bearingDeg: Double,
        zoom: Float = 17.5f,
        tiltDeg: Float = 48f,
        animateMs: Long = 550L,
    ) {
        val camera = map?.camera ?: return
        val clampedZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val clampedTilt = tiltDeg.coerceIn(0f, 60f)
        val normalizedBearing = ((bearingDeg % 360.0) + 360.0) % 360.0
        camera.move(
            CameraPosition(
                boundedPoint(point.latitude.value, point.longitude.value),
                Zoom(clampedZoom),
                Tilt(clampedTilt),
                Bearing(normalizedBearing),
            ),
            Duration.ofMilliseconds(animateMs),
            CameraAnimationType.LINEAR,
        )
    }

    fun exitNavigationCamera(route: WalkingRoute?) {
        navPoint = null
        updateOverlays()
        val camera = map?.camera ?: return
        if (route != null && route.points.size >= 2) {
            focusPoints(route.points)
        } else {
            val pos = camera.position
            camera.move(
                CameraPosition(pos.point, Zoom(pos.zoom.value.coerceAtMost(15.5f)), Tilt(0f), Bearing(0.0)),
                Duration.ofMilliseconds(450L),
                CameraAnimationType.DEFAULT,
            )
        }
    }

    fun moveToCity() {
        pendingFocus = null
        val camera = map?.camera ?: return
        val bounds = ComplexGeometry(
            listOf(
                PointGeometry(uralskCityViewportBounds.southWestPoint),
                PointGeometry(uralskCityViewportBounds.northEastPoint),
            ),
        )
        val target = calcPosition(camera, bounds)
        camera.move(
            CameraPosition(target.point, target.zoom, Tilt(0f), Bearing(0.0)),
            Duration.ofMilliseconds(500L),
            CameraAnimationType.DEFAULT,
        )
    }

    override fun onDestroy(owner: LifecycleOwner) {
        releaseMap()
        markerImages.clear()
        userLocationImage = null
        userLocationBeamImage = null
        navArrowImage = null
        routePointImage = null
        busStopDotImage = null
        directionChevronImage = null
    }

    private fun releaseMap() {
        clearHighlight()
        loadJob?.cancel()
        loadJob = null
        disconnectObservers()
        disconnectObservers = {}
        markerManager?.removeAll()
        markerManager?.close()
        markerManager = null
        overlayManager?.removeAll()
        overlayManager?.close()
        overlayManager = null
        map = null
        zoomLevel = null
        view.setMapControllerViewModel(null)
        controllerModel?.close()
        controllerModel = null
    }

    private fun boundedPoint(latitude: Double, longitude: Double): GeoPoint {
        val southWest = uralskBounds.southWestPoint
        val northEast = uralskBounds.northEastPoint
        return GeoPoint(
            latitude.coerceIn(southWest.latitude.value, northEast.latitude.value),
            longitude.coerceIn(southWest.longitude.value, northEast.longitude.value),
        )
    }

    private fun shouldShowMarkers(zoom: Float) = filtered || selectedId != null || zoom >= 13f

    private fun updateMarkers() {
        val manager = markerManager ?: return
        val zoom = map?.camera?.position?.zoom?.value ?: return
        markersVisible = shouldShowMarkers(zoom)
        manager.removeAll()
        if (!markersVisible) return
        val markers = places.sortedBy { it.id == selectedId }.map { place ->
            val selected = place.id == selectedId
            val icon = markerImages.getOrPut(place.category) {
                imageFromBitmap(sdkContext, markerBitmap(place.category))
            }
            Marker(
                MarkerOptions(
                    position = GeoPointWithElevation(Latitude(place.latitude), Longitude(place.longitude)),
                    icon = icon,
                    iconWidth = LogicalPixel(if (selected) 40f else 28f),
                    userData = place.id,
                    animatedAppearance = false,
                    suppressOnOverlap = !selected,
                ),
            )
        }
        manager.addObjects(markers)
    }

    private fun updateOverlays() {
        val manager = overlayManager ?: return
        manager.removeAll()
        val objects = mutableListOf<SimpleMapObject>()

        val route = activeRoute
        if (route != null && route.points.size >= 2) {
            val isBus = route.mode == RouteTransportMode.BUS
            val busHex = route.busRouteOverlay?.badgeColorHex ?: route.busTrip?.route?.badgeColorHex
            val parsedBusColor = busHex?.let {
                try {
                    Color.parseColor(it)
                } catch (_: Exception) {
                    null
                }
            }
            val outlineColor = if (darkMap) DgisColor(0xCC062127.toInt()) else DgisColor(0xEEFFFFFF.toInt())
            val mainColor = when {
                isBus && parsedBusColor != null -> DgisColor(parsedBusColor)
                isBus -> DgisColor(0xFF16A34A.toInt())
                darkMap -> DgisColor(0xFF1CF2F6.toInt())
                else -> DgisColor(0xFF00B4D8.toInt())
            }
            objects += Polyline(
                PolylineOptions(
                    points = route.points,
                    width = LogicalPixel(if (isBus) 9.5f else 8.5f),
                    color = outlineColor,
                    zIndex = ZIndex(4),
                ),
            )
            objects += Polyline(
                PolylineOptions(
                    points = route.points,
                    width = LogicalPixel(if (isBus) 6.0f else 5.5f),
                    color = mainColor,
                    zIndex = ZIndex(5),
                ),
            )

            // Для автобусных маршрутов рисуем стрелки направления движения и маркеры остановок
            if (isBus && route.points.size >= 6) {
                val chevron = directionChevronImage ?: imageFromBitmap(sdkContext, directionChevronBitmap()).also {
                    directionChevronImage = it
                }
                val chevronSlots = 5
                for (slot in 1..chevronSlots) {
                    val idx = ((route.points.lastIndex) * slot) / (chevronSlots + 1)
                    if (idx in 0 until route.points.lastIndex) {
                        val p1 = route.points[idx]
                        val p2 = route.points[idx + 1]
                        val dir = RouteEngine.bearingDegrees(p1, p2)
                        objects += Marker(
                            MarkerOptions(
                                position = GeoPointWithElevation(p1.latitude, p1.longitude),
                                icon = chevron,
                                iconMapDirection = MapDirection(dir),
                                iconWidth = LogicalPixel(18f),
                                zIndex = ZIndex(6),
                                animatedAppearance = false,
                            ),
                        )
                    }
                }
            }

            if (route.busStopsOnMap.isNotEmpty()) {
                val stopDot = busStopDotImage ?: imageFromBitmap(sdkContext, busStopPinBitmap()).also {
                    busStopDotImage = it
                }
                route.busStopsOnMap.forEach { stop ->
                    objects += Marker(
                        MarkerOptions(
                            position = GeoPointWithElevation(Latitude(stop.latitude), Longitude(stop.longitude)),
                            icon = stopDot,
                            iconWidth = LogicalPixel(18f),
                            zIndex = ZIndex(7),
                            animatedAppearance = false,
                        ),
                    )
                }
            }

            val endpointIcon = routePointImage ?: imageFromBitmap(sdkContext, routePinBitmap()).also {
                routePointImage = it
            }
            val start = route.points.first()
            val end = route.points.last()
            objects += Marker(
                MarkerOptions(
                    position = GeoPointWithElevation(start.latitude, start.longitude),
                    icon = endpointIcon,
                    iconWidth = LogicalPixel(18f),
                    zIndex = ZIndex(6),
                    animatedAppearance = false,
                ),
            )
            objects += Marker(
                MarkerOptions(
                    position = GeoPointWithElevation(end.latitude, end.longitude),
                    icon = endpointIcon,
                    iconWidth = LogicalPixel(22f),
                    zIndex = ZIndex(6),
                    animatedAppearance = false,
                ),
            )

            val label = activeRouteLabel
            if (!label.isNullOrBlank()) {
                val mid = route.points[route.points.size / 2]
                val badge = routeBadgeBitmap(label, darkMap)
                objects += Marker(
                    MarkerOptions(
                        position = GeoPointWithElevation(mid.latitude, mid.longitude),
                        icon = imageFromBitmap(sdkContext, badge),
                        iconWidth = LogicalPixel((badge.width / 2.2f).coerceIn(96f, 175f)),
                        zIndex = ZIndex(7),
                        animatedAppearance = false,
                    ),
                )
            }
        }

        val activeNavPoint = navPoint
        if (activeNavPoint != null && uralskBounds.contains(activeNavPoint)) {
            val arrow = navArrowImage ?: imageFromBitmap(sdkContext, navArrowBitmap()).also {
                navArrowImage = it
            }
            objects += Marker(
                MarkerOptions(
                    position = GeoPointWithElevation(activeNavPoint.latitude, activeNavPoint.longitude),
                    icon = arrow,
                    iconMapDirection = MapDirection(navBearingDeg),
                    iconWidth = LogicalPixel(44f),
                    zIndex = ZIndex(9),
                    animatedAppearance = false,
                ),
            )
        } else {
            val location = userLocation
            if (location != null && uralskBounds.contains(location)) {
                val heading = userHeadingDeg
                if (heading != null) {
                    val beam = userLocationBeamImage ?: imageFromBitmap(sdkContext, userLocationBeamBitmap()).also {
                        userLocationBeamImage = it
                    }
                    objects += Marker(
                        MarkerOptions(
                            position = GeoPointWithElevation(location.latitude, location.longitude),
                            icon = beam,
                            iconMapDirection = MapDirection(heading.toDouble()),
                            iconWidth = LogicalPixel(74f),
                            zIndex = ZIndex(8),
                            animatedAppearance = false,
                        ),
                    )
                } else {
                    val dot = userLocationImage ?: imageFromBitmap(sdkContext, userLocationBitmap()).also {
                        userLocationImage = it
                    }
                    objects += Marker(
                        MarkerOptions(
                            position = GeoPointWithElevation(location.latitude, location.longitude),
                            icon = dot,
                            iconWidth = LogicalPixel(30f),
                            zIndex = ZIndex(8),
                            animatedAppearance = false,
                        ),
                    )
                }
            }
        }

        if (objects.isNotEmpty()) {
            manager.addObjects(objects)
        }
    }

    private fun markerBitmap(category: PlaceCategory): Bitmap {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawCircle(32f, 32f, 30f, paint)
        paint.color = Color.parseColor(category.markerColor)
        canvas.drawCircle(32f, 32f, 26f, paint)
        activity.getDrawable(category.iconResource)?.apply {
            setBounds(15, 15, 49, 49)
            draw(canvas)
        }
        return bitmap
    }

    private fun userLocationBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.argb(65, 28, 180, 246)
        canvas.drawCircle(40f, 40f, 36f, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(40f, 40f, 21f, paint)
        paint.color = Color.parseColor("#1D8CF8")
        canvas.drawCircle(40f, 40f, 15f, paint)
        return bitmap
    }

    /**
     * Синяя точка пользователя с конусом направления взгляда (как в 2ГИС).
     * Конус направлен вверх (0° = север), далее поворачивается через MapDirection(heading).
     */
    private fun userLocationBeamBitmap(): Bitmap {
        val size = 180
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f

        val beamRadius = 82f
        val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy,
                beamRadius,
                intArrayOf(
                    Color.argb(145, 29, 140, 248),
                    Color.argb(70, 29, 140, 248),
                    Color.argb(0, 29, 140, 248),
                ),
                floatArrayOf(0.18f, 0.58f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }
        val oval = RectF(cx - beamRadius, cy - beamRadius, cx + beamRadius, cy + beamRadius)
        // -90° = вверх (север); рисуем веер шириной 66° (-123°.. -57°)
        canvas.drawArc(oval, -123f, 66f, true, beamPaint)

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 29, 140, 248)
        }
        canvas.drawCircle(cx, cy, 29f, haloPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        canvas.drawCircle(cx, cy, 20f, ringPaint)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1D8CF8")
        }
        canvas.drawCircle(cx, cy, 14f, corePaint)
        return bitmap
    }

    private fun busStopPinBitmap(): Bitmap {
        val size = 56
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        canvas.drawCircle(28f, 28f, 24f, paint)
        paint.color = Color.parseColor("#2563EB")
        canvas.drawCircle(28f, 28f, 18f, paint)
        paint.color = Color.WHITE
        canvas.drawRoundRect(RectF(19f, 18f, 37f, 34f), 4f, 4f, paint)
        paint.color = Color.parseColor("#2563EB")
        canvas.drawRect(22f, 21f, 34f, 27f, paint)
        canvas.drawCircle(23f, 31f, 2f, paint)
        canvas.drawCircle(33f, 31f, 2f, paint)
        return bitmap
    }

    private fun directionChevronBitmap(): Bitmap {
        val size = 52
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F766E") }
        canvas.drawCircle(26f, 26f, 22f, bg)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawCircle(26f, 26f, 20.5f, stroke)
        val arrow = android.graphics.Path().apply {
            moveTo(26f, 13f)
            lineTo(36f, 32f)
            lineTo(26f, 27f)
            lineTo(16f, 32f)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawPath(arrow, fill)
        return bitmap
    }

    private fun navArrowBitmap(): Bitmap {
        val size = 112
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 11, 168, 102)
        }
        canvas.drawCircle(cx, cy, 48f, haloPaint)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        canvas.drawCircle(cx, cy, 34f, circlePaint)

        val arrowPath = android.graphics.Path().apply {
            moveTo(cx, 20f)
            lineTo(cx + 22f, 76f)
            lineTo(cx, 64f)
            lineTo(cx - 22f, 76f)
            close()
        }
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B9E59")
            style = Paint.Style.FILL
        }
        canvas.drawPath(arrowPath, arrowPaint)
        return bitmap
    }

    private fun routePinBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        canvas.drawCircle(24f, 24f, 22f, paint)
        paint.color = Color.parseColor("#00B4D8")
        canvas.drawCircle(24f, 24f, 16f, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(24f, 24f, 6f, paint)
        return bitmap
    }

    private fun routeBadgeBitmap(text: String, dark: Boolean): Bitmap {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#062127") else Color.parseColor("#042A36")
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textWidth = textPaint.measureText(text)
        val horizontalPadding = 28f
        val width = (textWidth + horizontalPadding * 2).toInt().coerceAtLeast(140)
        val height = 58
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(2f, 2f, width - 2f, height - 2f)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.parseColor("#1CF2F6") else Color.parseColor("#2BE4EE")
        }
        canvas.drawRoundRect(rect, 28f, 28f, fillPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.WHITE
        }
        canvas.drawRoundRect(rect, 28f, 28f, borderPaint)
        val baseline = (height / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(text, horizontalPadding, baseline, textPaint)
        return bitmap
    }

    companion object {
        const val MIN_ZOOM = 9.5f
        const val MAX_ZOOM = 19f
        const val CAMERA_STATE_KEY = "uralsk-map-camera"
        const val MAP_TIMEOUT_MS = 20_000L
        val INITIAL_CENTER = GeoPoint(51.2095, 51.3712)
    }
}

internal val PlaceCategory.iconResource get() = when (this) {
    PlaceCategory.FOOD -> R.drawable.ic_food
    PlaceCategory.LEISURE -> R.drawable.ic_leisure
    PlaceCategory.ATTRACTION -> R.drawable.ic_attraction
    PlaceCategory.PHARMACY -> R.drawable.ic_pharmacy
    PlaceCategory.STOP -> R.drawable.ic_stop
    PlaceCategory.OTHER -> android.R.drawable.ic_menu_mylocation
}

internal val PlaceCategory.markerColor get() = when (this) {
    PlaceCategory.FOOD -> "#C85A32"
    PlaceCategory.LEISURE -> "#00A896"
    PlaceCategory.ATTRACTION -> "#7A5AF8"
    PlaceCategory.PHARMACY -> "#10B981"
    PlaceCategory.STOP -> "#3B82F6"
    PlaceCategory.OTHER -> "#4A607A"
}
