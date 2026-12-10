package io.healthassistant.android.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One delivery of a deep-link route. [token] is monotonically increasing so a
 *  repeated tap on the same notification is a new request, not a duplicate. */
data class OpenRouteRequest(
    val route: String,
    val token: Long,
)

/** Turns launch intents into navigation requests for [io.healthassistant.android.ui.AppRoot]. */
class OpenRouteSignal {
    var request: OpenRouteRequest? by mutableStateOf(null)
        private set

    private var nextToken = 0L

    fun offer(route: String?) {
        route?.takeIf { it.isNotBlank() }?.let { request = OpenRouteRequest(it, ++nextToken) }
    }
}
