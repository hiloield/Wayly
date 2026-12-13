package kz.uralsk.citymap.data

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class DgisPhoto(
    val previewUrl: String,
    val fullUrl: String,
)

internal data class DgisReview(
    val id: String,
    val authorName: String,
    val rating: Int,
    val text: String,
    val dateLabel: String,
    val officialAnswer: String? = null,
    val photos: List<DgisPhoto> = emptyList(),
)

internal data class DgisReviewsResult(
    val rating: Float?,
    val reviewsCount: Int,
    val reviews: List<DgisReview>,
    val photos: List<DgisPhoto> = emptyList(),
    val nextLink: String? = null,
    val fromOfflineCache: Boolean = false,
)

internal object DgisReviewsClient {
    private const val PUBLIC_REVIEWS_KEY = "6e7e1929-4ea9-4a5d-8c05-d601860389bd"
    private const val FIELDS = "meta.providers,meta.branch_rating,meta.branch_reviews_count,meta.total_count"
    private val cache = ConcurrentHashMap<String, DgisReviewsResult>()
    private val avgCheckCache = ConcurrentHashMap<String, String>()
    private val avgCheckRegex = Regex("Средний чек[^0-9]{0,20}([0-9][0-9\\s\\u00A0]{1,8})\\s*(?:₸|тг|KZT)", RegexOption.IGNORE_CASE)

    /**
     * Пытается получить реальный «Средний чек» с публичной карточки организации 2ГИС.
     * Возвращает отформатированную строку (например, «Средний чек 4 500 ₸ · 2ГИС») или null.
     */
    suspend fun fetchAverageCheck(placeId: String): String? {
        if (placeId.isEmpty() || !placeId.all(Char::isDigit)) return null
        avgCheckCache[placeId]?.let { return it.ifEmpty { null } }
        return withContext(Dispatchers.IO) {
            avgCheckCache[placeId]?.let { return@withContext it.ifEmpty { null } }
            var connection: HttpURLConnection? = null
            val found = try {
                val url = "https://2gis.kz/uralsk/firm/$placeId"
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3_500
                    readTimeout = 4_500
                    setRequestProperty("Accept-Language", "ru-KZ,ru;q=0.9")
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                }
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    val html = connection.inputStream.bufferedReader().use { reader ->
                        val buf = CharArray(120_000)
                        val read = reader.read(buf)
                        if (read > 0) String(buf, 0, read) else ""
                    }
                    val match = avgCheckRegex.find(html)
                    val digits = match?.groupValues?.getOrNull(1)?.replace(Regex("\\s+"), "")?.toIntOrNull()
                    if (digits != null && digits in 300..150_000) {
                        val formatted = "%,d".format(digits).replace(',', ' ')
                        "Средний чек $formatted ₸"
                    } else {
                        null
                    }
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
            avgCheckCache[placeId] = found.orEmpty()
            found
        }
    }

    suspend fun fetchReviews(
        placeId: String,
        limit: Int = 20,
        db: CityGuideDatabase? = null,
        preferOffline: Boolean = false,
    ): DgisReviewsResult? {
        if (placeId.isEmpty()) return null
        if (!preferOffline) {
            cache[placeId]?.takeIf { !it.fromOfflineCache }?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            if (preferOffline || !placeId.all(Char::isDigit)) {
                return@withContext db?.loadDgisReviews(placeId)?.copy(fromOfflineCache = true)
                    ?: cache[placeId]?.copy(fromOfflineCache = true)
            }

            cache[placeId]?.takeIf { !it.fromOfflineCache }?.let { return@withContext it }

            val result = requestEndpoint("3.0", "branches", placeId, limit)
                ?: requestEndpoint("2.0", "branches", placeId, limit)
                ?: requestEndpoint("3.0", "geo", placeId, limit)
                ?: requestEndpoint("2.0", "geo", placeId, limit)
            if (result != null) {
                cache[placeId] = result
                try {
                    db?.saveDgisReviews(placeId, result)
                } catch (e: Exception) {
                    Log.w("DgisReviews", "SQLite cache save failed (${e.javaClass.simpleName})")
                }
                result
            } else {
                db?.loadDgisReviews(placeId)?.copy(fromOfflineCache = true)
                    ?: cache[placeId]?.copy(fromOfflineCache = true)
            }
        }
    }

    suspend fun fetchNextPage(
        placeId: String,
        current: DgisReviewsResult,
        db: CityGuideDatabase? = null,
    ): DgisReviewsResult {
        val nextUrl = current.nextLink?.takeIf(String::isNotBlank) ?: return current
        return withContext(Dispatchers.IO) {
            val page = requestUrl(nextUrl) ?: return@withContext current.copy(nextLink = null)
            val merged = (current.reviews + page.reviews).distinctBy(DgisReview::id)
            val mergedPhotos = (current.photos + page.photos).distinctBy(DgisPhoto::previewUrl).take(24)
            val updated = DgisReviewsResult(
                rating = current.rating ?: page.rating,
                reviewsCount = maxOf(current.reviewsCount, page.reviewsCount, merged.size),
                reviews = merged,
                photos = mergedPhotos,
                nextLink = page.nextLink?.takeUnless { it == nextUrl || page.reviews.isEmpty() },
                fromOfflineCache = false,
            )
            cache[placeId] = updated
            try {
                db?.saveDgisReviews(placeId, updated)
            } catch (e: Exception) {
                Log.w("DgisReviews", "SQLite cache save failed (${e.javaClass.simpleName})")
            }
            updated
        }
    }

