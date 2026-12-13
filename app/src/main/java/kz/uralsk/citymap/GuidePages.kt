package kz.uralsk.citymap

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kz.uralsk.citymap.data.BusRouteInfo
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.UralskTransitCatalog
import ru.dgis.sdk.coordinates.GeoPoint

internal enum class GuideTab(@StringRes val label: Int) {
    MAP(R.string.tab_map),
    FAVORITES(R.string.tab_favorites),
    ROUTES(R.string.tab_routes),
    PROFILE(R.string.tab_profile),
}

internal enum class CityWalk(
    @StringRes val title: Int,
    @StringRes val points: Int,
    val distanceMeters: Int,
    val durationMinutes: Int,
    val waypoints: List<GeoPoint>,
    val featured: Boolean = false,
) {
    CENTER(
        title = R.string.walk_center,
        points = R.string.walk_center_stops,
        distanceMeters = 2400,
        durationMinutes = 35,
        waypoints = RouteEngine.centerWalkWaypoints,
        featured = true,
    ),
    PARK(
        title = R.string.walk_park,
        points = R.string.walk_park_stops,
        distanceMeters = 1200,
        durationMinutes = 20,
        waypoints = RouteEngine.parkWalkWaypoints,
    ),
    EMBANKMENT(
        title = R.string.walk_embankment,
        points = R.string.walk_embankment_stops,
        distanceMeters = 2100,
        durationMinutes = 28,
        waypoints = RouteEngine.embankmentWalkWaypoints,
    ),
}

internal sealed interface PlaceResults {
    data object Loading : PlaceResults
    data object Error : PlaceResults
    data class Ready(val places: List<Place>) : PlaceResults
}

