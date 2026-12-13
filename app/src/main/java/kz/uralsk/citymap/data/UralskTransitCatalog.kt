package kz.uralsk.citymap.data

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max
import kotlin.math.roundToInt
import kz.uralsk.citymap.RouteEngine
import ru.dgis.sdk.coordinates.GeoPoint

internal data class TransitStop(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
) {
    val point: GeoPoint get() = GeoPoint(latitude, longitude)
}

internal data class BusRouteInfo(
    val number: String,
    val title: String,
    val forwardDirection: String,
    val reverseDirection: String,
    val intervalMinutes: Int,
    val scheduleHours: String,
    val fareLabel: String,
    val badgeColorHex: String,
    val stops: List<TransitStop>,
    val reverseStops: List<TransitStop> = emptyList(),
    val forwardGeometry: List<GeoPoint> = emptyList(),
    val reverseGeometry: List<GeoPoint> = emptyList(),
    val fromDgis: Boolean = false,
) {
    fun stopsForDirection(reverse: Boolean): List<TransitStop> = when {
        reverse && reverseStops.isNotEmpty() -> reverseStops
        reverse -> stops.asReversed()
        else -> stops
    }

    fun geometryForDirection(reverse: Boolean): List<GeoPoint> = when {
        reverse && reverseGeometry.size >= 2 -> reverseGeometry
        !reverse && forwardGeometry.size >= 2 -> forwardGeometry
        reverse && forwardGeometry.size >= 2 -> forwardGeometry.asReversed()
        else -> emptyList()
    }

    fun directionLabel(reverse: Boolean): String =
        if (reverse) reverseDirection else forwardDirection

    /** Короткий номер для бейджа (например «2» из «2 (мкр. Сарытау)»). */
    val badgeNumber: String
        get() {
            val trimmed = number.trim()
            val spaceIdx = trimmed.indexOf(' ')
            return if (spaceIdx in 1..4) trimmed.substring(0, spaceIdx) else trimmed
        }

    /** Уточнение маршрута, если есть в названии (например «мкр. Сарытау» или «Кулагер»). */
    val variantNote: String?
        get() {
            val trimmed = number.trim()
            val spaceIdx = trimmed.indexOf(' ')
            if (spaceIdx !in 1..4) return null
            return trimmed.substring(spaceIdx + 1).trim().trim('(', ')').ifBlank { null }
        }
}

internal data class StopBusArrival(
    val route: BusRouteInfo,
    val reverseDirection: Boolean,
    val directionName: String,
    val stopIndex: Int,
)

internal data class BusTripPlan(
    val route: BusRouteInfo,
    val reverseDirection: Boolean,
    val directionName: String,
    val boardStop: TransitStop,
    val alightStop: TransitStop,
    val intermediateStops: List<TransitStop>,
    val stopsCount: Int,
    val walkToBoardMeters: Int,
    val rideMeters: Int,
    val walkFromAlightMeters: Int,
    val rideMinutes: Int,
    val totalMinutes: Int,
    val fareLabel: String,
) {
    val totalDistanceMeters: Int get() = walkToBoardMeters + rideMeters + walkFromAlightMeters
    val allTripStops: List<TransitStop> get() = buildList {
        add(boardStop)
        addAll(intermediateStops)
        add(alightStop)
    }
}

/**
 * Справочник автобусных маршрутов Уральска, остановок, направлений и
 * планировщик проезда. При наличии сети автоматически обогащается
 * точными маршрутами, остановками и геометрией дорог напрямую из 2ГИС.
 */
internal object UralskTransitCatalog {

