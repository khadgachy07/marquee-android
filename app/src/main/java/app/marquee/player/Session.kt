package app.marquee.player

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.marquee.player.core.JellyfinClient
import app.marquee.player.core.JellyfinException
import app.marquee.player.core.UserDto
import app.marquee.player.downloads.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Signed-in state: the Jellyfin client and user, kept in app-private preferences
 * (excluded from backups, see the manifest).
 */
object Session {
    /** Work that must finish even when the screen that started it is gone (stop reports, sign-out). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private const val UNSET_SERVER = "http://localhost:8096"
    private lateinit var appContext: Context
    private val prefs get() = appContext.getSharedPreferences("marquee", Context.MODE_PRIVATE)

    var client by mutableStateOf(JellyfinClient(UNSET_SERVER, "", ""))
        private set
    var user by mutableStateOf<UserDto?>(null)
        private set

    /** Bumped when watch state may have changed (player closed, app reopened), so screens reload. */
    var libraryVersion by mutableIntStateOf(0)
        private set

    val isSignedIn get() = user != null && client.token != null
    val savedServer: String? get() = prefs.getString("server", null)?.let(JellyfinClient::serverUrl)

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        val deviceId = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("deviceId", it).apply()
        }
        val deviceName = Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
        var c = JellyfinClient(savedServer ?: UNSET_SERVER, deviceId, deviceName)
        val token = prefs.getString("token", null)
        val savedUser = prefs.getString("user", null)?.let {
            runCatching { JellyfinClient.json.decodeFromString<UserDto>(it) }.getOrNull()
        }
        if (token != null && savedUser != null) {
            c = c.copy(token = token, userId = savedUser.id)
            user = savedUser
        }
        client = c
        Downloads.init(appContext)
    }

    fun setServer(url: String) {
        client = client.copy(server = url)
        prefs.edit().putString("server", url).apply()
    }

    suspend fun signIn(username: String, password: String) {
        val result = client.authenticate(username, password)
        client = client.copy(token = result.accessToken, userId = result.user.id)
        user = result.user
        prefs.edit()
            .putString("token", result.accessToken)
            .putString("user", JellyfinClient.json.encodeToString(UserDto.serializer(), result.user))
            .apply()
    }

    fun signOut() {
        val old = client
        appScope.launch { old.logout() }
        client = client.copy(token = null, userId = null)
        user = null
        prefs.edit().remove("token").remove("user").apply()
        Downloads.removeAll()
    }

    fun libraryChanged() { libraryVersion++ }

    /** A message for an error; signs out when the server says the sign-in expired. */
    fun message(error: Throwable): String {
        if (error is JellyfinException && error.status == 401 && isSignedIn) signOut()
        return when (error) {
            is JellyfinException -> error.message.orEmpty()
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                "Couldn’t reach your Jellyfin server. Check the address and that this phone can reach it."
            else -> error.message ?: "Something went wrong."
        }
    }

    // Subtitle choice, remembered by language so the next title starts the same way ("off" = none).
    var subtitleLanguage: String?
        get() = prefs.getString("subtitleLanguage", null)
        set(value) = prefs.edit().putString("subtitleLanguage", value).apply()
}