@Composable
internal fun GuideHeader(
    @StringRes title: Int?,
    hasNotices: Boolean,
    showClearAction: Boolean = false,
    onClear: () -> Unit = {},
    onBack: () -> Unit,
    onNotifications: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        if (title != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    stringResource(R.string.city_name),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                    Text(
                        stringResource(title),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (showClearAction) {
                        TextButton(onClick = onClear) {
                            Text(stringResource(R.string.notifications_clear))
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0F172A),
                ) {
                    Image(
                        painterResource(R.drawable.ic_wayly_logo),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(40.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        stringResource(R.string.city_guide),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = onNotifications) {
                    Box {
                        Icon(
                            Icons.Default.Notifications,
                            stringResource(R.string.notifications),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                        if (hasNotices) {
                            Box(
                                Modifier.align(Alignment.TopEnd).size(8.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GuideNavigation(selected: GuideTab, dark: Boolean, onSelect: (GuideTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GuideTab.entries.forEach { tab ->
                    val active = tab == selected
                    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    val activeBg = if (active && !dark) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        Color.Transparent
                    }
                    Column(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(activeBg)
                            .selectable(active, role = Role.Tab) { onSelect(tab) }
                            .padding(horizontal = 2.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        when (tab) {
                            GuideTab.MAP -> Icon(Icons.Default.Place, null, tint = color, modifier = Modifier.size(23.dp))
                            GuideTab.FAVORITES -> Icon(
                                if (active) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                null,
                                tint = color,
                                modifier = Modifier.size(23.dp),
                            )
                            GuideTab.ROUTES -> Icon(
                                painterResource(R.drawable.ic_route),
                                null,
                                tint = color,
                                modifier = Modifier.size(23.dp),
                            )
                            GuideTab.PROFILE -> Icon(Icons.Default.Person, null, tint = color, modifier = Modifier.size(23.dp))
                        }
                        Text(
                            stringResource(tab.label),
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier.width(34.dp).height(3.dp).background(
                                if (active) color else Color.Transparent,
                                CircleShape,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun FavoritesPage(
    places: List<Place>,
    referencePoint: GeoPoint,
    onFindPlaces: () -> Unit,
    onOpenPlace: (Place) -> Unit,
    onRemove: (Place) -> Unit,
) {
    val context = LocalContext.current
    if (places.isEmpty()) {
        EmptyGuidePage(
            Icons.Default.FavoriteBorder,
            R.string.favorites_empty,
            R.string.favorites_tip,
            R.string.favorites_map,
            onFindPlaces,
        )
    } else {
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { GuidePageTitle(R.string.tab_favorites) }
            items(places, key = Place::id) { place ->
                val walkSummary = remember(place.id, referencePoint) {
                    RouteEngine.formatPlaceWalkSummary(context, referencePoint, place)
                }
                OutlinedCard(
                    onClick = { onOpenPlace(place) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PlaceTile(place, Modifier.width(68.dp).height(54.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                place.name,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_walk),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    walkSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = { onRemove(place) }) {
                            Icon(
                                painterResource(R.drawable.ic_bookmark_filled),
                                stringResource(R.string.favorite_remove),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RoutesPage(
    loading: CityWalk?,
    loadingBusNumber: String?,
    busCatalogVersion: Int,
    initialShowBuses: Boolean,
    onOpenRoute: (CityWalk) -> Unit,
    onOpenBusLine: (BusRouteInfo, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var showBuses by remember(initialShowBuses) { mutableStateOf(initialShowBuses) }
    var busQuery by remember { mutableStateOf("") }
    val filteredBuses = remember(busQuery, busCatalogVersion) { UralskTransitCatalog.searchRoutes(busQuery) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp, 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { GuidePageTitle(R.string.tab_routes) }

        // Сегментный переключатель: Автобусы Уральска / Прогулки
        item(key = "routes_segment") {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RouteSectionTabButton(
                        label = stringResource(R.string.bus_routes_tab),
                        selected = showBuses,
                        onClick = { showBuses = true },
                        modifier = Modifier.weight(1f),
                    )
                    RouteSectionTabButton(
                        label = stringResource(R.string.walks_tab),
                        selected = !showBuses,
                        onClick = { showBuses = false },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (showBuses) {
            item(key = "bus_search") {
                OutlinedTextField(
                    value = busQuery,
                    onValueChange = { busQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = {
                        Text(
                            stringResource(R.string.bus_search_hint),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (busQuery.isNotEmpty()) {
                            IconButton(onClick = { busQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.clear_search))
                            }
                        }
                    },
                )
            }

            items(filteredBuses, key = { "bus-${it.number}" }) { bus ->
                BusCatalogCard(
                    bus = bus,
                    isLoading = loadingBusNumber == bus.number,
                    enabled = loadingBusNumber == null && loading == null,
                    onOpenOnMap = { reverse -> onOpenBusLine(bus, reverse) },
                )
            }
        } else {
            items(CityWalk.entries, key = CityWalk::name) { walk ->
                val summary = remember(walk) {
                    RouteEngine.formatWalkSummary(context, walk.distanceMeters, walk.durationMinutes)
                }
                if (walk.featured) {
                    OutlinedCard(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        RouteIllustration(walk, Modifier.fillMaxWidth().height(158.dp))
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(walk.title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_walk),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                                Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                stringResource(walk.points),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(2.dp))
                            Button(
                                onClick = { onOpenRoute(walk) },
                                enabled = loading == null,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(15.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                if (loading == walk) {
                                    CircularProgressIndicator(
                                        Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Text(stringResource(R.string.open_route), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    OutlinedCard(
                        onClick = { if (loading == null) onOpenRoute(walk) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.width(72.dp).height(56.dp)
                                    .clip(RoundedCornerShape(13.dp)),
                            ) {
                                RouteIllustration(walk, Modifier.fillMaxSize())
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    stringResource(walk.title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_walk),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        summary,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            if (loading == walk) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteSectionTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    ) {
        Box(
            Modifier.fillMaxWidth().padding(vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BusCatalogCard(
    bus: BusRouteInfo,
    isLoading: Boolean,
    enabled: Boolean,
    onOpenOnMap: (Boolean) -> Unit,
) {
    var reverse by remember(bus.number) { mutableStateOf(false) }
    var expanded by remember(bus.number) { mutableStateOf(false) }
    val stops = remember(bus, reverse) { bus.stopsForDirection(reverse) }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BusNumberBadge(bus.badgeNumber, bus.badgeColorHex)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val heading = bus.variantNote?.let { "${bus.title} · $it" } ?: bus.title
                    Text(
                        heading,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "→ ${bus.directionLabel(reverse)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${stringResource(R.string.bus_interval, bus.intervalMinutes)} · ${bus.scheduleHours} · ${bus.fareLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { reverse = !reverse },
                    shape = RoundedCornerShape(11.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        "⇄ ${stringResource(R.string.bus_direction_swap)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    Text(
                        stringResource(R.string.bus_stops_count, stops.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onOpenOnMap(reverse) },
                    enabled = enabled,
                    shape = RoundedCornerShape(11.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            stringResource(R.string.bus_show_on_map),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (expanded) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        stops.forEachIndexed { idx, stop ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(if (idx == 0 || idx == stops.lastIndex) 9.dp else 6.dp)
                                        .background(
                                            if (idx == 0 || idx == stops.lastIndex) {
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
                                    fontWeight = if (idx == 0 || idx == stops.lastIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteIllustration(walk: CityWalk, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.red < 0.2f
    val mapBgStart = if (isDark) Color(0xFF1A293C) else Color(0xFFDCEBF5)
    val mapBgEnd = if (isDark) Color(0xFF152233) else Color(0xFFEAF3FA)
    val riverColor = if (isDark) Color(0xFF164F7B) else Color(0xFF8CC9F2)
    val routeColor = if (isDark) Color(0xFF1CF2F6) else Color(0xFF00B4D8)

    Canvas(
        modifier.background(Brush.linearGradient(listOf(mapBgStart, mapBgEnd))),
    ) {
        val gridColor = colors.onSurface.copy(alpha = if (isDark) 0.08f else 0.09f)
        val gridStep = 24.dp.toPx()
        for (index in 0..(size.width / gridStep).toInt() + 1) {
            val left = index * gridStep
            drawLine(gridColor, Offset(left, 0f), Offset(left - size.height * .24f, size.height), 1.dp.toPx())
        }
        for (index in 1..(size.height / gridStep).toInt()) {
            val y = index * gridStep
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y + size.width * .07f), 1.dp.toPx())
        }

        val river = Path().apply {
            moveTo(size.width * .92f, 0f)
            cubicTo(
                size.width * .78f,
                size.height * .35f,
                size.width * .84f,
                size.height * .7f,
                size.width * .68f,
                size.height,
            )
        }
        drawPath(river, riverColor, style = Stroke(24.dp.toPx(), cap = StrokeCap.Round))

        val start = Offset(size.width * .18f, size.height * .34f)
        val end = Offset(size.width * .68f, size.height * .66f)
        val trail = Path().apply {
            moveTo(start.x, start.y)
            when (walk) {
                CityWalk.CENTER -> {
                    lineTo(size.width * .28f, size.height * .62f)
                    lineTo(size.width * .42f, size.height * .56f)
                    lineTo(size.width * .50f, size.height * .76f)
                    lineTo(end.x, end.y)
                }
                CityWalk.PARK -> {
                    cubicTo(size.width * .36f, size.height * .15f, size.width * .48f, size.height * .85f, end.x, end.y)
                }
                CityWalk.EMBANKMENT -> {
                    lineTo(size.width * .44f, size.height * .40f)
                    lineTo(size.width * .62f, size.height * .72f)
                    lineTo(size.width * .78f, size.height * .52f)
                }
            }
        }
        drawPath(trail, Color.White.copy(alpha = if (isDark) 0.25f else 0.75f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
        drawPath(trail, routeColor, style = Stroke(4.5.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(routeColor, 9.dp.toPx(), start)
        drawCircle(Color.White, 3.5.dp.toPx(), start)
        drawCircle(Color(0xFF4A78D0), 9.dp.toPx(), end)
        drawCircle(Color.White, 3.5.dp.toPx(), end)
    }
}

@Composable
internal fun ProfilePage(
    account: UserAccount?,
    profileName: String,
    reviewsCount: Int,
    registeredUsersCount: Int,
    onEditProfile: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onLogout: () -> Unit,
    onReviews: () -> Unit,
    onOffline: () -> Unit,
    onSettings: () -> Unit,
) {
    val displayName = account?.name ?: profileName.ifBlank { stringResource(R.string.profile_guest) }
    val subtitle = account?.email ?: stringResource(R.string.profile_local)
    val initial = displayName.firstOrNull()?.uppercaseChar()?.toString()
        ?: stringResource(R.string.profile_guest_initial)
    LazyColumn(
        contentPadding = PaddingValues(16.dp, 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GuidePageTitle(R.string.tab_profile, Modifier.weight(1f))
                IconButton(onClick = onSettings) {
                    Icon(Icons.Default.Settings, stringResource(R.string.settings))
                }
            }
        }
        item {
            OutlinedCard(
                onClick = onEditProfile,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            shape = CircleShape,
                            border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary),
                        ) {
                            Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    initial,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                displayName,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                subtitle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (account == null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onOpenLogin,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                            ) {
                                Text(stringResource(R.string.auth_login_button), fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = onOpenRegister,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                Text(stringResource(R.string.auth_register_tab), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        item {
            OutlinedCard(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                GuideSettingDrawableRow(
                    R.drawable.ic_reviews,
                    R.string.my_reviews,
                    trailingValue = reviewsCount.takeIf { it > 0 }?.toString(),
                    onClick = onReviews,
                )
                SettingsDivider()
                GuideSettingDrawableRow(
                    R.drawable.ic_offline_map,
                    R.string.offline_maps,
                    subtitle = stringResource(R.string.offline_map_summary),
                    onClick = onOffline,
                )
                SettingsDivider()
                GuideSettingVectorRow(
                    Icons.Default.Lock,
                    R.string.security_badge_title,
                    subtitle = stringResource(R.string.security_badge_subtitle, registeredUsersCount),
                    onClick = onOffline,
                )
                SettingsDivider()
                GuideSettingVectorRow(
                    Icons.Default.Settings,
                    R.string.settings,
                    onClick = onSettings,
                )
            }
        }
        if (account != null) {
            item {
                OutlinedButton(
                    onClick = onLogout,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.auth_logout), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun AuthPage(
    initialRegister: Boolean,
    onLogin: (email: String, password: String) -> Int?,
    onRegister: (name: String, email: String, password: String, confirmPassword: String) -> Int?,
) {
    var isRegister by remember(initialRegister) { mutableStateOf(initialRegister) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }

    fun submit() {
        errorRes = if (isRegister) {
            onRegister(name, email, password, confirmPassword)
        } else {
            onLogin(email, password)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AuthModeTab(
                    label = stringResource(R.string.auth_login_tab),
                    selected = !isRegister,
                    onClick = {
                        isRegister = false
                        errorRes = null
                    },
                    modifier = Modifier.weight(1f),
                )
                AuthModeTab(
                    label = stringResource(R.string.auth_register_tab),
                    selected = isRegister,
                    onClick = {
                        isRegister = true
                        errorRes = null
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        OutlinedCard(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isRegister) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            errorRes = null
                        },
                        label = { Text(stringResource(R.string.auth_name_label)) },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.auth_email_label)) },
                    leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorRes = null
                    },
                    label = { Text(stringResource(R.string.auth_password_label)) },
                    supportingText = if (isRegister) {
                        { Text(stringResource(R.string.auth_password_hint)) }
                    } else {
                        null
                    },
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(
                                stringResource(
                                    if (showPassword) R.string.auth_hide_password else R.string.auth_show_password,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    },
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = if (isRegister) ImeAction.Next else ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (!isRegister) submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (isRegister) {
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = {
                            confirmPassword = it
                            errorRes = null
                        },
                        label = { Text(stringResource(R.string.auth_confirm_password_label)) },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        visualTransformation = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                errorRes?.let { err ->
                    Text(
                        stringResource(err),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Spacer(Modifier.height(2.dp))
                Button(
                    onClick = ::submit,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text(
                        stringResource(if (isRegister) R.string.auth_register_button else R.string.auth_login_button),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthModeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    ) {
        Box(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun SettingsPage(
    theme: GuideTheme,
    language: GuideLanguage,
    locationGranted: Boolean,
    offlineCount: Int,
    onOffline: () -> Unit,
    onLocation: () -> Unit,
    onTheme: () -> Unit,
    onLanguage: () -> Unit,
    onSource: () -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp, 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SettingsSection(R.string.tab_map) {
                GuideSettingDrawableRow(
                    R.drawable.ic_offline_map,
                    R.string.offline_maps,
                    subtitle = if (offlineCount > 0) {
                        stringResource(R.string.offline_map_summary)
                    } else {
                        stringResource(R.string.offline_map_summary)
                    },
                    onClick = onOffline,
                )
                SettingsDivider()
                GuideSettingVectorRow(
                    Icons.Default.Place,
                    R.string.location,
                    trailingValue = stringResource(
                        if (locationGranted) R.string.location_allowed else R.string.location_disabled,
                    ),
                    onClick = onLocation,
                )
            }
        }
        item {
            SettingsSection(R.string.appearance) {
                GuideSettingDrawableRow(
                    R.drawable.ic_theme_moon,
                    R.string.theme,
                    trailingValue = stringResource(theme.label),
                    onClick = onTheme,
                )
                SettingsDivider()
                GuideSettingDrawableRow(
                    R.drawable.ic_language_globe,
                    R.string.language,
                    trailingValue = stringResource(language.label),
                    onClick = onLanguage,
                )
            }
        }
        item {
            SettingsSection(R.string.about) {
                GuideSettingDrawableRow(
                    R.drawable.ic_layers,
                    R.string.map_sources,
                    subtitle = stringResource(R.string.source_dgis),
                    onClick = onSource,
                )
            }
        }
    }
}

@Composable
internal fun ReviewsPage(
    reviews: List<UserReview>,
    onDelete: (UserReview) -> Unit,
    onFindPlaces: () -> Unit,
) {
    if (reviews.isEmpty()) {
        EmptyGuidePage(
            Icons.Default.Star,
            R.string.reviews_empty,
            R.string.reviews_tip,
            R.string.favorites_map,
            onFindPlaces,
        )
    } else {
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(reviews, key = UserReview::id) { review ->
                OutlinedCard(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    review.placeName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (review.authorName.isNotBlank()) {
                                    Text(
                                        review.authorName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(onClick = { onDelete(review) }) {
                                Icon(Icons.Default.Delete, stringResource(R.string.delete))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            repeat(5) { idx ->
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = null,
                                    tint = if (idx < review.rating) Color(0xFFFFB300) else MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (review.text.isNotBlank()) {
                            Text(review.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NoticesPage(notices: List<GuideNotice>) {
    if (notices.isEmpty()) {
        EmptyGuidePage(Icons.Default.Notifications, R.string.notifications_empty, R.string.notifications_tip)
    } else {
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(notices) { notice ->
                OutlinedCard(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (notice) {
                            GuideNotice.FAVORITE_ADDED -> Icon(
                                painterResource(R.drawable.ic_bookmark_filled),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            GuideNotice.ROUTE_OPENED -> Icon(
                                painterResource(R.drawable.ic_route),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            GuideNotice.REVIEW_ADDED -> Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            GuideNotice.ACCOUNT_CREATED -> Icon(
                                Icons.Default.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Text(stringResource(notice.message), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WriteReviewDialog(
    placeName: String,
    onSave: (rating: Int, text: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var rating by remember { mutableIntStateOf(5) }
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(placeName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..5).forEach { star ->
                        Icon(
                            Icons.Default.Star,
                            contentDescription = null,
                            tint = if (star <= rating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.size(34.dp).clickable { rating = star },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(600) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.review_placeholder)) },
                    minLines = 3,
                    maxLines = 5,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(rating, text.trim()) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun EditProfileDialog(
    currentName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_edit_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.profile_name_hint)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim()) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun OfflineCatalogDialog(
    offlineCount: Int,
    cachedReviewsCount: Int,
    mapCacheMb: Float,
    isNetworkOnline: Boolean,
    isPreloadingMap: Boolean,
    offlinePreferred: Boolean,
    useOfflineScheme: Boolean,
    onDownloadOfflineMap: () -> Unit,
    onToggleOffline: (Boolean) -> Unit,
    onToggleOfflineScheme: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.offline_maps)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            stringResource(
                                if (isNetworkOnline) R.string.offline_network_online else R.string.offline_network_offline,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isNetworkOnline) Color(0xFF1F9D55) else MaterialTheme.colorScheme.error,
                        )
                        Text(
                            stringResource(R.string.offline_map_cache_size, mapCacheMb),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            stringResource(R.string.offline_catalog_ready, offlineCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            stringResource(R.string.offline_reviews_cached, cachedReviewsCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            stringResource(
                                R.string.offline_graph_ready,
                                DijkstraRouter.nodeCount(),
                                DijkstraRouter.edgeCount(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onDownloadOfflineMap,
                    enabled = isNetworkOnline && !isPreloadingMap,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text(
                        stringResource(
                            if (isPreloadingMap) R.string.offline_downloading_title else R.string.offline_download_map,
                        ),
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (!isNetworkOnline) {
                    Text(
                        stringResource(R.string.offline_download_need_net),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.offline_help), style = MaterialTheme.typography.bodySmall)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.offline_mode_toggle),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(checked = offlinePreferred, onCheckedChange = onToggleOffline)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.offline_scheme_toggle),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(checked = useOfflineScheme, onCheckedChange = onToggleOfflineScheme)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
internal fun <T> GuideChoiceDialog(
    @StringRes title: Int,
    values: List<T>,
    selected: T,
    label: (T) -> Int,
    onChoose: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.selectableGroup()) {
                values.forEach { value ->
                    Row(
                        Modifier.fillMaxWidth().selectable(value == selected, role = Role.RadioButton) { onChoose(value) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Text(stringResource(label(value)))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun SettingsSection(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        OutlinedCard(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            content()
        }
    }
}

@Composable
private fun GuideSettingDrawableRow(
    @DrawableRes iconRes: Int,
    @StringRes title: Int,
    subtitle: String? = null,
    trailingValue: String? = null,
    onClick: () -> Unit,
) {
    GuideSettingRowShell(
        icon = {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp),
            )
        },
        title = title,
        subtitle = subtitle,
        trailingValue = trailingValue,
        onClick = onClick,
    )
}

@Composable
private fun GuideSettingVectorRow(
    icon: ImageVector,
    @StringRes title: Int,
    subtitle: String? = null,
    trailingValue: String? = null,
    onClick: () -> Unit,
) {
    GuideSettingRowShell(
        icon = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(23.dp),
            )
        },
        title = title,
        subtitle = subtitle,
        trailingValue = trailingValue,
        onClick = onClick,
    )
}

@Composable
private fun GuideSettingRowShell(
    icon: @Composable () -> Unit,
    @StringRes title: Int,
    subtitle: String? = null,
    trailingValue: String? = null,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            icon()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (subtitle != null) {
                    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (trailingValue != null) {
                Text(
                    trailingValue,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun GuidePageTitle(@StringRes title: Int, modifier: Modifier = Modifier) {
    Text(stringResource(title), modifier, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

@Composable
private fun EmptyGuidePage(
    icon: ImageVector,
    @StringRes title: Int,
    @StringRes description: Int? = null,
    @StringRes actionLabel: Int? = null,
    onAction: () -> Unit = {},
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            if (description != null) {
                Text(
                    stringResource(description),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (actionLabel != null) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) { Text(stringResource(actionLabel), fontWeight = FontWeight.Bold) }
            }
        }
    }
}
