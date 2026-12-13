package kz.uralsk.citymap.data

import android.content.Context as AndroidContext
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import ru.dgis.sdk.Context
import ru.dgis.sdk.DgisObjectId
import ru.dgis.sdk.Meter
import ru.dgis.sdk.await
import ru.dgis.sdk.coordinates.GeoPoint
import ru.dgis.sdk.directory.DirectoryObject
import ru.dgis.sdk.directory.FormattingType
import ru.dgis.sdk.directory.ObjectType
import ru.dgis.sdk.directory.PublicTransportDirectoryRouteInfo
import ru.dgis.sdk.directory.PublicTransportRouteDirectionType
import ru.dgis.sdk.directory.PublicTransportRouteType
import ru.dgis.sdk.directory.SearchManager
import ru.dgis.sdk.directory.SearchQueryBuilder
import ru.dgis.sdk.directory.SortingType
import ru.dgis.sdk.geometry.GeoRect
import ru.dgis.sdk.geometry.PointGeometry

internal val uralskBounds = GeoRect(
    southWestPoint = GeoPoint(50.9200, 50.8000),
    northEastPoint = GeoPoint(51.5400, 51.7200),
)

internal val uralskCityViewportBounds = GeoRect(
    southWestPoint = GeoPoint(51.1350, 51.2100),
    northEastPoint = GeoPoint(51.2750, 51.4650),
)

private val uralskCenterPoint = GeoPoint(51.2095, 51.3712)

internal data class CatalogSearchResult(
    val places: List<Place>,
    val fromOffline: Boolean,
)

private val browseQueries = mapOf(
    PlaceCategory.FOOD to "кафе и рестораны",
    PlaceCategory.LEISURE to "парки и скверы",
    PlaceCategory.ATTRACTION to "достопримечательности",
    PlaceCategory.PHARMACY to "аптеки",
    PlaceCategory.STOP to "остановки",
)

private val stopTypes = listOf(ObjectType.STATION, ObjectType.STATION_PLATFORM)