    // Ключевые реальные остановки Уральска (координаты сверены с OSM / 2ГИС)
    private val sVokzal = TransitStop("st_vokzal", "Ж/Д Вокзал", 51.2276, 51.3695)
    private val sAltynAlma = TransitStop("st_altyn_alma", "Рынок «Алтын алма»", 51.2421, 51.3746)
    private val sKhlebzavod = TransitStop("st_khlebzavod", "Хлебзавод (47-й кв.)", 51.2314, 51.3616)
    private val sPervayaDachnaya = TransitStop("st_1dach", "1-я дачная", 51.2410, 51.3570)
    private val sMichurino = TransitStop("st_michurino", "пос. Мичуринское", 51.2490, 51.3250)
    private val sYubileynaya = TransitStop("st_yubileynaya", "Юбилейная", 51.2187, 51.3644)
    private val sShkolnik = TransitStop("st_shkolnik", "Школьник", 51.2151, 51.3746)
    private val sAbaySquare = TransitStop("st_abay", "Площадь Абая", 51.2135, 51.3710)
    private val sInstEvraziya = TransitStop("st_inst_evr", "Институт Евразия", 51.2073, 51.3713)
    private val sDramteatr = TransitStop("st_dramteatr", "Драмтеатр им. Островского", 51.2049, 51.3724)
    private val sGagarina = TransitStop("st_gagarina", "Кинотеатр Гагарина", 51.1962, 51.3735)
    private val sParkPobedy = TransitStop("st_park_pobedy", "Парк Победы (Старый Уральск)", 51.1905, 51.3782)
    private val sRynok = TransitStop("st_rynok", "Центральный рынок", 51.2056, 51.3802)
    private val sEvraziya = TransitStop("st_evraziya", "пр. Евразия", 51.2175, 51.3817)
    private val sUnivermag = TransitStop("st_univermag", "Универмаг", 51.2191, 51.3872)
    private val sDepo = TransitStop("st_depo", "Депо", 51.2320, 51.3897)
    private val sAbulkhair = TransitStop("st_abulkhair", "пр. Абулхаир хана", 51.2355, 51.4045)
    private val sStroitel = TransitStop("st_stroitel", "Строитель (6-й мкр)", 51.2509, 51.4216)
    private val sTrcOral = TransitStop("st_trc_oral", "ТРЦ «Орал» (Сити Центр)", 51.2489, 51.4342)
    private val sAvtovokzal = TransitStop("st_avtovokzal", "Автовокзал «Hazar»", 51.2259, 51.4376)
    private val sEvropaAziya = TransitStop("st_evr_az", "Знак Европа–Азия", 51.2217, 51.4326)
    private val sPodstepnoe = TransitStop("st_podstepnoe", "пос. Подстёпное", 51.1955, 51.5450)
    private val sAirport = TransitStop("st_airport", "Аэропорт «Орал»", 51.1508, 51.5431)
    private val sZhelaevo = TransitStop("st_zhelaevo", "пос. Желаево", 51.2855, 51.4555)
    private val sParkKirova = TransitStop("st_kirova", "Парк им. Кирова", 51.2145, 51.3516)
    private val sChaganMost = TransitStop("st_chagan", "Чаганский мост", 51.2032, 51.3455)
    private val sZkatu = TransitStop("st_zkatu", "ЗКАТУ им. Жангир хана", 51.1868, 51.3348)
    private val sZachagansk = TransitStop("st_zachagansk", "пос. Зачаганск", 51.1755, 51.3205)
    private val sMyasokombinat = TransitStop("st_myaso", "Мясокомбинат", 51.1715, 51.3085)
    private val sShkola10 = TransitStop("st_shkola10", "10-я школа (Зачаганск)", 51.1773, 51.2901)
    private val sDerkulEntry = TransitStop("st_derkul_in", "Деркул (въезд)", 51.1892, 51.2695)
    private val sDerkul = TransitStop("st_derkul", "пос. Деркул", 51.1985, 51.2425)
    private val sMelovyeSelo = TransitStop("st_mel_selo", "с. Меловые горки", 51.1375, 51.3530)
    private val sMelovyeEnd = TransitStop("st_mel_end", "Меловые горки (конечная)", 51.1283, 51.3564)

