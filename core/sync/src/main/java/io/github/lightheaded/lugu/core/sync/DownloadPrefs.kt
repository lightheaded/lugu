package io.github.lightheaded.lugu.core.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.model.StorageCapText
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex

private val Context.downloadPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "lugu_downloads")

/**
 * How aggressively lugu is allowed to use someone's phone.
 *
 * Every default here is the cautious one. A 40-hour audiobook is a gigabyte or two, and
 * an app that helps itself to a metered connection or fills the last of the storage is
 * an app that gets uninstalled — so unmetered-only is on by default and there is always
 * a cap.
 */
data class DownloadSettings(
    val wifiOnly: Boolean = true,
    val requiresCharging: Boolean = false,
    val storageCapBytes: Long = DEFAULT_CAP_BYTES,
    /** Days after finishing a book before its download is reclaimed; 0 means never. */
    val autoDeleteFinishedAfterDays: Int = 0,
    /** Download whatever is in the queue, so what plays next is already on the phone. */
    val autoDownloadQueue: Boolean = false,
    /** How many unstarted volumes of an in-progress series to keep ready; 0 means none. */
    val autoDownloadNextInSeries: Int = 0,
    /** How many recent episodes of a podcast being listened to to keep ready; 0 means none. */
    val autoDownloadLatestEpisodes: Int = 0,
    /** Say when a podcast being listened to has published something. */
    val notifyNewEpisodes: Boolean = false,
    /** Say when a book arrives in a library that has been opened on this phone. */
    val notifyNewBooks: Boolean = false,
    /** True if a podcast has its own "download new episodes" switch on. See [NewEpisodeRule]. */
    val hasNewEpisodeRule: Boolean = false,
) {
    val hasAutoDownloadRule: Boolean
        get() = autoDownloadQueue || autoDownloadNextInSeries > 0 || autoDownloadLatestEpisodes > 0 ||
            hasNewEpisodeRule

    /**
     * What the queue switch says under its title, on Up next and in Settings.
     *
     * The job that asks for these downloads waits for Wi-Fi. The files follow [wifiOnly], as
     * every download does, so with that setting off the words must not promise Wi-Fi.
     */
    val autoDownloadQueueNote: String
        get() = if (wifiOnly) {
            "New entries in Up next download by themselves, so they are ready to play"
        } else {
            "Downloads start on Wi-Fi, but can continue on mobile data because “Wi-Fi only” " +
                "is off in Settings"
        }

    companion object {
        /** The title of the queue switch, the same on both screens that show it. */
        const val AUTO_DOWNLOAD_QUEUE_TITLE = "Download queued items on Wi-Fi"

        const val DEFAULT_CAP_BYTES = 8L * 1024 * 1024 * 1024

        /** The ready choices in Settings and on the Downloads page. Both also take any other number. */
        val CAP_CHOICES_BYTES = listOf(
            2L * 1024 * 1024 * 1024,
            4L * 1024 * 1024 * 1024,
            8L * 1024 * 1024 * 1024,
            16L * 1024 * 1024 * 1024,
            32L * 1024 * 1024 * 1024,
        )

        val AUTO_DELETE_CHOICES_DAYS = listOf(0, 1, 7, 30)

        /** Small numbers on purpose: a rule that fills the cap is a rule that stops working. */
        val AUTO_DOWNLOAD_COUNT_CHOICES = listOf(0, 1, 2, 3, 5)
    }
}

/** How the memory of the queue rule names an entry. The rule is `QueueDownloadRule`. */
object SettledQueueKey {
    fun prefix(serverId: String, userId: String): String = "$serverId/$userId/"

    fun of(serverId: String, userId: String, itemId: String, episodeKey: String): String =
        "${prefix(serverId, userId)}$itemId#$episodeKey"
}

/**
 * One podcast's "download new episodes" switch, while it is on.
 *
 * An episode is new if it was published after [sinceMs], the newest one the phone knew when
 * the switch went on. So the switch never fetches the back catalogue.
 *
 * [settledIds] are the later episodes that the rule has done its work for, or that were
 * there when the switch went on. A download that the listener removes thus stays away. It is
 * a set and not a date that moves on, because the server can finish a newer episode before
 * an older one, and a date would then pass over the older one.
 */
data class NewEpisodeRule(val sinceMs: Long, val settledIds: Set<String> = emptySet())

