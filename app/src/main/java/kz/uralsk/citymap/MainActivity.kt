package kz.uralsk.citymap

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Configuration.UI_MODE_NIGHT_MASK
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kz.uralsk.citymap.data.DgisCatalog
import ru.dgis.sdk.DGis
import ru.dgis.sdk.PersonalDataCollectionConsent
import ru.dgis.sdk.map.GlobalMapOptions
import ru.dgis.sdk.map.GraphicsApi
import ru.dgis.sdk.platform.HttpOptions

class UralskApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DijkstraRouter.init(this)
    }

    internal val database by lazy {
        kz.uralsk.citymap.data.CityGuideDatabase(this)
    }
    internal val sdkContext by lazy {
        val mapCacheDir = File(filesDir, "dgis_map_cache").apply { mkdirs() }
        DGis.initialize(
            this,
            httpOptions = HttpOptions(
                useCache = true,
                cacheStoragePath = mapCacheDir.absolutePath,
                cacheMaxSize = 350L * 1024L * 1024L,
            ),
            dataCollectConsent = PersonalDataCollectionConsent.DENIED,
            mapOptions = GlobalMapOptions(graphicsApi = GraphicsApi.OPEN_GL),
        )
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var cityMap: UralskMap

    override fun attachBaseContext(newBase: Context) {
        val language = GuidePreferences(newBase).language
        val configuration = Configuration(newBase.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language.tag))
        }
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = GuidePreferences(this)
        val dark = when (preferences.theme) {
            GuideTheme.LIGHT -> false
            GuideTheme.DARK -> true
            GuideTheme.SYSTEM -> resources.configuration.uiMode and UI_MODE_NIGHT_MASK == UI_MODE_NIGHT_YES
        }
        applySystemBars(dark)
        val app = application as UralskApplication
        val sdkContext = try {
            app.sdkContext
        } catch (error: Exception) {
            Log.e("UralskCityMap", "2GIS initialization failed (${error.javaClass.simpleName})")
            setContent {
                UralskTheme(dark) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.sdk_failed))
                        }
                    }
                }
            }
            return
        }
        cityMap = UralskMap(this, sdkContext, savedInstanceState, dark)
        val database = app.database
        val catalog = DgisCatalog(applicationContext, sdkContext, database)
        setContent {
            CityScreen(
                cityMap = cityMap,
                catalog = catalog,
                database = database,
                preferences = preferences,
                onDarkChanged = ::applySystemBars,
                onLanguageChanged = { language ->
                    if (language != preferences.language) {
                        preferences.language = language
                        recreate()
                    }
                },
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::cityMap.isInitialized) cityMap.saveState(outState)
    }

    private fun applySystemBars(dark: Boolean) {
        val style = if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }
}
