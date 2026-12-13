package kz.uralsk.citymap

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kz.uralsk.citymap.data.BusRouteInfo
import kz.uralsk.citymap.data.BusTripPlan
import kz.uralsk.citymap.data.DgisPhoto
import kz.uralsk.citymap.data.DgisReview
import kz.uralsk.citymap.data.DgisReviewsResult
import kz.uralsk.citymap.data.DistanceFilter
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.PlaceCategory
import kz.uralsk.citymap.data.PriceLevel
import kz.uralsk.citymap.data.StopBusArrival
import kz.uralsk.citymap.data.TransitStop
import kz.uralsk.citymap.data.UralskTransitCatalog
import ru.dgis.sdk.coordinates.GeoPoint

private val YandexTaxiYellow = Color(0xFFFCE000)
private val YandexTaxiInk = Color(0xFF181818)

internal data class MapPreloadState(
    val done: Int,
    val total: Int,
    val cacheMb: Float,
)

private enum class SheetDetent { MINIMIZED, MEDIUM, EXPANDED }

@Composable
private fun rememberSafeClick(
    delayMs: Long = 350L,
    haptic: Boolean = true,
    onClick: () -> Unit,
): () -> Unit {
    val latestOnClick by rememberUpdatedState(onClick)
    val haptics = LocalHapticFeedback.current
    var lastClickMs by remember { mutableLongStateOf(0L) }
    return {
        val now = System.currentTimeMillis()
        if (now - lastClickMs >= delayMs) {
            lastClickMs = now
            if (haptic) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            latestOnClick()
        }
    }
}

