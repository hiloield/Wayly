package kz.uralsk.citymap

import android.content.Context
import androidx.annotation.StringRes
import kz.uralsk.citymap.data.Place
import kz.uralsk.citymap.data.PlaceCategory
import kz.uralsk.citymap.data.PriceLevel
import kz.uralsk.citymap.data.withInferredPrice
import org.json.JSONArray
import org.json.JSONObject

internal enum class GuideTheme(@StringRes val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
}

internal enum class GuideLanguage(val tag: String, @StringRes val label: Int) {
    RUSSIAN("ru", R.string.language_russian),
    KAZAKH("kk", R.string.language_kazakh),
}

internal enum class GuideNotice(@StringRes val message: Int) {
    FAVORITE_ADDED(R.string.favorite_saved),
    ROUTE_OPENED(R.string.route_opened),
    REVIEW_ADDED(R.string.review_saved),
    ACCOUNT_CREATED(R.string.auth_success_register),
}

internal data class UserReview(
    val id: String,
    val placeId: String,
    val placeName: String,
    val userId: String = "",
    val authorName: String = "",
    val rating: Int,
    val text: String,
    val createdAt: Long,
)

internal class GuidePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("city_guide", Context.MODE_PRIVATE)

    var theme: GuideTheme
        get() = GuideTheme.entries.firstOrNull { it.name == preferences.getString("theme", null) }
            ?: GuideTheme.SYSTEM
        set(value) {
            preferences.edit().putString("theme", value.name).apply()
        }

    var language: GuideLanguage
        get() = GuideLanguage.entries.firstOrNull { it.tag == preferences.getString("language", null) }
            ?: GuideLanguage.RUSSIAN
        set(value) {
            preferences.edit().putString("language", value.tag).apply()
        }

    var profileName: String
        get() = preferences.getString("profile_name", "").orEmpty()
        set(value) {
            preferences.edit().putString("profile_name", value.trim()).apply()
        }

    var offlinePreferred: Boolean
        get() = preferences.getBoolean("offline_preferred", false)
        set(value) {
            preferences.edit().putBoolean("offline_preferred", value).apply()
        }

    var favorites: Set<String>
        get() = preferences.getStringSet("favorites", emptySet()).orEmpty().toSet()
        set(value) {
            preferences.edit().putStringSet("favorites", value).apply()
        }

    var favoritePlaces: List<Place>
        get() = decodePlaces(preferences.getString("favorite_places_json", null))
        set(value) {
            preferences.edit()
                .putString("favorite_places_json", encodePlaces(value))
                .putStringSet("favorites", value.map(Place::id).toSet())
                .apply()
        }

    var reviews: List<UserReview>
        get() = decodeReviews(preferences.getString("user_reviews_json", null))
        set(value) {
            preferences.edit().putString("user_reviews_json", encodeReviews(value)).apply()
        }

    fun clearLegacyReviews() {
        preferences.edit().remove("user_reviews_json").apply()
    }

    var notices: List<GuideNotice>
        get() = preferences.getString("notices", "").orEmpty().split(',')
            .mapNotNull { value -> GuideNotice.entries.firstOrNull { it.name == value } }
        set(value) {
            preferences.edit().putString("notices", value.joinToString(",") { it.name }).apply()
        }

    private fun encodePlaces(places: List<Place>): String {
        val array = JSONArray()
        for (place in places) {
            array.put(
                JSONObject().apply {
                    put("id", place.id)
                    put("name", place.name)
                    put("category", place.category.name)
                    put("lat", place.latitude)
                    put("lon", place.longitude)
                    put("address", place.address)
                    put("description", place.description)
                    if (place.rating != null) put("rating", place.rating.toDouble())
                    put("reviewCount", place.reviewCount)
                    put("totalReviews", place.totalReviews)
                    if (place.reviewsUrl != null) put("reviewsUrl", place.reviewsUrl)
                    put("workHours", place.workHours)
                    put("phone", place.phone)
                    if (place.isOpenNow != null) put("isOpenNow", place.isOpenNow)
                    put("priceLevel", place.priceLevel.name)
                    put("estimatedCost", place.estimatedCost)
                },
            )
        }
        return array.toString()
    }

    private fun decodePlaces(raw: String?): List<Place> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { continue }
                    val name = obj.optString("name").ifBlank { continue }
                    val category = PlaceCategory.entries.firstOrNull {
                        it.name == obj.optString("category")
                    } ?: PlaceCategory.OTHER
                    val lat = obj.optDouble("lat", Double.NaN)
                    val lon = obj.optDouble("lon", Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    val priceLevel = PriceLevel.entries.firstOrNull {
                        it.name == obj.optString("priceLevel")
                    } ?: PriceLevel.MEDIUM
                    add(
                        Place(
                            id = id,
                            name = name,
                            category = category,
                            latitude = lat,
                            longitude = lon,
                            address = obj.optString("address"),
                            description = obj.optString("description"),
                            rating = if (obj.has("rating")) obj.optDouble("rating").toFloat() else null,
                            reviewCount = obj.optInt("reviewCount", 0),
                            totalReviews = obj.optInt("totalReviews", 0),
                            reviewsUrl = obj.optString("reviewsUrl").ifBlank { null },
                            workHours = obj.optString("workHours"),
                            phone = obj.optString("phone"),
                            isOpenNow = if (obj.has("isOpenNow")) obj.optBoolean("isOpenNow") else null,
                            priceLevel = priceLevel,
                            estimatedCost = obj.optString("estimatedCost"),
                        ).withInferredPrice(),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeReviews(items: List<UserReview>): String {
        val array = JSONArray()
        for (item in items) {
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("placeId", item.placeId)
                    put("placeName", item.placeName)
                    put("userId", item.userId)
                    put("authorName", item.authorName)
                    put("rating", item.rating)
                    put("text", item.text)
                    put("createdAt", item.createdAt)
                },
            )
        }
        return array.toString()
    }

    private fun decodeReviews(raw: String?): List<UserReview> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { continue }
                    val placeName = obj.optString("placeName").ifBlank { continue }
                    add(
                        UserReview(
                            id = id,
                            placeId = obj.optString("placeId"),
                            placeName = placeName,
                            userId = obj.optString("userId"),
                            authorName = obj.optString("authorName"),
                            rating = obj.optInt("rating", 5).coerceIn(1, 5),
                            text = obj.optString("text"),
                            createdAt = obj.optLong("createdAt", 0L),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
