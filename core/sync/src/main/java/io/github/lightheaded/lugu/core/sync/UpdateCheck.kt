package io.github.lightheaded.lugu.core.sync

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** The rules of the version check, with no Android and no network in them. */
object UpdateDecision {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val RETRY_MS = 60L * 60 * 1000

    /** `0.2.0-alpha01.198`: a tag goes into an address, so nothing else is accepted. */
    private val VERSION = Regex("""\d+\.\d+\.\d+(-[0-9A-Za-z]+)?\.(\d{1,9})""")

    /**
     * True if a request may go out. [enabled] is first, because the promise is that lugu asks
     * GitHub nothing unless somebody turned this on.
     */
    fun shouldAsk(enabled: Boolean, nowMs: Long, lastAttemptMs: Long, lastSuccessMs: Long): Boolean {
        if (!enabled) return false
        // A clock that was set back must not stop the check until the old date comes again.
        fun passed(sinceMs: Long, waitMs: Long) = nowMs < sinceMs || nowMs - sinceMs >= waitMs
        return passed(lastSuccessMs, DAY_MS) && passed(lastAttemptMs, RETRY_MS)
    }

    /**
     * The version in [tag] if it is newer than [installed], or null.
     *
     * The last number is the number of the CI run, which only goes up, so it alone decides.
     * A build from a developer's machine has no such number, and then there is no answer.
     */
    fun newerThan(installed: String, tag: String?): String? {
        val offered = tag?.removePrefix("v") ?: return null
        val theirs = buildNumber(offered) ?: return null
        val ours = buildNumber(installed.removeSuffix("-debug").removeSuffix("-minified")) ?: return null
        return offered.takeIf { theirs > ours }
    }

    private fun buildNumber(version: String): Long? =
        VERSION.matchEntire(version)?.groupValues?.get(2)?.toLongOrNull()
}

/** @param newVersion a released version that is newer than the installed one, or null. */
data class UpdateState(val enabled: Boolean = false, val newVersion: String? = null) {
    /** The page with the APK and the notes. Built here, and never taken from the answer. */
    val releaseUrl: String? get() = newVersion?.let { "https://github.com/$UPDATE_REPOSITORY/releases/tag/v$it" }
}

internal const val UPDATE_REPOSITORY = "lightheaded/lugu"

/**
 * Asks GitHub for lugu's latest release, once a day while the app is used, and only if
 * somebody turned it on.
 *
 * This is one of two hosts besides the listener's own server that lugu can contact, and both
 * are off by default. The README and `SECURITY.md` say so: change them with this class.
 */
@Singleton
class UpdateCheck @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock,
) {
    private val prefs = context.getSharedPreferences("lugu_update_check", Context.MODE_PRIVATE)
    private val asking = Mutex()

    private val installed: String by lazy {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    /**
     * A client of its own. The app's shared one belongs to the listener's server: it adds the
     * sign-in to requests, and nothing of that may come near another host.
     */
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Off unless someone has said otherwise. Never change this default. */
    fun setEnabled(value: Boolean) {
        // Off forgets the answer too, so nothing is left on the screen that nobody asked for.
        if (value) prefs.edit().putBoolean(KEY_ENABLED, true).apply() else prefs.edit().clear().apply()
        _state.value = read()
    }

    /** Safe to call each time the app comes on the screen: it decides whether to ask. */
    suspend fun checkIfDue() = asking.withLock {
        val now = clock.nowMs()
        val due = UpdateDecision.shouldAsk(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            nowMs = now,
            lastAttemptMs = prefs.getLong(KEY_ATTEMPT, 0),
            lastSuccessMs = prefs.getLong(KEY_SUCCESS, 0),
        )
        if (!due) return@withLock
        prefs.edit().putLong(KEY_ATTEMPT, now).apply()
        // A failure is silent: the listener did nothing, and the next visit tries again.
        val tag = runCatching { withContext(Dispatchers.IO) { latestTag() } }.getOrNull() ?: return@withLock
        // The switch can go off while GitHub answers.
        if (!prefs.getBoolean(KEY_ENABLED, false)) return@withLock
        prefs.edit().putLong(KEY_SUCCESS, now).putString(KEY_TAG, tag).apply()
        _state.value = read()
    }

    /** "Latest" is the newest promoted release. A prerelease is never the answer. */
    private fun latestTag(): String? {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$UPDATE_REPOSITORY/releases/latest")
            .header("Accept", "application/vnd.github+json")
            // GitHub wants a name here. It gets no version and no phone model.
            .header("User-Agent", "lugu")
            .build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            Json.parseToJsonElement(response.body.string()).jsonObject["tag_name"]?.jsonPrimitive?.contentOrNull
        }
    }

    // The tag is stored and compared at each read, so the notice goes away after the update.
    private fun read() = UpdateState(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        newVersion = UpdateDecision.newerThan(installed, prefs.getString(KEY_TAG, null)),
    )

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_ATTEMPT = "last_attempt_ms"
        const val KEY_SUCCESS = "last_success_ms"
        const val KEY_TAG = "latest_tag"
    }
}
