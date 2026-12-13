package kz.uralsk.citymap

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kz.uralsk.citymap.data.Place
import ru.dgis.sdk.coordinates.GeoPoint

internal data class TaxiEstimate(
    val priceTenge: Int,
    val rideMinutes: Int,
    val roadMeters: Int,
) {
    val formattedPrice: String
        get() = "~$priceTenge ₸"
}

/**
 * Расчёт ориентировочной стоимости и времени поездки на такси по тарифам Уральска
 * и запуск Яндекс Go с уже подставленными точками маршрута А → Б.
 */
internal object TaxiEstimator {
    private const val YANDEX_TRACKING_ID = "1178268795219780156"

    fun estimate(from: GeoPoint, to: Place): TaxiEstimate {
        val straightMeters = RouteEngine.distanceMeters(
            from.latitude.value,
            from.longitude.value,
            to.latitude,
            to.longitude,
        )
        return estimateByStraightMeters(straightMeters)
    }

    fun estimateByStraightMeters(straightMeters: Int): TaxiEstimate {
        // Коэффициент дорожной сети по Уральску (~1.25 к прямой)
        val roadMeters = max(400, (straightMeters * 1.25).roundToInt())
        val roadKm = roadMeters / 1000.0

        // Средняя скорость по городу ~27 км/ч + ~2 мин подачи
        val driveMinutes = max(2, (roadMeters / 450.0).roundToInt())
        val totalMinutes = driveMinutes + 2

        // Базовый тариф Эконом в Уральске: посадка 450 ₸ (вкл. 1.5 км), далее ~115 ₸/км + 18 ₸/мин
        val extraKm = max(0.0, roadKm - 1.5)
        val basePrice = 450.0 + extraKm * 115.0 + driveMinutes * 18.0

        // Небольшая надбавка в час пик и ночное время
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val surgeMultiplier = when (hour) {
            8, 9, 18, 19 -> 1.18
            23, 0, 1, 2, 3, 4, 5 -> 1.15
            else -> 1.0
        }

        val rawPrice = (basePrice * surgeMultiplier).roundToInt()
        // Красивое округление до 50 ₸, минимум 450 ₸
        val rounded = max(450, ((rawPrice + 25) / 50) * 50)
        return TaxiEstimate(
            priceTenge = rounded,
            rideMinutes = totalMinutes,
            roadMeters = roadMeters,
        )
    }

    /**
     * Открывает Яндекс Go с точками маршрута (от пользователя до выбранного места).
     * Сначала пробует нативный диплинк приложения Яндекс Go, при его отсутствии — веб-редирект.
     */
    fun openYandexGo(context: Context, from: GeoPoint, to: Place): Boolean {
        val startLat = String.format(Locale.US, "%.6f", from.latitude.value)
        val startLon = String.format(Locale.US, "%.6f", from.longitude.value)
        val endLat = String.format(Locale.US, "%.6f", to.latitude)
        val endLon = String.format(Locale.US, "%.6f", to.longitude)

        val appUri = Uri.parse(
            "yandextaxi://route?start-lat=$startLat&start-lon=$startLon" +
                "&end-lat=$endLat&end-lon=$endLon&level=econom",
        )
        val webUri = Uri.parse(
            "https://3.redirect.appmetrica.yandex.com/route" +
                "?start-lat=$startLat&start-lon=$startLon" +
                "&end-lat=$endLat&end-lon=$endLon" +
                "&tariffClass=econom&appmetrica_tracking_id=$YANDEX_TRACKING_ID",
        )

        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, appUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, webUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}