internal class DgisCatalog(
    private val appContext: AndroidContext,
    sdkContext: Context,
    private val database: CityGuideDatabase,
) {
    private val searchManager = SearchManager.createOnlineManager(sdkContext)
    @Volatile
    private var seeded = false

    suspend fun offlinePlacesCount(): Int {
        ensureSeeded()
        return withContext(Dispatchers.IO) { database.countPlaces() }
    }

    suspend fun cachedReviewsCount(): Int = withContext(Dispatchers.IO) {
        database.countCachedDgisReviews()
    }

    suspend fun findByDirectoryObjectId(
        objectId: DgisObjectId,
        fallbackPoint: GeoPoint,
        preferOffline: Boolean = false,
    ): Place? {
        ensureSeeded()
        if (!preferOffline) {
            try {
                val found = searchManager.searchByDirectoryObjectIds(listOf(objectId)).await()
                val primaryObj = found.firstOrNull()
                val primary = primaryObj?.toPlace(null, fallbackPoint)
                if (primary != null) {
                    withContext(Dispatchers.IO) { database.upsertPlace(primary, source = "2gis") }
                    // If user tapped a building/address with no own rating, check if there is a single
                    // main organization right inside this building so we open it like 2GIS
                    val isBuildingOrAddress = primaryObj.types.none {
                        it == ObjectType.BRANCH || it == ObjectType.ATTRACTION
                    }
                    if (isBuildingOrAddress && primary.rating == null) {
                        val orgs = findOrganizationsAt(
                            GeoPoint(primary.latitude, primary.longitude),
                            excludeId = primary.id,
                            radiusMeters = 28f,
                        )
                        if (orgs.size == 1) return orgs.first()
                    }
                    return primary
                }
            } catch (error: Exception) {
                Log.w("DgisCatalog", "Lookup by DgisObjectId failed (${error.javaClass.simpleName})")
            }
        }
        return findNearestAtPoint(fallbackPoint, preferOffline = preferOffline)
    }

    suspend fun findOrganizationsAt(
        point: GeoPoint,
        excludeId: String? = null,
        radiusMeters: Float = 40f,
        preferOffline: Boolean = false,
    ): List<Place> {
        if (preferOffline) return emptyList()
        return try {
            val query = SearchQueryBuilder()
                .setRestrictionGeometry(PointGeometry(point))
                .setRadius(Meter(radiusMeters))
                .setSearchNearby(true)
                .setAllowedResultTypes(listOf(ObjectType.BRANCH, ObjectType.ATTRACTION))
                .setPageSize(10)
                .build()
            val result = searchManager.search(query).await()
            val found = result.firstPage?.items.orEmpty()
                .mapNotNull { it.toPlace(null, point) }
                .filter { it.id != excludeId }
                .distinctBy(Place::id)
                .sortedBy {
                    val dLat = it.latitude - point.latitude.value
                    val dLon = it.longitude - point.longitude.value
                    dLat * dLat + dLon * dLon
                }
            if (found.isNotEmpty()) {
                withContext(Dispatchers.IO) { database.upsertPlaces(found, source = "2gis") }
            }
            found
        } catch (error: Exception) {
            Log.w("DgisCatalog", "Building org lookup failed (${error.javaClass.simpleName})")
            emptyList()
        }
    }

    suspend fun resolveDgisPlace(place: Place, preferOffline: Boolean = false): Place? {
        if (place.id.all(Char::isDigit)) return place
        if (preferOffline) return null
        val point = GeoPoint(place.latitude, place.longitude)
        try {
            val query = SearchQueryBuilder()
                .setQueryText(place.name)
                .setRestrictionGeometry(PointGeometry(point))
                .setRadius(Meter(250f))
                .setAreaOfInterest(uralskBounds)
                .setAllowedResultTypes(listOf(ObjectType.BRANCH, ObjectType.ATTRACTION, ObjectType.ADM_DIV_PLACE))
                .setPageSize(5)
                .build()
            val result = searchManager.search(query).await()
            val matched = result.firstPage?.items.orEmpty()
                .mapNotNull { it.toPlace(place.category, point) }
                .firstOrNull()
            if (matched != null) {
                withContext(Dispatchers.IO) { database.upsertPlace(matched, source = "2gis") }
                return matched
            }
        } catch (error: Exception) {
            Log.w("DgisCatalog", "Resolve DGIS place failed (${error.javaClass.simpleName})")
        }
        return findOrganizationsAt(point, radiusMeters = 60f).firstOrNull()
    }

    suspend fun findNearestAtPoint(point: GeoPoint, preferOffline: Boolean = false): Place? {
        ensureSeeded()
        if (!preferOffline) {
            try {
                val query = SearchQueryBuilder()
                    .setRestrictionGeometry(PointGeometry(point))
                    .setRadius(Meter(60f))
                    .setSearchNearby(true)
                    .setAllowedResultTypes(
                        listOf(
                            ObjectType.BRANCH,
                            ObjectType.ATTRACTION,
                            ObjectType.ADM_DIV_PLACE,
                            ObjectType.BUILDING,
                        ) + stopTypes,
                    )
                    .setPageSize(5)
                    .build()
                val result = searchManager.search(query).await()
                val hit = result.firstPage?.items.orEmpty().firstNotNullOfOrNull { it.toPlace(null, point) }
                if (hit != null) {
                    withContext(Dispatchers.IO) { database.upsertPlace(hit, source = "2gis") }
                    return hit
                }
            } catch (error: Exception) {
                Log.w("DgisCatalog", "Nearby lookup failed (${error.javaClass.simpleName})")
            }
        }
        return withContext(Dispatchers.IO) {
            database.findNearestPlace(point.latitude.value, point.longitude.value, maxDistanceMeters = 220)
        }
    }

    suspend fun search(
        query: String,
        category: PlaceCategory?,
        preferOffline: Boolean = false,
        referencePoint: GeoPoint = uralskCenterPoint,
        sortByDistance: Boolean = false,
    ): CatalogSearchResult {
        ensureSeeded()
        val trimmed = query.trim()
        val normalizedQuery = ReviewSearchMatcher.normalizeQueryForDgis(trimmed)
        val reviewTokens = ReviewSearchMatcher.extractTokens(trimmed)

        // 1. Локальный поиск по пользовательским и закэшированным отзывам 2ГИС
        val localReviewHits = if (trimmed.length >= 3) {
            withContext(Dispatchers.IO) { database.searchReviewsByQuery(trimmed) }
        } else {
            emptyMap()
        }
        val localReviewPlaces = if (localReviewHits.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                database.getPlacesByIds(localReviewHits.keys)
                    .filter { category == null || it.category == category }
                    .mapNotNull { place ->
                        val hit = localReviewHits[place.id] ?: return@mapNotNull null
                        place.copy(matchedReviewSnippet = hit.snippet) to hit.score
                    }
                    .sortedByDescending { it.second }
                    .map { it.first }
            }
        } else {
            emptyList()
        }

        if (preferOffline) {
            val offlineBase = searchOffline(normalizedQuery.ifBlank { trimmed }, category)
            val merged = mergeWithReviewHits(localReviewPlaces, offlineBase, localReviewHits)
            return CatalogSearchResult(merged, fromOffline = true)
        }

        return try {
            var online = searchOnline(
                query = normalizedQuery,
                category = category,
                referencePoint = referencePoint,
                sortByDistance = sortByDistance || trimmed.isEmpty(),
            )
            // Если запрос составной (например, «хороший стоматолог») и точный запрос дал мало результатов,
            // дополнительно ищем по основному слову, а затем отбираем и ранжируем по отзывам.
            if (online.size < 6 && reviewTokens.size >= 2) {
                val coreTerm = reviewTokens.maxByOrNull(String::length).orEmpty()
                if (coreTerm.length >= 4 && !coreTerm.equals(normalizedQuery, ignoreCase = true)) {
                    val extra = searchOnline(
                        query = coreTerm,
                        category = category,
                        referencePoint = referencePoint,
                        sortByDistance = sortByDistance,
                    )
                    online = (online + extra).distinctBy(Place::id)
                }
            }
            if (online.isNotEmpty()) {
                withContext(Dispatchers.IO) { database.upsertPlaces(online, source = "2gis") }
            }

            // 2. Параллельно проверяем свежие отзывы 2ГИС у топ-8 найденных организаций и прикрепляем цитаты
            val enrichedOnline = if (trimmed.length >= 3 && online.isNotEmpty()) {
                enrichPlacesWithLiveReviewMatches(online, reviewTokens, localReviewHits)
            } else {
                online
            }

            // При просмотре категории / «Ближайшие» без текстового запроса дополняем выдачу
            // полным каталогом из SQLite (от ближайших до самых дальних по всему Уральску, как в 2ГИС).
            val combinedOnline = if (trimmed.isEmpty()) {
                val localCatalog = searchOffline("", category)
                mergeOnlineAndLocalCatalog(enrichedOnline, localCatalog)
            } else {
                enrichedOnline
            }

            val merged = mergeWithReviewHits(localReviewPlaces, combinedOnline, localReviewHits)
            if (merged.isNotEmpty()) {
                CatalogSearchResult(merged, fromOffline = false)
            } else {
                val fallback = searchOffline(normalizedQuery.ifBlank { trimmed }, category)
                val mergedFallback = mergeWithReviewHits(localReviewPlaces, fallback, localReviewHits)
                if (mergedFallback.isNotEmpty()) {
                    CatalogSearchResult(mergedFallback, fromOffline = true)
                } else {
                    CatalogSearchResult(emptyList(), fromOffline = false)
                }
            }
        } catch (error: Exception) {
            Log.w("DgisCatalog", "Online search failed, falling back to SQLite (${error.javaClass.simpleName})")
            val fallback = searchOffline(normalizedQuery.ifBlank { trimmed }, category)
            val mergedFallback = mergeWithReviewHits(localReviewPlaces, fallback, localReviewHits)
            if (mergedFallback.isNotEmpty()) {
                CatalogSearchResult(mergedFallback, fromOffline = true)
            } else {
                throw error
            }
        }
    }

    private suspend fun enrichPlacesWithLiveReviewMatches(
        places: List<Place>,
        queryTokens: List<String>,
        localReviewHits: Map<String, ReviewSnippetMatch>,
    ): List<Place> {
        if (queryTokens.isEmpty()) return places
        val candidates = places
            .filter { it.id.all(Char::isDigit) && it.category != PlaceCategory.STOP }
            .take(8)

        val liveMatches = withTimeoutOrNull(3_800L) {
            coroutineScope {
                candidates.map { place ->
                    async {
                        val existing = localReviewHits[place.id]
                        if (existing != null) return@async place.id to existing
                        val revResult = DgisReviewsClient.fetchReviews(
                            placeId = place.id,
                            limit = 15,
                            db = database,
                            preferOffline = false,
                        )
                        val ctx = "${place.name} ${place.description}"
                        var best: ReviewSnippetMatch? = null
                        for (rev in revResult?.reviews.orEmpty()) {
                            val hit = ReviewSearchMatcher.matchText(
                                reviewText = rev.text,
                                queryTokens = queryTokens,
                                placeContext = ctx,
                            ) ?: continue
                            val weighted = hit.copy(score = hit.score + rev.rating)
                            if (best == null || weighted.score > best.score) best = weighted
                        }
                        place.id to best
                    }
                }.awaitAll()
            }
        }.orEmpty().mapNotNull { (id, hit) -> if (hit != null) id to hit else null }.toMap()

        if (liveMatches.isEmpty() && localReviewHits.isEmpty()) return places
        val combined = localReviewHits + liveMatches
        val withSnippet = places.map { place ->
            val hit = combined[place.id]
            if (hit != null) place.copy(matchedReviewSnippet = hit.snippet) else place
        }
        return withSnippet.sortedByDescending { place -> combined[place.id]?.score ?: -1 }
    }

    private fun mergeWithReviewHits(
        localReviewPlaces: List<Place>,
        mainPlaces: List<Place>,
        localReviewHits: Map<String, ReviewSnippetMatch>,
    ): List<Place> {
        val mainWithLocal = mainPlaces.map { place ->
            if (place.matchedReviewSnippet != null) {
                place
            } else {
                val hit = localReviewHits[place.id]
                if (hit != null) place.copy(matchedReviewSnippet = hit.snippet) else place
            }
        }
        val byId = LinkedHashMap<String, Place>()
        // Сначала заведения с совпадением в отзывах
        mainWithLocal.filter { it.matchedReviewSnippet != null }.forEach { byId[it.id] = it }
        localReviewPlaces.forEach { if (it.id !in byId) byId[it.id] = it }
        mainWithLocal.forEach { if (it.id !in byId) byId[it.id] = it }
        return byId.values.toList()
    }

    /**
     * Загружает реальные городские автобусные маршруты Уральска из 2ГИС (с точными трассами и остановками)
     * и обновляет [UralskTransitCatalog].
     */
    suspend fun loadRealBusRoutes(preferOffline: Boolean = false): List<BusRouteInfo> {
        if (preferOffline) return UralskTransitCatalog.routes
        val numberQueries = listOf(
            "автобус 1", "автобус 2", "автобус 3", "автобус 4", "автобус 5",
            "автобус 6", "автобус 7", "автобус 10", "автобус 12", "автобус 13",
            "автобус 19", "автобус 22", "автобус 27", "автобус 33", "автобус 38",
            "автобус 39", "автобус 43", "автобус 45", "автобус 51", "автобус 52",
        )
        val collected = coroutineScope {
            val pagedMain = async {
                val out = mutableListOf<BusRouteInfo>()
                try {
                    val sq = SearchQueryBuilder()
                        .setQueryText("автобус")
                        .setAreaOfInterest(uralskBounds)
                        .setRestrictionGeometry(PointGeometry(uralskCenterPoint))
                        .setRadius(Meter(25_000f))
                        .setAllowedResultTypes(listOf(ObjectType.ROUTE))
                        .setPageSize(10)
                        .build()
                    val res = searchManager.search(sq).await()
                    var page = res.firstPage
                    var pageCount = 0
                    while (page != null && pageCount < 6) {
                        out += page.items.flatMap { it.toBusRoutes() }
                        pageCount++
                        page = try {
                            page.fetchNextPage()?.await()
                        } catch (_: Exception) {
                            null
                        }
                    }
                } catch (_: Exception) {
                }
                out
            }
            val byNumbers = numberQueries.map { q ->
                async {
                    try {
                        val sq = SearchQueryBuilder()
                            .setQueryText(q)
                            .setAreaOfInterest(uralskBounds)
                            .setRestrictionGeometry(PointGeometry(uralskCenterPoint))
                            .setRadius(Meter(25_000f))
                            .setAllowedResultTypes(listOf(ObjectType.ROUTE))
                            .setPageSize(10)
                            .build()
                        val res = searchManager.search(sq).await()
                        res.firstPage?.items.orEmpty().flatMap { it.toBusRoutes() }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }
            pagedMain.await() + byNumbers.awaitAll().flatten()
        }
        if (collected.isNotEmpty()) {
            UralskTransitCatalog.mergeLiveDgisRoutes(collected, replaceFallbacks = true)
            val live = UralskTransitCatalog.routes
            val withGeom = live.count { it.forwardGeometry.size >= 2 }
            Log.i("DgisCatalog", "Loaded ${live.size} real 2GIS Uralsk bus routes (withGeometry=$withGeom)")
        }
        return UralskTransitCatalog.routes
    }

    /**
     * Подгружает точную трассу и остановки конкретного номера автобуса из 2ГИС.
     */
    suspend fun fetchRealBusRoute(number: String, preferOffline: Boolean = false): BusRouteInfo? {
        val cleanNum = number.trim()
        val cached = UralskTransitCatalog.findRouteByNumber(cleanNum)
        if (preferOffline || (cached != null && cached.fromDgis && cached.forwardGeometry.size >= 2)) {
            return cached
        }
        return try {
            val sq = SearchQueryBuilder()
                .setQueryText("автобус $cleanNum")
                .setAreaOfInterest(uralskBounds)
                .setRestrictionGeometry(PointGeometry(uralskCenterPoint))
                .setRadius(Meter(25_000f))
                .setAllowedResultTypes(listOf(ObjectType.ROUTE))
                .setPageSize(10)
                .build()
            val res = searchManager.search(sq).await()
            val found = res.firstPage?.items.orEmpty().flatMap { it.toBusRoutes() }
            if (found.isNotEmpty()) {
                UralskTransitCatalog.mergeLiveDgisRoutes(found)
            }
            UralskTransitCatalog.findRouteByNumber(cleanNum) ?: found.firstOrNull() ?: cached
        } catch (error: Exception) {
            Log.w("DgisCatalog", "fetchRealBusRoute($cleanNum) failed (${error.javaClass.simpleName})")
            cached
        }
    }

    /**
     * Получает реальный список автобусов, проходящих через выбранную остановку, напрямую из 2ГИС.
     */
    suspend fun fetchRealStopRoutes(stop: Place, preferOffline: Boolean = false): List<StopBusArrival> {
        if (!preferOffline) {
            try {
                val stopPoint = GeoPoint(stop.latitude, stop.longitude)
                val objs: List<DirectoryObject> = if (stop.id.all(Char::isDigit)) {
                    val byId = searchManager.searchByDirectoryObjectIds(
                        listOf(DgisObjectId(stop.id.toLong())),
                    ).await()
                    if (byId.any { it.routeInfos.isNotEmpty() }) {
                        byId
                    } else {
                        val nearbyQuery = SearchQueryBuilder()
                            .setRestrictionGeometry(PointGeometry(stopPoint))
                            .setRadius(Meter(80f))
                            .setSearchNearby(true)
                            .setAllowedResultTypes(stopTypes)
                            .setPageSize(5)
                            .build()
                        searchManager.search(nearbyQuery).await().firstPage?.items.orEmpty()
                    }
                } else {
                    val nearbyQuery = SearchQueryBuilder()
                        .setRestrictionGeometry(PointGeometry(stopPoint))
                        .setRadius(Meter(90f))
                        .setSearchNearby(true)
                        .setAllowedResultTypes(stopTypes)
                        .setPageSize(5)
                        .build()
                    searchManager.search(nearbyQuery).await().firstPage?.items.orEmpty()
                }

                val liveRoutes = objs.flatMap { it.toBusRoutes() }
                if (liveRoutes.isNotEmpty()) {
                    UralskTransitCatalog.mergeLiveDgisRoutes(liveRoutes)
                    val out = mutableListOf<StopBusArrival>()
                    for (r in liveRoutes) {
                        val updated = UralskTransitCatalog.findRouteByNumber(r.number) ?: r
                        out += StopBusArrival(
                            route = updated,
                            reverseDirection = false,
                            directionName = updated.forwardDirection,
                            stopIndex = 0,
                        )
                        if (updated.reverseDirection != updated.forwardDirection) {
                            out += StopBusArrival(
                                route = updated,
                                reverseDirection = true,
                                directionName = updated.reverseDirection,
                                stopIndex = 0,
                            )
                        }
                    }
                    return out.distinctBy { "${it.route.number}_${it.reverseDirection}" }
                        .sortedWith(
                            compareBy<StopBusArrival> {
                                it.route.number.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE
                            }.thenBy { it.route.number }.thenBy { it.reverseDirection },
                        )
                }
            } catch (error: Exception) {
                Log.w("DgisCatalog", "fetchRealStopRoutes failed (${error.javaClass.simpleName})")
            }
        }
        return UralskTransitCatalog.arrivalsForStop(stop)
    }

    private fun mergeOnlineAndLocalCatalog(
        online: List<Place>,
        local: List<Place>,
    ): List<Place> {
        if (online.isEmpty()) return local
        val result = ArrayList<Place>(online.size + local.size)
        val seenIds = HashSet<String>(online.size + local.size)
        online.forEach { place ->
            if (seenIds.add(place.id)) result.add(place)
        }
        for (item in local) {
            if (item.id in seenIds) continue
            val normName = item.name.trim().lowercase()
            val duplicateNearby = online.any { existing ->
                existing.name.trim().lowercase() == normName &&
                    kotlin.math.abs(existing.latitude - item.latitude) < 0.0007 &&
                    kotlin.math.abs(existing.longitude - item.longitude) < 0.0010
            }
            if (!duplicateNearby && seenIds.add(item.id)) {
                result.add(item)
            }
        }
        return result
    }

    private suspend fun searchOnline(
        query: String,
        category: PlaceCategory?,
        referencePoint: GeoPoint,
        sortByDistance: Boolean,
    ): List<Place> {
        val text = query.trim()
        val categoryQuery = category?.let(browseQueries::get)
        return when {
            categoryQuery != null -> {
                val searchText = listOf(text, categoryQuery)
                    .filter(String::isNotBlank)
                    .distinct()
                    .joinToString(" ")
                searchPage(searchText, category, pageSize = 10, referencePoint = referencePoint, sortByDistance = sortByDistance)
            }
            text.isNotEmpty() -> searchPage(
                text,
                category = null,
                pageSize = 10,
                referencePoint = referencePoint,
                sortByDistance = sortByDistance,
            )
            else -> coroutineScope {
                browseQueries.map { (browseCategory, browseQuery) ->
                    async {
                        searchPage(
                            browseQuery,
                            browseCategory,
                            pageSize = 10,
                            referencePoint = referencePoint,
                            sortByDistance = sortByDistance,
                        )
                    }
                }.awaitAll().flatten().distinctBy(Place::id)
            }
        }
    }

    suspend fun findByIds(ids: Collection<String>): List<Place> {
        if (ids.isEmpty()) return emptyList()
        ensureSeeded()
        val localHits = withContext(Dispatchers.IO) { database.getPlacesByIds(ids) }
        val localIds = localHits.map(Place::id).toSet()
        val remoteIds = ids.filterNot(localIds::contains)
        val remoteHits = if (remoteIds.isNotEmpty()) {
            try {
                val found = remoteIds.chunked(100).flatMap { page ->
                    searchManager.searchByIds(page).await().mapNotNull { it.toPlace(null) }
                }
                if (found.isNotEmpty()) {
                    withContext(Dispatchers.IO) { database.upsertPlaces(found, source = "2gis") }
                }
                found
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        return (localHits + remoteHits).distinctBy(Place::id)
    }

    private suspend fun searchOffline(query: String, category: PlaceCategory?): List<Place> {
        return withContext(Dispatchers.IO) {
            database.searchPlaces(query, category)
        }
    }

    private suspend fun ensureSeeded() {
        if (seeded) return
        withContext(Dispatchers.IO) {
            if (seeded) return@withContext
            database.seedWalksIfNeeded()
            if (database.countPlaces() == 0) {
                val loaded = readAssetPlaces()
                if (loaded.isNotEmpty()) {
                    database.seedPlacesIfNeeded(loaded)
                }
            }
            seeded = true
        }
    }

    private fun readAssetPlaces(): List<Place> {
        return try {
            val raw = appContext.assets.open("places.json").bufferedReader().use { it.readText() }
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { continue }
                    val name = obj.optString("name").ifBlank { continue }
                    val lat = obj.optDouble("latitude", Double.NaN)
                    val lon = obj.optDouble("longitude", Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    val category = when (obj.optString("category").lowercase()) {
                        "food" -> PlaceCategory.FOOD
                        "leisure" -> PlaceCategory.LEISURE
                        "attraction" -> PlaceCategory.ATTRACTION
                        "pharmacy" -> PlaceCategory.PHARMACY
                        "stop" -> PlaceCategory.STOP
                        else -> PlaceCategory.OTHER
                    }
                    val address = obj.optString("address")
                    val description = obj.optString("description")
                    val (priceLevel, estimatedCost) = inferPriceInfo(name, category, description)
                    add(
                        Place(
                            id = id,
                            name = name,
                            category = category,
                            latitude = lat,
                            longitude = lon,
                            address = address,
                            description = description,
                            priceLevel = priceLevel,
                            estimatedCost = estimatedCost,
                        ),
                    )
                }
            }
        } catch (error: Exception) {
            Log.w("DgisCatalog", "Offline catalog asset unavailable (${error.javaClass.simpleName})")
            emptyList()
        }
    }

    private suspend fun searchPage(
        text: String,
        category: PlaceCategory?,
        pageSize: Int,
        referencePoint: GeoPoint = uralskCenterPoint,
        sortByDistance: Boolean = false,
    ): List<Place> {
        val resultTypes = when (category) {
            PlaceCategory.STOP -> stopTypes
            PlaceCategory.FOOD, PlaceCategory.PHARMACY -> listOf(ObjectType.BRANCH)
            PlaceCategory.LEISURE -> listOf(ObjectType.ADM_DIV_PLACE, ObjectType.BRANCH)
            PlaceCategory.ATTRACTION -> listOf(ObjectType.ATTRACTION, ObjectType.BRANCH)
            else -> listOf(
                ObjectType.BRANCH,
                ObjectType.ATTRACTION,
                ObjectType.ADM_DIV_PLACE,
                ObjectType.BUILDING,
                ObjectType.STREET,
            ) + stopTypes
        }
        val builder = SearchQueryBuilder()
            .setQueryText(text)
            .setAreaOfInterest(uralskBounds)
            .setRestrictionGeometry(PointGeometry(referencePoint))
            .setRadius(Meter(20_000f))
            .setAllowedResultTypes(resultTypes)
            .setPageSize(pageSize.coerceIn(1, 10))
        if (sortByDistance) {
            builder.setSortingType(SortingType.BY_DISTANCE)
        }
        val searchQuery = builder.build()

        val result = searchManager.search(searchQuery).await()
        return result.firstPage?.items.orEmpty()
            .mapNotNull { it.toPlace(category) }
            .filter { uralskBounds.contains(GeoPoint(it.latitude, it.longitude)) }
            .distinctBy(Place::id)
    }
}

private val genericEnglishSubtitles = setOf(
    "place",
    "street",
    "building",
    "adm_div",
    "station",
    "station_platform",
)

private fun DirectoryObject.toPlace(
    selectedCategory: PlaceCategory?,
    fallbackPoint: GeoPoint? = null,
): Place? {
    val objectId = id?.objectId?.takeIf { it > 0L } ?: return null
    val position = markerPosition?.let { GeoPoint(it.latitude, it.longitude) } ?: fallbackPoint ?: return null
    val shortAddress = formattedAddress(FormattingType.SHORT)
    val addressText = shortAddress?.streetAddress?.ifBlank { null }
        ?: shortAddress?.drilldownAddress.orEmpty()
    val name = title.ifBlank { addressText.ifBlank { return null } }
    val reviewStats = reviews
    val reviewsUrl = if (ObjectType.BRANCH in types || ObjectType.ATTRACTION in types) {
        "https://2gis.kz/uralsk/firm/$objectId/tab/reviews"
    } else {
        null
    }
    val status = workStatus
    val workHours = listOfNotNull(
        status?.openStatusHint?.takeIf(String::isNotBlank),
        status?.scheduleHint?.takeIf(String::isNotBlank),
    ).distinct().joinToString(" · ")
    val openStatus = status?.openStatus
    val isOpenNow = when {
        openStatus == null -> null
        openStatus.isOpened || openStatus.isClosingSoon -> true
        openStatus.isClosed || openStatus.isOpeningSoon -> false
        else -> null
    }
    val phone = contactInfos.firstOrNull {
        it.type.equals("phone", ignoreCase = true) || it.displayText.any(Char::isDigit)
    }?.displayText.orEmpty()
    val cleanSubtitle = subtitle.trim().takeUnless { it.lowercase() in genericEnglishSubtitles }.orEmpty()
    val desc = description.trim().ifBlank { cleanSubtitle }
    val resolvedCategory = selectedCategory ?: inferCategory()
    val (priceLevel, estimatedCost) = inferPriceInfo(name, resolvedCategory, desc)

    return Place(
        id = objectId.toString(),
        name = name,
        category = resolvedCategory,
        latitude = position.latitude.value,
        longitude = position.longitude.value,
        address = addressText,
        description = desc,
        rating = reviewStats?.rating?.takeIf { it > 0f },
        reviewCount = reviewStats?.countWithStars ?: 0,
        totalReviews = reviewStats?.count ?: 0,
        reviewsUrl = reviewsUrl,
        workHours = workHours,
        phone = phone,
        isOpenNow = isOpenNow,
        priceLevel = priceLevel,
        estimatedCost = estimatedCost,
    )
}

private fun DirectoryObject.inferCategory(): PlaceCategory {
    val label = "$title $subtitle".lowercase()
    return when {
        types.any { it in stopTypes } -> PlaceCategory.STOP
        "аптек" in label || "pharmacy" in label -> PlaceCategory.PHARMACY
        listOf("кафе", "ресторан", "кофе", "столов", "пицц", "суши", "бургер", "пекар", "донер", "чайхан")
            .any(label::contains) -> PlaceCategory.FOOD
        listOf("парк", "сквер", "набереж", "кино", "театр", "отдых", "пляж", "трц")
            .any(label::contains) -> PlaceCategory.LEISURE
        ObjectType.ATTRACTION in types || listOf("музей", "памятник", "собор", "мечет", "храм", "площадь")
            .any(label::contains) -> PlaceCategory.ATTRACTION
        else -> PlaceCategory.OTHER
    }
}

private val busPalette = listOf(
    "#0EA5E9", "#10B981", "#F59E0B", "#6366F1", "#EC4899",
    "#14B8A6", "#8B5CF6", "#F97316", "#2563EB", "#EF4444",
    "#0284C7", "#D97706", "#059669", "#7C3AED", "#0891B2", "#E11D48",
)

private fun DirectoryObject.toBusRoutes(): List<BusRouteInfo> {
    if (routeInfos.isEmpty()) return emptyList()
    return routeInfos.mapNotNull { info -> info.toBusRouteInfo() }
}

private fun PublicTransportDirectoryRouteInfo.toBusRouteInfo(): BusRouteInfo? {
    if (routeType != PublicTransportRouteType.BUS && routeType != PublicTransportRouteType.SHUTTLE_BUS) {
        return null
    }
    val num = name.trim().ifBlank { return null }
    val fwdDir = directions.firstOrNull {
        it.type == PublicTransportRouteDirectionType.FORWARD ||
            it.type == PublicTransportRouteDirectionType.CIRCULAR ||
            it.type == PublicTransportRouteDirectionType.LOOP
    } ?: directions.firstOrNull()
    val revDir = directions.firstOrNull {
        it.type == PublicTransportRouteDirectionType.BACKWARD
    } ?: directions.getOrNull(1)

    val fwdStops = fwdDir?.platforms.orEmpty().mapIndexedNotNull { idx, p ->
        val pos = p.position ?: return@mapIndexedNotNull null
        TransitStop(
            id = "dgis_${num}_f_${p.id?.objectId ?: idx}",
            name = p.name.ifBlank { "Остановка ${idx + 1}" },
            latitude = pos.latitude.value,
            longitude = pos.longitude.value,
        )
    }
    val revStops = revDir?.platforms.orEmpty().mapIndexedNotNull { idx, p ->
        val pos = p.position ?: return@mapIndexedNotNull null
        TransitStop(
            id = "dgis_${num}_r_${p.id?.objectId ?: idx}",
            name = p.name.ifBlank { "Остановка ${idx + 1}" },
            latitude = pos.latitude.value,
            longitude = pos.longitude.value,
        )
    }
    val fwdGeom = fwdDir?.geometry?.line?.points.orEmpty()
    val revGeom = revDir?.geometry?.line?.points.orEmpty()

    val fromName = fromToStationNames?.fromName?.trim().orEmpty()
        .ifBlank { fwdStops.firstOrNull()?.name.orEmpty() }
    val toName = fromToStationNames?.toName?.trim().orEmpty()
        .ifBlank { fwdStops.lastOrNull()?.name.orEmpty() }
    if (fwdStops.isEmpty() && fwdGeom.isEmpty() && fromName.isBlank() && toName.isBlank()) {
        return null
    }

    val isCircular = fromName.isNotBlank() && fromName.equals(toName, ignoreCase = true)
    val midName = if (isCircular && fwdStops.size >= 4) fwdStops[fwdStops.size / 2].name else ""
    val title = when {
        isCircular && midName.isNotBlank() -> "$fromName — $midName (кольц.)"
        fromName.isNotBlank() && toName.isNotBlank() && !isCircular -> "$fromName — $toName"
        toName.isNotBlank() -> toName
        fromName.isNotBlank() -> fromName
        else -> "Маршрут №$num"
    }
    val forwardLabel = when {
        isCircular && midName.isNotBlank() -> "через $midName → $toName"
        toName.isNotBlank() -> "в сторону $toName"
        else -> title
    }
    val reverseLabel = when {
        isCircular && midName.isNotBlank() -> "обратно через $midName → $fromName"
        fromName.isNotBlank() -> "в сторону $fromName"
        else -> title
    }

    val existing = UralskTransitCatalog.findRouteByNumber(num)
    val hex = existing?.badgeColorHex ?: busPalette[kotlin.math.abs(num.hashCode()) % busPalette.size]
    val finalFwdStops = if (fwdStops.size >= 2) fwdStops else existing?.stops.orEmpty()
    val finalRevStops = if (revStops.size >= 2) revStops else existing?.reverseStops.orEmpty()
    val finalFwdGeom = if (fwdGeom.size >= 2) fwdGeom else existing?.forwardGeometry.orEmpty()
    val finalRevGeom = if (revGeom.size >= 2) revGeom else existing?.reverseGeometry.orEmpty()

    return BusRouteInfo(
        number = num,
        title = title,
        forwardDirection = forwardLabel,
        reverseDirection = reverseLabel,
        intervalMinutes = existing?.intervalMinutes ?: 10,
        scheduleHours = existing?.scheduleHours ?: "06:30–22:00",
        fareLabel = existing?.fareLabel ?: "100 ₸ (карта) / 200 ₸",
        badgeColorHex = hex,
        stops = finalFwdStops,
        reverseStops = finalRevStops,
        forwardGeometry = finalFwdGeom,
        reverseGeometry = finalRevGeom,
        fromDgis = finalFwdGeom.size >= 2 || finalFwdStops.size >= 2,
    )
}
