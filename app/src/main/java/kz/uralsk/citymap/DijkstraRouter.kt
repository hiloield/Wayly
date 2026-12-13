package kz.uralsk.citymap

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt
import ru.dgis.sdk.coordinates.GeoPoint

internal data class GraphNode(
    val id: String,
    val lat: Double,
    val lon: Double,
    val label: String = "",
)

internal data class GraphEdge(
    val from: String,
    val to: String,
    val streetName: String = "",
    val isMajor: Boolean = false,
)

internal data class DijkstraPath(
    val points: List<GeoPoint>,
    val distanceMeters: Int,
    val durationMinutes: Int,
    val streetNames: List<String>,
    val segmentStreets: List<String> = emptyList(),
)

/**
 * Локальный дорожно-пешеходный граф Уральска (OpenStreetMap) и алгоритм Дейкстры
 * для точного построения маршрутов по реальным улицам без доступа к интернету.
 */
internal object DijkstraRouter {

    private const val ASSET_FILE = "uralsk_roads.bin"
    private const val MAGIC = 0x55524453 // "URDS"
    private const val FLAG_MAJOR = 1
    private const val FLAG_CAR = 2

    private class RealRoadGraph(
        val nodeCount: Int,
        val edgeCount: Int,
        val lat: DoubleArray,
        val lon: DoubleArray,
        val names: Array<String>,
        val edgeU: IntArray,
        val edgeV: IntArray,
        val edgeName: ShortArray,
        val edgeFlags: ByteArray,
        val adjHead: IntArray,
        val adjTo: IntArray,
        val adjWeight: FloatArray,
        val adjName: ShortArray,
        val adjFlags: ByteArray,
    )

    private data class EdgeSnap(
        val edgeIdx: Int,
        val u: Int,
        val v: Int,
        val projected: GeoPoint,
        val distToU: Double,
        val distToV: Double,
        val distFromQuery: Double,
        val streetName: String,
    )

    @Volatile
    private var realGraph: RealRoadGraph? = null

    /**
     * Загружает бинарный граф реальных улиц и тротуаров Уральска (10 952 узла, 14 159 сегментов)
     * из assets/uralsk_roads.bin. Выполняется за ~4–8 мс.
     */
    fun init(context: Context) {
        if (realGraph != null) return
        synchronized(this) {
            if (realGraph != null) return
            try {
                context.assets.open(ASSET_FILE).use { raw ->
                    DataInputStream(BufferedInputStream(raw, 65536)).use { dis ->
                        val magic = dis.readInt()
                        val version = dis.readInt()
                        if (magic != MAGIC || version != 1) {
                            Log.w("DijkstraRouter", "Invalid road graph header: $magic/$version")
                            return
                        }
                        val n = dis.readInt()
                        val lat = DoubleArray(n)
                        val lon = DoubleArray(n)
                        for (i in 0 until n) {
                            lat[i] = dis.readInt() / 100_000.0
                            lon[i] = dis.readInt() / 100_000.0
                        }
                        val nameCount = dis.readInt()
                        val names = Array(nameCount) { "" }
                        for (i in 0 until nameCount) {
                            val len = dis.readUnsignedShort()
                            if (len > 0) {
                                val bytes = ByteArray(len)
                                dis.readFully(bytes)
                                names[i] = String(bytes, Charsets.UTF_8)
                            }
                        }
                        val e = dis.readInt()
                        val edgeU = IntArray(e)
                        val edgeV = IntArray(e)
                        val edgeName = ShortArray(e)
                        val edgeFlags = ByteArray(e)
                        val degree = IntArray(n)
                        for (i in 0 until e) {
                            val u = dis.readInt()
                            val v = dis.readInt()
                            val ni = dis.readShort()
                            val fl = dis.readByte()
                            edgeU[i] = u
                            edgeV[i] = v
                            edgeName[i] = ni
                            edgeFlags[i] = fl
                            degree[u]++
                            degree[v]++
                        }

                        // Строим CSR-таблицу смежности (без лишних аллокаций для быстрого Дейкстры)
                        val adjHead = IntArray(n + 1)
                        for (i in 0 until n) {
                            adjHead[i + 1] = adjHead[i] + degree[i]
                        }
                        val totalDir = e * 2
                        val adjTo = IntArray(totalDir)
                        val adjWeight = FloatArray(totalDir)
                        val adjName = ShortArray(totalDir)
                        val adjFlags = ByteArray(totalDir)
                        val cursor = adjHead.copyOf(n)

                        for (i in 0 until e) {
                            val u = edgeU[i]
                            val v = edgeV[i]
                            val w = fastDistMeters(lat[u], lon[u], lat[v], lon[v]).coerceAtLeast(1.0).toFloat()
                            val ni = edgeName[i]
                            val fl = edgeFlags[i]

                            val pu = cursor[u]++
                            adjTo[pu] = v
                            adjWeight[pu] = w
                            adjName[pu] = ni
                            adjFlags[pu] = fl

                            val pv = cursor[v]++
                            adjTo[pv] = u
                            adjWeight[pv] = w
                            adjName[pv] = ni
                            adjFlags[pv] = fl
                        }

                        realGraph = RealRoadGraph(
                            nodeCount = n,
                            edgeCount = e,
                            lat = lat,
                            lon = lon,
                            names = names,
                            edgeU = edgeU,
                            edgeV = edgeV,
                            edgeName = edgeName,
                            edgeFlags = edgeFlags,
                            adjHead = adjHead,
                            adjTo = adjTo,
                            adjWeight = adjWeight,
                            adjName = adjName,
                            adjFlags = adjFlags,
                        )
                        Log.i("DijkstraRouter", "Loaded real OSM Uralsk road graph: $n nodes, $e edges, $nameCount streets")
                    }
                }
            } catch (error: Exception) {
                Log.w("DijkstraRouter", "Unable to load $ASSET_FILE (${error.javaClass.simpleName})")
            }
        }
    }

