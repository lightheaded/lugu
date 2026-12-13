package io.github.lightheaded.lugu.core.download

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.lightheaded.lugu.core.db.CoverStampRow
import io.github.lightheaded.lugu.core.db.LibraryItemDao
import io.github.lightheaded.lugu.core.sync.AuthRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Which picture an item's cover is, as a short string that changes when the picture does.
 *
 * The cover URL names the item and not the picture, so every cache on the way keyed it by
 * the item: the image loader's memory and disk caches, the car's cover cache and the stored
 * cover of a download. A cover that changed on the server never got past any of them. The
 * version goes into the URL as `ts`, as the server's own web client does with the item's
 * `updatedAt`, and next to each stored file, so a new picture is a new key everywhere.
 *
 * Made from three facts:
 * - `updatedAtMs`: the server moves it each time a cover is uploaded, changed or removed.
 *   An upload with the same file type keeps the same path, so the path alone misses it.
 * - `coverPath`, as a hash: an upload of another file type gives a new path. The path itself
 *   is a file path on the server, so it never goes into a URL or a log.
 * - the time of the last "Refresh cover" on this phone, if any: it changes the key when the
 *   server's facts did not change, which is the case a listener reaches for the action in.
 *
 * Nothing here changes on a sync that brings the same item again, so a sync costs no
 * downloads. Only digits, `a`–`f` and `-`, so it is safe in a URL and in a file name.
 */
object CoverVersion {

    fun of(coverPath: String?, updatedAtMs: Long, refreshedAtMs: Long?): String {
        val path = (coverPath.orEmpty().hashCode().toLong() and 0xffffffffL).toString(16)
        val base = "$updatedAtMs-$path"
        return if (refreshedAtMs == null) base else "$base-$refreshedAtMs"
    }

    /** Whether a string can be a version, for one that came from outside this process. */
    fun isValid(version: String): Boolean =
        version.length in 1..MAX_LENGTH && version.all { it in '0'..'9' || it in 'a'..'f' || it == '-' }

    /**
     * Whether a stored cover must be fetched again.
     *
     * A cover stored before versions existed has no stamp and is fetched once. With no known
     * version (an item of another account, or a mirror not read yet) the stored cover stands:
     * it is better than none, and nothing says it is old.
     */
    fun isStale(stored: String?, current: String?): Boolean = current != null && stored != current

    /** `?ts=<version>` on a cover URL, in place of any `ts` it already has. */
    fun withVersion(url: String, version: String): String {
        val query = url.substringAfter('?', missingDelimiterValue = "")
        val path = url.substringBefore('?')
        val kept = query.split('&').filter { it.isNotEmpty() && !it.startsWith("$PARAM=") }
        return "$path?" + (kept + "$PARAM=$version").joinToString("&")
    }

    private const val PARAM = "ts"
    private const val MAX_LENGTH = 64
}

/** The current [CoverVersion] of an item, where one is known. */
fun interface CoverVersionSource {
    suspend fun versionOf(itemId: String): String?

    companion object {
        /** Knows no versions: each stored cover stands as it is. */
        val NONE = CoverVersionSource { null }
    }
}

/**
 * The [CoverVersion] of every item of the active account, kept in memory.
 *
 * Image loading asks for one per cover on screen, and a query per cover would be a query per
 * row of a scrolling grid. So one narrow query is watched, and each answer is a map lookup.
 * The map follows every write to the mirror: a full sync, one item's detail, a socket event.
 */
@Singleton
class CoverVersions @Inject constructor(
    @param:ApplicationContext context: Context,
    private val authRepository: AuthRepository,
    private val itemDao: LibraryItemDao,
) : CoverVersionSource {

    /** The times of "Refresh cover", by item. Small, and read before the first cover. */
    private val refreshes = context.getSharedPreferences(REFRESH_PREFS, Context.MODE_PRIVATE)

    private val refreshedAt = MutableStateFlow(readRefreshes())

    private val stamps = MutableStateFlow<Map<String, CoverStampRow>?>(null)

    init {
        @OptIn(ExperimentalCoroutinesApi::class)
        authRepository.observeAccount()
            .map { it?.serverId to it?.userId }
            .distinctUntilChanged()
            .flatMapLatest { (serverId, userId) ->
                if (serverId == null || userId == null) {
                    flowOf(emptyList())
                } else {
                    itemDao.observeCoverStamps(serverId, userId)
                }
            }
            .onEach { rows -> stamps.value = rows.associateBy { it.id } }
            .launchIn(CoroutineScope(SupervisorJob() + Dispatchers.IO))
    }

    /** Every known version, each time one changes. Starts after the mirror first answers. */
    val versions: Flow<Map<String, String>> =
        combine(stamps.filterNotNull(), refreshedAt) { rows, refreshed ->
            rows.mapValues { (id, row) -> CoverVersion.of(row.coverPath, row.updatedAtMs, refreshed[id]) }
        }.distinctUntilChanged()

    /**
     * The item's version, or null if the mirror does not hold it.
     *
     * Waits a moment for the first answer from the mirror, because a cover asked for before
     * it would load under the old key and show the old picture. It never waits long: a cover
     * with no version still loads, as it did before versions existed.
     */
    override suspend fun versionOf(itemId: String): String? {
        val rows = stamps.value ?: withTimeoutOrNull(FIRST_ANSWER_WAIT_MS) { stamps.filterNotNull().first() }
        return rows?.get(itemId)?.let { versionOf(it) }
    }

    /** The same, with no wait: for a caller that cannot suspend, such as the car's cover URI. */
    fun currentVersionOf(itemId: String): String? = stamps.value?.get(itemId)?.let { versionOf(it) }

    /**
     * Changes the item's version, so that every cache misses the next time the cover is asked
     * for. For "Refresh cover": the server's facts may not have changed at all.
     */
    /**
     * The version the item will have after [markRefreshed] at [nowMs]. Read from the row
     * itself and not from the map, because "Refresh cover" has just written the row and the
     * map may not have seen it yet. The stored cover is fetched under this version first,
     * and only then is the version published: a screen that reloads must find the new file.
     */
    suspend fun versionAfterRefresh(itemId: String, nowMs: Long): String? {
        val account = authRepository.account() ?: return null
        val row = itemDao.byId(account.serverId, account.userId, itemId) ?: return null
        return CoverVersion.of(row.coverPath, row.updatedAtMs, nowMs)
    }

    fun markRefreshed(itemId: String, nowMs: Long = System.currentTimeMillis()) {
        refreshes.edit().putLong(itemId, nowMs).apply()
        refreshedAt.value = refreshedAt.value + (itemId to nowMs)
    }

    private fun versionOf(row: CoverStampRow): String =
        CoverVersion.of(row.coverPath, row.updatedAtMs, refreshedAt.value[row.id])

    private fun readRefreshes(): Map<String, Long> =
        refreshes.all.mapNotNull { (key, value) -> (value as? Long)?.let { key to it } }.toMap()

    private companion object {
        const val REFRESH_PREFS = "cover-refreshes"
        const val FIRST_ANSWER_WAIT_MS = 1_500L
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class CoverVersionsModule {
    @Binds
    abstract fun coverVersionSource(versions: CoverVersions): CoverVersionSource
}