    private val fallbackRoutes: List<BusRouteInfo> = listOf(
        BusRouteInfo(
            number = "2",
            title = "Ж/Д Вокзал — Мясокомбинат",
            forwardDirection = "в сторону Зачаганска (Мясокомбинат)",
            reverseDirection = "в сторону Ж/Д Вокзала",
            intervalMinutes = 7,
            scheduleHours = "06:30–22:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#0EA5E9",
            stops = listOf(sVokzal, sShkolnik, sAbaySquare, sInstEvraziya, sDramteatr, sGagarina, sZkatu, sZachagansk, sMyasokombinat),
        ),
        BusRouteInfo(
            number = "3",
            title = "Ж/Д Вокзал — ТРЦ «Орал»",
            forwardDirection = "в сторону 6-го мкр / ТРЦ «Орал»",
            reverseDirection = "в сторону Ж/Д Вокзала",
            intervalMinutes = 8,
            scheduleHours = "06:40–22:20",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#10B981",
            stops = listOf(sVokzal, sShkolnik, sEvraziya, sUnivermag, sDepo, sAbulkhair, sStroitel, sTrcOral),
        ),
        BusRouteInfo(
            number = "5",
            title = "Центральный рынок — пос. Деркул",
            forwardDirection = "в сторону пос. Деркул",
            reverseDirection = "в сторону Центрального рынка",
            intervalMinutes = 8,
            scheduleHours = "06:30–22:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#F59E0B",
            stops = listOf(sRynok, sInstEvraziya, sParkKirova, sChaganMost, sZkatu, sZachagansk, sShkola10, sDerkulEntry, sDerkul),
        ),
        BusRouteInfo(
            number = "6",
            title = "Ж/Д Вокзал — Аэропорт «Орал»",
            forwardDirection = "в сторону Аэропорта «Орал»",
            reverseDirection = "в сторону Ж/Д Вокзала",
            intervalMinutes = 15,
            scheduleHours = "06:20–23:00",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#6366F1",
            stops = listOf(sVokzal, sShkolnik, sRynok, sUnivermag, sEvropaAziya, sAvtovokzal, sPodstepnoe, sAirport),
        ),
        BusRouteInfo(
            number = "7",
            title = "Центральный рынок — пос. Зачаганск",
            forwardDirection = "в сторону пос. Зачаганск",
            reverseDirection = "в сторону Центрального рынка",
            intervalMinutes = 9,
            scheduleHours = "06:30–22:15",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#EC4899",
            stops = listOf(sRynok, sDramteatr, sGagarina, sZkatu, sZachagansk, sShkola10),
        ),
        BusRouteInfo(
            number = "10",
            title = "Хлебзавод — Строитель / ТРЦ «Орал»",
            forwardDirection = "в сторону Строителя и ТРЦ «Орал»",
            reverseDirection = "в сторону Хлебзавода (47-й кв.)",
            intervalMinutes = 7,
            scheduleHours = "06:30–22:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#0D9488",
            stops = listOf(sKhlebzavod, sVokzal, sYubileynaya, sShkolnik, sEvraziya, sUnivermag, sDepo, sStroitel, sTrcOral),
        ),
        BusRouteInfo(
            number = "12",
            title = "Ж/Д Вокзал — пос. Зачаганск",
            forwardDirection = "в сторону пос. Зачаганск",
            reverseDirection = "в сторону Ж/Д Вокзала",
            intervalMinutes = 10,
            scheduleHours = "06:40–22:00",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#2563EB",
            stops = listOf(sVokzal, sYubileynaya, sParkKirova, sChaganMost, sZkatu, sZachagansk, sMyasokombinat),
        ),
        BusRouteInfo(
            number = "13",
            title = "Рынок «Алтын алма» — Парк Победы",
            forwardDirection = "в сторону Старого Уральска (Парк Победы)",
            reverseDirection = "в сторону рынка «Алтын алма»",
            intervalMinutes = 11,
            scheduleHours = "06:45–21:45",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#8B5CF6",
            stops = listOf(sAltynAlma, sVokzal, sAbaySquare, sInstEvraziya, sDramteatr, sGagarina, sParkPobedy),
        ),
        BusRouteInfo(
            number = "19",
            title = "ТРЦ «Орал» — Центральный рынок",
            forwardDirection = "в сторону Центрального рынка",
            reverseDirection = "в сторону ТРЦ «Орал»",
            intervalMinutes = 8,
            scheduleHours = "06:30–22:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#16A34A",
            stops = listOf(sTrcOral, sStroitel, sAbulkhair, sDepo, sUnivermag, sEvraziya, sRynok),
        ),
        BusRouteInfo(
            number = "20",
            title = "пос. Деркул — Ж/Д Вокзал",
            forwardDirection = "в сторону Ж/Д Вокзала",
            reverseDirection = "в сторону пос. Деркул",
            intervalMinutes = 9,
            scheduleHours = "06:30–22:20",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#EA580C",
            stops = listOf(sDerkul, sDerkulEntry, sShkola10, sZachagansk, sZkatu, sParkKirova, sYubileynaya, sVokzal),
        ),
        BusRouteInfo(
            number = "22",
            title = "Ж/Д Вокзал — Меловые горки",
            forwardDirection = "в сторону с. Меловые горки",
            reverseDirection = "в сторону Ж/Д Вокзала",
            intervalMinutes = 14,
            scheduleHours = "06:45–21:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#0284C7",
            stops = listOf(sVokzal, sAbaySquare, sDramteatr, sGagarina, sZachagansk, sMelovyeSelo, sMelovyeEnd),
        ),
        BusRouteInfo(
            number = "27",
            title = "Хлебзавод — Центральный рынок",
            forwardDirection = "в сторону Центрального рынка",
            reverseDirection = "в сторону Хлебзавода (47-й кв.)",
            intervalMinutes = 8,
            scheduleHours = "06:35–22:15",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#D97706",
            stops = listOf(sKhlebzavod, sAltynAlma, sDepo, sUnivermag, sEvraziya, sShkolnik, sRynok),
        ),
        BusRouteInfo(
            number = "30Д",
            title = "пос. Деркул — ТРЦ «Орал»",
            forwardDirection = "в сторону ТРЦ «Орал» (6-й мкр)",
            reverseDirection = "в сторону пос. Деркул",
            intervalMinutes = 10,
            scheduleHours = "06:30–22:20",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#059669",
            stops = listOf(sDerkul, sDerkulEntry, sZachagansk, sZkatu, sAbaySquare, sEvraziya, sUnivermag, sDepo, sStroitel, sTrcOral),
        ),
        BusRouteInfo(
            number = "33",
            title = "пос. Желаево — Центральный рынок",
            forwardDirection = "в сторону Центрального рынка",
            reverseDirection = "в сторону пос. Желаево",
            intervalMinutes = 16,
            scheduleHours = "06:45–21:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#7C3AED",
            stops = listOf(sZhelaevo, sTrcOral, sStroitel, sDepo, sUnivermag, sRynok),
        ),
        BusRouteInfo(
            number = "39",
            title = "пос. Мичуринское — Центральный рынок",
            forwardDirection = "в сторону Центрального рынка",
            reverseDirection = "в сторону пос. Мичуринское",
            intervalMinutes = 15,
            scheduleHours = "06:45–21:30",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#0891B2",
            stops = listOf(sMichurino, sPervayaDachnaya, sKhlebzavod, sVokzal, sAbaySquare, sRynok),
        ),
        BusRouteInfo(
            number = "43",
            title = "ТРЦ «Орал» — Автовокзал «Hazar»",
            forwardDirection = "в сторону Автовокзала «Hazar»",
            reverseDirection = "в сторону ТРЦ «Орал»",
            intervalMinutes = 12,
            scheduleHours = "06:40–22:00",
            fareLabel = "100 ₸ (карта) / 200 ₸",
            badgeColorHex = "#E11D48",
            stops = listOf(sTrcOral, sStroitel, sAbulkhair, sEvropaAziya, sAvtovokzal),
        ),
    )

