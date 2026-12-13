package kz.uralsk.citymap

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kz.uralsk.citymap.data.BusRouteInfo
import kz.uralsk.citymap.data.CityGuideDatabase
import kz.uralsk.citymap.data.DgisCatalog
import kz.uralsk.citymap.data.DgisReviewsClient
import kz.uralsk.citymap.data.DgisReviewsResult
import kz.uralsk.citymap.data.DistanceFilter
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.PlaceCategory
import kz.uralsk.citymap.data.PriceLevel
import kz.uralsk.citymap.data.StopBusArrival
import kz.uralsk.citymap.data.UralskTransitCatalog
import kz.uralsk.citymap.data.uralskBounds
import kz.uralsk.citymap.security.SecurityVault
import ru.dgis.sdk.coordinates.GeoPoint

private const val DGIS_SOURCE_URL = "https://2gis.kz/uralsk"

private enum class GuidePage(@StringRes val title: Int) {
    SETTINGS(R.string.settings),
    NOTIFICATIONS(R.string.notifications),
    REVIEWS(R.string.my_reviews),
    AUTH(R.string.auth_title),
}

private enum class GuideDialog {
    THEME,
    LANGUAGE,
    OFFLINE,
    PROFILE_EDIT,
    LOCATION_RATIONALE,
    LOCATION_SETTINGS,
    AUTH_REQUIRED_REVIEW,
}