@Composable
internal fun CityMapTab(
    cityMap: UralskMap,
    dark: Boolean,
    isOfflineMode: Boolean,
    isNetworkOnline: Boolean,
    useOfflineScheme: Boolean,
    showUncachedOfflineHint: Boolean,
    preloadState: MapPreloadState?,
    onToggleOfflineScheme: (Boolean) -> Unit,
    onCancelPreload: () -> Unit,
    hasUnreadNotices: Boolean,
    onNotifications: () -> Unit,
    offlineMapState: OfflineMapState,
    offlinePlaces: List<Place>,
    userLocation: GeoPoint?,
    userHeadingDegrees: Float?,
    compassFollowActive: Boolean,
    liveLocation: LiveLocation?,
    results: PlaceResults,
    referencePoint: GeoPoint,
    activeRoute: WalkingRoute?,
    routeMode: RouteTransportMode,
    isNavigating: Boolean,
    buildingRoute: Boolean,
    loadingTappedPlace: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    category: PlaceCategory?,
    onCategory: (PlaceCategory?) -> Unit,
    priceFilter: PriceLevel?,
    onPriceFilter: (PriceLevel?) -> Unit,
    distanceFilter: DistanceFilter,
    onDistanceFilter: (DistanceFilter) -> Unit,
    onResetFilters: () -> Unit,
    filtersOpen: Boolean,
    onToggleFilters: () -> Unit,
    onApplyFilters: () -> Unit,
    keyboardVisible: Boolean,
    listOpen: Boolean,
    onToggleList: () -> Unit,
    onRetry: () -> Unit,
    selected: Place?,
    selectedReviews: List<UserReview>,
    dgisReviews: DgisReviewsResult?,
    loadingReviews: Boolean,
    loadingMoreReviews: Boolean,
    buildingOrgs: List<Place>,
    stopArrivals: List<StopBusArrival>,
    loadingStopArrivals: Boolean,
    isSaved: Boolean,
    onSelect: (Place) -> Unit,
    onLoadMoreReviews: () -> Unit,
    onClosePlace: () -> Unit,
    onSave: (Place) -> Unit,
    currentUserId: String?,
    onWriteReview: (Place) -> Unit,
    onDeleteReview: (UserReview) -> Unit,
    onOpenUrl: (String) -> Unit,
    onWalk: (Place) -> Unit,
    onTaxi: (Place) -> Unit,
    onRouteModeChange: (RouteTransportMode) -> Unit,
    onSelectBusAlternative: (String) -> Unit,
    onOpenBusLine: (BusRouteInfo, Boolean) -> Unit,
    onSwapBusLineDirection: () -> Unit,
    onFocusStopPoint: (GeoPoint) -> Unit,
    onStartNavigation: () -> Unit,
    onStopNavigation: () -> Unit,
    onReroute: () -> Unit,
    onClearRoute: () -> Unit,
    onMyLocation: () -> Unit,
    onCompassClick: () -> Unit,
    onOpenBusCatalog: () -> Unit,
    onMoveToCity: () -> Unit,
    onOpenOfflineDialog: () -> Unit,
) {
    val context = LocalContext.current
    val extraFilterCount = (if (priceFilter != null) 1 else 0) + (if (distanceFilter != DistanceFilter.ANY) 1 else 0)
    val hasActiveFilters = category != null || extraFilterCount > 0
    val routeBadgeText = remember(activeRoute) {
        activeRoute?.let { RouteEngine.formatWalkSummary(context, it.distanceMeters, it.durationMinutes) }
    }
    val readyCount = (results as? PlaceResults.Ready)?.places?.size ?: 0

    val density = LocalDensity.current
    var sheetDetent by remember { mutableStateOf(SheetDetent.MEDIUM) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var isDraggingSheet by remember { mutableStateOf(false) }

    LaunchedEffect(selected?.id) {
        if (selected != null) {
            sheetDetent = SheetDetent.MEDIUM
        }
    }
    LaunchedEffect(listOpen) {
        if (selected == null) {
            sheetDetent = if (listOpen) SheetDetent.EXPANDED else SheetDetent.MEDIUM
        }
    }
    LaunchedEffect(keyboardVisible) {
        if (keyboardVisible) {
            sheetDetent = SheetDetent.EXPANDED
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minSheetHeight = if (selected != null) 70.dp else 68.dp
        val mediumSheetHeight = maxHeight * if (selected != null) .54f else .38f
        val expandedSheetHeight = maxHeight * when {
            keyboardVisible -> .80f
            selected != null -> .82f
            else -> .70f
        }
        val baseSheetHeight = when (sheetDetent) {
            SheetDetent.MINIMIZED -> minSheetHeight
            SheetDetent.MEDIUM -> mediumSheetHeight
            SheetDetent.EXPANDED -> expandedSheetHeight
        }
        val dragDeltaDp = with(density) { dragOffsetPx.toDp() }
        val targetSheetHeight = (baseSheetHeight - dragDeltaDp).coerceIn(minSheetHeight, expandedSheetHeight)
        val animatedSheetHeight by animateDpAsState(
            targetValue = targetSheetHeight,
            animationSpec = spring(stiffness = 480f, dampingRatio = 0.88f),
            label = "sheet_height",
        )
        val effectiveSheetHeight = if (isDraggingSheet) targetSheetHeight else animatedSheetHeight
        val isMinimized = sheetDetent == SheetDetent.MINIMIZED && !isDraggingSheet

        if (isNavigating && activeRoute != null) {
            Box(Modifier.fillMaxSize()) {
                CityMapViewport(
                    cityMap = cityMap,
                    dark = dark,
                    isOfflineMode = isOfflineMode,
                    isNetworkOnline = isNetworkOnline,
                    useOfflineScheme = useOfflineScheme,
                    showUncachedOfflineHint = false,
                    preloadState = null,
                    onToggleOfflineScheme = onToggleOfflineScheme,
                    onCancelPreload = onCancelPreload,
                    hasUnreadNotices = hasUnreadNotices,
                    onNotifications = onNotifications,
                    offlineMapState = offlineMapState,
                    offlinePlaces = offlinePlaces,
                    selectedId = null,
                    activeRoute = activeRoute,
                    routeBadgeText = null,
                    userLocation = userLocation,
                    userHeadingDegrees = userHeadingDegrees,
                    compassFollowActive = false,
                    showControls = false,
                    onSelectOfflinePlace = {},
                    onClearOfflineSelection = {},
                    onMyLocation = onMyLocation,
                    onCompassClick = onCompassClick,
                    onOpenBusCatalog = onOpenBusCatalog,
                    onMoveToCity = onMoveToCity,
                    onOpenOfflineDialog = onOpenOfflineDialog,
                    modifier = Modifier.fillMaxSize(),
                )
                WaylyNavigatorOverlay(
                    route = activeRoute,
                    cityMap = cityMap,
                    offlineMapState = offlineMapState,
                    isOfflineCanvas = cityMap.loadFailed || useOfflineScheme,
                    liveLocation = liveLocation,
                    fallbackStartPoint = referencePoint,
                    onReroute = onReroute,
                    onExit = onStopNavigation,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
        Column(Modifier.fillMaxSize()) {
            CityMapViewport(
                cityMap = cityMap,
                dark = dark,
                isOfflineMode = isOfflineMode,
                isNetworkOnline = isNetworkOnline,
                useOfflineScheme = useOfflineScheme,
                showUncachedOfflineHint = showUncachedOfflineHint,
                preloadState = preloadState,
                onToggleOfflineScheme = onToggleOfflineScheme,
                onCancelPreload = onCancelPreload,
                hasUnreadNotices = hasUnreadNotices,
                onNotifications = onNotifications,
                offlineMapState = offlineMapState,
                offlinePlaces = offlinePlaces,
                selectedId = selected?.id,
                activeRoute = activeRoute,
                routeBadgeText = routeBadgeText,
                userLocation = userLocation,
                userHeadingDegrees = userHeadingDegrees,
                compassFollowActive = compassFollowActive,
                showControls = !keyboardVisible,
                onSelectOfflinePlace = onSelect,
                onClearOfflineSelection = onClosePlace,
                onMyLocation = onMyLocation,
                onCompassClick = onCompassClick,
                onOpenBusCatalog = onOpenBusCatalog,
                onMoveToCity = onMoveToCity,
                onOpenOfflineDialog = onOpenOfflineDialog,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // Ручка нижней шторки: только уверенный свайп (>= 52 dp), без конфликтного clickable — исключает мисклики
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .pointerInput(selected?.id, listOpen, sheetDetent) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        isDraggingSheet = true
                                        dragOffsetPx = 0f
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffsetPx += dragAmount
                                    },
                                    onDragCancel = {
                                        isDraggingSheet = false
                                        dragOffsetPx = 0f
                                    },
                                    onDragEnd = {
                                        val deltaDp = with(density) { dragOffsetPx.toDp() }
                                        isDraggingSheet = false
                                        dragOffsetPx = 0f
                                        val threshold = 52.dp
                                        if (selected != null) {
                                            when {
                                                deltaDp > 150.dp || (sheetDetent == SheetDetent.MINIMIZED && deltaDp > threshold) -> {
                                                    sheetDetent = SheetDetent.MEDIUM
                                                    onClosePlace()
                                                }
                                                deltaDp > threshold -> {
                                                    sheetDetent = when (sheetDetent) {
                                                        SheetDetent.EXPANDED -> SheetDetent.MEDIUM
                                                        SheetDetent.MEDIUM -> SheetDetent.MINIMIZED
                                                        SheetDetent.MINIMIZED -> SheetDetent.MINIMIZED
                                                    }
                                                }
                                                deltaDp < -threshold -> {
                                                    sheetDetent = when (sheetDetent) {
                                                        SheetDetent.MINIMIZED -> SheetDetent.MEDIUM
                                                        SheetDetent.MEDIUM -> SheetDetent.EXPANDED
                                                        SheetDetent.EXPANDED -> SheetDetent.EXPANDED
                                                    }
                                                }
                                            }
                                        } else {
                                            when {
                                                deltaDp > threshold -> {
                                                    when (sheetDetent) {
                                                        SheetDetent.EXPANDED -> {
                                                            if (listOpen) onToggleList()
                                                            sheetDetent = SheetDetent.MEDIUM
                                                        }
                                                        SheetDetent.MEDIUM -> sheetDetent = SheetDetent.MINIMIZED
                                                        SheetDetent.MINIMIZED -> Unit
                                                    }
                                                }
                                                deltaDp < -threshold -> {
                                                    when (sheetDetent) {
                                                        SheetDetent.MINIMIZED -> sheetDetent = SheetDetent.MEDIUM
                                                        SheetDetent.MEDIUM -> {
                                                            if (!listOpen) onToggleList()
                                                            sheetDetent = SheetDetent.EXPANDED
                                                        }
                                                        SheetDetent.EXPANDED -> Unit
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            .padding(top = 12.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.width(42.dp).height(4.5.dp)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), CircleShape),
                        )
                    }

                    val contentModifier = if (isDraggingSheet || isMinimized || sheetDetent == SheetDetent.EXPANDED) {
                        Modifier.fillMaxWidth().height(effectiveSheetHeight)
                    } else {
                        Modifier.fillMaxWidth().heightIn(max = effectiveSheetHeight)
                    }

                    LazyColumn(
                        contentModifier,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Hide search/categories bar when a specific place card is focused so the card & map breathe
                        if (selected == null) {
                            item(key = "search") {
                                CitySearchField(
                                    query = query,
                                    onQuery = onQuery,
                                    onSearch = onSearch,
                                    extraFilterCount = extraFilterCount,
                                    onFilters = onToggleFilters,
                                )
                            }

                            item(key = "categories") {
                                PlaceCategories(category, onCategory)
                            }

                            if (extraFilterCount > 0) {
                                item(key = "active_filter_chips") {
                                    ActiveExtraFiltersStrip(
                                        priceFilter = priceFilter,
                                        distanceFilter = distanceFilter,
                                        onClearPrice = { onPriceFilter(null) },
                                        onClearDistance = { onDistanceFilter(DistanceFilter.ANY) },
                                        onResetAll = onResetFilters,
                                    )
                                }
                            }
                        }

                        if (buildingRoute) {
                            item(key = "building_route") {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text(stringResource(R.string.route_building), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }

                        if (activeRoute != null) {
                            item(key = "active_route") {
                                ActiveRouteBanner(
                                    route = activeRoute,
                                    routeMode = routeMode,
                                    summary = routeBadgeText.orEmpty(),
                                    building = buildingRoute,
                                    onModeChange = onRouteModeChange,
                                    onSelectBusAlternative = onSelectBusAlternative,
                                    onSwapBusLineDirection = onSwapBusLineDirection,
                                    onFocusStopPoint = onFocusStopPoint,
                                    onStartNavigation = onStartNavigation,
                                    onClear = onClearRoute,
                                )
                            }
                        }

                        if (loadingTappedPlace) {
                            item(key = "loading_tapped_place") {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text(
                                        stringResource(R.string.loading_place_details),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }

                        if (selected != null) {
                            item(key = "selected") {
                                val walkSummary = remember(selected.id, referencePoint) {
                                    RouteEngine.formatPlaceWalkSummary(context, referencePoint, selected)
                                }
                                val taxiEstimate = remember(selected.id, referencePoint) {
                                    TaxiEstimator.estimate(referencePoint, selected)
                                }
                                SelectedPlace(
                                    place = selected,
                                    walkSummary = walkSummary,
                                    taxiEstimate = taxiEstimate,
                                    localReviews = selectedReviews,
                                    dgisReviews = dgisReviews,
                                    loadingReviews = loadingReviews,
                                    loadingMoreReviews = loadingMoreReviews,
                                    buildingOrgs = buildingOrgs,
                                    stopArrivals = stopArrivals,
                                    loadingStopArrivals = loadingStopArrivals,
                                    isSaved = isSaved,
                                    onClose = onClosePlace,
                                    onSave = { onSave(selected) },
                                    currentUserId = currentUserId,
                                    onWriteReview = { onWriteReview(selected) },
                                    onDeleteReview = onDeleteReview,
                                    onLoadMoreReviews = onLoadMoreReviews,
                                    onSelectOrg = onSelect,
                                    onOpenUrl = onOpenUrl,
                                    onWalk = { onWalk(selected) },
                                    onTaxi = { onTaxi(selected) },
                                    onOpenBusLine = onOpenBusLine,
                                )
                            }
                        } else if (!loadingTappedPlace) {
                            when (results) {
                                PlaceResults.Loading -> item(key = "loading") {
                                    Row(
                                        Modifier.padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Text(
                                            stringResource(R.string.loading_places),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                PlaceResults.Error -> item(key = "failed") {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(stringResource(R.string.catalog_failed), Modifier.weight(1f))
                                        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                                    }
                                }
                                is PlaceResults.Ready -> {
                                    if (listOpen || query.isNotBlank() || hasActiveFilters) {
                                        item(key = "result_count") {
                                            ResultSummary(results.places.size, listOpen, onToggleList)
                                        }
                                    }
                                    if (listOpen) {
                                        items(results.places, key = { "place-${it.id}" }) { place ->
                                            val distText = remember(place.id, referencePoint) {
                                                val meters = RouteEngine.distanceMeters(
                                                    referencePoint.latitude.value,
                                                    referencePoint.longitude.value,
                                                    place.latitude,
                                                    place.longitude,
                                                )
                                                RouteEngine.formatDistance(context, meters)
                                            }
                                            PlaceListRow(place, distText, onSelect)
                                        }
                                    } else if (query.isBlank() && !hasActiveFilters && !keyboardVisible && activeRoute == null) {
                                        val preview = results.places
                                            .filter { it.category == PlaceCategory.LEISURE || it.category == PlaceCategory.ATTRACTION }
                                            .ifEmpty { results.places }
                                            .minByOrNull { place ->
                                                RouteEngine.distanceMeters(
                                                    referencePoint.latitude.value,
                                                    referencePoint.longitude.value,
                                                    place.latitude,
                                                    place.longitude,
                                                )
                                            }
                                        if (preview != null) {
                                            item(key = "preview") {
                                                val walkSummary = remember(preview.id, referencePoint) {
                                                    RouteEngine.formatPlaceWalkSummary(context, referencePoint, preview)
                                                }
                                                val taxiEstimate = remember(preview.id, referencePoint) {
                                                    TaxiEstimator.estimate(referencePoint, preview)
                                                }
                                                FeaturedPlacePreview(
                                                    place = preview,
                                                    walkSummary = walkSummary,
                                                    taxiEstimate = taxiEstimate,
                                                    onSelect = { onSelect(preview) },
                                                    onWalk = { onWalk(preview) },
                                                    onTaxi = { onTaxi(preview) },
                                                )
                                            }
                                        } else {
                                            item(key = "result_count_empty") {
                                                ResultSummary(0, false, onToggleList)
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
    }

    if (filtersOpen) {
        FiltersDialog(
            category = category,
            onCategory = onCategory,
            priceFilter = priceFilter,
            onPriceFilter = onPriceFilter,
            distanceFilter = distanceFilter,
            onDistanceFilter = onDistanceFilter,
            resultCount = readyCount,
            hasActiveFilters = hasActiveFilters,
            onReset = onResetFilters,
            onApply = onApplyFilters,
            onDismiss = onToggleFilters,
        )
    }
}

@Composable
private fun FiltersDialog(
    category: PlaceCategory?,
    onCategory: (PlaceCategory?) -> Unit,
    priceFilter: PriceLevel?,
    onPriceFilter: (PriceLevel?) -> Unit,
    distanceFilter: DistanceFilter,
    onDistanceFilter: (DistanceFilter) -> Unit,
    resultCount: Int,
    hasActiveFilters: Boolean,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.filters_title), fontWeight = FontWeight.Bold)
                if (hasActiveFilters) {
                    TextButton(onClick = onReset) {
                        Text(stringResource(R.string.reset_filters))
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.filters),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PlaceCategories(category, onCategory)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.filter_price_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PriceFilterRow(priceFilter, onPriceFilter)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.filter_distance_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DistanceFilterRow(distanceFilter, onDistanceFilter)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onApply,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(stringResource(R.string.filters_apply, resultCount), fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun ActiveExtraFiltersStrip(
    priceFilter: PriceLevel?,
    distanceFilter: DistanceFilter,
    onClearPrice: () -> Unit,
    onClearDistance: () -> Unit,
    onResetAll: () -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        priceFilter?.let { level ->
            item {
                InputChip(
                    selected = true,
                    onClick = onClearPrice,
                    label = { Text(stringResource(level.label)) },
                    trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(15.dp)) },
                )
            }
        }
        if (distanceFilter != DistanceFilter.ANY) {
            item {
                InputChip(
                    selected = true,
                    onClick = onClearDistance,
                    label = { Text(stringResource(distanceFilter.label)) },
                    trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(15.dp)) },
                )
            }
        }
        item {
            TextButton(
                onClick = onResetAll,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Text(stringResource(R.string.reset_filters), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun CityMapViewport(
    cityMap: UralskMap,
    dark: Boolean,
    isOfflineMode: Boolean,
    isNetworkOnline: Boolean,
    useOfflineScheme: Boolean,
    showUncachedOfflineHint: Boolean,
    preloadState: MapPreloadState?,
    onToggleOfflineScheme: (Boolean) -> Unit,
    onCancelPreload: () -> Unit,
    hasUnreadNotices: Boolean,
    onNotifications: () -> Unit,
    offlineMapState: OfflineMapState,
    offlinePlaces: List<Place>,
    selectedId: String?,
    activeRoute: WalkingRoute?,
    routeBadgeText: String?,
    userLocation: GeoPoint?,
    userHeadingDegrees: Float?,
    compassFollowActive: Boolean,
    showControls: Boolean,
    onSelectOfflinePlace: (Place) -> Unit,
    onClearOfflineSelection: () -> Unit,
    onMyLocation: () -> Unit,
    onCompassClick: () -> Unit,
    onOpenBusCatalog: () -> Unit,
    onMoveToCity: () -> Unit,
    onOpenOfflineDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Настоящая карта 2GIS остаётся по умолчанию (с дисковым кэшем тайлов при отсутствии сети);
    // упрощённая схема используется при сбое движка или если пользователь переключился на неё для незагруженных зон.
    val renderOfflineCanvas = cityMap.loadFailed || (isOfflineMode && useOfflineScheme)
    val showOfflineBadge = isOfflineMode || renderOfflineCanvas

    BoxWithConstraints(modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceVariant)) {
        val hasVerticalRoom = maxHeight >= 250.dp
        if (renderOfflineCanvas) {
            OfflineUralskMapCanvas(
                state = offlineMapState,
                places = offlinePlaces,
                selectedId = selectedId,
                activeRoute = activeRoute,
                routeBadgeText = routeBadgeText,
                userLocation = userLocation,
                userHeadingDegrees = userHeadingDegrees,
                dark = dark,
                onSelectPlace = onSelectOfflinePlace,
                onClearSelection = onClearOfflineSelection,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AndroidView(
                factory = { cityMap.view },
                modifier = Modifier
                    .fillMaxSize()
                    .layout { measurable, constraints ->
                        val extraBottom = 56.dp.roundToPx()
                        val expanded = constraints.copy(
                            minHeight = constraints.minHeight + extraBottom,
                            maxHeight = if (constraints.hasBoundedHeight) {
                                constraints.maxHeight + extraBottom
                            } else {
                                constraints.maxHeight
                            },
                        )
                        val placeable = measurable.measure(expanded)
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    },
            )
        }

        if (showControls) {
            val safeOpenOffline = rememberSafeClick(onClick = onOpenOfflineDialog)
            val safeMoveToCity = rememberSafeClick(onClick = onMoveToCity)
            val safeNotifications = rememberSafeClick(onClick = onNotifications)
            val safeCompassClick = rememberSafeClick(onClick = onCompassClick)
            val safeBusCatalog = rememberSafeClick(onClick = onOpenBusCatalog)
            val safeMyLocation = rememberSafeClick(onClick = onMyLocation)

            // Единая верхняя строка: левая пилюля и правый блок никогда не перекрывают друг друга на узких экранах
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Surface(
                        onClick = safeOpenOffline,
                        shape = CircleShape,
                        color = if (showOfflineBadge) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (showOfflineBadge) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (showOfflineBadge) {
                                Icon(
                                    painterResource(R.drawable.ic_offline_map),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    stringResource(
                                        if (!isNetworkOnline) R.string.offline_badge_no_net else R.string.offline_badge_manual,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else {
                                Image(
                                    painterResource(R.drawable.ic_wayly_logo),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)),
                                )
                                Text(
                                    stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Правый кластер: «Весь город» + колокольчик уведомлений
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = safeMoveToCity,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                Icons.Default.Place,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                stringResource(R.string.whole_city),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    Surface(
                        onClick = safeNotifications,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 4.dp,
                    ) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Notifications,
                                contentDescription = stringResource(R.string.notifications),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                            if (hasUnreadNotices) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(9.dp).size(7.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                                )
                            }
                        }
                    }
                }
            }

            val liveCompassBearing = if (renderOfflineCanvas) {
                userHeadingDegrees ?: 0f
            } else {
                cityMap.bearingDegrees
            }

            if (hasVerticalRoom) {
                // Zoom + / - on the LEFT side (16 dp от края + зазор 12 dp — без случайных нажатий)
                val canZoomIn = if (renderOfflineCanvas) {
                    offlineMapState.zoom < OfflineMapState.MAX_ZOOM
                } else {
                    val z = cityMap.zoomLevel
                    z != null && z < UralskMap.MAX_ZOOM
                }
                val canZoomOut = if (renderOfflineCanvas) {
                    offlineMapState.zoom > OfflineMapState.MIN_ZOOM
                } else {
                    val z = cityMap.zoomLevel
                    z != null && z > UralskMap.MIN_ZOOM
                }
                Column(
                    Modifier.align(Alignment.CenterStart).padding(start = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ZoomButton("+", R.string.zoom_in, canZoomIn) {
                        if (renderOfflineCanvas) offlineMapState.zoomBy(0.8f) else cityMap.zoomBy(1f)
                    }
                    ZoomButton("−", R.string.zoom_out, canZoomOut) {
                        if (renderOfflineCanvas) offlineMapState.zoomBy(-0.8f) else cityMap.zoomBy(-1f)
                    }
                }

                // Правая панель управления картой (увеличенные кнопки 46 dp + зазор 14 dp и отступ сверху 72 dp от колокольчика)
                val compassDesc = stringResource(R.string.nav_compass_reset)
                val busShortcutDesc = stringResource(R.string.bus_layer_shortcut)
                Column(
                    Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Постоянная кнопка Компаса
                    Surface(
                        onClick = safeCompassClick,
                        shape = CircleShape,
                        color = if (compassFollowActive) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                        },
                        border = BorderStroke(
                            if (compassFollowActive) 1.5.dp else 1.dp,
                            if (compassFollowActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        shadowElevation = 4.dp,
                    ) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clearAndSetSemantics {
                                    contentDescription = compassDesc
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            CompassNeedleIcon(
                                bearingDegrees = liveCompassBearing,
                                modifier = Modifier.size(27.dp),
                            )
                        }
                    }

                    // Быстрая кнопка справочника автобусов Уральска
                    Surface(
                        onClick = safeBusCatalog,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shadowElevation = 4.dp,
                    ) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clearAndSetSemantics {
                                    contentDescription = busShortcutDesc
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_stop),
                                contentDescription = null,
                                tint = Color(0xFF2563EB),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }

            // Кнопка "Моё местоположение / Режим компаса" внизу справа (48 dp и поднята на 18 dp от шторки)
            Surface(
                onClick = safeMyLocation,
                shape = CircleShape,
                color = if (compassFollowActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                },
                border = BorderStroke(
                    1.dp,
                    if (compassFollowActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                shadowElevation = 4.dp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 18.dp),
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (compassFollowActive) {
                        CompassNeedleIcon(
                            bearingDegrees = liveCompassBearing,
                            modifier = Modifier.size(25.dp),
                        )
                    } else {
                        Icon(
                            painterResource(R.drawable.ic_my_location),
                            contentDescription = stringResource(R.string.my_location),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            // Баннер прогресса скачивания офлайн-карты Уральска
            if (preloadState != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = 18.dp, end = 76.dp),
                ) {
                    Column(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.offline_downloading_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = onCancelPreload,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    stringResource(R.string.offline_download_cancel),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = {
                                if (preloadState.total > 0) preloadState.done.toFloat() / preloadState.total else 0f
                            },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        )
                        Text(
                            stringResource(
                                R.string.offline_downloading_progress,
                                preloadState.done,
                                preloadState.total,
                                preloadState.cacheMb,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            } else if (isOfflineMode && (showUncachedOfflineHint || useOfflineScheme)) {
                // Подсказка для незагруженного района без интернета: переключение на встроенную схему в 1 тап
                Surface(
                    onClick = { onToggleOfflineScheme(!useOfflineScheme) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    shadowElevation = 5.dp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 12.dp, bottom = 18.dp, end = 76.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_offline_map),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        if (useOfflineScheme) {
                            Text(
                                stringResource(R.string.offline_back_to_2gis),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        } else {
                            Text(
                                stringResource(R.string.offline_uncached_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(R.string.offline_switch_to_scheme),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompassNeedleIcon(bearingDegrees: Float, modifier: Modifier = Modifier) {
    val southColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
    val ringColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    Canvas(modifier.rotate(-bearingDegrees)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(
            color = ringColor,
            radius = size.minDimension * 0.46f,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()),
        )
        val northPath = Path().apply {
            moveTo(cx, size.height * 0.10f)
            lineTo(cx + size.width * 0.18f, cy)
            lineTo(cx - size.width * 0.18f, cy)
            close()
        }
        val southPath = Path().apply {
            moveTo(cx, size.height * 0.90f)
            lineTo(cx + size.width * 0.18f, cy)
            lineTo(cx - size.width * 0.18f, cy)
            close()
        }
        drawPath(northPath, Color(0xFFEF4444))
        drawPath(southPath, southColor)
        drawCircle(Color.White, radius = size.width * 0.09f)
    }
}

@Composable
internal fun BusNumberBadge(
    number: String,
    colorHex: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val bgColor = remember(colorHex) {
        try {
            Color(android.graphics.Color.parseColor(colorHex))
        } catch (_: Exception) {
            Color(0xFF16A34A)
        }
    }
    val shape = RoundedCornerShape(9.dp)
    val content: @Composable () -> Unit = {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_stop),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
            Text(
                number,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = bgColor,
            border = if (selected) BorderStroke(2.dp, Color.White) else null,
            shadowElevation = if (selected) 3.dp else 1.dp,
            content = content,
        )
    } else {
        Surface(
            shape = shape,
            color = bgColor,
            border = if (selected) BorderStroke(2.dp, Color.White) else null,
            content = content,
        )
    }
}

@Composable
private fun ZoomButton(symbol: String, @StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    val description = stringResource(label)
    val safeClick = rememberSafeClick(delayMs = 180L, onClick = onClick)
    Surface(
        onClick = safeClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 4.dp,
    ) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
            Text(
                symbol,
                Modifier.clearAndSetSemantics { contentDescription = description },
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ActiveRouteBanner(
    route: WalkingRoute,
    routeMode: RouteTransportMode,
    summary: String,
    building: Boolean,
    onModeChange: (RouteTransportMode) -> Unit,
    onSelectBusAlternative: (String) -> Unit,
    onSwapBusLineDirection: () -> Unit,
    onFocusStopPoint: (GeoPoint) -> Unit,
    onStartNavigation: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    var stopsExpanded by remember(route.title, route.busRouteReverse, route.busTrip?.route?.number) {
        mutableStateOf(false)
    }
    val busLine = route.busRouteOverlay
    val busTrip = route.busTrip

    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    busLine != null -> BusNumberBadge(busLine.badgeNumber, busLine.badgeColorHex)
                    busTrip != null -> BusNumberBadge(busTrip.route.badgeNumber, busTrip.route.badgeColorHex)
                    else -> Icon(
                        painterResource(
                            when (routeMode) {
                                RouteTransportMode.CAR -> R.drawable.ic_taxi
                                RouteTransportMode.BUS -> R.drawable.ic_stop
                                RouteTransportMode.WALK -> R.drawable.ic_walk
                            },
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        if (busLine != null) busLine.title else route.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when {
                        busLine != null -> "→ ${busLine.directionLabel(route.busRouteReverse)}"
                        busTrip != null -> "$summary · ${busTrip.fareLabel}"
                        route.usedOfflineGraph -> "$summary · ${stringResource(R.string.offline_route_dijkstra)}"
                        else -> summary
                    }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (busLine != null) {
                        Text(
                            "${stringResource(R.string.bus_interval, busLine.intervalMinutes)} · ${busLine.scheduleHours} · ${busLine.fareLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.74f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (route.usedOfflineGraph && route.streetSummary.isNotBlank() && busTrip == null) {
                        Text(
                            route.streetSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onClear, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.route_clear),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (busLine == null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Переключатель Пешком / Автобус / Авто (как в 2GIS)
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        RouteModePill(
                            label = stringResource(R.string.nav_mode_walk),
                            selected = routeMode == RouteTransportMode.WALK,
                            enabled = !building,
                            onClick = { onModeChange(RouteTransportMode.WALK) },
                        )
                        RouteModePill(
                            label = stringResource(R.string.nav_mode_bus),
                            selected = routeMode == RouteTransportMode.BUS,
                            enabled = !building,
                            onClick = { onModeChange(RouteTransportMode.BUS) },
                        )
                        RouteModePill(
                            label = stringResource(R.string.nav_mode_car),
                            selected = routeMode == RouteTransportMode.CAR,
                            enabled = !building,
                            onClick = { onModeChange(RouteTransportMode.CAR) },
                        )
                    }

                    // Кнопка запуска 2GIS-Навигатора "Поехали"
                    Button(
                        onClick = onStartNavigation,
                        enabled = !building && route.points.size >= 2,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0E9F57),
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_my_location),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            stringResource(R.string.nav_go),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
            }

            // Подробная 2ГИС-карточка проезда на автобусе (посадка -> направление -> выход)
            if (busTrip != null) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "→ ${busTrip.directionName}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.bus_trip_board, busTrip.boardStop.name),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${stringResource(R.string.bus_trip_alight, busTrip.alightStop.name)} (${
                                stringResource(R.string.bus_stops_count, busTrip.stopsCount)
                            })",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${stringResource(R.string.bus_trip_walk_to, RouteEngine.formatDistance(context, busTrip.walkToBoardMeters))} · ${
                                stringResource(R.string.bus_trip_walk_from, RouteEngine.formatDistance(context, busTrip.walkFromAlightMeters))
                            }",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (route.busAlternatives.size > 1) {
                            Spacer(Modifier.height(2.dp))
                            LazyRow(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                item {
                                    Text(
                                        stringResource(R.string.bus_trip_alternatives),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                items(route.busAlternatives, key = { "alt-${it.route.number}" }) { alt ->
                                    BusNumberBadge(
                                        number = alt.route.badgeNumber,
                                        colorHex = alt.route.badgeColorHex,
                                        selected = alt.route.number == busTrip.route.number,
                                        onClick = { onSelectBusAlternative(alt.route.number) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Раскрывающийся список остановок маршрута (и для линии автобуса, и для проезда)
            if (route.busStopsOnMap.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (busLine != null) {
                        FilledTonalButton(
                            onClick = onSwapBusLineDirection,
                            enabled = !building,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "⇄ ${stringResource(R.string.bus_direction_swap)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    TextButton(
                        onClick = { stopsExpanded = !stopsExpanded },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (stopsExpanded) {
                                stringResource(R.string.bus_stops_list_hide)
                            } else {
                                stringResource(R.string.bus_stops_list_show, route.busStopsOnMap.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (stopsExpanded) {
                    Surface(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            route.busStopsOnMap.forEachIndexed { idx, stop ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onFocusStopPoint(stop.point) }
                                        .padding(vertical = 5.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(if (idx == 0 || idx == route.busStopsOnMap.lastIndex) 10.dp else 7.dp)
                                            .background(
                                                if (idx == 0 || idx == route.busStopsOnMap.lastIndex) {
                                                    Color(0xFF0E9F57)
                                                } else {
                                                    Color(0xFF2563EB)
                                                },
                                                CircleShape,
                                            ),
                                    )
                                    Text(
                                        stop.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (idx == 0 || idx == route.busStopsOnMap.lastIndex) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun RouteModePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun CitySearchField(
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    extraFilterCount: Int,
    onFilters: () -> Unit,
) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        placeholder = {
            Text(
                stringResource(R.string.search_hint),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Default.Close, stringResource(R.string.clear_search))
                    }
                }
                IconButton(onClick = onFilters) {
                    Box {
                        Icon(
                            painterResource(R.drawable.ic_tune),
                            stringResource(R.string.filters_title),
                            tint = if (extraFilterCount > 0) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp),
                        )
                        if (extraFilterCount > 0) {
                            Box(
                                Modifier.align(Alignment.TopEnd)
                                    .size(14.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    extraFilterCount.toString(),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = fill,
            unfocusedContainerColor = fill,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = Color.Transparent,
        ),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
}

@Composable
private fun PlaceCategories(category: PlaceCategory?, onCategory: (PlaceCategory?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            CategoryChip(null, category == null) { onCategory(null) }
        }
        items(PlaceCategory.entries.filter { it != PlaceCategory.OTHER }) { item ->
            CategoryChip(item, item == category) { onCategory(item) }
        }
    }
}

@Composable
private fun CategoryChip(category: PlaceCategory?, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(stringResource(category?.label ?: R.string.category_all), style = MaterialTheme.typography.labelMedium) },
        leadingIcon = category?.let {
            { Icon(painterResource(it.iconResource), contentDescription = null, modifier = Modifier.size(15.dp)) }
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun PriceFilterRow(selected: PriceLevel?, onSelect: (PriceLevel?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.price_all)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
        items(PriceLevel.entries) { level ->
            FilterChip(
                selected = selected == level,
                onClick = { onSelect(if (selected == level) null else level) },
                label = { Text(stringResource(level.label)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
    }
}

@Composable
private fun DistanceFilterRow(
    selected: DistanceFilter,
    onSelect: (DistanceFilter) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(DistanceFilter.entries) { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.label)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
    }
}

@Composable
private fun ResultSummary(count: Int, listOpen: Boolean, onToggleList: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (count == 0) stringResource(R.string.places_empty) else stringResource(R.string.places_found, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (count > 0) {
            FilledTonalButton(
                onClick = onToggleList,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(17.dp))
                Text(stringResource(if (listOpen) R.string.list_hide else R.string.list_show), Modifier.padding(start = 5.dp))
            }
        }
    }
}

@Composable
private fun FeaturedPlacePreview(
    place: Place,
    walkSummary: String,
    taxiEstimate: TaxiEstimate,
    onSelect: () -> Unit,
    onWalk: () -> Unit,
    onTaxi: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onSelect,
            color = Color.Transparent,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PlaceTile(place, Modifier.size(46.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        place.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val cleanDescription = place.description.takeUnless { it.equals("Place", ignoreCase = true) }.orEmpty()
                    val subtitle = listOf(
                        place.address.ifBlank { cleanDescription.ifBlank { stringResource(place.category.label) } },
                        place.estimatedCost,
                    ).filter(String::isNotBlank).joinToString(" · ")
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    place.matchedReviewSnippet?.let { snippet ->
                        ReviewMatchBanner(snippet = snippet)
                    }
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DualTransportBar(
            walkSummary = walkSummary,
            taxiEstimate = taxiEstimate,
            onWalk = onWalk,
            onTaxi = onTaxi,
        )
    }
}

@Composable
private fun DualTransportBar(
    walkSummary: String,
    taxiEstimate: TaxiEstimate,
    onWalk: () -> Unit,
    onTaxi: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Walk button (builds route right on the map)
        Surface(
            onClick = onWalk,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_walk),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.walk),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                    )
                    Text(
                        walkSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Yandex Go Taxi button (Uralsk tariff estimate + opens Yandex Go with route)
        Surface(
            onClick = onTaxi,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(14.dp),
            color = YandexTaxiYellow,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_taxi),
                    contentDescription = null,
                    tint = YandexTaxiInk,
                    modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "${stringResource(R.string.taxi_yandex)} · ${taxiEstimate.formattedPrice}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = YandexTaxiInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.taxi_yandex_subtitle, taxiEstimate.rideMinutes),
                        style = MaterialTheme.typography.labelSmall,
                        color = YandexTaxiInk.copy(alpha = 0.76f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceListRow(place: Place, distanceLabel: String, onSelect: (Place) -> Unit) {
    OutlinedCard(
        onClick = { onSelect(place) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlaceTile(place, Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        place.name,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (distanceLabel.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        ) {
                            Text(
                                distanceLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (place.rating != null || place.estimatedCost.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        place.rating?.let { score ->
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFFFB300),
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                stringResource(R.string.rating_value, score),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (place.reviewCount > 0) {
                            Text(
                                "(${place.reviewCount})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (place.estimatedCost.isNotBlank()) {
                            Text(
                                place.estimatedCost,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                val subtitle = place.address.ifBlank { place.description }
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                place.matchedReviewSnippet?.let { snippet ->
                    ReviewMatchBanner(snippet = snippet)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReviewMatchBanner(
    snippet: String,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
    ) {
        Text(
            "${stringResource(R.string.review_match_badge)} $snippet",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private enum class PlaceCardTab { OVERVIEW, REVIEWS, IN_BUILDING }

@Composable
private fun SelectedPlace(
    place: Place,
    walkSummary: String,
    taxiEstimate: TaxiEstimate,
    localReviews: List<UserReview>,
    dgisReviews: DgisReviewsResult?,
    loadingReviews: Boolean,
    loadingMoreReviews: Boolean,
    buildingOrgs: List<Place>,
    stopArrivals: List<StopBusArrival>,
    loadingStopArrivals: Boolean,
    isSaved: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    currentUserId: String?,
    onWriteReview: () -> Unit,
    onDeleteReview: (UserReview) -> Unit,
    onLoadMoreReviews: () -> Unit,
    onSelectOrg: (Place) -> Unit,
    onOpenUrl: (String) -> Unit,
    onWalk: () -> Unit,
    onTaxi: () -> Unit,
    onOpenBusLine: (BusRouteInfo, Boolean) -> Unit,
) {
    var activeTab by remember(place.id) { mutableStateOf(PlaceCardTab.OVERVIEW) }
    var photoViewerState by remember(place.id) { mutableStateOf<Pair<List<DgisPhoto>, Int>?>(null) }

    val cleanDescription = place.description.takeUnless {
        it.isBlank() || it.equals("Place", ignoreCase = true) ||
            it.equals("Street", ignoreCase = true) || it.equals("Building", ignoreCase = true) ||
            it == place.address
    }.orEmpty()
    val effectiveRating = dgisReviews?.rating
        ?: place.rating
        ?: localReviews.takeIf { it.isNotEmpty() }?.let { list ->
            list.map { it.rating }.average().toFloat()
        }
    val remoteCount = maxOf(dgisReviews?.reviewsCount ?: 0, place.totalReviews, place.reviewCount)
    val reviewsCountTotal = remoteCount + localReviews.size
    val remoteItems = dgisReviews?.reviews.orEmpty()
    val placePhotos = dgisReviews?.photos.orEmpty()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Compact 2GIS-style header: icon + title + inline rating & category + save + close
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlaceTile(place, Modifier.size(48.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    place.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    onClick = { if (effectiveRating != null || reviewsCountTotal > 0) activeTab = PlaceCardTab.REVIEWS },
                    color = Color.Transparent,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (effectiveRating != null) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFFFB300),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                stringResource(R.string.rating_value, effectiveRating),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (reviewsCountTotal > 0) {
                                Text(
                                    "($reviewsCountTotal)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(
                            cleanDescription.ifBlank { stringResource(place.category.label) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(onClick = onSave, modifier = Modifier.size(38.dp)) {
                Icon(
                    painterResource(if (isSaved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline),
                    stringResource(if (isSaved) R.string.favorite_remove else R.string.favorite_add),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.close), modifier = Modifier.size(22.dp))
            }
        }

        // Primary action row right at the top: Walk (map route) + Taxi (Yandex Go price & deeplink)
        DualTransportBar(
            walkSummary = walkSummary,
            taxiEstimate = taxiEstimate,
            onWalk = onWalk,
            onTaxi = onTaxi,
        )

        // 2GIS-style horizontal tabs: Обзор / Отзывы (N) / В здании (M)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PlaceSectionTab(
                title = stringResource(R.string.place_tab_overview),
                selected = activeTab == PlaceCardTab.OVERVIEW,
                onClick = { activeTab = PlaceCardTab.OVERVIEW },
                modifier = Modifier.weight(1f),
            )
            PlaceSectionTab(
                title = if (reviewsCountTotal > 0) {
                    "${stringResource(R.string.place_tab_reviews)} ($reviewsCountTotal)"
                } else {
                    stringResource(R.string.place_tab_reviews)
                },
                selected = activeTab == PlaceCardTab.REVIEWS,
                onClick = { activeTab = PlaceCardTab.REVIEWS },
                modifier = Modifier.weight(1f),
            )
            if (buildingOrgs.isNotEmpty()) {
                PlaceSectionTab(
                    title = "${stringResource(R.string.place_tab_in_building)} (${buildingOrgs.size})",
                    selected = activeTab == PlaceCardTab.IN_BUILDING,
                    onClick = { activeTab = PlaceCardTab.IN_BUILDING },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        when (activeTab) {
            PlaceCardTab.OVERVIEW -> {
                place.matchedReviewSnippet?.let { snippet ->
                    ReviewMatchBanner(
                        snippet = snippet,
                        onClick = { activeTab = PlaceCardTab.REVIEWS },
                    )
                }

                if (place.category == PlaceCategory.STOP) {
                    StopTransitBoard(
                        stop = place,
                        arrivals = stopArrivals,
                        loading = loadingStopArrivals,
                        onOpenBusLine = onOpenBusLine,
                    )
                }

                if (placePhotos.isNotEmpty()) {
                    PlacePhotoGallery(
                        photos = placePhotos,
                        placeName = place.name,
                        onOpenPhoto = { idx -> photoViewerState = placePhotos to idx },
                    )
                }

                if (place.address.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Default.Place,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            place.address,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Compact row: Average check / entry cost + Call button side by side
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (place.estimatedCost.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Text(
                                stringResource(R.string.estimated_cost_prefix, place.estimatedCost),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }

                    if (place.phone.isNotBlank()) {
                        Surface(
                            onClick = { onOpenUrl("tel:${place.phone.replace(" ", "")}") },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    Icons.Default.Phone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    stringResource(R.string.call_action),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                if (place.workHours.isNotBlank()) {
                    val statusColor = when (place.isOpenNow) {
                        true -> Color(0xFF1F9D55)
                        false -> MaterialTheme.colorScheme.error
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(8.dp).background(statusColor, CircleShape))
                        Text(
                            place.workHours,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor,
                            fontWeight = if (place.isOpenNow != null) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val latestRemote = remoteItems.firstOrNull()
                if (loadingReviews) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.loading_reviews),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (latestRemote != null) {
                    ReviewItemCard(
                        authorName = latestRemote.authorName,
                        subtitle = latestRemote.dateLabel,
                        rating = latestRemote.rating,
                        text = latestRemote.text,
                        officialAnswer = null,
                        photos = latestRemote.photos,
                        onOpenPhoto = { idx -> photoViewerState = latestRemote.photos to idx },
                    )
                    TextButton(
                        onClick = { activeTab = PlaceCardTab.REVIEWS },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        Text(
                            if (reviewsCountTotal > 0) {
                                "${stringResource(R.string.all_reviews_action)} ($reviewsCountTotal)"
                            } else {
                                stringResource(R.string.all_reviews_action)
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    FilledTonalButton(
                        onClick = onWriteReview,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(stringResource(R.string.write_review), fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            PlaceCardTab.REVIEWS -> {
                if (dgisReviews?.fromOfflineCache == true) {
                    Text(
                        stringResource(R.string.offline_reviews_notice),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val allRatings = localReviews.map { it.rating } + remoteItems.map { it.rating }.filter { it > 0 }
                if (effectiveRating != null || allRatings.isNotEmpty()) {
                    RatingSummaryCard(
                        rating = effectiveRating,
                        totalCount = reviewsCountTotal,
                        sampleRatings = allRatings,
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onWriteReview,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(
                            stringResource(R.string.write_review),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    place.reviewsUrl?.let { url ->
                        OutlinedButton(
                            onClick = { onOpenUrl(url) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                stringResource(R.string.read_reviews),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }

                localReviews.forEach { review ->
                    val isMine = currentUserId != null && review.userId == currentUserId
                    ReviewItemCard(
                        authorName = review.authorName.ifBlank { stringResource(R.string.profile_guest) },
                        subtitle = if (isMine) stringResource(R.string.your_review_badge) else "",
                        rating = review.rating,
                        text = review.text,
                        officialAnswer = null,
                        onDelete = if (isMine) {
                            { onDeleteReview(review) }
                        } else {
                            null
                        },
                    )
                }

                if (loadingReviews) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            stringResource(R.string.loading_reviews),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (remoteItems.isNotEmpty()) {
                    remoteItems.forEach { review: DgisReview ->
                        ReviewItemCard(
                            authorName = review.authorName,
                            subtitle = review.dateLabel,
                            rating = review.rating,
                            text = review.text,
                            officialAnswer = review.officialAnswer,
                            photos = review.photos,
                            onOpenPhoto = { idx -> photoViewerState = review.photos to idx },
                        )
                    }
                    if (!dgisReviews?.nextLink.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = onLoadMoreReviews,
                            enabled = !loadingMoreReviews,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            if (loadingMoreReviews) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text(stringResource(R.string.load_more_reviews), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else if (localReviews.isEmpty()) {
                    Text(
                        stringResource(R.string.no_reviews_yet),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }

            PlaceCardTab.IN_BUILDING -> {
                if (buildingOrgs.isEmpty()) {
                    Text(
                        stringResource(R.string.building_orgs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    buildingOrgs.forEach { org ->
                        PlaceListRow(
                            place = org,
                            distanceLabel = "",
                            onSelect = onSelectOrg,
                        )
                    }
                }
            }
        }
    }

    photoViewerState?.let { (photos, startIndex) ->
        FullscreenPhotoDialog(
            photos = photos,
            initialIndex = startIndex,
            onDismiss = { photoViewerState = null },
        )
    }
}

@Composable
private fun PlacePhotoGallery(
    photos: List<DgisPhoto>,
    placeName: String,
    onOpenPhoto: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "${stringResource(R.string.place_photos_title)} · ${photos.size}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(photos, key = { _, p -> p.previewUrl }) { index, photo ->
                Surface(
                    onClick = { onOpenPhoto(index) },
                    modifier = Modifier.width(146.dp).height(98.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    RemotePlacePhoto(
                        url = photo.previewUrl,
                        contentDescription = placeName,
                        modifier = Modifier.fillMaxSize(),
                        maxWidthPx = 480,
                    )
                }
            }
        }
    }
}

@Composable
private fun FullscreenPhotoDialog(
    photos: List<DgisPhoto>,
    initialIndex: Int,
    onDismiss: () -> Unit,
) {
    var index by remember(photos, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)))
    }
    val current = photos.getOrNull(index) ?: return

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f)),
        ) {
            RemotePlacePhoto(
                url = current.fullUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(vertical = 56.dp),
                maxWidthPx = 1440,
                contentScale = ContentScale.Fit,
            )

            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.6f),
                ) {
                    Text(
                        "${index + 1} / ${photos.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.6f),
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.photo_fullscreen_close),
                            tint = Color.White,
                        )
                    }
                }
            }

            if (photos.size > 1) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { index = if (index > 0) index - 1 else photos.lastIndex },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.16f),
                    ) {
                        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                    Surface(
                        onClick = { index = (index + 1) % photos.size },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.16f),
                    ) {
                        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceSectionTab(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) else null,
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RatingSummaryCard(
    rating: Float?,
    totalCount: Int,
    sampleRatings: List<Int>,
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    rating?.let { stringResource(R.string.rating_value, it) } ?: "—",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val stars = (rating ?: 0f).roundToInt().coerceIn(0, 5)
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    repeat(5) { idx ->
                        Icon(
                            Icons.Default.Star,
                            contentDescription = null,
                            tint = if (idx < stars) Color(0xFFFFB300) else MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                if (totalCount > 0) {
                    Text(
                        stringResource(R.string.reviews_count_label, totalCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (sampleRatings.isNotEmpty()) {
                val maxSample = sampleRatings.size.coerceAtLeast(1)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (star in 5 downTo 1) {
                        val count = sampleRatings.count { it == star }
                        val fraction = (count.toFloat() / maxSample.toFloat()).coerceIn(0f, 1f)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                star.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(10.dp),
                            )
                            Box(
                                Modifier.weight(1f).height(6.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape),
                            ) {
                                if (fraction > 0f) {
                                    Box(
                                        Modifier.fillMaxWidth(fraction).height(6.dp)
                                            .background(Color(0xFFFFB300), CircleShape),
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

@Composable
private fun ReviewItemCard(
    authorName: String,
    subtitle: String,
    rating: Int,
    text: String,
    officialAnswer: String?,
    photos: List<DgisPhoto> = emptyList(),
    onOpenPhoto: ((Int) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val initial = authorName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(28.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        initial,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        authorName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (rating > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        repeat(5) { idx ->
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = if (idx < rating) Color(0xFFFFB300) else MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            if (text.isNotBlank()) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (photos.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(photos, key = { idx, p -> "${p.previewUrl}_$idx" }) { idx, photo ->
                        Surface(
                            onClick = { onOpenPhoto?.invoke(idx) },
                            modifier = Modifier.width(88.dp).height(64.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            RemotePlacePhoto(
                                url = photo.previewUrl,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                maxWidthPx = 320,
                            )
                        }
                    }
                }
            }
            if (!officialAnswer.isNullOrBlank()) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.official_answer_label),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            officialAnswer,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StopTransitBoard(
    stop: Place,
    arrivals: List<StopBusArrival>,
    loading: Boolean,
    onOpenBusLine: (BusRouteInfo, Boolean) -> Unit,
) {
    var dirFilter by remember(stop.id) { mutableIntStateOf(0) } // 0 = все, 1 = туда, 2 = обратно
    val filtered = remember(arrivals, dirFilter) {
        when (dirFilter) {
            1 -> arrivals.filter { !it.reverseDirection }
            2 -> arrivals.filter { it.reverseDirection }
            else -> arrivals
        }
    }

    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_stop),
                        contentDescription = null,
                        tint = Color(0xFF2563EB),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(R.string.bus_stop_board_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }

            if (arrivals.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = dirFilter == 0,
                            onClick = { dirFilter = 0 },
                            label = { Text(stringResource(R.string.bus_stop_dir_all), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                    item {
                        FilterChip(
                            selected = dirFilter == 1,
                            onClick = { dirFilter = 1 },
                            label = { Text(stringResource(R.string.bus_stop_dir_forward), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                    item {
                        FilterChip(
                            selected = dirFilter == 2,
                            onClick = { dirFilter = 2 },
                            label = { Text(stringResource(R.string.bus_stop_dir_reverse), style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }

            when {
                loading && arrivals.isEmpty() -> Text(
                    stringResource(R.string.bus_stop_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                filtered.isEmpty() -> Text(
                    stringResource(R.string.bus_stop_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> filtered.take(10).forEach { arrival ->
                    StopArrivalRow(
                        arrival = arrival,
                        onClick = { onOpenBusLine(arrival.route, arrival.reverseDirection) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StopArrivalRow(
    arrival: StopBusArrival,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BusNumberBadge(arrival.route.badgeNumber, arrival.route.badgeColorHex)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "→ ${arrival.directionName}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val stopsCount = arrival.route.stopsForDirection(arrival.reverseDirection).size
                val meta = if (stopsCount > 0) {
                    "${stringResource(R.string.bus_stops_count, stopsCount)} · ${arrival.route.fareLabel}"
                } else {
                    arrival.route.fareLabel
                }
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    stringResource(R.string.bus_show_on_map),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
internal fun PlaceTile(place: Place, modifier: Modifier = Modifier) {
    val accent = Color(android.graphics.Color.parseColor(place.category.markerColor))
    Box(
        modifier.background(
            Brush.linearGradient(listOf(accent, accent.copy(alpha = .72f))),
            RoundedCornerShape(12.dp),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(place.category.iconResource),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp),
        )
    }
}

private val PlaceCategory.label: Int
    get() = when (this) {
        PlaceCategory.FOOD -> R.string.category_food
        PlaceCategory.LEISURE -> R.string.category_leisure
        PlaceCategory.ATTRACTION -> R.string.category_attraction
        PlaceCategory.PHARMACY -> R.string.category_pharmacy
        PlaceCategory.STOP -> R.string.category_stop
        PlaceCategory.OTHER -> R.string.category_other
    }

private val PriceLevel.label: Int
    get() = when (this) {
        PriceLevel.FREE -> R.string.price_free
        PriceLevel.BUDGET -> R.string.price_budget
        PriceLevel.MEDIUM -> R.string.price_medium
        PriceLevel.HIGH -> R.string.price_high
    }

private val DistanceFilter.label: Int
    get() = when (this) {
        DistanceFilter.ANY -> R.string.distance_any
        DistanceFilter.NEAREST -> R.string.distance_nearest
        DistanceFilter.KM1 -> R.string.distance_1km
        DistanceFilter.KM2 -> R.string.distance_2km
    }