    private val liveRoutesStore = CopyOnWriteArrayList<BusRouteInfo>(fallbackRoutes)

    val routes: List<BusRouteInfo>
        get() = liveRoutesStore.toList()

    /**
     * Обновляет справочник точными маршрутами из 2ГИС (реальные трассы и остановки Уральска).
     * Как только получены реальные маршруты 2ГИС, убирает неточные ориентировочные заглушки.
     */
    fun mergeLiveDgisRoutes(incoming: List<BusRouteInfo>, replaceFallbacks: Boolean = false) {
        if (incoming.isEmpty()) return
        val hasRealIncoming = incoming.any { it.fromDgis }
        val incomingBaseNumbers = incoming
            .filter { it.fromDgis }
            .map { it.badgeNumber.uppercase() }
            .toSet()

        val byNumber = LinkedHashMap<String, BusRouteInfo>()
        for (existing in liveRoutesStore) {
            // Если загружен полный каталог из 2ГИС — убираем старые ручные заглушки целиком.
            if (replaceFallbacks && hasRealIncoming && !existing.fromDgis) continue
            // Также убираем заглушку, если для её базового номера (например «2») пришёл реальный маршрут 2ГИС.
            if (!existing.fromDgis && existing.badgeNumber.uppercase() in incomingBaseNumbers) continue
            byNumber[existing.number.uppercase()] = existing
        }
        for (fresh in incoming) {
            val key = fresh.number.uppercase()
            val prev = byNumber[key]
            val freshScore = (if (fresh.fromDgis) 1000 else 0) +
                (if (fresh.forwardGeometry.size >= 2) 500 else 0) +
                fresh.stops.size
            val prevScore = if (prev == null) -1 else {
                (if (prev.fromDgis) 1000 else 0) +
                    (if (prev.forwardGeometry.size >= 2) 500 else 0) +
                    prev.stops.size
            }
            if (freshScore >= prevScore) {
                byNumber[key] = fresh
            }
        }
        val sorted = byNumber.values.sortedWith(
            compareBy<BusRouteInfo> {
                it.number.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE
            }.thenBy { it.number },
        )
        liveRoutesStore.clear()
        liveRoutesStore.addAll(sorted)
    }