@Composable
internal fun CityScreen(
    cityMap: UralskMap,
    catalog: DgisCatalog,
    database: CityGuideDatabase,
    preferences: GuidePreferences,
    onDarkChanged: (Boolean) -> Unit,
    onLanguageChanged: (GuideLanguage) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val focus = LocalFocusManager.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val isNetworkOnline by rememberIsOnline()
    val offlineMapState = remember { OfflineMapState() }

    var showSplash by rememberSaveable { mutableStateOf(true) }
    val authStore = remember(context, database) { AuthStore(context, database) }
    var currentAccount by remember { mutableStateOf(authStore.currentAccount()) }
    var registeredUsersCount by remember { mutableIntStateOf(authStore.registeredUsersCount()) }
    var authRegisterMode by rememberSaveable { mutableStateOf(false) }

    var theme by remember { mutableStateOf(preferences.theme) }
    var profileName by remember { mutableStateOf(preferences.profileName) }
    var offlinePreferred by remember { mutableStateOf(preferences.offlinePreferred) }
    var useOfflineScheme by rememberSaveable { mutableStateOf(false) }
    var mapCacheMb by remember { mutableStateOf(cityMap.cacheSizeBytes() / (1024f * 1024f)) }
    var preloadState by remember { mutableStateOf<MapPreloadState?>(null) }
    var preloadJob by remember { mutableStateOf<Job?>(null) }
    var showUncachedOfflineHint by remember { mutableStateOf(false) }
    var offlineCount by remember { mutableIntStateOf(0) }
    var cachedReviewsCount by remember { mutableIntStateOf(0) }
    var favoritePlaces by remember { mutableStateOf(preferences.favoritePlaces) }
    var reviews by remember { mutableStateOf<List<UserReview>>(emptyList()) }
    var notices by remember { mutableStateOf(preferences.notices) }
    var hasUnreadNotices by rememberSaveable { mutableStateOf(false) }

    var tab by rememberSaveable { mutableStateOf(GuideTab.MAP) }
    var page by rememberSaveable { mutableStateOf<GuidePage?>(null) }
    var dialog by remember { mutableStateOf<GuideDialog?>(null) }
    var reviewingPlace by remember { mutableStateOf<Place?>(null) }
    var pendingReviewPlace by remember { mutableStateOf<Place?>(null) }
    var lastReviewTimestamp by remember { mutableStateOf(0L) }

    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<PlaceCategory?>(null) }
    var priceFilter by rememberSaveable { mutableStateOf<PriceLevel?>(null) }
    var distanceFilter by rememberSaveable { mutableStateOf(DistanceFilter.ANY) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var listOpen by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCache by remember { mutableStateOf<Place?>(null) }
    var loadingTappedPlace by remember { mutableStateOf(false) }
    var tapLookupJob by remember { mutableStateOf<Job?>(null) }
    var dgisReviews by remember { mutableStateOf<DgisReviewsResult?>(null) }
    var loadingReviews by remember { mutableStateOf(false) }
    var loadingMoreReviews by remember { mutableStateOf(false) }
    var buildingOrgs by remember { mutableStateOf<List<Place>>(emptyList()) }
    var results by remember { mutableStateOf<PlaceResults>(PlaceResults.Loading) }
    var searchRetry by remember { mutableIntStateOf(0) }

    var activeRoute by remember { mutableStateOf<WalkingRoute?>(null) }
    var routeMode by remember { mutableStateOf(RouteTransportMode.WALK) }
    var isNavigating by remember { mutableStateOf(false) }
    var lastRouteWaypoints by remember { mutableStateOf<List<GeoPoint>>(emptyList()) }
    var buildingRoute by remember { mutableStateOf(false) }
    var openingWalk by remember { mutableStateOf<CityWalk?>(null) }
    var loadingBusNumber by remember { mutableStateOf<String?>(null) }
    var busCatalogVersion by remember { mutableIntStateOf(0) }
    var stopArrivals by remember { mutableStateOf<List<StopBusArrival>>(emptyList()) }
    var loadingStopArrivals by remember { mutableStateOf(false) }
    var openRoutesOnBuses by rememberSaveable { mutableStateOf(true) }

    var permissionVersion by remember { mutableIntStateOf(0) }
    var userLocation by remember { mutableStateOf<GeoPoint?>(null) }
    var liveLocation by remember { mutableStateOf<LiveLocation?>(null) }
    var pendingCenterOnLocation by remember { mutableStateOf(false) }
    var compassFollowActive by remember { mutableStateOf(false) }
    var locationCenteredOnce by remember { mutableStateOf(false) }

    val compassState = rememberCompassState(enabled = tab == GuideTab.MAP && page == null)

    val effectiveOffline = offlinePreferred || !isNetworkOnline

    val locationGranted = remember(permissionVersion) {
        LocationHelper.hasLocationPermission(context)
    }

    val dark = when (theme) {
        GuideTheme.SYSTEM -> isSystemInDarkTheme()
        GuideTheme.LIGHT -> false
        GuideTheme.DARK -> true
    }
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val searchText = query.trim()

    val referencePoint = remember(userLocation) {
        val current = userLocation
        if (current != null && uralskBounds.contains(current)) current else RouteEngine.URALSK_CENTER
    }

    val rawPlaces = (results as? PlaceResults.Ready)?.places.orEmpty()
    val filteredPlaces = remember(rawPlaces, priceFilter, distanceFilter, referencePoint) {
        val maxDist = distanceFilter.maxMeters
        val matching = rawPlaces.filter { place ->
            val priceOk = priceFilter == null || place.priceLevel == priceFilter
            val distOk = maxDist == null || RouteEngine.distanceMeters(
                referencePoint.latitude.value,
                referencePoint.longitude.value,
                place.latitude,
                place.longitude,
            ) <= maxDist
            priceOk && distOk
        }
        if (distanceFilter == DistanceFilter.NEAREST) {
            // От самого ближайшего до самого дальнего (как в 2ГИС)
            matching.sortedBy { place ->
                RouteEngine.distanceMeters(
                    referencePoint.latitude.value,
                    referencePoint.longitude.value,
                    place.latitude,
                    place.longitude,
                )
            }
        } else {
            // Совпадения по отзывам выше, внутри групп — от ближайшего к дальнему
            matching.sortedWith(
                compareBy<Place> { it.matchedReviewSnippet == null }.thenBy { place ->
                    RouteEngine.distanceMeters(
                        referencePoint.latitude.value,
                        referencePoint.longitude.value,
                        place.latitude,
                        place.longitude,
                    )
                },
            )
        }
    }
    val filteredResults = remember(results, filteredPlaces) {
        when (results) {
            is PlaceResults.Ready -> PlaceResults.Ready(filteredPlaces)
            else -> results
        }
    }

    val favoriteIds = remember(favoritePlaces) { favoritePlaces.map(Place::id).toSet() }
    val selectedPlace = selectedCache?.takeIf { it.id == selectedId }
        ?: filteredPlaces.firstOrNull { it.id == selectedId }
        ?: rawPlaces.firstOrNull { it.id == selectedId }
        ?: favoritePlaces.firstOrNull { it.id == selectedId }

    val myReviews = remember(reviews, currentAccount) {
        val uid = currentAccount?.id ?: return@remember emptyList()
        reviews.filter { it.userId == uid }
    }

    fun message(@StringRes text: Int) {
        scope.launch { snackbar.showSnackbar(context.getString(text)) }
    }

    fun openLink(url: String): Boolean {
        if (!SecurityVault.isSafeExternalUrl(url)) {
            message(R.string.link_failed)
            return false
        }
        return try {
            uri.openUri(url)
            true
        } catch (_: IllegalArgumentException) {
            message(R.string.link_failed)
            false
        }
    }

    fun deleteOwnReview(review: UserReview) {
        val account = currentAccount ?: return
        if (review.userId != account.id) return
        reviews = reviews.filterNot { it.id == review.id }
        scope.launch(Dispatchers.IO) {
            database.deleteUserReviewByOwner(review.id, account.id)
        }
        message(R.string.review_deleted)
    }

    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            message(R.string.link_failed)
        }
    }

    fun addNotice(notice: GuideNotice) {
        notices = (listOf(notice) + notices).take(30)
        preferences.notices = notices
        hasUnreadNotices = true
    }

    fun toggleCompassFollow() {
        if (compassFollowActive) {
            compassFollowActive = false
            cityMap.resetOrientation()
            message(R.string.compass_mode_off)
        } else {
            val heading = compassState.headingDegrees
            if (heading != null) {
                compassFollowActive = true
                cityMap.setCompassFollowCamera(referencePoint, heading)
                message(R.string.compass_mode_on)
            } else {
                cityMap.toggle3dTiltPreview()
                message(R.string.compass_no_sensor)
            }
        }
    }

    fun handleCompassButtonClick() {
        if (compassFollowActive) {
            compassFollowActive = false
            cityMap.resetOrientation()
            message(R.string.compass_mode_off)
            return
        }
        val isRotatedOrTilted = kotlin.math.abs(cityMap.bearingDegrees) > 2f || cityMap.tiltDegrees > 2f
        if (isRotatedOrTilted) {
            cityMap.resetOrientation()
        } else {
            toggleCompassFollow()
        }
    }

    fun centerOnUserLocation() {
        val latest = LocationHelper.getLastKnownGeoPoint(context) ?: userLocation
        if (latest != null) {
            userLocation = latest
            cityMap.setUserLocation(latest)
            if (uralskBounds.contains(latest)) {
                if (locationCenteredOnce) {
                    toggleCompassFollow()
                } else {
                    compassFollowActive = false
                    locationCenteredOnce = true
                    cityMap.focusPoint(latest, 16.0f)
                    offlineMapState.focusPoint(latest, 15.2f)
                }
            } else {
                compassFollowActive = false
                locationCenteredOnce = false
                cityMap.focusPoint(RouteEngine.URALSK_CENTER, 13.8f)
                offlineMapState.focusPoint(RouteEngine.URALSK_CENTER, 13.8f)
                message(R.string.location_outside_city)
            }
        } else {
            if (locationCenteredOnce) {
                toggleCompassFollow()
            } else {
                locationCenteredOnce = true
                cityMap.focusPoint(RouteEngine.URALSK_CENTER, 15.0f)
                offlineMapState.focusPoint(RouteEngine.URALSK_CENTER, 14.5f)
                message(R.string.location_unavailable)
            }
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        permissionVersion++
        val granted = (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) ||
            (grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true) ||
            LocationHelper.hasLocationPermission(context)
        if (granted) {
            if (pendingCenterOnLocation) {
                pendingCenterOnLocation = false
                centerOnUserLocation()
            } else {
                val point = LocationHelper.getLastKnownGeoPoint(context)
                if (point != null) {
                    userLocation = point
                    cityMap.setUserLocation(point)
                }
            }
        } else {
            pendingCenterOnLocation = false
            val shouldExplain = activity != null && (
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION) ||
                    ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            if (!shouldExplain) {
                dialog = GuideDialog.LOCATION_SETTINGS
            }
        }
    }

    fun requestLocationFlow(centerAfter: Boolean) {
        if (LocationHelper.hasLocationPermission(context)) {
            if (centerAfter) centerOnUserLocation()
            return
        }
        pendingCenterOnLocation = centerAfter
        val shouldExplain = activity != null && (
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION) ||
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        if (shouldExplain) {
            dialog = GuideDialog.LOCATION_RATIONALE
        } else {
            locationLauncher.launch(LocationHelper.locationPermissions)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(locationGranted, isNavigating) {
        if (!locationGranted) {
            userLocation = null
            liveLocation = null
            cityMap.setUserLocation(null)
            return@DisposableEffect onDispose {}
        }
        val initial = LocationHelper.getLastKnownGeoPoint(context)
        if (initial != null) {
            userLocation = initial
            if (liveLocation == null) liveLocation = LiveLocation(initial)
            cityMap.setUserLocation(initial)
        }
        val stopUpdates = LocationHelper.startUpdates(
            context = context,
            fastMode = isNavigating,
            onLiveLocation = { live -> liveLocation = live },
        ) { point ->
            userLocation = point
            cityMap.setUserLocation(point)
        }
        onDispose { stopUpdates() }
    }

    LaunchedEffect(isNetworkOnline) {
        if (isNetworkOnline && cityMap.loadFailed) {
            cityMap.reload()
        }
    }

    // Обновляем живой конус направления взгляда на маркере пользователя и режим вращения по компасу
    LaunchedEffect(compassState.headingDegrees) {
        cityMap.setUserHeading(compassState.headingDegrees)
    }
    LaunchedEffect(compassFollowActive, compassState.headingDegrees, referencePoint, isNavigating, cityMap.loadFailed) {
        val heading = compassState.headingDegrees
        if (compassFollowActive && heading != null && !isNavigating && !cityMap.loadFailed) {
            cityMap.setCompassFollowCamera(referencePoint, heading)
        }
    }

    // Защита экрана авторизации от скриншотов и перехвата превью в списке недавних приложений
    DisposableEffect(page, activity) {
        val window = activity?.window
        if (page == GuidePage.AUTH) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Seed SQLite database, purge legacy anonymous guest reviews & load registered user reviews
    LaunchedEffect(catalog, database) {
        offlineCount = catalog.offlinePlacesCount()
        cachedReviewsCount = catalog.cachedReviewsCount()
        withContext(Dispatchers.IO) {
            database.migrateFavoritesIfEmpty(preferences.favoritePlaces)
            database.purgeGuestReviews()
        }
        preferences.clearLegacyReviews()
        registeredUsersCount = withContext(Dispatchers.IO) { authStore.registeredUsersCount() }
        val dbFavorites = withContext(Dispatchers.IO) { database.getFavoritePlaces() }
        val dbReviews = withContext(Dispatchers.IO) { database.getUserReviews() }
        if (dbFavorites.isNotEmpty()) {
            favoritePlaces = dbFavorites
            preferences.favoritePlaces = dbFavorites
        } else {
            val legacyIds = preferences.favorites
            if (legacyIds.isNotEmpty()) {
                val resolved = catalog.findByIds(legacyIds)
                if (resolved.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        resolved.forEach(database::addFavorite)
                    }
                    favoritePlaces = resolved.sortedBy { it.name.lowercase() }
                    preferences.favoritePlaces = favoritePlaces
                }
            }
        }
        reviews = dbReviews
    }

    // Подгружаем реальные автобусные маршруты Уральска из 2ГИС при наличии интернета
    LaunchedEffect(isNetworkOnline, offlinePreferred) {
        if (isNetworkOnline && !offlinePreferred) {
            try {
                catalog.loadRealBusRoutes(preferOffline = false)
                busCatalogVersion++
            } catch (_: Exception) {
                // Остаёмся на локальном списке при сетевом сбое
            }
        }
    }

    LaunchedEffect(selectedPlace?.id, effectiveOffline) {
        val current = selectedPlace
        if (current == null) {
            dgisReviews = null
            loadingReviews = false
            loadingMoreReviews = false
            buildingOrgs = emptyList()
            stopArrivals = emptyList()
            loadingStopArrivals = false
            return@LaunchedEffect
        }
        loadingReviews = true
        loadingMoreReviews = false
        dgisReviews = null
        buildingOrgs = emptyList()
        stopArrivals = if (current.category == PlaceCategory.STOP) {
            UralskTransitCatalog.arrivalsForStop(current)
        } else {
            emptyList()
        }
        loadingStopArrivals = current.category == PlaceCategory.STOP
        try {
            val resolved = if (current.id.all(Char::isDigit) || effectiveOffline) {
                current
            } else {
                catalog.resolveDgisPlace(current, preferOffline = false)?.also { upgraded ->
                    selectedCache = upgraded
                    selectedId = upgraded.id
                } ?: current
            }
            val point = GeoPoint(resolved.latitude, resolved.longitude)
            val stopJob = scope.launch {
                if (resolved.category == PlaceCategory.STOP) {
                    try {
                        stopArrivals = catalog.fetchRealStopRoutes(resolved, preferOffline = effectiveOffline)
                        busCatalogVersion++
                    } finally {
                        loadingStopArrivals = false
                    }
                } else {
                    loadingStopArrivals = false
                }
            }
            val orgsJob = scope.launch {
                buildingOrgs = catalog.findOrganizationsAt(
                    point,
                    excludeId = resolved.id,
                    preferOffline = effectiveOffline,
                )
            }
            val avgCheckJob = scope.launch {
                if (!effectiveOffline && resolved.id.all(Char::isDigit)) {
                    val realCheck = DgisReviewsClient.fetchAverageCheck(resolved.id)
                    if (!realCheck.isNullOrBlank() && selectedId == resolved.id) {
                        val updated = (selectedCache?.takeIf { it.id == resolved.id } ?: resolved)
                            .copy(estimatedCost = realCheck)
                        selectedCache = updated
                        withContext(Dispatchers.IO) { database.upsertPlace(updated, source = "2gis") }
                    }
                }
            }
            dgisReviews = DgisReviewsClient.fetchReviews(
                placeId = resolved.id,
                db = database,
                preferOffline = effectiveOffline,
            )
            cachedReviewsCount = catalog.cachedReviewsCount()
            offlineCount = catalog.offlinePlacesCount()
            stopJob.join()
            orgsJob.join()
            avgCheckJob.join()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            loadingReviews = false
            loadingStopArrivals = false
        }
    }

    LaunchedEffect(dark) {
        onDarkChanged(dark)
        cityMap.setDarkTheme(dark)
    }

    LaunchedEffect(effectiveOffline) {
        if (!effectiveOffline) {
            useOfflineScheme = false
        }
        mapCacheMb = cityMap.cacheSizeBytes() / (1024f * 1024f)
    }

    LaunchedEffect(effectiveOffline, useOfflineScheme, cityMap.dataLoading, cityMap.loadFailed) {
        if (effectiveOffline && !useOfflineScheme && !cityMap.loadFailed && cityMap.dataLoading) {
            delay(1_400L)
            showUncachedOfflineHint = true
        } else if (!effectiveOffline || useOfflineScheme || !cityMap.dataLoading) {
            showUncachedOfflineHint = false
        }
    }

    LaunchedEffect(dialog) {
        if (dialog == GuideDialog.OFFLINE) {
            mapCacheMb = cityMap.cacheSizeBytes() / (1024f * 1024f)
        }
    }

    LaunchedEffect(searchText, category, searchRetry, effectiveOffline, distanceFilter == DistanceFilter.NEAREST) {
        results = PlaceResults.Loading
        try {
            if (searchText.isNotEmpty()) delay(300)
            val searchResult = catalog.search(
                query = searchText,
                category = category,
                preferOffline = effectiveOffline,
                referencePoint = referencePoint,
                sortByDistance = distanceFilter == DistanceFilter.NEAREST || searchText.isEmpty(),
            )
            results = PlaceResults.Ready(searchResult.places)
            offlineCount = catalog.offlinePlacesCount()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("CityCatalog", "Search failed (${error.javaClass.simpleName})")
            results = PlaceResults.Error
        }
    }

    SideEffect {
        cityMap.onMapTapped = { target ->
            focus.clearFocus()
            when (target) {
                is MapTapTarget.MarkerPlace -> {
                    tapLookupJob?.cancel()
                    loadingTappedPlace = false
                    selectedId = target.placeId
                }
                is MapTapTarget.DirectoryMapObject -> {
                    tapLookupJob?.cancel()
                    loadingTappedPlace = true
                    selectedId = null
                    listOpen = false
                    tapLookupJob = scope.launch {
                        try {
                            val found = catalog.findByDirectoryObjectId(
                                target.objectId,
                                target.point,
                                preferOffline = effectiveOffline,
                            )
                            if (found != null) {
                                selectedCache = found
                                selectedId = found.id
                            } else {
                                cityMap.clearHighlight()
                                message(R.string.place_not_found_at_point)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w("CityCatalog", "Tap lookup failed (${error.javaClass.simpleName})")
                            cityMap.clearHighlight()
                            message(R.string.place_not_found_at_point)
                        } finally {
                            loadingTappedPlace = false
                        }
                    }
                }
                MapTapTarget.Empty -> {
                    tapLookupJob?.cancel()
                    loadingTappedPlace = false
                    selectedId = null
                }
            }
        }
        if (!isNavigating) {
            cityMap.onUserCameraDrag = {
                compassFollowActive = false
                locationCenteredOnce = false
            }
        }
        val markers = if (selectedPlace != null && filteredPlaces.none { it.id == selectedPlace.id }) {
            filteredPlaces + selectedPlace
        } else {
            filteredPlaces
        }
        val hasAnyFilter = category != null ||
            priceFilter != null ||
            distanceFilter != DistanceFilter.ANY ||
            searchText.isNotEmpty()
        cityMap.showPlaces(markers, selectedId, hasAnyFilter)
    }

    fun toggleFavorite(place: Place) {
        if (place.id in favoriteIds) {
            favoritePlaces = favoritePlaces.filterNot { it.id == place.id }
            scope.launch(Dispatchers.IO) { database.removeFavorite(place.id) }
        } else {
            favoritePlaces = (favoritePlaces + place)
                .distinctBy(Place::id)
                .sortedBy { it.name.lowercase() }
            scope.launch(Dispatchers.IO) { database.addFavorite(place) }
            addNotice(GuideNotice.FAVORITE_ADDED)
            message(R.string.favorite_saved)
        }
        preferences.favoritePlaces = favoritePlaces
    }

    fun showPlace(place: Place) {
        focus.clearFocus()
        selectedCache = place
        selectedId = place.id
        tab = GuideTab.MAP
        page = null
        cityMap.focus(place)
        offlineMapState.focus(place)
    }

    fun clearRoute() {
        isNavigating = false
        activeRoute = null
        routeMode = RouteTransportMode.WALK
        lastRouteWaypoints = emptyList()
        cityMap.exitNavigationCamera(null)
        cityMap.showRoute(null, null, fitCamera = false)
    }

    fun startNavigation() {
        if (activeRoute == null) return
        focus.clearFocus()
        selectedId = null
        cityMap.clearHighlight()
        isNavigating = true
    }

    fun stopNavigation() {
        isNavigating = false
        cityMap.exitNavigationCamera(activeRoute)
    }

    fun buildRouteToPlace(
        place: Place,
        modeOverride: RouteTransportMode = routeMode,
        preferredBusNumber: String? = null,
    ) {
        if (buildingRoute) return
        buildingRoute = true
        compassFollowActive = false
        focus.clearFocus()
        tab = GuideTab.MAP
        page = null
        val start = referencePoint
        val end = GeoPoint(place.latitude, place.longitude)
        val waypoints = listOf(start, end)
        scope.launch {
            try {
                if (modeOverride == RouteTransportMode.BUS && !effectiveOffline && UralskTransitCatalog.routes.none { it.fromDgis }) {
                    val loaded = catalog.loadRealBusRoutes(preferOffline = false)
                    if (loaded.any { it.fromDgis }) busCatalogVersion++
                }
                val route = RouteEngine.buildWalkingRoute(
                    title = place.name,
                    waypoints = waypoints,
                    destination = place,
                    dgisUrl = null,
                    preferOffline = effectiveOffline,
                    mode = modeOverride,
                    preferredBusNumber = preferredBusNumber,
                )
                val badge = RouteEngine.formatWalkSummary(context, route.distanceMeters, route.durationMinutes)
                routeMode = modeOverride
                lastRouteWaypoints = waypoints
                activeRoute = route
                cityMap.showRoute(route, badge, fitCamera = !isNavigating)
                offlineMapState.focusPoints(route.points)
                addNotice(GuideNotice.ROUTE_OPENED)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("CityRoutes", "Failed to build place route (${error.javaClass.simpleName})")
                message(R.string.route_failed)
            } finally {
                buildingRoute = false
            }
        }
    }

    fun selectBusAlternative(busNumber: String) {
        val current = activeRoute ?: return
        val dest = current.destination
        if (dest != null) {
            buildRouteToPlace(dest, modeOverride = RouteTransportMode.BUS, preferredBusNumber = busNumber)
            return
        }
        val waypoints = lastRouteWaypoints.takeIf { it.size >= 2 } ?: return
        if (buildingRoute) return
        buildingRoute = true
        scope.launch {
            try {
                val route = RouteEngine.buildWalkingRoute(
                    title = current.title,
                    waypoints = waypoints,
                    destination = null,
                    dgisUrl = current.dgisUrl,
                    preferOffline = effectiveOffline,
                    mode = RouteTransportMode.BUS,
                    preferredBusNumber = busNumber,
                )
                val badge = RouteEngine.formatWalkSummary(context, route.distanceMeters, route.durationMinutes)
                routeMode = RouteTransportMode.BUS
                activeRoute = route
                cityMap.showRoute(route, badge, fitCamera = true)
                offlineMapState.focusPoints(route.points)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message(R.string.route_failed)
            } finally {
                buildingRoute = false
            }
        }
    }

    fun openBusLine(bus: BusRouteInfo, reverse: Boolean) {
        if (buildingRoute || loadingBusNumber != null) return
        loadingBusNumber = bus.number
        buildingRoute = true
        compassFollowActive = false
        focus.clearFocus()
        scope.launch {
            try {
                // Подгружаем точную реальную трассу и остановки этого автобуса из 2ГИС
                val resolvedBus = catalog.fetchRealBusRoute(bus.number, preferOffline = effectiveOffline) ?: bus
                busCatalogVersion++
                val route = RouteEngine.buildBusLineRoute(
                    busRoute = resolvedBus,
                    reverse = reverse,
                    preferOffline = effectiveOffline,
                )
                val badge = "№${resolvedBus.number} · ${resolvedBus.stopsForDirection(reverse).size} ост."
                routeMode = RouteTransportMode.BUS
                lastRouteWaypoints = route.busStopsOnMap.map { it.point }
                isNavigating = false
                activeRoute = route
                selectedId = null
                cityMap.clearHighlight()
                tab = GuideTab.MAP
                page = null
                cityMap.showRoute(route, badge, fitCamera = true)
                offlineMapState.focusPoints(route.points)
                addNotice(GuideNotice.ROUTE_OPENED)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("CityRoutes", "Failed to build bus line (${error.javaClass.simpleName})")
                message(R.string.route_failed)
            } finally {
                loadingBusNumber = null
                buildingRoute = false
            }
        }
    }

    fun swapActiveBusLineDirection() {
        val busLine = activeRoute?.busRouteOverlay ?: return
        val nextReverse = !(activeRoute?.busRouteReverse ?: false)
        openBusLine(busLine, reverse = nextReverse)
    }

    fun switchRouteMode(newMode: RouteTransportMode) {
        if (buildingRoute || newMode == routeMode) return
        val current = activeRoute ?: return
        val dest = current.destination
        if (dest != null) {
            buildRouteToPlace(dest, modeOverride = newMode)
            return
        }
        val waypoints = lastRouteWaypoints.takeIf { it.size >= 2 } ?: return
        buildingRoute = true
        scope.launch {
            try {
                val route = RouteEngine.buildWalkingRoute(
                    title = current.title,
                    waypoints = waypoints,
                    destination = null,
                    dgisUrl = current.dgisUrl,
                    preferOffline = effectiveOffline,
                    mode = newMode,
                )
                val badge = RouteEngine.formatWalkSummary(context, route.distanceMeters, route.durationMinutes)
                routeMode = newMode
                activeRoute = route
                cityMap.showRoute(route, badge, fitCamera = !isNavigating)
                offlineMapState.focusPoints(route.points)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("CityRoutes", "Failed to switch route mode (${error.javaClass.simpleName})")
                message(R.string.route_failed)
            } finally {
                buildingRoute = false
            }
        }
    }

    fun rerouteActiveNavigation() {
        val current = activeRoute ?: return
        val dest = current.destination
        if (dest != null) {
            buildRouteToPlace(dest, modeOverride = current.mode)
            return
        }
        val end = current.points.lastOrNull() ?: return
        if (buildingRoute) return
        buildingRoute = true
        val start = liveLocation?.point ?: referencePoint
        scope.launch {
            try {
                val route = RouteEngine.buildWalkingRoute(
                    title = current.title,
                    waypoints = listOf(start, end),
                    destination = null,
                    dgisUrl = current.dgisUrl,
                    preferOffline = effectiveOffline,
                    mode = current.mode,
                )
                val badge = RouteEngine.formatWalkSummary(context, route.distanceMeters, route.durationMinutes)
                activeRoute = route
                cityMap.showRoute(route, badge, fitCamera = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message(R.string.route_failed)
            } finally {
                buildingRoute = false
            }
        }
    }

    fun openTaxiToPlace(place: Place) {
        focus.clearFocus()
        if (!TaxiEstimator.openYandexGo(context, referencePoint, place)) {
            message(R.string.taxi_open_failed)
        }
    }

    fun openWalk(walk: CityWalk) {
        if (openingWalk != null || buildingRoute) return
        openingWalk = walk
        buildingRoute = true
        val title = context.getString(walk.title)
        scope.launch {
            try {
                val route = RouteEngine.buildWalkingRoute(
                    title = title,
                    waypoints = walk.waypoints,
                    destination = null,
                    dgisUrl = null,
                    preferOffline = effectiveOffline,
                    mode = RouteTransportMode.WALK,
                )
                val badge = RouteEngine.formatWalkSummary(context, route.distanceMeters, route.durationMinutes)
                routeMode = RouteTransportMode.WALK
                lastRouteWaypoints = walk.waypoints
                isNavigating = false
                activeRoute = route
                selectedId = null
                tab = GuideTab.MAP
                page = null
                cityMap.showRoute(route, badge, fitCamera = true)
                offlineMapState.focusPoints(route.points)
                addNotice(GuideNotice.ROUTE_OPENED)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("CityRoutes", "Failed to build walk route (${error.javaClass.simpleName})")
                message(R.string.route_failed)
            } finally {
                openingWalk = null
                buildingRoute = false
            }
        }
    }

    BackHandler(
        !keyboardVisible && (
            isNavigating || page != null || tab != GuideTab.MAP || selectedId != null ||
                activeRoute != null || listOpen || query.isNotEmpty()
            ),
    ) {
        focus.clearFocus()
        when {
            isNavigating -> stopNavigation()
            page != null -> page = null
            tab != GuideTab.MAP -> tab = GuideTab.MAP
            selectedId != null -> {
                tapLookupJob?.cancel()
                loadingTappedPlace = false
                selectedId = null
                cityMap.clearHighlight()
            }
            activeRoute != null -> clearRoute()
            listOpen -> listOpen = false
            else -> query = ""
        }
    }

    val selectedReviews = remember(selectedPlace?.id, reviews) {
        val id = selectedPlace?.id ?: return@remember emptyList()
        reviews.filter { it.placeId == id }
    }

    val offlineMapPlaces = remember(filteredPlaces, selectedPlace) {
        if (selectedPlace != null && filteredPlaces.none { it.id == selectedPlace.id }) {
            filteredPlaces + selectedPlace
        } else {
            filteredPlaces
        }
    }

    val showTopHeader = page != null || tab != GuideTab.MAP

    UralskTheme(dark) {
        Box(Modifier.fillMaxSize()) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (showTopHeader) {
                    GuideHeader(
                        title = page?.title,
                        hasNotices = hasUnreadNotices,
                        showClearAction = page == GuidePage.NOTIFICATIONS && notices.isNotEmpty(),
                        onClear = {
                            notices = emptyList()
                            preferences.notices = emptyList()
                            hasUnreadNotices = false
                        },
                        onBack = { page = null },
                        onNotifications = {
                            focus.clearFocus()
                            hasUnreadNotices = false
                            page = GuidePage.NOTIFICATIONS
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Box(Modifier.weight(1f)) {
                    when (page) {
                        GuidePage.SETTINGS -> SettingsPage(
                            theme = theme,
                            language = preferences.language,
                            locationGranted = locationGranted,
                            offlineCount = offlineCount,
                            onOffline = { dialog = GuideDialog.OFFLINE },
                            onLocation = {
                                if (locationGranted) {
                                    openAppSettings()
                                } else {
                                    requestLocationFlow(centerAfter = false)
                                }
                            },
                            onTheme = { dialog = GuideDialog.THEME },
                            onLanguage = { dialog = GuideDialog.LANGUAGE },
                            onSource = { openLink(DGIS_SOURCE_URL) },
                        )
                        GuidePage.NOTIFICATIONS -> NoticesPage(notices)
                        GuidePage.REVIEWS -> ReviewsPage(
                            reviews = myReviews,
                            onDelete = ::deleteOwnReview,
                            onFindPlaces = {
                                page = null
                                tab = GuideTab.MAP
                            },
                        )
                        GuidePage.AUTH -> AuthPage(
                            initialRegister = authRegisterMode,
                            onLogin = { email, password ->
                                when (val result = authStore.login(email, password)) {
                                    is AuthResult.Success -> {
                                        currentAccount = result.account
                                        registeredUsersCount = authStore.registeredUsersCount()
                                        focus.clearFocus()
                                        page = null
                                        message(R.string.auth_success_login)
                                        pendingReviewPlace?.let { pending ->
                                            pendingReviewPlace = null
                                            reviewingPlace = pending
                                        }
                                        null
                                    }
                                    is AuthResult.Error -> result.errorRes
                                }
                            },
                            onRegister = { name, email, password, confirm ->
                                when (val result = authStore.register(name, email, password, confirm)) {
                                    is AuthResult.Success -> {
                                        currentAccount = result.account
                                        registeredUsersCount = authStore.registeredUsersCount()
                                        focus.clearFocus()
                                        page = null
                                        addNotice(GuideNotice.ACCOUNT_CREATED)
                                        message(R.string.auth_success_register)
                                        pendingReviewPlace?.let { pending ->
                                            pendingReviewPlace = null
                                            reviewingPlace = pending
                                        }
                                        null
                                    }
                                    is AuthResult.Error -> result.errorRes
                                }
                            },
                        )
                        null -> when (tab) {
                            GuideTab.MAP -> CityMapTab(
                                cityMap = cityMap,
                                dark = dark,
                                isOfflineMode = effectiveOffline,
                                isNetworkOnline = isNetworkOnline,
                                useOfflineScheme = useOfflineScheme,
                                showUncachedOfflineHint = showUncachedOfflineHint,
                                preloadState = preloadState,
                                onToggleOfflineScheme = { useOfflineScheme = it },
                                onCancelPreload = {
                                    preloadJob?.cancel()
                                    preloadJob = null
                                    preloadState = null
                                    mapCacheMb = cityMap.cacheSizeBytes() / (1024f * 1024f)
                                },
                                hasUnreadNotices = hasUnreadNotices,
                                onNotifications = {
                                    focus.clearFocus()
                                    hasUnreadNotices = false
                                    page = GuidePage.NOTIFICATIONS
                                },
                                offlineMapState = offlineMapState,
                                offlinePlaces = offlineMapPlaces,
                                userLocation = userLocation,
                                userHeadingDegrees = compassState.headingDegrees,
                                compassFollowActive = compassFollowActive,
                                liveLocation = liveLocation,
                                results = filteredResults,
                                referencePoint = referencePoint,
                                activeRoute = activeRoute,
                                routeMode = routeMode,
                                isNavigating = isNavigating,
                                buildingRoute = buildingRoute,
                                loadingTappedPlace = loadingTappedPlace,
                                query = query,
                                onQuery = {
                                    query = it
                                    selectedId = null
                                    cityMap.clearHighlight()
                                    listOpen = it.isNotBlank()
                                },
                                onSearch = {
                                    focus.clearFocus()
                                    listOpen = true
                                },
                                category = category,
                                onCategory = {
                                    category = it
                                    selectedId = null
                                    cityMap.clearHighlight()
                                    listOpen = it != null || query.isNotBlank() || distanceFilter != DistanceFilter.ANY || priceFilter != null
                                },
                                priceFilter = priceFilter,
                                onPriceFilter = {
                                    priceFilter = it
                                    selectedId = null
                                    cityMap.clearHighlight()
                                },
                                distanceFilter = distanceFilter,
                                onDistanceFilter = {
                                    distanceFilter = it
                                    selectedId = null
                                    cityMap.clearHighlight()
                                    if (it != DistanceFilter.ANY) {
                                        listOpen = true
                                    }
                                },
                                onResetFilters = {
                                    category = null
                                    priceFilter = null
                                    distanceFilter = DistanceFilter.ANY
                                    selectedId = null
                                    cityMap.clearHighlight()
                                },
                                filtersOpen = filtersOpen,
                                onToggleFilters = { filtersOpen = !filtersOpen },
                                onApplyFilters = {
                                    filtersOpen = false
                                    if (category != null || priceFilter != null || distanceFilter != DistanceFilter.ANY) {
                                        listOpen = true
                                    }
                                },
                                keyboardVisible = keyboardVisible,
                                listOpen = listOpen,
                                onToggleList = {
                                    focus.clearFocus()
                                    listOpen = !listOpen
                                },
                                onRetry = { searchRetry++ },
                                selected = selectedPlace,
                                selectedReviews = selectedReviews,
                                dgisReviews = dgisReviews,
                                loadingReviews = loadingReviews,
                                loadingMoreReviews = loadingMoreReviews,
                                buildingOrgs = buildingOrgs,
                                stopArrivals = stopArrivals,
                                loadingStopArrivals = loadingStopArrivals,
                                isSaved = selectedId in favoriteIds,
                                onSelect = ::showPlace,
                                onLoadMoreReviews = {
                                    val target = selectedPlace ?: return@CityMapTab
                                    val currentReviews = dgisReviews ?: return@CityMapTab
                                    if (loadingMoreReviews || currentReviews.nextLink.isNullOrBlank()) return@CityMapTab
                                    loadingMoreReviews = true
                                    scope.launch {
                                        try {
                                            dgisReviews = DgisReviewsClient.fetchNextPage(
                                                target.id,
                                                currentReviews,
                                                db = database,
                                            )
                                            cachedReviewsCount = catalog.cachedReviewsCount()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } finally {
                                            loadingMoreReviews = false
                                        }
                                    }
                                },
                                onClosePlace = {
                                    tapLookupJob?.cancel()
                                    loadingTappedPlace = false
                                    selectedId = null
                                    cityMap.clearHighlight()
                                },
                                onSave = ::toggleFavorite,
                                currentUserId = currentAccount?.id,
                                onWriteReview = { target ->
                                    if (currentAccount != null) {
                                        reviewingPlace = target
                                    } else {
                                        pendingReviewPlace = target
                                        dialog = GuideDialog.AUTH_REQUIRED_REVIEW
                                    }
                                },
                                onDeleteReview = ::deleteOwnReview,
                                onOpenUrl = { openLink(it) },
                                onWalk = { buildRouteToPlace(it, modeOverride = RouteTransportMode.WALK) },
                                onTaxi = ::openTaxiToPlace,
                                onRouteModeChange = ::switchRouteMode,
                                onSelectBusAlternative = ::selectBusAlternative,
                                onOpenBusLine = ::openBusLine,
                                onSwapBusLineDirection = ::swapActiveBusLineDirection,
                                onFocusStopPoint = { pt ->
                                    compassFollowActive = false
                                    cityMap.focusPoint(pt, 16.5f)
                                    offlineMapState.focusPoint(pt, 15.8f)
                                },
                                onStartNavigation = ::startNavigation,
                                onStopNavigation = ::stopNavigation,
                                onReroute = ::rerouteActiveNavigation,
                                onClearRoute = ::clearRoute,
                                onMyLocation = { requestLocationFlow(centerAfter = true) },
                                onCompassClick = ::handleCompassButtonClick,
                                onOpenBusCatalog = {
                                    focus.clearFocus()
                                    openRoutesOnBuses = true
                                    tab = GuideTab.ROUTES
                                },
                                onMoveToCity = {
                                    focus.clearFocus()
                                    compassFollowActive = false
                                    locationCenteredOnce = false
                                    selectedId = null
                                    cityMap.clearHighlight()
                                    cityMap.moveToCity()
                                    offlineMapState.moveToCity()
                                },
                                onOpenOfflineDialog = { dialog = GuideDialog.OFFLINE },
                            )
                            GuideTab.FAVORITES -> FavoritesPage(
                                places = favoritePlaces,
                                referencePoint = referencePoint,
                                onFindPlaces = { tab = GuideTab.MAP },
                                onOpenPlace = ::showPlace,
                                onRemove = ::toggleFavorite,
                            )
                            GuideTab.ROUTES -> RoutesPage(
                                loading = openingWalk,
                                loadingBusNumber = loadingBusNumber,
                                busCatalogVersion = busCatalogVersion,
                                initialShowBuses = openRoutesOnBuses,
                                onOpenRoute = ::openWalk,
                                onOpenBusLine = ::openBusLine,
                            )
                            GuideTab.PROFILE -> ProfilePage(
                                account = currentAccount,
                                profileName = profileName,
                                reviewsCount = myReviews.size,
                                registeredUsersCount = registeredUsersCount,
                                onEditProfile = {
                                    if (currentAccount != null) {
                                        dialog = GuideDialog.PROFILE_EDIT
                                    } else {
                                        authRegisterMode = true
                                        page = GuidePage.AUTH
                                    }
                                },
                                onOpenLogin = {
                                    authRegisterMode = false
                                    page = GuidePage.AUTH
                                },
                                onOpenRegister = {
                                    authRegisterMode = true
                                    page = GuidePage.AUTH
                                },
                                onLogout = {
                                    authStore.logout()
                                    currentAccount = null
                                    message(R.string.auth_logged_out)
                                },
                                onReviews = { page = GuidePage.REVIEWS },
                                onOffline = { dialog = GuideDialog.OFFLINE },
                                onSettings = { page = GuidePage.SETTINGS },
                            )
                        }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(10.dp))
                }
                if (page == null && !keyboardVisible && !isNavigating) {
                    GuideNavigation(tab, dark) {
                        focus.clearFocus()
                        tab = it
                    }
                }
            }
        }
        if (showSplash) {
            WaylySplashOverlay(onFinished = { showSplash = false })
        }
    }

        val dismiss = { dialog = null }
        when (dialog) {
            GuideDialog.THEME -> GuideChoiceDialog(
                R.string.theme,
                GuideTheme.entries,
                theme,
                GuideTheme::label,
                onChoose = {
                    theme = it
                    preferences.theme = it
                    dismiss()
                },
                onDismiss = dismiss,
            )
            GuideDialog.LANGUAGE -> GuideChoiceDialog(
                R.string.language,
                GuideLanguage.entries,
                preferences.language,
                GuideLanguage::label,
                onChoose = {
                    dismiss()
                    onLanguageChanged(it)
                },
                onDismiss = dismiss,
            )
            GuideDialog.OFFLINE -> OfflineCatalogDialog(
                offlineCount = offlineCount,
                cachedReviewsCount = cachedReviewsCount,
                mapCacheMb = mapCacheMb,
                isNetworkOnline = isNetworkOnline,
                isPreloadingMap = preloadState != null,
                offlinePreferred = offlinePreferred,
                useOfflineScheme = useOfflineScheme,
                onDownloadOfflineMap = {
                    if (!isNetworkOnline) {
                        message(R.string.offline_download_need_net)
                        return@OfflineCatalogDialog
                    }
                    dismiss()
                    useOfflineScheme = false
                    tab = GuideTab.MAP
                    page = null
                    preloadJob?.cancel()
                    preloadJob = scope.launch {
                        try {
                            val completed = cityMap.preloadUralskTiles { done, total, bytes ->
                                val mb = bytes / (1024f * 1024f)
                                mapCacheMb = mb
                                preloadState = MapPreloadState(done, total, mb)
                            }
                            mapCacheMb = cityMap.cacheSizeBytes() / (1024f * 1024f)
                            if (completed) {
                                message(R.string.offline_download_done)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } finally {
                            preloadState = null
                            preloadJob = null
                        }
                    }
                },
                onToggleOffline = { enabled ->
                    offlinePreferred = enabled
                    preferences.offlinePreferred = enabled
                },
                onToggleOfflineScheme = { enabled ->
                    useOfflineScheme = enabled
                },
                onDismiss = dismiss,
            )
            GuideDialog.PROFILE_EDIT -> EditProfileDialog(
                currentName = currentAccount?.name ?: profileName,
                onSave = { newName ->
                    if (currentAccount != null) {
                        currentAccount = authStore.updateCurrentName(newName)
                    } else {
                        profileName = newName
                        preferences.profileName = newName
                    }
                    dismiss()
                },
                onDismiss = dismiss,
            )
            GuideDialog.LOCATION_RATIONALE -> AlertDialog(
                onDismissRequest = {
                    pendingCenterOnLocation = false
                    dismiss()
                },
                title = { Text(stringResource(R.string.location_rationale_title)) },
                text = { Text(stringResource(R.string.location_rationale_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        dismiss()
                        locationLauncher.launch(LocationHelper.locationPermissions)
                    }) { Text(stringResource(R.string.location_allow)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        pendingCenterOnLocation = false
                        dismiss()
                    }) { Text(stringResource(R.string.cancel)) }
                },
            )
            GuideDialog.LOCATION_SETTINGS -> AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.location_settings_title)) },
                text = { Text(stringResource(R.string.location_settings_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        dismiss()
                        openAppSettings()
                    }) { Text(stringResource(R.string.open_settings)) }
                },
                dismissButton = {
                    TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) }
                },
            )
            GuideDialog.AUTH_REQUIRED_REVIEW -> AlertDialog(
                onDismissRequest = {
                    pendingReviewPlace = null
                    dismiss()
                },
                title = { Text(stringResource(R.string.auth_required_review_title)) },
                text = { Text(stringResource(R.string.auth_required_review_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        dismiss()
                        authRegisterMode = true
                        page = GuidePage.AUTH
                    }) { Text(stringResource(R.string.auth_register_tab)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        dismiss()
                        authRegisterMode = false
                        page = GuidePage.AUTH
                    }) { Text(stringResource(R.string.auth_login_button)) }
                },
            )
            null -> Unit
        }

        reviewingPlace?.let { target ->
            val account = currentAccount
            if (account == null) {
                reviewingPlace = null
                pendingReviewPlace = target
                dialog = GuideDialog.AUTH_REQUIRED_REVIEW
            } else {
                WriteReviewDialog(
                    placeName = target.name,
                    onSave = { rating, reviewText ->
                        val now = System.currentTimeMillis()
                        if (now - lastReviewTimestamp < 10_000L) {
                            message(R.string.review_rate_limited)
                            return@WriteReviewDialog
                        }
                        val sanitizedText = SecurityVault.sanitizeText(reviewText, maxLength = 600)
                        val created = UserReview(
                            id = UUID.randomUUID().toString(),
                            placeId = target.id,
                            placeName = target.name,
                            userId = account.id,
                            authorName = account.name,
                            rating = rating.coerceIn(1, 5),
                            text = sanitizedText,
                            createdAt = now,
                        )
                        lastReviewTimestamp = now
                        reviews = listOf(created) + reviews
                        scope.launch(Dispatchers.IO) { database.insertUserReview(created) }
                        addNotice(GuideNotice.REVIEW_ADDED)
                        message(R.string.review_saved)
                        reviewingPlace = null
                    },
                    onDismiss = { reviewingPlace = null },
                )
            }
        }
    }
}