@Singleton
class DownloadPrefs @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store = context.downloadPrefsStore

    val settings: Flow<DownloadSettings> = store.data.map { it.toSettings() }
        // The store also holds the settled queue entries, which are not a setting.
        .distinctUntilChanged()

    suspend fun current(): DownloadSettings = settings.first()

    suspend fun setWifiOnly(enabled: Boolean) {
        store.edit { it[WIFI_ONLY] = enabled }
    }

    suspend fun setRequiresCharging(enabled: Boolean) {
        store.edit { it[REQUIRES_CHARGING] = enabled }
    }

    suspend fun setStorageCapBytes(bytes: Long) {
        store.edit { it[STORAGE_CAP] = bytes.coerceAtLeast(StorageCapText.MIN_BYTES) }
    }

    suspend fun setAutoDeleteFinishedAfterDays(days: Int) {
        store.edit { it[AUTO_DELETE_DAYS] = days.coerceIn(0, 365) }
    }

    suspend fun setAutoDownloadQueue(enabled: Boolean) {
        store.edit { it[AUTO_DOWNLOAD_QUEUE] = enabled }
    }

    /** The queue entries that the queue rule has done its work for. See `QueueDownloadRule`. */
    suspend fun settledQueueKeys(): Set<String> = store.data.first()[SETTLED_QUEUE_KEYS].orEmpty()

    /**
     * Held by whoever changes the queue and the settled entries together, and by the watch
     * that forgets the entries that left the queue. Without it, the watch can forget an
     * entry in the moment before an Undo puts that entry back.
     */
    val settledQueueLock = Mutex()

    suspend fun updateSettledQueueKeys(change: (Set<String>) -> Set<String>) {
        store.edit { it[SETTLED_QUEUE_KEYS] = change(it[SETTLED_QUEUE_KEYS].orEmpty()) }
    }

    /**
     * The queued downloads that may pass the Wi-Fi and the charging rule one time, as
     * [SettledQueueKey] names them. Not a part of [DownloadSettings], because it is about
     * these items and not about the app. The rule is `DownloadOnce` in `:core:download`.
     */
    val onceKeys: Flow<Set<String>> = store.data.map { it[ONCE_KEYS].orEmpty() }.distinctUntilChanged()

    suspend fun updateOnceKeys(change: (Set<String>) -> Set<String>) {
        store.edit { it[ONCE_KEYS] = change(it[ONCE_KEYS].orEmpty()) }
    }

    /** The podcasts of one account that download their new episodes, by item id. */
    fun observeNewEpisodeRules(serverId: String, userId: String): Flow<Map<String, NewEpisodeRule>> =
        store.data.map { prefs ->
            val prefix = NEW_EPISODES_SINCE + SettledQueueKey.prefix(serverId, userId)
            prefs.asMap().keys.filter { it.name.startsWith(prefix) }.associate { key ->
                val itemId = key.name.removePrefix(prefix)
                itemId to NewEpisodeRule(
                    sinceMs = prefs[newEpisodesSinceKey(serverId, userId, itemId)] ?: 0L,
                    settledIds = prefs[newEpisodesSettledKey(serverId, userId, itemId)].orEmpty(),
                )
            }
        }.distinctUntilChanged()

    /** Switches one podcast's rule on with [rule], or off with null. On twice keeps the first. */
    suspend fun setNewEpisodeRule(serverId: String, userId: String, itemId: String, rule: NewEpisodeRule?) {
        val since = newEpisodesSinceKey(serverId, userId, itemId)
        val settled = newEpisodesSettledKey(serverId, userId, itemId)
        store.edit { prefs ->
            if (rule == null) {
                prefs.remove(since)
                prefs.remove(settled)
            } else if (prefs[since] == null) {
                prefs[since] = rule.sinceMs
                prefs[settled] = rule.settledIds
            }
        }
    }

    /** Marks episodes that the rule of one podcast must not fetch again. Nothing if it is off. */
    suspend fun settleNewEpisodes(serverId: String, userId: String, itemId: String, episodeIds: Collection<String>) {
        if (episodeIds.isEmpty()) return
        val settled = newEpisodesSettledKey(serverId, userId, itemId)
        store.edit { prefs ->
            if (prefs[newEpisodesSinceKey(serverId, userId, itemId)] != null) {
                prefs[settled] = prefs[settled].orEmpty() + episodeIds
            }
        }
    }

    /** Forgets the rules of an account that leaves the device. */
    suspend fun clearNewEpisodeRules(serverId: String, userId: String) {
        val account = SettledQueueKey.prefix(serverId, userId)
        store.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith(NEW_EPISODES_SINCE + account) || it.name.startsWith(NEW_EPISODES_SETTLED + account) }
                .forEach { prefs.remove(it) }
        }
    }

    private fun newEpisodesSinceKey(serverId: String, userId: String, itemId: String) =
        longPreferencesKey(NEW_EPISODES_SINCE + SettledQueueKey.prefix(serverId, userId) + itemId)

    private fun newEpisodesSettledKey(serverId: String, userId: String, itemId: String) =
        stringSetPreferencesKey(NEW_EPISODES_SETTLED + SettledQueueKey.prefix(serverId, userId) + itemId)

    suspend fun setAutoDownloadNextInSeries(count: Int) {
        store.edit { it[AUTO_DOWNLOAD_SERIES] = count.coerceIn(0, MAX_AUTO_DOWNLOAD) }
    }

    suspend fun setAutoDownloadLatestEpisodes(count: Int) {
        store.edit { it[AUTO_DOWNLOAD_EPISODES] = count.coerceIn(0, MAX_AUTO_DOWNLOAD) }
    }

    suspend fun setNotifyNewEpisodes(enabled: Boolean) {
        store.edit { it[NOTIFY_NEW_EPISODES] = enabled }
    }

    suspend fun setNotifyNewBooks(enabled: Boolean) {
        store.edit { it[NOTIFY_NEW_BOOKS] = enabled }
    }

    private fun Preferences.toSettings() = DownloadSettings(
        wifiOnly = this[WIFI_ONLY] ?: DEFAULTS.wifiOnly,
        requiresCharging = this[REQUIRES_CHARGING] ?: DEFAULTS.requiresCharging,
        storageCapBytes = this[STORAGE_CAP] ?: DEFAULTS.storageCapBytes,
        autoDeleteFinishedAfterDays = this[AUTO_DELETE_DAYS] ?: DEFAULTS.autoDeleteFinishedAfterDays,
        autoDownloadQueue = this[AUTO_DOWNLOAD_QUEUE] ?: DEFAULTS.autoDownloadQueue,
        autoDownloadNextInSeries = this[AUTO_DOWNLOAD_SERIES] ?: DEFAULTS.autoDownloadNextInSeries,
        autoDownloadLatestEpisodes = this[AUTO_DOWNLOAD_EPISODES] ?: DEFAULTS.autoDownloadLatestEpisodes,
        notifyNewEpisodes = this[NOTIFY_NEW_EPISODES] ?: DEFAULTS.notifyNewEpisodes,
        notifyNewBooks = this[NOTIFY_NEW_BOOKS] ?: DEFAULTS.notifyNewBooks,
        hasNewEpisodeRule = asMap().keys.any { it.name.startsWith(NEW_EPISODES_SINCE) },
    )

    private companion object {
        val DEFAULTS = DownloadSettings()
        const val MAX_AUTO_DOWNLOAD = 10

        /** Each is the start of a key, and the account and the podcast's item id follow. */
        const val NEW_EPISODES_SINCE = "new_episodes_since:"
        const val NEW_EPISODES_SETTLED = "new_episodes_settled:"

        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val REQUIRES_CHARGING = booleanPreferencesKey("requires_charging")
        val STORAGE_CAP = longPreferencesKey("storage_cap_bytes")
        val AUTO_DELETE_DAYS = intPreferencesKey("auto_delete_finished_days")
        val AUTO_DOWNLOAD_QUEUE = booleanPreferencesKey("auto_download_queue")
        val SETTLED_QUEUE_KEYS = stringSetPreferencesKey("settled_queue_keys")
        val ONCE_KEYS = stringSetPreferencesKey("download_once_keys")
        val AUTO_DOWNLOAD_SERIES = intPreferencesKey("auto_download_next_in_series")
        val AUTO_DOWNLOAD_EPISODES = intPreferencesKey("auto_download_latest_episodes")
        val NOTIFY_NEW_EPISODES = booleanPreferencesKey("notify_new_episodes")
        val NOTIFY_NEW_BOOKS = booleanPreferencesKey("notify_new_books")
    }
}