    /**
     * Находит автобусы, проходящие через выбранную остановку,
     * без выдуманного времени прибытия и без случайных дальних маршрутов.
     */
    fun arrivalsForStop(stop: Place): List<StopBusArrival> {
        val stopPoint = GeoPoint(stop.latitude, stop.longitude)
        val lowerName = stop.name.lowercase().trim()
        val matches = mutableListOf<StopBusArrival>()

        for (route in liveRoutesStore) {
            val fwdStops = route.stopsForDirection(false)
            val revStops = route.stopsForDirection(true)

            fun findBestOn(list: List<TransitStop>): Pair<Int, Int> {
                var bestIdx = -1
                var bestActual = Int.MAX_VALUE
                var bestEffective = Int.MAX_VALUE
                list.forEachIndexed { idx, candidate ->
                    val dist = RouteEngine.distanceMeters(stopPoint, candidate.point)
                    val candLower = candidate.name.lowercase()
                    val nameMatch = lowerName.length >= 4 && (
                        candLower.contains(lowerName) || lowerName.contains(candLower)
                        )
                    val eff = if (nameMatch) dist / 2 else dist
                    if (eff < bestEffective) {
                        bestEffective = eff
                        bestActual = dist
                        bestIdx = idx
                    }
                }
                return bestIdx to bestActual
            }

            val maxRadius = if (route.fromDgis) 180 else 320
            val (fwdIdx, fwdDist) = findBestOn(fwdStops)
            if (fwdIdx >= 0 && fwdDist <= maxRadius && fwdIdx < fwdStops.lastIndex) {
                matches += StopBusArrival(
                    route = route,
                    reverseDirection = false,
                    directionName = route.forwardDirection,
                    stopIndex = fwdIdx,
                )
            }
            val (revIdx, revDist) = findBestOn(revStops)
            if (revIdx >= 0 && revDist <= maxRadius && revIdx < revStops.lastIndex) {
                matches += StopBusArrival(
                    route = route,
                    reverseDirection = true,
                    directionName = route.reverseDirection,
                    stopIndex = revIdx,
                )
            }
        }

        return matches
            .distinctBy { "${it.route.number}_${it.reverseDirection}" }
            .sortedWith(
                compareBy<StopBusArrival> {
                    it.route.number.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE
                }.thenBy { it.route.number }.thenBy { it.reverseDirection },
            )
    }

