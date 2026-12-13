package kz.uralsk.citymap

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

internal object NetworkMonitor {
    fun isCurrentlyOnline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    )
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
internal fun rememberIsOnline(): State<Boolean> {
    val context = LocalContext.current.applicationContext
    val onlineState = remember { mutableStateOf(NetworkMonitor.isCurrentlyOnline(context)) }

    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            return@DisposableEffect onDispose {}
        }
        val mainHandler = Handler(Looper.getMainLooper())
        var pendingOfflineRunnable: Runnable? = null

        fun setOnlineDebounced(isOnline: Boolean) {
            mainHandler.post {
                if (isOnline) {
                    pendingOfflineRunnable?.let(mainHandler::removeCallbacks)
                    pendingOfflineRunnable = null
                    onlineState.value = true
                } else if (onlineState.value && pendingOfflineRunnable == null) {
                    // Ждём 2.5 сек перед переходом в офлайн, чтобы кратковременное
                    // переключение Wi-Fi / 4G не сбрасывало живую карту 2GIS.
                    val check = Runnable {
                        pendingOfflineRunnable = null
                        if (!NetworkMonitor.isCurrentlyOnline(context)) {
                            onlineState.value = false
                        }
                    }
                    pendingOfflineRunnable = check
                    mainHandler.postDelayed(check, 2_500L)
                }
            }
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                setOnlineDebounced(true)
            }

            override fun onLost(network: Network) {
                setOnlineDebounced(NetworkMonitor.isCurrentlyOnline(context))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                setOnlineDebounced(hasInternet || NetworkMonitor.isCurrentlyOnline(context))
            }
        }
        val registered = try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            true
        } catch (_: Exception) {
            false
        }
        onlineState.value = NetworkMonitor.isCurrentlyOnline(context)
        onDispose {
            pendingOfflineRunnable?.let(mainHandler::removeCallbacks)
            pendingOfflineRunnable = null
            if (registered) {
                try {
                    cm.unregisterNetworkCallback(callback)
                } catch (_: Exception) {
                    // Already unregistered
                }
            }
        }
    }

    return onlineState
}