    // Резервный упрощённый граф (используется также для фоновой схемы при отсутствии реального графа)
    val nodes: List<GraphNode> = listOf(
        GraphNode("naz_rail", 51.2368, 51.3755, "ЖД вокзал"),
        GraphNode("naz_datov", 51.2312, 51.3742, "пр. Назарбаева / ул. С. Датова"),
        GraphNode("naz_kurm", 51.2248, 51.3730, "пр. Назарбаева / ул. Курмангазы"),
        GraphNode("naz_mame", 51.2192, 51.3719, "пр. Назарбаева / ул. Маметовой"),
        GraphNode("naz_abay", 51.2135, 51.3708, "Площадь Абая"),
        GraphNode("naz_mus", 51.2089, 51.3712, "Краеведческий музей"),
        GraphNode("naz_theat", 51.2055, 51.3715, "Областной драмтеатр"),
        GraphNode("naz_pushk", 51.2028, 51.3728, "Музей Пушкина"),
        GraphNode("naz_cath", 51.1989, 51.3749, "Михайло-Архангельский собор"),
        GraphNode("naz_kuren", 51.1958, 51.3772, "Старый Уральск / Курени"),
    )

    val edges: List<GraphEdge> = listOf(
        GraphEdge("naz_rail", "naz_datov", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_datov", "naz_kurm", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_kurm", "naz_mame", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_mame", "naz_abay", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_abay", "naz_mus", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_mus", "naz_theat", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_theat", "naz_pushk", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_pushk", "naz_cath", "пр. Н. Назарбаева", isMajor = true),
        GraphEdge("naz_cath", "naz_kuren", "пр. Н. Назарбаева", isMajor = true),
    )

    fun nodeCount(): Int = realGraph?.nodeCount ?: nodes.size
    fun edgeCount(): Int = realGraph?.edgeCount ?: edges.size

    /**
     * Перебирает реальные дорожные сегменты, попадающие в видимую область карты
     * (используется в упрощённой офлайн-схеме).
     */
    fun forEachVisibleRoad(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        majorOnly: Boolean,
        action: (lat1: Double, lon1: Double, lat2: Double, lon2: Double, isMajor: Boolean) -> Unit,
    ) {
        val g = realGraph ?: return
        for (i in 0 until g.edgeCount) {
            val isMajor = (g.edgeFlags[i].toInt() and FLAG_MAJOR) != 0
            if (majorOnly && !isMajor) continue
            val u = g.edgeU[i]
            val v = g.edgeV[i]
            val lat1 = g.lat[u]
            val lon1 = g.lon[u]
            val lat2 = g.lat[v]
            val lon2 = g.lon[v]
            if (maxOf(lat1, lat2) < minLat || minOf(lat1, lat2) > maxLat ||
                maxOf(lon1, lon2) < minLon || minOf(lon1, lon2) > maxLon
            ) {
                continue
            }
            action(lat1, lon1, lat2, lon2, isMajor)
        }
    }

    /**
     * Поиск кратчайшего маршрута по реальным улицам Уральска с помощью алгоритма Дейкстры
     * и точной проекцией старта/финиша на ближайший дорожный сегмент.
     */
    fun findShortestPath(
        start: GeoPoint,
        end: GeoPoint,
        carMode: Boolean = false,
    ): DijkstraPath {
        val directMeters = RouteEngine.distanceMeters(start, end)
        if (directMeters <= 45) {
            val walking = max(20, directMeters)
            return DijkstraPath(
                points = listOf(start, end),
                distanceMeters = walking,
                durationMinutes = RouteEngine.estimateWalkingMinutes(walking),
                streetNames = emptyList(),
                segmentStreets = listOf(""),
            )
        }

        val g = realGraph
        if (g != null) {
            val path = findPathOnRealGraph(g, start, end, carOnly = carMode)
                ?: if (carMode) findPathOnRealGraph(g, start, end, carOnly = false) else null
            if (path != null) return path
        }

        // Последний резерв (если граф не загружен)
        val pts = listOf(start, end)
        val dist = max(50, directMeters)
        return DijkstraPath(
            points = pts,
            distanceMeters = dist,
            durationMinutes = RouteEngine.estimateWalkingMinutes(dist),
            streetNames = emptyList(),
            segmentStreets = listOf(""),
        )
    }

    private fun findPathOnRealGraph(
        g: RealRoadGraph,
        start: GeoPoint,
        end: GeoPoint,
        carOnly: Boolean,
    ): DijkstraPath? {
        val startSnap = snapToNearestEdge(g, start, carOnly) ?: return null
        val endSnap = snapToNearestEdge(g, end, carOnly) ?: return null

        // Старт и финиш лежат на одном и том же сегменте улицы
        if (startSnap.edgeIdx == endSnap.edgeIdx) {
            val pts = buildPolylineWithEndpoints(
                start = start,
                startProj = startSnap.projected,
                core = emptyList(),
                endProj = endSnap.projected,
                end = end,
            )
            val segStreets = List(max(0, pts.size - 1)) { startSnap.streetName }
            val total = max(25, polylineDistance(pts))
            return DijkstraPath(
                points = pts,
                distanceMeters = total,
                durationMinutes = RouteEngine.estimateWalkingMinutes(total),
                streetNames = listOfNotNull(startSnap.streetName.takeIf(String::isNotBlank)),
                segmentStreets = segStreets,
            )
        }

        val n = g.nodeCount
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val prevStreetIdx = ShortArray(n) { 0 }
        val visited = BooleanArray(n)

        class Entry(val node: Int, val d: Double)
        val pq = PriorityQueue<Entry>(64, compareBy { it.d })

        dist[startSnap.u] = startSnap.distToU
        pq.add(Entry(startSnap.u, startSnap.distToU))
        if (startSnap.v != startSnap.u && startSnap.distToV < dist[startSnap.v]) {
            dist[startSnap.v] = startSnap.distToV
            pq.add(Entry(startSnap.v, startSnap.distToV))
        }

        val targetU = endSnap.u
        val targetV = endSnap.v
        var bestTotal = Double.POSITIVE_INFINITY

        while (pq.isNotEmpty()) {
            val cur = pq.poll() ?: break
            val u = cur.node
            if (visited[u]) continue
            if (cur.d > bestTotal) break
            visited[u] = true

            if (u == targetU) {
                val cand = cur.d + endSnap.distToU
                if (cand < bestTotal) bestTotal = cand
            }
            if (u == targetV) {
                val cand = cur.d + endSnap.distToV
                if (cand < bestTotal) bestTotal = cand
            }

            val head = g.adjHead[u]
            val tail = g.adjHead[u + 1]
            for (ei in head until tail) {
                if (carOnly && (g.adjFlags[ei].toInt() and FLAG_CAR) == 0) continue
                val v = g.adjTo[ei]
                if (visited[v]) continue
                val nd = cur.d + g.adjWeight[ei].toDouble()
                if (nd < dist[v]) {
                    dist[v] = nd
                    prev[v] = u
                    prevStreetIdx[v] = g.adjName[ei]
                    pq.add(Entry(v, nd))
                }
            }
        }

        val costViaU = if (dist[targetU].isFinite()) dist[targetU] + endSnap.distToU else Double.POSITIVE_INFINITY
        val costViaV = if (dist[targetV].isFinite()) dist[targetV] + endSnap.distToV else Double.POSITIVE_INFINITY
        val endNode = when {
            costViaU <= costViaV && costViaU.isFinite() -> targetU
            costViaV.isFinite() -> targetV
            else -> return null
        }

        // Восстанавливаем последовательность вершин и улиц
        val nodeIds = ArrayList<Int>(32)
        val coreStreets = ArrayList<String>(32)
        var cur = endNode
        while (cur != -1) {
            nodeIds.add(cur)
            val p = prev[cur]
            if (p != -1) {
                val sIdx = prevStreetIdx[cur].toInt() and 0xFFFF
                coreStreets.add(g.names.getOrElse(sIdx) { "" })
            }
            cur = p
        }
        nodeIds.reverse()
        coreStreets.reverse()

        val fullPoints = ArrayList<GeoPoint>(nodeIds.size + 4)
        val fullSegStreets = ArrayList<String>(nodeIds.size + 4)

        fun appendPoint(pt: GeoPoint, streetForSeg: String) {
            val last = fullPoints.lastOrNull()
            if (last == null) {
                fullPoints.add(pt)
                return
            }
            if (RouteEngine.distanceMeters(last, pt) >= 3) {
                fullPoints.add(pt)
                fullSegStreets.add(streetForSeg)
            }
        }

        appendPoint(start, "")
        if (RouteEngine.distanceMeters(start, startSnap.projected) >= 6) {
            appendPoint(startSnap.projected, startSnap.streetName)
        }
        for (idx in nodeIds.indices) {
            val nid = nodeIds[idx]
            val pt = GeoPoint(g.lat[nid], g.lon[nid])
            val segStreet = if (idx == 0) startSnap.streetName else coreStreets.getOrElse(idx - 1) { "" }
            appendPoint(pt, segStreet)
        }
        if (RouteEngine.distanceMeters(fullPoints.last(), endSnap.projected) >= 6) {
            appendPoint(endSnap.projected, endSnap.streetName)
        }
        if (RouteEngine.distanceMeters(fullPoints.last(), end) >= 4) {
            appendPoint(end, endSnap.streetName)
        }

        if (fullPoints.size < 2) {
            fullPoints.add(end)
            fullSegStreets.add(endSnap.streetName)
        }

        val orderedDistinctStreets = ArrayList<String>()
        for (s in fullSegStreets) {
            if (s.isNotBlank() && orderedDistinctStreets.lastOrNull() != s) {
                orderedDistinctStreets.add(s)
            }
        }
        val totalMeters = max(30, polylineDistance(fullPoints))
        return DijkstraPath(
            points = fullPoints,
            distanceMeters = totalMeters,
            durationMinutes = RouteEngine.estimateWalkingMinutes(totalMeters),
            streetNames = orderedDistinctStreets.distinct(),
            segmentStreets = fullSegStreets,
        )
    }

    private fun snapToNearestEdge(
        g: RealRoadGraph,
        point: GeoPoint,
        carOnly: Boolean,
    ): EdgeSnap? {
        val pLat = point.latitude.value
        val pLon = point.longitude.value
        val mLat = 111_320.0
        val mLon = 111_320.0 * cos(Math.toRadians(pLat))

        var bestEdge = -1
        var bestDist = Double.POSITIVE_INFINITY
        var bestT = 0.0

        // Быстрый проход в окне ±0.012° (~1.3 км), при необходимости расширяем до всего города
        val passes = doubleArrayOf(0.012, 1.0)
        for (latWindow in passes) {
            val lonWindow = latWindow * 1.6
            for (i in 0 until g.edgeCount) {
                if (carOnly && (g.edgeFlags[i].toInt() and FLAG_CAR) == 0) continue
                val u = g.edgeU[i]
                val v = g.edgeV[i]
                val uLat = g.lat[u]
                val uLon = g.lon[u]
                val vLat = g.lat[v]
                val vLon = g.lon[v]
                if (abs(uLat - pLat) > latWindow && abs(vLat - pLat) > latWindow) continue
                if (abs(uLon - pLon) > lonWindow && abs(vLon - pLon) > lonWindow) continue

                val ax = (uLon - pLon) * mLon
                val ay = (uLat - pLat) * mLat
                val bx = (vLon - pLon) * mLon
                val by = (vLat - pLat) * mLat
                val dx = bx - ax
                val dy = by - ay
                val lenSq = dx * dx + dy * dy
                val t = if (lenSq < 1e-6) 0.0 else (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
                val px = ax + t * dx
                val py = ay + t * dy
                val d = sqrt(px * px + py * py)
                if (d < bestDist) {
                    bestDist = d
                    bestEdge = i
                    bestT = t
                }
            }
            if (bestEdge != -1) break
        }
        if (bestEdge == -1) return null

        val u = g.edgeU[bestEdge]
        val v = g.edgeV[bestEdge]
        val projLat = g.lat[u] + (g.lat[v] - g.lat[u]) * bestT
        val projLon = g.lon[u] + (g.lon[v] - g.lon[u]) * bestT
        val segLen = fastDistMeters(g.lat[u], g.lon[u], g.lat[v], g.lon[v])
        val nameIdx = g.edgeName[bestEdge].toInt() and 0xFFFF
        return EdgeSnap(
            edgeIdx = bestEdge,
            u = u,
            v = v,
            projected = GeoPoint(projLat, projLon),
            distToU = segLen * bestT,
            distToV = segLen * (1.0 - bestT),
            distFromQuery = bestDist,
            streetName = g.names.getOrElse(nameIdx) { "" },
        )
    }

    private fun buildPolylineWithEndpoints(
        start: GeoPoint,
        startProj: GeoPoint,
        core: List<GeoPoint>,
        endProj: GeoPoint,
        end: GeoPoint,
    ): List<GeoPoint> {
        val pts = ArrayList<GeoPoint>(core.size + 4)
        fun addIfFar(p: GeoPoint) {
            val prev = pts.lastOrNull()
            if (prev == null || RouteEngine.distanceMeters(prev, p) >= 3) pts.add(p)
        }
        addIfFar(start)
        addIfFar(startProj)
        core.forEach(::addIfFar)
        addIfFar(endProj)
        addIfFar(end)
        if (pts.size < 2) pts.add(end)
        return pts
    }

    /**
     * Построение многоточечного маршрута через последовательные вызовы Дейкстры.
     */
    fun buildMultiStopPath(
        waypoints: List<GeoPoint>,
        carMode: Boolean = false,
    ): DijkstraPath {
        if (waypoints.size < 2) {
            return DijkstraPath(waypoints, 0, 1, emptyList(), emptyList())
        }
        val mergedPoints = ArrayList<GeoPoint>()
        val mergedSegStreets = ArrayList<String>()
        val mergedStreets = LinkedHashSet<String>()
        var totalMeters = 0

        for (i in 0 until waypoints.lastIndex) {
            val segment = findShortestPath(waypoints[i], waypoints[i + 1], carMode = carMode)
            totalMeters += segment.distanceMeters
            mergedStreets.addAll(segment.streetNames)
            for (ptIdx in segment.points.indices) {
                val pt = segment.points[ptIdx]
                val segStreet = if (ptIdx > 0) segment.segmentStreets.getOrElse(ptIdx - 1) { "" } else ""
                val prev = mergedPoints.lastOrNull()
                if (prev == null) {
                    mergedPoints.add(pt)
                } else if (RouteEngine.distanceMeters(prev, pt) >= 3) {
                    mergedPoints.add(pt)
                    mergedSegStreets.add(segStreet)
                }
            }
        }
        val safeMeters = max(30, totalMeters)
        return DijkstraPath(
            points = mergedPoints,
            distanceMeters = safeMeters,
            durationMinutes = RouteEngine.estimateWalkingMinutes(safeMeters),
            streetNames = mergedStreets.toList(),
            segmentStreets = mergedSegStreets,
        )
    }

    private fun fastDistMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val mLat = 111_320.0
        val mLon = 111_320.0 * cos(Math.toRadians((lat1 + lat2) * 0.5))
        val dx = (lon2 - lon1) * mLon
        val dy = (lat2 - lat1) * mLat
        return sqrt(dx * dx + dy * dy)
    }

    private fun polylineDistance(points: List<GeoPoint>): Int {
        var total = 0
        for (i in 0 until points.lastIndex) {
            total += RouteEngine.distanceMeters(points[i], points[i + 1])
        }
        return total
    }
}
