package kz.uralsk.citymap.data

enum class PlaceCategory {
    FOOD,
    LEISURE,
    ATTRACTION,
    PHARMACY,
    STOP,
    OTHER
}

enum class PriceLevel {
    FREE,
    BUDGET,
    MEDIUM,
    HIGH,
}

enum class DistanceFilter(val maxMeters: Int?) {
    ANY(null),
    NEAREST(null),
    KM1(1000),
    KM2(2000),
}

data class Place(
    val id: String,
    val name: String,
    val category: PlaceCategory,
    val latitude: Double,
    val longitude: Double,
    val address: String = "",
    val description: String = "",
    val rating: Float? = null,
    val reviewCount: Int = 0,
    val totalReviews: Int = 0,
    val reviewsUrl: String? = null,
    val workHours: String = "",
    val phone: String = "",
    val isOpenNow: Boolean? = null,
    val priceLevel: PriceLevel = PriceLevel.MEDIUM,
    val estimatedCost: String = "",
    val matchedReviewSnippet: String? = null,
)

internal fun inferPriceInfo(
    name: String,
    category: PlaceCategory,
    description: String = "",
): Pair<PriceLevel, String> {
    val text = "$name $description".lowercase()
    return when (category) {
        PlaceCategory.STOP -> PriceLevel.FREE to "Проезд 100 ₸"
        PlaceCategory.PHARMACY -> PriceLevel.BUDGET to "от 500 ₸"
        PlaceCategory.ATTRACTION -> when {
            listOf("музей", "театр", "галере", "выставк", "филармон").any(text::contains) ->
                PriceLevel.BUDGET to "Билет 500–2 000 ₸"
            else -> PriceLevel.FREE to "Вход бесплатный"
        }
        PlaceCategory.LEISURE -> when {
            listOf("парк", "сквер", "набереж", "аллея", "площад", "пляж").any(text::contains) ->
                PriceLevel.FREE to "Вход бесплатный"
            listOf("кино", "боулинг", "аквапарк", "квест", "фитнес", "бассейн").any(text::contains) ->
                PriceLevel.MEDIUM to "Билет 2 000–5 000 ₸"
            listOf("спа", "отель", "гостиниц", "лаунж").any(text::contains) ->
                PriceLevel.HIGH to "от 6 000 ₸"
            else -> PriceLevel.FREE to "Бесплатно / до 1 500 ₸"
        }
        PlaceCategory.FOOD -> when {
            listOf("ресторан", "стейк", "лаунж", "банкет", "бар ", "караоке", "гриль", "паб").any(text::contains) ->
                PriceLevel.HIGH to "Средний чек ~5 000–12 000 ₸"
            listOf("столов", "донер", "шаурм", "самс", "пекар", "блин", "пирож", "буфет", "фастфуд", "бургер", "кофе").any(text::contains) ->
                PriceLevel.BUDGET to "Средний чек ~1 000–2 500 ₸"
            else -> PriceLevel.MEDIUM to "Средний чек ~2 500–5 000 ₸"
        }
        PlaceCategory.OTHER -> when {
            listOf("парк", "сквер", "памятник", "улица", "площадь").any(text::contains) ->
                PriceLevel.FREE to "Вход бесплатный"
            listOf("магазин", "супермаркет", "маркет", "рынок", "аптек").any(text::contains) ->
                PriceLevel.BUDGET to "от 500 ₸"
            listOf("ресторан", "отель", "гостиниц").any(text::contains) ->
                PriceLevel.HIGH to "от 6 000 ₸"
            else -> PriceLevel.MEDIUM to "1 500–4 000 ₸"
        }
    }
}

internal fun Place.withInferredPrice(): Place {
    if (estimatedCost.isNotBlank()) return this
    val (level, cost) = inferPriceInfo(name, category, description)
    return copy(priceLevel = level, estimatedCost = cost)
}