    /**
     * Подбирает прямые варианты проезда на автобусе из точки [from] в точку [to].
     * При наличии загруженных точных маршрутов 2ГИС использует их в приоритете.
     */
    fun planBusTrips(from: GeoPoint, to: GeoPoint, maxResults: Int = 3): List<BusTripPlan> {
        val plans = mutableListOf<BusTripPlan>()

        for (route in liveRoutesStore) {
            for (reverse in listOf(false, true)) {
                val ordered = route.stopsForDirection(reverse)
                if (ordered.size < 2) continue

                var bestBoard = 0
                var bestAlight = 1
                var bestScore = Int.MAX_VALUE

                for (i in 0 until ordered.lastIndex) {
                    val walkIn = RouteEngine.distanceMeters(from, ordered[i].point)
                    if (walkIn > 1800) continue
                    for (j in (i + 1) until ordered.size) {
                        val walkOut = RouteEngine.distanceMeters(ordered[j].point, to)
                        if (walkOut > 1800) continue
                        var rideDist = 0
                        for (k in i until j) {
                            rideDist += RouteEngine.distanceMeters(ordered[k].point, ordered[k + 1].point)
                        }
                        val score = walkIn * 3 + walkOut * 3 + (rideDist / 4)
                        if (score < bestScore) {
                            bestScore = score
                            bestBoard = i
                            bestAlight = j
                        }
                    }
                }

                if (bestScore == Int.MAX_VALUE) continue

                val boardStop = ordered[bestBoard]
                val alightStop = ordered[bestAlight]
                val walkIn = RouteEngine.distanceMeters(from, boardStop.point)
                val walkOut = RouteEngine.distanceMeters(alightStop.point, to)
                var rideMeters = 0
                for (k in bestBoard until bestAlight) {
                    rideMeters += RouteEngine.distanceMeters(ordered[k].point, ordered[k + 1].point)
                }
                val rideRoadMeters = (rideMeters * 1.15).roundToInt()
                val walkInRoad = (walkIn * 1.15).roundToInt()
                val walkOutRoad = (walkOut * 1.15).roundToInt()
                val stopsCount = bestAlight - bestBoard
                val rideMin = max(2, (rideRoadMeters / 320.0).roundToInt() + stopsCount)
                val walkInMin = if (walkInRoad < 60) 1 else RouteEngine.estimateWalkingMinutes(walkInRoad)
                val walkOutMin = if (walkOutRoad < 60) 1 else RouteEngine.estimateWalkingMinutes(walkOutRoad)
                val totalMin = walkInMin + rideMin + walkOutMin

                plans += BusTripPlan(
                    route = route,
                    reverseDirection = reverse,
                    directionName = route.directionLabel(reverse),
                    boardStop = boardStop,
                    alightStop = alightStop,
                    intermediateStops = ordered.subList(bestBoard + 1, bestAlight),
                    stopsCount = stopsCount,
                    walkToBoardMeters = walkInRoad,
                    rideMeters = rideRoadMeters,
                    walkFromAlightMeters = walkOutRoad,
                    rideMinutes = rideMin,
                    totalMinutes = totalMin,
                    fareLabel = route.fareLabel,
                )
            }
        }

        return plans
            .sortedWith(
                compareByDescending<BusTripPlan> { it.route.fromDgis }
                    .thenBy { it.totalMinutes + (it.walkToBoardMeters + it.walkFromAlightMeters) / 90 },
            )
            .distinctBy { it.route.number }
            .take(maxResults)
    }

    fun findRouteByNumber(number: String): BusRouteInfo? =
        liveRoutesStore.firstOrNull { it.number.equals(number.trim(), ignoreCase = true) }

    fun searchRoutes(query: String): List<BusRouteInfo> {
        val q = query.trim().lowercase()
        val list = liveRoutesStore.toList()
        if (q.isEmpty()) return list
        return list.filter { r ->
            r.number.lowercase().contains(q) ||
                r.title.lowercase().contains(q) ||
                r.forwardDirection.lowercase().contains(q) ||
                r.reverseDirection.lowercase().contains(q) ||
                r.stops.any { it.name.lowercase().contains(q) } ||
                r.reverseStops.any { it.name.lowercase().contains(q) }
        }
    }
}