    private fun requestEndpoint(
        version: String,
        entity: String,
        placeId: String,
        limit: Int,
    ): DgisReviewsResult? {
        val url = "https://public-api.reviews.2gis.com/$version/$entity/$placeId/reviews" +
            "?limit=$limit&fields=$FIELDS&sort_by=trust" +
            "&key=$PUBLIC_REVIEWS_KEY&locale=ru_KZ"
        return requestUrl(url)
    }

    private fun requestUrl(url: String): DgisReviewsResult? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) UralskCityMap/1.0")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseResponse(body)
        } catch (error: Exception) {
            Log.w("DgisReviews", "Failed to load reviews (${error.javaClass.simpleName})")
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseResponse(raw: String): DgisReviewsResult? {
        val root = JSONObject(raw)
        val meta = root.optJSONObject("meta")
        val rating = meta?.optDouble("branch_rating", Double.NaN)
            ?.takeIf { !it.isNaN() && it > 0.0 }
            ?.toFloat()
        val branchCount = meta?.optInt("branch_reviews_count", 0) ?: 0
        val totalCount = meta?.optInt("total_count", 0) ?: 0
        val reviewsCount = maxOf(branchCount, totalCount)
        val nextLink = meta?.optString("next_link")?.trim()?.ifBlank { null }

        val array = root.optJSONArray("reviews")
        val allPhotos = LinkedHashMap<String, DgisPhoto>()
        val items = buildList {
            if (array != null) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    if (obj.optBoolean("is_hidden", false)) continue
                    val id = obj.optString("id").ifBlank { "dgis-$i" }
                    val stars = obj.optInt("rating", 0).coerceIn(0, 5)
                    val text = obj.optString("text").trim()
                    val reviewPhotos = extractReviewPhotos(obj)
                    if (text.isEmpty() && stars == 0 && reviewPhotos.isEmpty()) continue
                    for (photo in reviewPhotos) {
                        allPhotos.putIfAbsent(photo.previewUrl, photo)
                    }

                    val user = obj.optJSONObject("user")
                    val author = user?.optString("name")?.trim()?.ifBlank { null }
                        ?: user?.optString("first_name")?.trim()?.ifBlank { null }
                        ?: "Пользователь 2ГИС"
                    val dateLabel = formatIsoDate(obj.optString("date_created"))
                    val officialAnswer = obj.optJSONObject("official_answer")
                        ?.optString("text")
                        ?.trim()
                        ?.ifBlank { null }

                    add(
                        DgisReview(
                            id = id,
                            authorName = author,
                            rating = stars,
                            text = text,
                            dateLabel = dateLabel,
                            officialAnswer = officialAnswer,
                            photos = reviewPhotos,
                        ),
                    )
                }
            }
        }
        return DgisReviewsResult(
            rating = rating,
            reviewsCount = maxOf(reviewsCount, items.size),
            reviews = items,
            photos = allPhotos.values.take(18),
            nextLink = nextLink,
            fromOfflineCache = false,
        )
    }

    private fun extractReviewPhotos(reviewObj: JSONObject): List<DgisPhoto> {
        val result = ArrayList<DgisPhoto>()
        fun addFromPhotoNode(photoObj: JSONObject?) {
            if (photoObj == null) return
            val status = photoObj.optString("visibility_status")
            if (status.isNotEmpty() && !status.equals("visible", ignoreCase = true)) return
            val previews = photoObj.optJSONObject("preview_urls") ?: return
            val preview = previews.optString("640x").ifBlank {
                previews.optString("320x").ifBlank { previews.optString("url") }
            }
            val full = previews.optString("1920x").ifBlank {
                previews.optString("url").ifBlank { preview }
            }
            if (preview.startsWith("https://")) {
                result.add(DgisPhoto(previewUrl = preview, fullUrl = full.ifBlank { preview }))
            }
        }

        val mediaArray = reviewObj.optJSONArray("media")
        if (mediaArray != null) {
            for (i in 0 until mediaArray.length()) {
                val entry = mediaArray.optJSONObject(i) ?: continue
                addFromPhotoNode(entry.optJSONObject("photo"))
            }
        }
        if (result.isEmpty()) {
            val photosArray = reviewObj.optJSONArray("photos")
            if (photosArray != null) {
                for (i in 0 until photosArray.length()) {
                    addFromPhotoNode(photosArray.optJSONObject(i))
                }
            }
        }
        return result.distinctBy(DgisPhoto::previewUrl).take(6)
    }

    private fun formatIsoDate(iso: String): String {
        if (iso.length < 10) return ""
        val datePart = iso.substring(0, 10)
        val parts = datePart.split('-')
        return if (parts.size == 3) "${parts[2]}.${parts[1]}.${parts[0]}" else datePart
    }
}
