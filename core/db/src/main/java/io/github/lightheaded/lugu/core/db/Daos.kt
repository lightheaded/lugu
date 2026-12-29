package io.github.lightheaded.lugu.core.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerDao {
    @Query("SELECT * FROM server WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<ServerEntity?>

    @Query("SELECT * FROM server WHERE isActive = 1 LIMIT 1")
    suspend fun active(): ServerEntity?

    @Upsert
    suspend fun upsert(server: ServerEntity)

    @Query("UPDATE server SET isActive = 0")
    suspend fun clearActive()

    @Transaction
    suspend fun setActive(server: ServerEntity) {
        clearActive()
        upsert(server.copy(isActive = true))
    }

    @Query("DELETE FROM server WHERE serverId = :serverId")
    suspend fun delete(serverId: String)

    /**
     * Every account this device has signed into, active one first.
     *
     * Ordered so the list does not reshuffle under a tap: the active account stays at the
     * top, and the rest keep one stable order rather than the order rows happen to be
     * stored in.
     */
    @Query("SELECT * FROM server ORDER BY isActive DESC, username, baseUrl")
    fun observeAll(): Flow<List<ServerEntity>>

    @Query("SELECT * FROM server ORDER BY isActive DESC, username, baseUrl")
    suspend fun all(): List<ServerEntity>

    @Query("SELECT * FROM server WHERE serverId = :serverId")
    suspend fun byId(serverId: String): ServerEntity?

    @Query("UPDATE server SET isActive = 1 WHERE serverId = :serverId")
    suspend fun markActive(serverId: String)

    /**
     * Makes one stored account the active one.
     *
     * Separate from [setActive] because that one takes a whole row and is what sign-in
     * uses. Switching must not carry a row from the caller: the stored row is the truth,
     * and a stale copy of it would undo whatever the connection screen last changed.
     */
    @Transaction
    suspend fun activate(serverId: String) {
        clearActive()
        markActive(serverId)
    }
}

/**
 * Deletes one account's mirror, and nothing else's.
 *
 * Every user-scoped table has carried `(serverId, userId)` since schema v1 so that
 * multi-server would be a UI change rather than a migration. This is the other half of
 * that promise: with two accounts on one device, signing out of one must leave the other
 * untouched, and it must not leave rows behind either. Orphan rows are invisible — every
 * query is keyed — and they come back as stale data the next time the same account signs
 * in, which reads as a sync fault.
 *
 * `library_item_fts` is listed explicitly. It is an `@Fts4` table with no `contentEntity`,
 * so nothing syncs it when `library_item` loses rows; the KDoc on `LibraryItemFtsEntity`
 * says it is written wherever items are written, and this is one of those places.
 *
 * `server` is not deleted here. Whether the account row itself goes depends on why this
 * was called — a sign-out removes it, a re-sync does not — so that stays with the caller.
 */
@Dao
interface AccountDataDao {
    @Query("DELETE FROM library WHERE serverId = :serverId")
    suspend fun deleteLibraries(serverId: String)

    @Query("DELETE FROM library_item WHERE serverId = :serverId")
    suspend fun deleteItems(serverId: String)

    @Query("DELETE FROM library_item_fts WHERE serverId = :serverId")
    suspend fun deleteSearchIndex(serverId: String)

    @Query("DELETE FROM item_series WHERE serverId = :serverId")
    suspend fun deleteSeries(serverId: String)

    @Query("DELETE FROM episode WHERE serverId = :serverId")
    suspend fun deleteEpisodes(serverId: String)

    @Query("DELETE FROM chapter WHERE serverId = :serverId")
    suspend fun deleteChapters(serverId: String)

    @Query("DELETE FROM progress WHERE serverId = :serverId")
    suspend fun deleteProgress(serverId: String)

    @Query("DELETE FROM position_history WHERE serverId = :serverId")
    suspend fun deletePositionHistory(serverId: String)

    @Query("DELETE FROM session_ledger WHERE serverId = :serverId")
    suspend fun deleteSessions(serverId: String)

    @Query("DELETE FROM outbox WHERE serverId = :serverId")
    suspend fun deleteOutbox(serverId: String)

    @Query("DELETE FROM queue WHERE serverId = :serverId")
    suspend fun deleteQueue(serverId: String)

    @Query("DELETE FROM download WHERE serverId = :serverId")
    suspend fun deleteDownloadRows(serverId: String)

    @Query("DELETE FROM bookmark WHERE serverId = :serverId")
    suspend fun deleteBookmarks(serverId: String)

    @Query("DELETE FROM collection WHERE serverId = :serverId")
    suspend fun deleteCollections(serverId: String)

    @Query("DELETE FROM collection_item WHERE serverId = :serverId")
    suspend fun deleteCollectionItems(serverId: String)

    /**
     * All of it, in one transaction.
     *
     * One transaction so a purge interrupted halfway cannot leave an account half deleted,
     * which is the state that reads as corruption rather than as a sign-out.
     *
     * **The downloaded bytes are not deleted here.** They belong to the download manager,
     * which owns the files and the storage cap. Deleting the rows and leaving the files
     * would make the bytes unreachable and uncountable, so the caller must clear the cache
     * for this account before it calls this.
     */
    @Transaction
    suspend fun purge(serverId: String) {
        deleteSearchIndex(serverId)
        deleteItems(serverId)
        deleteLibraries(serverId)
        deleteSeries(serverId)
        deleteEpisodes(serverId)
        deleteChapters(serverId)
        deleteProgress(serverId)
        deletePositionHistory(serverId)
        deleteSessions(serverId)
        deleteOutbox(serverId)
        deleteQueue(serverId)
        deleteDownloadRows(serverId)
        deleteBookmarks(serverId)
        deleteCollections(serverId)
        deleteCollectionItems(serverId)
    }
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library WHERE serverId = :serverId AND userId = :userId ORDER BY displayOrder, name")
    fun observeAll(serverId: String, userId: String): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM library WHERE serverId = :serverId AND userId = :userId ORDER BY displayOrder, name")
    suspend fun all(serverId: String, userId: String): List<LibraryEntity>

    @Upsert
    suspend fun upsertAll(libraries: List<LibraryEntity>)

    @Query("DELETE FROM library WHERE serverId = :serverId AND userId = :userId AND id NOT IN (:keepIds)")
    suspend fun deleteMissing(serverId: String, userId: String, keepIds: List<String>)
}

@Dao
interface LibraryItemDao {
    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
        ORDER BY title COLLATE NOCASE
        """,
    )
    fun observeByLibrary(serverId: String, userId: String, libraryId: String): Flow<List<LibraryItemEntity>>

    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          AND (title LIKE '%' || :query || '%'
               OR authorName LIKE '%' || :query || '%'
               OR seriesName LIKE '%' || :query || '%'
               OR narratorName LIKE '%' || :query || '%')
        ORDER BY title COLLATE NOCASE
        LIMIT 200
        """,
    )
    fun search(serverId: String, userId: String, libraryId: String, query: String): Flow<List<LibraryItemEntity>>

    @Query("SELECT * FROM library_item WHERE serverId = :serverId AND userId = :userId AND id = :id")
    fun observeById(serverId: String, userId: String, id: String): Flow<LibraryItemEntity?>

    @Query("SELECT * FROM library_item WHERE serverId = :serverId AND userId = :userId AND id = :id")
    suspend fun byId(serverId: String, userId: String, id: String): LibraryItemEntity?

    @Query("SELECT COUNT(*) FROM library_item WHERE serverId = :serverId AND userId = :userId")
    suspend fun count(serverId: String, userId: String): Int

    /**
     * Whether anything has been mirrored yet, for screens that have to tell "nothing here"
     * apart from "nothing yet". Counted rather than selected: an empty Home asking this
     * question must not pull a whole library into memory to answer it.
     */
    @Query("SELECT COUNT(*) FROM library_item WHERE serverId = :serverId AND userId = :userId")
    fun observeCount(serverId: String, userId: String): Flow<Int>

    /** What one library holds, for a caller reporting the size of a pass it did not run. */
    @Query(
        """
        SELECT COUNT(*) FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
        """,
    )
    suspend fun countInLibrary(serverId: String, userId: String, libraryId: String): Int

    /**
     * Which of [ids] this account already holds, in any library.
     *
     * The new-book check asks it for the few items of a page that are newer than what it
     * has seen, never for a whole page, so the list stays far below SQLite's limit on
     * bound arguments.
     */
    @Query(
        """
        SELECT id FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND id IN (:ids)
        """,
    )
    suspend fun existingIds(serverId: String, userId: String, ids: List<String>): List<String>

    /**
     * What decides which cover an item has, for every item of one account.
     *
     * Narrow on purpose: image loading asks this for every cover on screen, so it must not
     * pull the descriptions and the raw payloads with it.
     */
    @Query("SELECT id, coverPath, updatedAtMs FROM library_item WHERE serverId = :serverId AND userId = :userId")
    fun observeCoverStamps(serverId: String, userId: String): Flow<List<CoverStampRow>>

    @Upsert
    suspend fun upsertAll(items: List<LibraryItemEntity>)

    /**
     * Re-derives the two series columns on this table from the membership table.
     *
     * Those columns are the item's *primary* series and they predate the membership table,
     * which is why they survive: an author page groups a writer's books by series and the
     * item screen has room for one line, and both want a single answer. What they cannot
     * do is stay right on their own — they are written from the joined string as items are
     * paged in, and for a book in two series that string names neither.
     *
     * So this runs after the library-series listing, which is the pass that knows better,
     * and picks the same membership a series page would put first: the lowest number, then
     * the server's own order, then the name. An item with no memberships is left with both
     * columns null, which is the truth about a book in no series.
     */
    @Query(
        """
        UPDATE library_item SET
            seriesTitle = (
                SELECT s.seriesName FROM item_series s
                WHERE s.serverId = library_item.serverId AND s.userId = library_item.userId
                  AND s.libraryItemId = library_item.id
                ORDER BY s.sequence IS NULL, s.sequence,
                         s.serverRank IS NULL, s.serverRank, s.seriesName
                LIMIT 1
            ),
            seriesSequence = (
                SELECT s.sequence FROM item_series s
                WHERE s.serverId = library_item.serverId AND s.userId = library_item.userId
                  AND s.libraryItemId = library_item.id
                ORDER BY s.sequence IS NULL, s.sequence,
                         s.serverRank IS NULL, s.serverRank, s.seriesName
                LIMIT 1
            )
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
        """,
    )
    suspend fun refreshPrimarySeries(serverId: String, userId: String, libraryId: String)

    /** Sweeps rows a full sync pass did not touch — the server dropped them. */
    @Query(
        """
        DELETE FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId AND syncedAtMs < :before
        """,
    )
    suspend fun deleteStale(serverId: String, userId: String, libraryId: String, before: Long)

    @Query("DELETE FROM library_item WHERE serverId = :serverId AND userId = :userId AND id = :id")
    suspend fun delete(serverId: String, userId: String, id: String)

    /**
     * Continue-listening, computed locally so it renders on a cold start with no network.
     *
     * The GROUP BY is load-bearing. A book has one progress row, but a podcast has one
     * per episode, and joining on `libraryItemId` alone returns that podcast once per
     * episode listened to. The UI keys this list by item id, and Compose throws on a
     * duplicate key — so a duplicate row here crashes the app rather than looking odd.
     * Ordering by MAX(lastUpdateMs) ranks a podcast by its most recent episode.
     *
     * [libraryId] scopes the shelf to one library, or spans every library when null.
     * A shelf that ignored the library picker sitting directly above it was read — quite
     * reasonably — as the picker being broken, so the caller now has to say which it
     * means rather than getting whichever the query happened to do.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN progress p
            ON p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND p.isFinished = 0 AND p.currentTimeSec > 0
        GROUP BY i.serverId, i.userId, i.id
        ORDER BY MAX(p.lastUpdateMs) DESC
        LIMIT :limit
        """,
    )
    fun observeContinueListening(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        limit: Int = 20,
    ): Flow<List<LibraryItemEntity>>

    /**
     * Continue-listening, one row per thing actually being listened to.
     *
     * The grouped query above answers "which items are in progress", which is the right
     * question for a book and the wrong one for a podcast: three part-heard episodes of one
     * show collapse into a single card, and picking one of the other two means going to the
     * podcast's page and finding it. Somebody with several on the go wants several rows.
     *
     * So this one does not group. A book has exactly one progress row and is unaffected; a
     * podcast contributes one row per unfinished episode, each carrying the episode's own id,
     * title and duration. The caller must key the list on the item *and* the episode —
     * Compose throws on a duplicate key, and the item id alone is no longer unique here.
     */
    @Query(
        """
        SELECT i.*,
               NULLIF(p.episodeKey, '') AS episodeId,
               e.title AS episodeTitle,
               p.currentTimeSec AS positionSec,
               p.durationSec AS playedDurationSec,
               p.progress AS progressFraction,
               p.lastUpdateMs AS lastUpdateMs
        FROM library_item i
        INNER JOIN progress p
            ON p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
        LEFT JOIN episode e
            ON e.serverId = p.serverId AND e.userId = p.userId AND e.id = p.episodeKey
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND p.isFinished = 0 AND p.currentTimeSec > 0
        ORDER BY p.lastUpdateMs DESC
        LIMIT :limit
        """,
    )
    fun observeInProgress(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        limit: Int = 20,
    ): Flow<List<InProgressRow>>

    /**
     * Full-text search across the mirror, scoped to one library.
     *
     * The FTS table is joined back to `library_item` rather than being read directly,
     * so results carry every column the grid renders and the caller never has to know
     * an index exists.
     */
    @Query(
        """
        SELECT i.* FROM library_item_fts f
        INNER JOIN library_item i
            ON i.serverId = f.serverId AND i.userId = f.userId AND i.id = f.itemId
        WHERE f.serverId = :serverId AND f.userId = :userId AND f.libraryId = :libraryId
          AND library_item_fts MATCH :match
        ORDER BY i.title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    fun searchFts(
        serverId: String,
        userId: String,
        libraryId: String,
        match: String,
        limit: Int = 200,
    ): Flow<List<LibraryItemEntity>>

    /**
     * The same index, across every library at once.
     *
     * A car has no library picker and a voice search has no way to name one, so "play
     * the dark forest" has to look everywhere the phone would let you look.
     */
    @Query(
        """
        SELECT i.* FROM library_item_fts f
        INNER JOIN library_item i
            ON i.serverId = f.serverId AND i.userId = f.userId AND i.id = f.itemId
        WHERE f.serverId = :serverId AND f.userId = :userId
          AND library_item_fts MATCH :match
        ORDER BY i.title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    suspend fun searchEverywhere(
        serverId: String,
        userId: String,
        match: String,
        limit: Int = 50,
    ): List<LibraryItemEntity>

    /** The fallback for a query the FTS syntax cannot take, also across every library. */
    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId
          AND (title LIKE '%' || :query || '%' OR authorName LIKE '%' || :query || '%')
        ORDER BY title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    suspend fun searchEverywhereLike(
        serverId: String,
        userId: String,
        query: String,
        limit: Int = 50,
    ): List<LibraryItemEntity>

    /**
     * The index across the libraries the phone shows, for the search on Home.
     *
     * The car's [searchEverywhere] looks in every library. The phone leaves out a library
     * whose type the settings hide, so this one is told which libraries it may look in.
     */
    @Query(
        """
        SELECT i.* FROM library_item_fts f
        INNER JOIN library_item i
            ON i.serverId = f.serverId AND i.userId = f.userId AND i.id = f.itemId
        WHERE f.serverId = :serverId AND f.userId = :userId
          AND i.libraryId IN (:libraryIds)
          AND library_item_fts MATCH :match
        ORDER BY i.title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    fun searchInFts(
        serverId: String,
        userId: String,
        libraryIds: List<String>,
        match: String,
        limit: Int = 200,
    ): Flow<List<LibraryItemEntity>>

    /**
     * The names of every item in the libraries the phone shows, for Home's search to match.
     *
     * The match runs in Kotlin, not in SQLite. The index matches a word from its start
     * only, so "house" does not find "Lighthouse", and SQLite folds case for ASCII letters
     * only, so "õnne" does not find "Õnne". Six short columns per item stay small even for
     * a library of thousands, where whole rows would carry each item's raw JSON.
     */
    @Query(
        """
        SELECT id, libraryId, mediaType, title, authorName, narratorName, seriesName
        FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId IN (:libraryIds)
        """,
    )
    fun observeSearchable(serverId: String, userId: String, libraryIds: List<String>): Flow<List<ItemSearchRow>>

    /**
     * The stored payloads of these books that list audio files, which only the ones whose page
     * was opened do. The library sync reads them before it writes over them.
     *
     * The match is on the text that lugu's own serializer writes. A quote inside a
     * description is escaped there, so no description can match. The length bound keeps a
     * payload that no cursor window can hold from failing the whole sync.
     */
    @Query(
        """
        SELECT id, rawJson FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND id IN (:ids) AND mediaType = 'BOOK'
          AND LENGTH(rawJson) < 500000 AND rawJson LIKE '%"audioFiles":[{%'
        """,
    )
    suspend fun payloadsWithAudioFiles(serverId: String, userId: String, ids: List<String>): List<ItemPayloadRow>

    /**
     * What the server got last, newest first, books and podcasts alike.
     *
     * Listening state is left out on purpose: the question is what is new, and a book that
     * was started the day it arrived is still new. A scan can add many items in the same
     * moment, so the id breaks a tie. Without it, the row could change its order on each read.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
        ORDER BY i.addedAtMs DESC, i.id
        LIMIT :limit
        """,
    )
    fun observeRecentlyAdded(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        limit: Int = 50,
    ): Flow<List<LibraryItemEntity>>

    /**
     * Almost finished: past the threshold but not marked done. These are the ones worth
     * an hour on a commute to clear, and the ones easiest to forget about.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN progress p
            ON p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND p.isFinished = 0 AND p.progress >= :minProgress AND p.progress < 1.0
        GROUP BY i.serverId, i.userId, i.id
        ORDER BY MAX(p.progress) DESC
        LIMIT :limit
        """,
    )
    fun observeAlmostFinished(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        minProgress: Double = 0.9,
        limit: Int = 20,
    ): Flow<List<LibraryItemEntity>>

    /** Started, not nearly done, and untouched for a while — the ones that get abandoned. */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN progress p
            ON p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND p.isFinished = 0 AND p.currentTimeSec > 0 AND p.progress < :maxProgress
        GROUP BY i.serverId, i.userId, i.id
        HAVING MAX(p.lastUpdateMs) < :staleBeforeMs
        ORDER BY MAX(p.lastUpdateMs) DESC
        LIMIT :limit
        """,
    )
    fun observeStale(
        serverId: String,
        userId: String,
        staleBeforeMs: Long,
        libraryId: String? = null,
        maxProgress: Double = 0.9,
        limit: Int = 20,
    ): Flow<List<LibraryItemEntity>>

    /** Unstarted and short enough to finish in a sitting. */
    @Query(
        """
        SELECT i.* FROM library_item i
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND i.mediaType = 'BOOK'
          AND i.durationSec > 0 AND i.durationSec <= :maxDurationSec
          AND NOT EXISTS (
            SELECT 1 FROM progress p
            WHERE p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
              AND (p.currentTimeSec > 0 OR p.isFinished = 1)
          )
        ORDER BY i.addedAtMs DESC
        LIMIT :limit
        """,
    )
    fun observeShortListens(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        maxDurationSec: Double = 3 * 3600.0,
        limit: Int = 20,
    ): Flow<List<LibraryItemEntity>>

    /**
     * Next in series: for every series with something finished in it, the lowest-numbered
     * volume not yet started.
     *
     * Reads membership from `item_series` rather than from the two columns on this table,
     * which is what lets a book in two series be the next book in either of them. The old
     * shape could not: it held one series per item, and a book in two arrived as a single
     * string with both in it and was filed under a series that does not exist.
     *
     * Ordering is by [ItemSeriesEntity.sequence] and never by name — "#10" sorts before
     * "#2" as text, which is precisely how a shelf like this recommends book ten to
     * someone who just finished book one. A membership with no sequence is left out
     * rather than guessed at, and [ItemSeriesEntity.serverRank] is deliberately not
     * consulted as a substitute: see its KDoc for why an order the server produced from
     * nothing is not an order.
     *
     * One row per *series*, so a book that is next in two of them comes back twice. The
     * caller keys these by item id and must collapse them (`LibraryRepository` does),
     * because Compose throws on a duplicate key rather than merely looking odd.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN item_series s
            ON s.serverId = i.serverId AND s.userId = i.userId AND s.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND s.sequence IS NOT NULL
          AND NOT EXISTS (
            SELECT 1 FROM progress p
            WHERE p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
              AND (p.currentTimeSec > 0 OR p.isFinished = 1)
          )
          AND EXISTS (
            SELECT 1 FROM item_series d
            INNER JOIN progress q
                ON q.serverId = d.serverId AND q.userId = d.userId
               AND q.libraryItemId = d.libraryItemId
            WHERE d.serverId = s.serverId AND d.userId = s.userId
              AND d.seriesName = s.seriesName AND q.isFinished = 1
              AND d.sequence IS NOT NULL AND d.sequence < s.sequence
          )
          AND s.sequence = (
            SELECT MIN(n.sequence) FROM item_series n
            WHERE n.serverId = s.serverId AND n.userId = s.userId
              AND n.seriesName = s.seriesName AND n.sequence IS NOT NULL
              AND NOT EXISTS (
                SELECT 1 FROM progress r
                WHERE r.serverId = n.serverId AND r.userId = n.userId
                  AND r.libraryItemId = n.libraryItemId
                  AND (r.currentTimeSec > 0 OR r.isFinished = 1)
              )
          )
        GROUP BY s.serverId, s.userId, s.seriesName
        ORDER BY i.title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    fun observeNextInSeries(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        limit: Int = 20,
    ): Flow<List<LibraryItemEntity>>

    /** Everything with bytes on the phone — the shelf that still works in airplane mode. */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN download d
            ON d.serverId = i.serverId AND d.userId = i.userId AND d.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId AND d.state = 'completed'
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
        GROUP BY i.serverId, i.userId, i.id
        ORDER BY MAX(d.completedAtMs) DESC
        LIMIT :limit
        """,
    )
    fun observeDownloaded(
        serverId: String,
        userId: String,
        libraryId: String? = null,
        limit: Int = 50,
    ): Flow<List<LibraryItemEntity>>

    /**
     * Podcasts being listened to — the only ones worth refreshing or downloading ahead.
     *
     * "Listened to" means at least one episode has been started, which is the closest
     * thing to a subscription lugu can know without asking anyone to manage a list.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        WHERE i.serverId = :serverId AND i.userId = :userId AND i.mediaType = 'PODCAST'
          AND EXISTS (
            SELECT 1 FROM progress p
            WHERE p.serverId = i.serverId AND p.userId = i.userId AND p.libraryItemId = i.id
              AND p.currentTimeSec > 0
          )
        ORDER BY i.title COLLATE NOCASE
        """,
    )
    suspend fun followedPodcasts(serverId: String, userId: String): List<LibraryItemEntity>

    /**
     * Every series, once. Backs the series node of the car browse tree, where a flat
     * list of every book is unusable and the series is the unit people think in.
     */
    @Query(
        """
        SELECT DISTINCT seriesName FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND TRIM(seriesName) != ''
        ORDER BY seriesName COLLATE NOCASE
        """,
    )
    suspend fun seriesTitles(serverId: String, userId: String): List<String>

    /** One series, in reading order — see [observeBySeries] for what that order is. */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN item_series s
            ON s.serverId = i.serverId AND s.userId = i.userId AND s.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId AND s.seriesName = :seriesTitle
        ORDER BY s.sequence IS NULL, s.sequence,
                 s.serverRank IS NULL, s.serverRank,
                 i.title COLLATE NOCASE
        """,
    )
    suspend fun bySeries(serverId: String, userId: String, seriesTitle: String): List<LibraryItemEntity>

    /**
     * The same series, keeping only the volumes *this* series numbers.
     *
     * The difference from filtering [bySeries] on `library_item.seriesSequence` is a book in
     * two series. That column is re-derived for the primary series only, so a book numbered
     * #4 here and unnumbered in its other series was being dropped from here, and a book
     * unnumbered here but numbered there was being kept with the wrong number. The join row
     * is the only place this series' own sequence lives.
     *
     * Unnumbered volumes are excluded rather than ordered last, because the caller is
     * deciding what comes *next* — and a series nobody numbered has no next.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN item_series s
            ON s.serverId = i.serverId AND s.userId = i.userId AND s.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId AND s.seriesName = :seriesTitle
          AND s.sequence IS NOT NULL
        ORDER BY s.sequence, i.title COLLATE NOCASE
        """,
    )
    suspend fun bySeriesNumbered(
        serverId: String,
        userId: String,
        seriesTitle: String,
    ): List<LibraryItemEntity>

    /**
     * Everyone who wrote something, with how much of it there is.
     *
     * Grouped on the stored string, which is what the server sends. A book credited to
     * "Corven, James T. R." and one credited to "James T. R. Corven" are therefore two
     * authors here — a real limitation, and the alternative is guessing at name order for
     * every language the library might contain, which is a worse kind of wrong. Splitting
     * a multi-author credit has the same problem and is left alone for the same reason.
     */
    @Query(
        """
        SELECT authorName AS name, COUNT(*) AS itemCount FROM library_item
        WHERE serverId = :serverId AND userId = :userId
          AND (:libraryId IS NULL OR libraryId = :libraryId)
          AND authorName IS NOT NULL AND TRIM(authorName) != ''
        GROUP BY authorName
        ORDER BY authorName COLLATE NOCASE
        """,
    )
    fun observeAuthors(serverId: String, userId: String, libraryId: String? = null): Flow<List<BrowseGroup>>

    @Query(
        """
        SELECT narratorName AS name, COUNT(*) AS itemCount FROM library_item
        WHERE serverId = :serverId AND userId = :userId
          AND (:libraryId IS NULL OR libraryId = :libraryId)
          AND narratorName IS NOT NULL AND TRIM(narratorName) != ''
        GROUP BY narratorName
        ORDER BY narratorName COLLATE NOCASE
        """,
    )
    fun observeNarrators(serverId: String, userId: String, libraryId: String? = null): Flow<List<BrowseGroup>>

    /**
     * Series from the membership table, one row per series and never one per book.
     *
     * The item's own `seriesName` column is no use for this: it has the number baked into
     * it, so two books in one series do not compare equal, and for a book in two series it
     * is not even a name. Grouping the memberships instead also counts a book once in
     * each series it is actually in, which is the count somebody expects to see.
     */
    @Query(
        """
        SELECT s.seriesName AS name, COUNT(*) AS itemCount FROM item_series s
        INNER JOIN library_item i
            ON i.serverId = s.serverId AND i.userId = s.userId AND i.id = s.libraryItemId
        WHERE s.serverId = :serverId AND s.userId = :userId
          AND (:libraryId IS NULL OR i.libraryId = :libraryId)
          AND TRIM(s.seriesName) != ''
        GROUP BY s.seriesName
        ORDER BY s.seriesName COLLATE NOCASE
        """,
    )
    fun observeSeries(serverId: String, userId: String, libraryId: String? = null): Flow<List<BrowseGroup>>

    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND authorName = :name
        ORDER BY seriesTitle IS NULL, seriesTitle COLLATE NOCASE,
                 seriesSequence IS NULL, seriesSequence, title COLLATE NOCASE
        """,
    )
    fun observeByAuthor(serverId: String, userId: String, name: String): Flow<List<LibraryItemEntity>>

    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND narratorName = :name
        ORDER BY title COLLATE NOCASE
        """,
    )
    fun observeByNarrator(serverId: String, userId: String, name: String): Flow<List<LibraryItemEntity>>

    /**
     * Reading order, so a series page is a queue rather than an alphabetical list.
     *
     * Three keys, in descending confidence. The sequence first, because it is a stated
     * position. Then [ItemSeriesEntity.serverRank], which puts the rest of the series in
     * the order the server's own web client shows — worth more than alphabetical for a
     * series nobody numbered, and used here rather than for a recommendation precisely
     * because a page shows the whole list and leaves the choosing to the reader. The
     * title last, so the order is at least stable when neither is known.
     */
    @Query(
        """
        SELECT i.* FROM library_item i
        INNER JOIN item_series s
            ON s.serverId = i.serverId AND s.userId = i.userId AND s.libraryItemId = i.id
        WHERE i.serverId = :serverId AND i.userId = :userId AND s.seriesName = :name
        ORDER BY s.sequence IS NULL, s.sequence,
                 s.serverRank IS NULL, s.serverRank,
                 i.title COLLATE NOCASE
        """,
    )
    fun observeBySeries(serverId: String, userId: String, name: String): Flow<List<LibraryItemEntity>>

    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND mediaType = :mediaType
        ORDER BY title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    suspend fun byMediaType(
        serverId: String,
        userId: String,
        mediaType: String,
        limit: Int = 500,
    ): List<LibraryItemEntity>

    @Query(
        """
        SELECT * FROM library_item
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
        ORDER BY title COLLATE NOCASE
        LIMIT :limit
        """,
    )
    suspend fun byLibrary(
        serverId: String,
        userId: String,
        libraryId: String,
        limit: Int = 500,
    ): List<LibraryItemEntity>

    /**
     * The volume that follows this one in its series, if it has not been started.
     *
     * Distinct from [observeNextInSeries], which surveys every series at once for a
     * shelf. This answers the narrower question end-of-book continuation asks: someone
     * has just finished *this* book, so what is next in *this* series. Ordered by
     * sequence, never by name, for the same reason as everywhere else — "#10" sorts
     * before "#2" as text.
     */
    @Query(
        """
        SELECT n.* FROM library_item n
        INNER JOIN item_series s
            ON s.serverId = n.serverId AND s.userId = n.userId AND s.libraryItemId = n.id
        WHERE n.serverId = :serverId AND n.userId = :userId
          AND s.seriesName = :seriesTitle
          AND s.sequence IS NOT NULL AND s.sequence > :afterSequence
          AND NOT EXISTS (
            SELECT 1 FROM progress p
            WHERE p.serverId = n.serverId AND p.userId = n.userId AND p.libraryItemId = n.id
              AND (p.currentTimeSec > 0 OR p.isFinished = 1)
          )
        ORDER BY s.sequence
        LIMIT 1
        """,
    )
    suspend fun nextInSeriesAfter(
        serverId: String,
        userId: String,
        seriesTitle: String,
        afterSequence: Double,
    ): LibraryItemEntity?
}

/**
 * Series membership, written by three sources of differing authority.
 *
 * Every write goes through one of the two `replace` methods, because a membership is a
 * *set* per item rather than a row: a book dropped from a series has to lose the row, and
 * an upsert alone would leave it there forever. Both take the whole set for the items they
 * touch and swap it wholesale.
 */
@Dao
interface ItemSeriesDao {
    @Query(
        """
        SELECT * FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY sequence IS NULL, sequence, serverRank IS NULL, serverRank, seriesName
        """,
    )
    suspend fun forItem(serverId: String, userId: String, itemId: String): List<ItemSeriesEntity>

    @Query(
        """
        SELECT * FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY sequence IS NULL, sequence, serverRank IS NULL, serverRank, seriesName
        """,
    )
    fun observeForItem(serverId: String, userId: String, itemId: String): Flow<List<ItemSeriesEntity>>

    /**
     * Every series this item is in, each with the number of books its series page lists.
     *
     * The count is taken with the same join as [LibraryItemDao.observeBySeries], so "Book 2
     * of 3" on the player names exactly the three books that a tap on the line shows. It
     * counts the books in the mirror, not the books the author wrote: a library that holds
     * three of five says three.
     */
    @Query(
        """
        SELECT s.seriesName AS name, s.sequence AS sequence,
            (SELECT COUNT(*) FROM item_series c
                INNER JOIN library_item i
                    ON i.serverId = c.serverId AND i.userId = c.userId AND i.id = c.libraryItemId
                WHERE c.serverId = s.serverId AND c.userId = s.userId AND c.seriesName = s.seriesName
            ) AS bookCount
        FROM item_series s
        WHERE s.serverId = :serverId AND s.userId = :userId AND s.libraryItemId = :itemId
        ORDER BY s.sequence IS NULL, s.sequence, s.serverRank IS NULL, s.serverRank, s.seriesName
        """,
    )
    fun observeWithCountsForItem(serverId: String, userId: String, itemId: String): Flow<List<SeriesCountRow>>

    /**
     * Which of these items the server has already spoken for.
     *
     * Asked in one query rather than per item on purpose: the paged library sync calls
     * this once per page of two hundred, and it is the guard that stops the cheapest
     * source overwriting the best one on every app open.
     */
    @Query(
        """
        SELECT DISTINCT libraryItemId FROM item_series
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId IN (:itemIds) AND origin >= :minOrigin
        """,
    )
    suspend fun itemsAtOrAbove(
        serverId: String,
        userId: String,
        itemIds: List<String>,
        minOrigin: Int,
    ): List<String>

    @Upsert
    suspend fun upsertAll(rows: List<ItemSeriesEntity>)

    @Query(
        """
        DELETE FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId IN (:itemIds)
        """,
    )
    suspend fun deleteForItems(serverId: String, userId: String, itemIds: List<String>)

    /**
     * Swaps the memberships of the named items for exactly these.
     *
     * The delete has to cover the items rather than the rows being written, or a book
     * removed from a series on the server would keep its old row: the new set simply
     * would not mention it.
     */
    @Transaction
    suspend fun replaceForItems(
        serverId: String,
        userId: String,
        itemIds: List<String>,
        rows: List<ItemSeriesEntity>,
    ) {
        if (itemIds.isEmpty()) return
        deleteForItems(serverId, userId, itemIds)
        if (rows.isNotEmpty()) upsertAll(rows)
    }

    /**
     * Drops rows a completed library-series pass did not see.
     *
     * Only ever called after a pass that finished, because the listing is authoritative
     * for a whole library and this deletes on that authority. Running it after a pass that
     * failed halfway would read a lost connection as "the server has no series any more"
     * and empty every series page on the phone.
     */
    @Query(
        """
        DELETE FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          AND syncedAtMs < :before
        """,
    )
    suspend fun deleteStale(serverId: String, userId: String, libraryId: String, before: Long)

    /** Follows a deleted item, so a series page cannot list something that is gone. */
    @Query(
        """
        DELETE FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        """,
    )
    suspend fun deleteForItem(serverId: String, userId: String, itemId: String)

    /**
     * Drops rows whose item no longer exists, after the item sweep removed stale rows.
     *
     * The same hazard the full-text index has: a membership pointing at a row that is
     * gone puts a book on a series page that opens a blank screen when tapped.
     */
    @Query(
        """
        DELETE FROM item_series
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          AND libraryItemId NOT IN (
            SELECT id FROM library_item
            WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          )
        """,
    )
    suspend fun deleteOrphans(serverId: String, userId: String, libraryId: String)
}

@Dao
interface LibraryItemFtsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<LibraryItemFtsEntity>)

    @Query("DELETE FROM library_item_fts WHERE serverId = :serverId AND userId = :userId AND itemId IN (:itemIds)")
    suspend fun deleteByItemIds(serverId: String, userId: String, itemIds: List<String>)

    @Query("DELETE FROM library_item_fts WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId")
    suspend fun deleteForLibrary(serverId: String, userId: String, libraryId: String)

    /**
     * Re-indexes a batch. Delete-then-insert rather than upsert because an FTS4 table
     * has no unique constraint to conflict on, so an insert alone would duplicate every
     * row on the second sync — and duplicate rows mean duplicate search results.
     */
    @Transaction
    suspend fun replaceAll(serverId: String, userId: String, rows: List<LibraryItemFtsEntity>) {
        if (rows.isEmpty()) return
        deleteByItemIds(serverId, userId, rows.map { it.itemId })
        insertAll(rows)
    }

    /** Drops index rows whose item no longer exists, after a sweep removed stale items. */
    @Query(
        """
        DELETE FROM library_item_fts
        WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          AND itemId NOT IN (
            SELECT id FROM library_item
            WHERE serverId = :serverId AND userId = :userId AND libraryId = :libraryId
          )
        """,
    )
    suspend fun deleteOrphans(serverId: String, userId: String, libraryId: String)
}

@Dao
interface DownloadDao {
    // Pending-delete rows are excluded here on purpose: a deleted-but-undoable download
    // must read as not downloaded on every screen that draws from this table, not only
    // on the one the delete was tapped from.
    @Query(
        """
        SELECT * FROM download
        WHERE serverId = :serverId AND userId = :userId AND state != 'pending_delete'
        ORDER BY requestedAtMs DESC
        """,
    )
    fun observeAll(serverId: String, userId: String): Flow<List<DownloadEntity>>

    @Query(
        """
        SELECT * FROM download
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
          AND state != 'pending_delete'
        """,
    )
    fun observeForItem(serverId: String, userId: String, itemId: String): Flow<List<DownloadEntity>>

    @Query(
        """
        SELECT * FROM download
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun get(serverId: String, userId: String, itemId: String, episodeKey: String): DownloadEntity?

    /**
     * Every download row for one account, whatever state it is in.
     *
     * Unfiltered on purpose. Signing out of an account has to reclaim the bytes of a
     * download that is queued or paused just as much as a finished one, and a row waiting
     * on Wi-Fi is the easiest kind to leave behind.
     */
    @Query("SELECT * FROM download WHERE serverId = :serverId AND userId = :userId")
    suspend fun allForAccount(serverId: String, userId: String): List<DownloadEntity>

    /**
     * Looks a row up without knowing the account.
     *
     * The download engine only ever learns which *file* changed, and a file id carries
     * the item and episode but not the server or user. Scoping is recovered from the row
     * itself rather than by asking who is signed in, which would be wrong the moment a
     * download outlives a session.
     */
    @Query(
        """
        SELECT * FROM download
        WHERE libraryItemId = :itemId AND episodeKey = :episodeKey
        LIMIT 1
        """,
    )
    suspend fun findAny(itemId: String, episodeKey: String): DownloadEntity?

    // Also excludes pending-delete: those files are already complete and the engine
    // must never touch them again before the delete is finalised. See
    // [io.github.lightheaded.lugu.core.db.DownloadState.PENDING_DELETE].
    //
    // Waiting and paused rows are excluded too. Media3 holds no file of a waiting row, and
    // reports the files of a paused row as stopped, so a fold of either would turn the row
    // into a failure.
    @Query(
        """
        SELECT * FROM download
        WHERE state NOT IN ('completed', 'pending_delete', 'waiting', 'paused')
        """,
    )
    suspend fun unfinished(): List<DownloadEntity>

    /**
     * The download queue of one account: everything not complete, in the order it starts.
     *
     * The rows that Media3 holds come first, because they already run. A separate query from
     * [observeAll], whose newest-first order the Downloads list uses as its "recently added"
     * rank.
     */
    @Query(
        """
        SELECT * FROM download
        WHERE serverId = :serverId AND userId = :userId
          AND state NOT IN ('completed', 'pending_delete')
        ORDER BY CASE WHEN state IN ('downloading', 'queued') THEN 0 ELSE 1 END,
                 queuePosition, requestedAtMs
        """,
    )
    fun observeQueue(serverId: String, userId: String): Flow<List<DownloadEntity>>

    /**
     * Where each downloaded book of one account sits in its series, from the library mirror.
     *
     * For the "Series order" sort of the Downloads screen. An item with no series in the
     * mirror has no row here. Podcast episodes have none either, because a podcast has no series.
     */
    @Query(
        """
        SELECT DISTINCT i.id AS libraryItemId, i.seriesTitle AS seriesTitle, i.seriesSequence AS seriesSequence
        FROM download d
        JOIN library_item i ON i.serverId = d.serverId AND i.userId = d.userId AND i.id = d.libraryItemId
        WHERE d.serverId = :serverId AND d.userId = :userId AND d.episodeKey = ''
          AND i.seriesTitle IS NOT NULL AND i.seriesTitle != ''
        """,
    )
    fun observeSeriesPlaces(serverId: String, userId: String): Flow<List<DownloadSeriesPlace>>

    /**
     * Who reads each downloaded or queued book of one account, from the library mirror.
     *
     * The download row keeps the title and the author only. A podcast episode has no row
     * here, and neither has a book with no narrator.
     */
    @Query(
        """
        SELECT DISTINCT i.id AS libraryItemId, i.narratorName AS narratorName
        FROM download d
        JOIN library_item i ON i.serverId = d.serverId AND i.userId = d.userId AND i.id = d.libraryItemId
        WHERE d.serverId = :serverId AND d.userId = :userId AND d.episodeKey = ''
          AND i.mediaType = 'BOOK' AND i.narratorName IS NOT NULL AND TRIM(i.narratorName) != ''
        """,
    )
    fun observeNarrators(serverId: String, userId: String): Flow<List<DownloadNarrator>>

    /** The queue of the whole device, in the order it starts. What the queue pump reads. */
    @Query(
        """
        SELECT * FROM download
        WHERE state NOT IN ('completed', 'pending_delete')
        ORDER BY queuePosition, requestedAtMs
        """,
    )
    suspend fun queue(): List<DownloadEntity>

    /** The position after every row on the device, so a new row goes to the end of the queue. */
    @Query("SELECT COALESCE(MAX(queuePosition), -1) + 1 FROM download")
    suspend fun nextQueuePosition(): Long

    @Query(
        """
        UPDATE download SET queuePosition = :position
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun setQueuePosition(serverId: String, userId: String, itemId: String, episodeKey: String, position: Long)

    /** Writes new positions for several rows in one transaction, so no reader sees half a move. */
    @Transaction
    suspend fun setQueuePositions(rows: List<DownloadEntity>) {
        rows.forEach { setQueuePosition(it.serverId, it.userId, it.libraryItemId, it.episodeKey, it.queuePosition) }
    }

    /**
     * Gives a row that was queued with no network the manifest that the server sent later.
     *
     * The queue position and the request time stay. An upsert of a new row would reset them,
     * and the row would jump to the end of the queue.
     */
    @Query(
        """
        UPDATE download SET tracksJson = :tracksJson, title = :title, author = :author,
                            mediaType = :mediaType, durationSec = :durationSec, bytesTotal = :bytesTotal
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun attachManifest(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        tracksJson: String,
        title: String,
        author: String?,
        mediaType: String,
        durationSec: Double,
        bytesTotal: Long,
    )

    @Query(
        """
        SELECT * FROM download
        WHERE serverId = :serverId AND userId = :userId AND state = 'completed'
        """,
    )
    suspend fun completed(serverId: String, userId: String): List<DownloadEntity>

    @Query("SELECT COALESCE(SUM(bytesDownloaded), 0) FROM download WHERE serverId = :serverId AND userId = :userId")
    fun observeBytesUsed(serverId: String, userId: String): Flow<Long>

    @Query("SELECT COALESCE(SUM(bytesDownloaded), 0) FROM download")
    suspend fun bytesUsed(): Long

    /**
     * Bytes still on disk behind a pending-delete row, across every account on the device.
     *
     * A pending-delete download must not count against free space or the storage cap --
     * deleting it is the outcome the tap asked for, so the reservation should already
     * read as freed even though the bytes have not left disk yet. Unscoped, to match
     * [bytesUsed], which the cap check reads from.
     */
    @Query("SELECT COALESCE(SUM(bytesDownloaded), 0) FROM download WHERE state = 'pending_delete'")
    suspend fun pendingDeleteBytes(): Long

    /**
     * Every pending-delete row, across every account on the device.
     *
     * Read at startup to finish what an interrupted undo window left behind. A row still
     * pending-delete when the process comes back has, by definition, already lost its undo:
     * the snackbar that offered it died with the process, or with the screen that held it.
     * Unscoped for the same reason [pendingDeleteBytes] is -- a stranded row can belong to
     * any account on the device, not only the one signed in now.
     */
    @Query("SELECT * FROM download WHERE state = 'pending_delete'")
    suspend fun pendingDelete(): List<DownloadEntity>

    /**
     * How many downloads exist for one item, across every account on the device.
     *
     * Deliberately not scoped: this answers whether the item's *cover file* is still needed,
     * and that file is keyed by item id alone. A podcast with a dozen downloaded episodes has
     * one cover, and removing the eleventh episode must not take the picture with it.
     */
    @Query("SELECT COUNT(*) FROM download WHERE libraryItemId = :itemId")
    suspend fun countForItem(itemId: String): Int

    /** Every item with a download, for the same reason and with the same scoping as above. */
    @Query("SELECT DISTINCT libraryItemId FROM download")
    suspend fun itemsWithDownloads(): List<String>

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Query(
        """
        UPDATE download SET state = :state, bytesDownloaded = :bytesDownloaded, percent = :percent,
                            bytesTotal = :bytesTotal, completedAtMs = :completedAtMs, error = :error
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun updateState(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        state: String,
        bytesDownloaded: Long,
        bytesTotal: Long,
        percent: Float,
        completedAtMs: Long,
        error: String?,
    )

    /**
     * [updateState] for the download engine's fold, which never writes over the queue.
     *
     * The engine reads its rows before it folds them, and a pause or a cancel can land in
     * between. The guard is in SQL so that the check and the write are one step: a row that
     * is waiting, paused or pending-delete now keeps its state, whatever the engine read.
     */
    @Query(
        """
        UPDATE download SET state = :state, bytesDownloaded = :bytesDownloaded, percent = :percent,
                            bytesTotal = :bytesTotal, completedAtMs = :completedAtMs, error = :error
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
          AND state NOT IN ('waiting', 'paused', 'pending_delete')
        """,
    )
    suspend fun updateFold(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        state: String,
        bytesDownloaded: Long,
        bytesTotal: Long,
        percent: Float,
        completedAtMs: Long,
        error: String?,
    )

    @Query(
        """
        DELETE FROM download
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun delete(serverId: String, userId: String, itemId: String, episodeKey: String)
}

@Dao
interface EpisodeDao {
    @Query(
        """
        SELECT * FROM episode
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY publishedAtMs DESC
        """,
    )
    fun observeForItem(serverId: String, userId: String, itemId: String): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episode WHERE serverId = :serverId AND userId = :userId AND id = :id")
    suspend fun byId(serverId: String, userId: String, id: String): EpisodeEntity?

    @Query(
        """
        SELECT * FROM episode
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY publishedAtMs DESC
        """,
    )
    suspend fun forItem(serverId: String, userId: String, itemId: String): List<EpisodeEntity>

    /**
     * The newest episodes not yet finished — what an auto-download rule fetches ahead.
     *
     * Newest first, because the whole point of downloading ahead is having the thing
     * that just came out ready before anyone asks for it.
     */
    @Query(
        """
        SELECT e.* FROM episode e
        WHERE e.serverId = :serverId AND e.userId = :userId AND e.libraryItemId = :itemId
          AND NOT EXISTS (
            SELECT 1 FROM progress p
            WHERE p.serverId = e.serverId AND p.userId = e.userId
              AND p.libraryItemId = e.libraryItemId AND p.episodeKey = e.id
              AND p.isFinished = 1
          )
        ORDER BY e.publishedAtMs DESC
        LIMIT :limit
        """,
    )
    suspend fun latestUnfinished(
        serverId: String,
        userId: String,
        itemId: String,
        limit: Int,
    ): List<EpisodeEntity>

    /**
     * Per podcast in the mirror: how many episodes it holds, and when the newest came out.
     *
     * This is what orders the library grid by latest episode. The server cannot answer it,
     * because its item listing carries no episode dates and offers no sort by them. The
     * count tells the caller which podcasts the mirror holds only in part.
     */
    @Query(
        """
        SELECT libraryItemId, COUNT(*) AS episodeCount, MAX(publishedAtMs) AS latestPublishedAtMs
        FROM episode
        WHERE serverId = :serverId AND userId = :userId
        GROUP BY libraryItemId
        """,
    )
    fun observeSummaries(serverId: String, userId: String): Flow<List<EpisodeSummaryRow>>

    @Query(
        """
        SELECT libraryItemId, COUNT(*) AS episodeCount, MAX(publishedAtMs) AS latestPublishedAtMs
        FROM episode
        WHERE serverId = :serverId AND userId = :userId
        GROUP BY libraryItemId
        """,
    )
    suspend fun summaries(serverId: String, userId: String): List<EpisodeSummaryRow>

    /**
     * Every episode in the mirror of one library's podcasts, each with its podcast's title.
     *
     * This feeds the episodes view, which lists the episodes of all podcasts together. The
     * join on the item table does two jobs: it scopes the list to one library, and it names
     * the podcast, which a row needs as soon as episodes of many shows stand side by side.
     */
    @Query(
        """
        SELECT e.*, i.title AS podcastTitle FROM episode e
        JOIN library_item i
          ON i.serverId = e.serverId AND i.userId = e.userId AND i.id = e.libraryItemId
        WHERE e.serverId = :serverId AND e.userId = :userId AND i.libraryId = :libraryId
        ORDER BY e.publishedAtMs DESC
        """,
    )
    fun observeForLibrary(serverId: String, userId: String, libraryId: String): Flow<List<LibraryEpisodeRow>>

    /**
     * The episodes a search on Home can find, newest first, without their descriptions.
     *
     * The match itself runs in Kotlin, because SQLite folds case for ASCII letters only and
     * a title that starts with "Ö" must be found by "ö". So this hands back every episode of
     * the libraries in view, and leaves out the one column that is large.
     */
    @Query(
        """
        SELECT e.id AS id, e.libraryItemId AS libraryItemId, e.title AS title,
               e.subtitle AS subtitle, e.publishedAtMs AS publishedAtMs,
               e.durationSec AS durationSec, i.title AS podcastTitle
        FROM episode e
        JOIN library_item i
          ON i.serverId = e.serverId AND i.userId = e.userId AND i.id = e.libraryItemId
        WHERE e.serverId = :serverId AND e.userId = :userId AND i.libraryId IN (:libraryIds)
        ORDER BY e.publishedAtMs DESC
        """,
    )
    fun observeSearchable(serverId: String, userId: String, libraryIds: List<String>): Flow<List<EpisodeSearchRow>>

    /**
     * The episodes of one podcast published after [sinceMs], oldest first: what the "download
     * new episodes" switch of that podcast looks at. Ids only, because a watch reads this on
     * each change of the table.
     */
    @Query(
        """
        SELECT id FROM episode
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
          AND publishedAtMs > :sinceMs
        ORDER BY publishedAtMs
        """,
    )
    fun observeIdsPublishedAfter(serverId: String, userId: String, itemId: String, sinceMs: Long): Flow<List<String>>

    @Upsert
    suspend fun upsertAll(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episode WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId")
    suspend fun deleteForItem(serverId: String, userId: String, itemId: String)

    /**
     * Makes one podcast's episodes the set the server just sent, and nothing more.
     *
     * An upsert alone never forgets: an episode moved to another podcast, or deleted on
     * the server, stayed on the old podcast's page for good. One transaction, so a reader
     * never sees the podcast with no episodes between the delete and the write. Downloads
     * and listening progress live in their own tables and are not touched here.
     */
    @Transaction
    suspend fun replaceForItem(serverId: String, userId: String, itemId: String, episodes: List<EpisodeEntity>) {
        deleteForItem(serverId, userId, itemId)
        if (episodes.isNotEmpty()) upsertAll(episodes)
    }
}

@Dao
interface ChapterDao {
    @Query(
        """
        SELECT * FROM chapter
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY startSec
        """,
    )
    fun observeForItem(serverId: String, userId: String, itemId: String): Flow<List<ChapterEntity>>

    @Query(
        """
        SELECT * FROM chapter
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY startSec
        """,
    )
    suspend fun forItem(serverId: String, userId: String, itemId: String): List<ChapterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapter WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId")
    suspend fun deleteForItem(serverId: String, userId: String, itemId: String)

    /**
     * The one place chapters are written. Re-indexes by ascending start so the
     * sorted-by-start invariant holds no matter what order the server sent
     * (server #3007 sorts by internal id).
     */
    @Transaction
    suspend fun replaceForItem(serverId: String, userId: String, itemId: String, chapters: List<ChapterEntity>) {
        deleteForItem(serverId, userId, itemId)
        val ordered = chapters
            .sortedBy { it.startSec }
            .mapIndexed { index, chapter -> chapter.copy(chapterIndex = index) }
        insertAll(ordered)
    }
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM progress WHERE serverId = :serverId AND userId = :userId")
    fun observeAll(serverId: String, userId: String): Flow<List<ProgressEntity>>

    @Query(
        """
        SELECT * FROM progress
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    fun observeOne(serverId: String, userId: String, itemId: String, episodeKey: String): Flow<ProgressEntity?>

    @Query(
        """
        SELECT * FROM progress
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun get(serverId: String, userId: String, itemId: String, episodeKey: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE serverId = :serverId AND userId = :userId AND isDirty = 1")
    suspend fun dirty(serverId: String, userId: String): List<ProgressEntity>

    /** What the headset play button should resume after a process death or a reboot. */
    @Query(
        """
        SELECT * FROM progress
        WHERE serverId = :serverId AND userId = :userId AND isFinished = 0 AND currentTimeSec > 0
        ORDER BY lastUpdateMs DESC LIMIT 1
        """,
    )
    suspend fun mostRecent(serverId: String, userId: String): ProgressEntity?

    @Upsert
    suspend fun upsert(progress: ProgressEntity)

    @Upsert
    suspend fun upsertAll(progress: List<ProgressEntity>)

    /**
     * Records the server's own stamp for the copy just read, leaving the position alone.
     *
     * Called when a pull found nothing to resolve. Storing the stamp anyway is what makes
     * the *next* disagreement answerable from Room: without it, every conflict on a row
     * this device has pushed to but never re-read has to be settled with no idea what the
     * server's clock said the last time anyone looked.
     */
    @Query(
        """
        UPDATE progress SET serverLastUpdateMs = :serverLastUpdateMs
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun noteServerStamp(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        serverLastUpdateMs: Long,
    )

    /**
     * Records the stamp of a server copy that a sweep judged and kept a dirty row over,
     * because this device listened later. See `ProgressConflictResolver.sweepVerdict`.
     *
     * Without it, the check at the next session start meets the same copy, finds a stamp it
     * has never read, and adopts the older position over the newer one before its push
     * went out. With it, the copy reads as accounted for, as one this device pushed does.
     *
     * The write happens only while the row is still dirty and still holds the stamp the
     * sweep read ([readServerLastUpdateMs]). A row that a session start settled in between
     * holds a newer server copy, and the older stamp must not go back over it.
     */
    @Query(
        """
        UPDATE progress SET serverLastUpdateMs = :serverLastUpdateMs
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
          AND isDirty = 1 AND serverLastUpdateMs = :readServerLastUpdateMs
        """,
    )
    suspend fun noteOutlistenedServerStamp(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        readServerLastUpdateMs: Long,
        serverLastUpdateMs: Long,
    )

    /**
     * The server accepted a push. Records *what* it accepted, not when.
     *
     * `serverLastUpdateMs` is deliberately left alone: the PATCH answers with an empty
     * body, so the stamp the server just gave the row is unknown here, and writing this
     * device's clock into a column that holds the server's is the mistake that put a
     * resumed book behind where it was left.
     *
     * The row is clean only while it still holds what was pushed: [pushedLastUpdateMs] is
     * the `lastUpdateMs` of the pushed position, and a row written since then stays dirty.
     * A tick or "Mark finished" can land while the PATCH is in flight, and its push then
     * waits in the outbox. Marked clean all the same, the row looked settled while that push
     * waited, so a sweep wrote the server's older copy over it and dropped the push with it.
     * What the server accepted is recorded either way, because it did accept it.
     */
    @Query(
        """
        UPDATE progress
        SET isDirty = CASE WHEN lastUpdateMs = :pushedLastUpdateMs THEN 0 ELSE isDirty END,
            pushedTimeSec = :pushedTimeSec, pushedFinished = :pushedFinished
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :itemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun markClean(
        serverId: String,
        userId: String,
        itemId: String,
        episodeKey: String,
        pushedTimeSec: Double,
        pushedFinished: Boolean,
        pushedLastUpdateMs: Long,
    )

    // These two read the outbox from here, and not through OutboxDao, because the sweep's
    // write below is a Room @Transaction on this DAO and can only call its own methods.
    // Moving the transaction up into the repository would need the database itself there,
    // which nothing in core:sync holds today.
    @Query("DELETE FROM outbox WHERE serverId = :serverId AND userId = :userId AND kind = :kind AND dedupeKey = :dedupeKey")
    suspend fun deleteQueuedPush(serverId: String, userId: String, kind: String, dedupeKey: String)

    @Query("SELECT EXISTS(SELECT 1 FROM outbox WHERE serverId = :serverId AND userId = :userId AND kind = :kind AND dedupeKey = :dedupeKey)")
    suspend fun hasQueuedPush(serverId: String, userId: String, kind: String, dedupeKey: String): Boolean

    /**
     * Writes the server's copies from a sweep, and drops the queued push of each one, in
     * one transaction. Returns the writes that were made.
     *
     * The push has to go with the row. A row replaced by the server's copy can still have
     * a push in the outbox — a position listened to while the sign-in had lapsed is the
     * usual one — and that push holds the position the server's copy has just replaced.
     * Sent after the sweep, it put the old position back on the server while Room showed
     * the new one, so the other device's listening was lost after all.
     *
     * Only a push that the sweep judged goes: the one of a dirty row that lost to the
     * server's copy. A row the sweep read as clean or absent had no push to judge, so a push
     * found for it now is newer than the read — a position recorded since, or one whose row
     * an older push marked clean — and the row and its push both stay.
     *
     * A write is skipped when the row moved after the sweep read it, so that the sweep
     * never puts the server's copy over listening it did not judge: a row that was clean
     * and is dirty now or has a push waiting, or a dirty row whose `lastUpdateMs` is no
     * longer the one the decision was made on. The next sweep decides those.
     */
    @Transaction
    suspend fun writeServerCopies(writes: List<ServerCopyWrite>): List<ServerCopyWrite> =
        writes.filter { write ->
            val row = write.row
            val current = get(row.serverId, row.userId, row.libraryItemId, row.episodeKey)
            val judged = write.replacedLastUpdateMs
            val unchanged = if (judged == null) {
                current?.isDirty != true &&
                    !hasQueuedPush(row.serverId, row.userId, OutboxKind.PROGRESS_UPDATE, write.queuedPushKey)
            } else {
                current != null && current.isDirty && current.lastUpdateMs == judged
            }
            if (unchanged) {
                upsert(row)
                if (judged != null) {
                    deleteQueuedPush(row.serverId, row.userId, OutboxKind.PROGRESS_UPDATE, write.queuedPushKey)
                }
            }
            unchanged
        }
}

/**
 * One server copy for [ProgressDao.writeServerCopies].
 *
 * [replacedLastUpdateMs] is the `lastUpdateMs` of the dirty local row this copy replaces,
 * or null when the row was clean or absent. [queuedPushKey] is the outbox dedupe key of
 * the item's progress push.
 */
data class ServerCopyWrite(
    val row: ProgressEntity,
    val replacedLastUpdateMs: Long?,
    val queuedPushKey: String,
)

@Dao
interface SessionLedgerDao {
    @Query("SELECT * FROM session_ledger WHERE serverId = :serverId AND userId = :userId ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeRecent(serverId: String, userId: String, limit: Int = 100): Flow<List<SessionLedgerEntity>>

    @Query("SELECT * FROM session_ledger WHERE id = :id")
    suspend fun byId(id: String): SessionLedgerEntity?

    @Query("SELECT * FROM session_ledger WHERE serverId = :serverId AND userId = :userId AND isUploaded = 0 AND isLocal = 1")
    suspend fun pendingUploads(serverId: String, userId: String): List<SessionLedgerEntity>

    @Upsert
    suspend fun upsert(session: SessionLedgerEntity)

    @Query("UPDATE session_ledger SET isUploaded = 1 WHERE id IN (:ids)")
    suspend fun markUploaded(ids: List<String>)

    /**
     * Every session, reduced to a start and a length.
     *
     * Unbounded on purpose, and two numeric columns wide for the same reason. The stats
     * screen needs day boundaries and streaks, and a streak of two hundred days cannot be
     * found in a window of thirty. What it must not do is load a year of titles to count
     * days, so the strings stay out of this query and come from the grouped ones below.
     *
     * A heavy year is a few thousand rows of sixteen bytes. If that ever stops being true,
     * the answer is to prune the ledger — see docs/BACKLOG.md — and not to narrow this.
     */
    @Query(
        """
        SELECT startedAtMs, timeListeningSec FROM session_ledger
        WHERE serverId = :serverId AND userId = :userId
        ORDER BY startedAtMs
        """,
    )
    fun observeSessionPoints(serverId: String, userId: String): Flow<List<SessionPointRow>>

    /**
     * Listening time per item, most listened first.
     *
     * Grouped by the library item and not by the session, so a podcast collects its
     * episodes under the show. The title and the author are taken with `MAX` because every
     * row of one item carries the same pair, and an aggregate query has to name a rule.
     */
    @Query(
        """
        SELECT libraryItemId,
               MAX(displayTitle) AS title,
               MAX(displayAuthor) AS author,
               SUM(timeListeningSec) AS secondsListened
        FROM session_ledger
        WHERE serverId = :serverId AND userId = :userId AND timeListeningSec > 0
        GROUP BY libraryItemId
        ORDER BY secondsListened DESC
        LIMIT :limit
        """,
    )
    fun observeTitleTotals(serverId: String, userId: String, limit: Int): Flow<List<TitleTotalRow>>

    /** Listening time per media type, so books and podcasts can be told apart. */
    @Query(
        """
        SELECT LOWER(mediaType) AS mediaType, SUM(timeListeningSec) AS secondsListened
        FROM session_ledger
        WHERE serverId = :serverId AND userId = :userId
        GROUP BY LOWER(mediaType)
        """,
    )
    fun observeMediaTypeTotals(serverId: String, userId: String): Flow<List<MediaTypeTotalRow>>
}

/** One episode, and the title of the podcast it belongs to. */
data class LibraryEpisodeRow(
    @Embedded val episode: EpisodeEntity,
    val podcastTitle: String,
)

/** One item as a search result: its names, and no description or raw JSON. */
data class ItemSearchRow(
    val id: String,
    val libraryId: String,
    val mediaType: String,
    val title: String,
    val authorName: String?,
    val narratorName: String?,
    val seriesName: String?,
)

/** One episode as a search result: enough to name it and open it, and no description. */
data class EpisodeSearchRow(
    val id: String,
    val libraryItemId: String,
    val title: String,
    val subtitle: String?,
    val publishedAtMs: Long,
    val durationSec: Double,
    val podcastTitle: String,
)

/** One podcast's episodes in the mirror, counted, with the newest publish date. */
data class EpisodeSummaryRow(
    val libraryItemId: String,
    val episodeCount: Int,
    val latestPublishedAtMs: Long,
)

/** Two columns of one session: when it started, and how much was heard in it. */
data class SessionPointRow(
    val startedAtMs: Long,
    val timeListeningSec: Double,
)

data class TitleTotalRow(
    val libraryItemId: String,
    val title: String,
    val author: String,
    val secondsListened: Double,
)

data class MediaTypeTotalRow(
    val mediaType: String,
    val secondsListened: Double,
)

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE serverId = :serverId AND userId = :userId ORDER BY createdAtMs LIMIT :limit")
    suspend fun peek(serverId: String, userId: String, limit: Int = 100): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE serverId = :serverId AND userId = :userId")
    fun observeDepth(serverId: String, userId: String): Flow<Int>

    @Insert
    suspend fun insert(entry: OutboxEntity)

    @Query("DELETE FROM outbox WHERE serverId = :serverId AND userId = :userId AND kind = :kind AND dedupeKey = :dedupeKey")
    suspend fun deleteByDedupeKey(serverId: String, userId: String, kind: String, dedupeKey: String)

    @Query("DELETE FROM outbox WHERE rowId = :rowId")
    suspend fun delete(rowId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM outbox WHERE rowId = :rowId)")
    suspend fun exists(rowId: Long): Boolean

    @Query("UPDATE outbox SET attempts = attempts + 1, lastAttemptAtMs = :nowMs, lastError = :error WHERE rowId = :rowId")
    suspend fun recordFailure(rowId: Long, nowMs: Long, error: String?)

    /**
     * Notes a send that could not be tried, without counting it as an attempt.
     *
     * An entry is dropped after a number of attempts, so that one the server refuses cannot
     * wedge the queue. A send blocked because the sign-in ended says nothing about the
     * entry. Counted as attempts, the blocked sends of a long lapse used them all up, and
     * the entry was then dropped at its first ordinary failure after the next sign-in,
     * where it would otherwise have been tried again.
     */
    @Query("UPDATE outbox SET lastAttemptAtMs = :nowMs, lastError = :error WHERE rowId = :rowId")
    suspend fun recordBlocked(rowId: Long, nowMs: Long, error: String?)

    /**
     * A later position for the same item supersedes an earlier queued one: there is no
     * value in replaying every 5-second tick after a week offline.
     */
    @Transaction
    suspend fun enqueueSuperseding(entry: OutboxEntity) {
        deleteByDedupeKey(entry.serverId, entry.userId, entry.kind, entry.dedupeKey)
        insert(entry)
    }
}

/**
 * A queue entry with everything needed to draw it, resolved in the query.
 *
 * The queue stores identity only — an item id and an episode key — because a queue that
 * copied titles would show a stale one after a rename, and would have to be migrated
 * every time the UI wanted one more field. The join is against the mirror, so this works
 * with the network off.
 */
/**
 * One author, series or narrator, with how much of the library is theirs.
 *
 * The count is what makes the list usable: a library with four hundred authors is a wall
 * of names, and "12 books" is the difference between a name worth opening and one that is
 * a single misfiled item.
 */
data class BrowseGroup(val name: String, val itemCount: Int)

/**
 * One series of one book, with the book's number in it and how many books the series page
 * lists. See [ItemSeriesDao.observeWithCountsForItem].
 */
data class SeriesCountRow(val name: String, val sequence: Double?, val bookCount: Int)

/**
 * One thing part-heard: a book, or one episode of a podcast.
 *
 * [playedDurationSec] is the duration of whatever was being played, which for an episode is
 * the episode and not the whole feed — the item's own `durationSec` is embedded alongside it
 * and means something different. Getting those two the wrong way round is how a podcast card
 * reports three minutes into a three-hundred-hour feed.
 */
data class InProgressRow(
    @Embedded val item: LibraryItemEntity,
    /** Null for a book. */
    val episodeId: String?,
    val episodeTitle: String?,
    val positionSec: Double,
    val playedDurationSec: Double,
    val progressFraction: Double,
    val lastUpdateMs: Long,
)

data class QueueRow(
    val libraryItemId: String,
    val episodeKey: String,
    val position: Int,
    val source: String,
    val title: String,
    val author: String?,
    val mediaType: String,
    val durationSec: Double,
    val coverPath: String?,
    val isDownloaded: Boolean,
    val currentTimeSec: Double,
)

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue WHERE serverId = :serverId AND userId = :userId ORDER BY position")
    fun observeQueue(serverId: String, userId: String): Flow<List<QueueEntity>>

    /**
     * The queue as a screen or a car sees it.
     *
     * `LEFT JOIN` throughout, deliberately: an item that has fallen out of the mirror
     * still appears, with whatever is known about it, rather than silently vanishing
     * from a list the listener built by hand.
     */
    @Query(
        """
        SELECT q.libraryItemId AS libraryItemId,
               q.episodeKey AS episodeKey,
               q.position AS position,
               q.source AS source,
               COALESCE(NULLIF(e.title, ''), i.title, '') AS title,
               i.authorName AS author,
               COALESCE(i.mediaType, 'book') AS mediaType,
               COALESCE(NULLIF(e.durationSec, 0), i.durationSec, 0) AS durationSec,
               i.coverPath AS coverPath,
               CASE WHEN d.state = 'completed' THEN 1 ELSE 0 END AS isDownloaded,
               COALESCE(p.currentTimeSec, 0) AS currentTimeSec
        FROM queue q
        LEFT JOIN library_item i
            ON i.serverId = q.serverId AND i.userId = q.userId AND i.id = q.libraryItemId
        LEFT JOIN episode e
            ON e.serverId = q.serverId AND e.userId = q.userId AND e.id = q.episodeKey
        LEFT JOIN download d
            ON d.serverId = q.serverId AND d.userId = q.userId
           AND d.libraryItemId = q.libraryItemId AND d.episodeKey = q.episodeKey
        LEFT JOIN progress p
            ON p.serverId = q.serverId AND p.userId = q.userId
           AND p.libraryItemId = q.libraryItemId AND p.episodeKey = q.episodeKey
        WHERE q.serverId = :serverId AND q.userId = :userId
        ORDER BY q.position
        """,
    )
    fun observeRows(serverId: String, userId: String): Flow<List<QueueRow>>

    @Query("SELECT * FROM queue WHERE serverId = :serverId AND userId = :userId ORDER BY position")
    suspend fun all(serverId: String, userId: String): List<QueueEntity>

    @Query("SELECT * FROM queue WHERE serverId = :serverId AND userId = :userId ORDER BY position LIMIT 1")
    suspend fun head(serverId: String, userId: String): QueueEntity?

    @Query(
        """
        SELECT COUNT(*) FROM queue
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :libraryItemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun count(serverId: String, userId: String, libraryItemId: String, episodeKey: String): Int

    @Upsert
    suspend fun upsertAll(entries: List<QueueEntity>)

    @Query(
        """
        DELETE FROM queue
        WHERE serverId = :serverId AND userId = :userId
          AND libraryItemId = :libraryItemId AND episodeKey = :episodeKey
        """,
    )
    suspend fun delete(serverId: String, userId: String, libraryItemId: String, episodeKey: String)

    @Query("DELETE FROM queue WHERE serverId = :serverId AND userId = :userId")
    suspend fun clear(serverId: String, userId: String)

    /**
     * Appends, having first removed any existing entry for the same thing.
     *
     * Queuing something already queued moves it rather than duplicating it: two rows for
     * one book would play it twice, and no one has ever meant that.
     */
    @Transaction
    suspend fun addLast(entry: QueueEntity) {
        delete(entry.serverId, entry.userId, entry.libraryItemId, entry.episodeKey)
        val rows = all(entry.serverId, entry.userId)
        upsertAll(rows.renumbered() + entry.copy(position = rows.size))
    }

    /** Puts it at the head, so it plays when whatever is playing now finishes. */
    @Transaction
    suspend fun addFirst(entry: QueueEntity) {
        delete(entry.serverId, entry.userId, entry.libraryItemId, entry.episodeKey)
        val rows = all(entry.serverId, entry.userId)
        upsertAll(listOf(entry.copy(position = 0)) + rows.renumbered(from = 1))
    }

    @Transaction
    suspend fun removeAndRenumber(serverId: String, userId: String, libraryItemId: String, episodeKey: String) {
        delete(serverId, userId, libraryItemId, episodeKey)
        upsertAll(all(serverId, userId).renumbered())
    }

    /**
     * Moves the entry [key] ([QueueEntity.key]) to its place in [order], the keys as the
     * screen shows them. See [withPlaced]. An entry that left the queue is a no-op.
     */
    @Transaction
    suspend fun place(serverId: String, userId: String, key: String, order: List<String>) {
        val rows = all(serverId, userId)
        val placed = withPlaced(rows, key, order)
        if (placed != rows) upsertAll(placed)
    }

    /** Pops the head — what end-of-book continuation calls, so an entry is consumed once. */
    @Transaction
    suspend fun takeHead(serverId: String, userId: String): QueueEntity? {
        val head = head(serverId, userId) ?: return null
        delete(serverId, userId, head.libraryItemId, head.episodeKey)
        upsertAll(all(serverId, userId).renumbered())
        return head
    }

    /**
     * Takes the entries in [keys] ([QueueEntity.key]) out, and returns the queue from before.
     *
     * One transaction, so an entry that starts to play at the same moment is either in the
     * returned queue and taken out here, or in neither.
     */
    @Transaction
    suspend fun takeOut(serverId: String, userId: String, keys: Set<String>): List<QueueEntity> {
        val before = all(serverId, userId)
        before.filter { it.key in keys }.forEach { delete(serverId, userId, it.libraryItemId, it.episodeKey) }
        upsertAll(before.filterNot { it.key in keys }.renumbered())
        return before
    }

    /** Undoes [takeOut] for the entries in [keys]. See [withPutBack] for the order. */
    @Transaction
    suspend fun putBack(serverId: String, userId: String, before: List<QueueEntity>, keys: Set<String>) {
        upsertAll(withPutBack(all(serverId, userId), before, keys))
    }
}

/** Names an entry inside one account's queue. */
val QueueEntity.key: String get() = "$libraryItemId#$episodeKey"

/**
 * The queue [now] with the entries [keys] of the queue [before] put back.
 *
 * Only those entries come back, and one that is queued again already stays where it is.
 * So what was added since stays, and what played or was removed since stays away. Each
 * entry goes after the nearest entry that was in front of it, or else before the nearest
 * one that was behind it. With no old neighbour left it goes to the front: that is where
 * it was, seen from anything that was added to the end since.
 */
internal fun withPutBack(now: List<QueueEntity>, before: List<QueueEntity>, keys: Set<String>): List<QueueEntity> {
    val result = now.toMutableList()
    before.forEachIndexed { index, entry ->
        if (entry.key !in keys || result.any { it.key == entry.key }) return@forEachIndexed
        val places = result.withIndex().associate { (place, queued) -> queued.key to place }
        val inFront = before.subList(0, index).asReversed().firstNotNullOfOrNull { places[it.key] }
        val behind = before.subList(index + 1, before.size).firstNotNullOfOrNull { places[it.key] }
        result.add(inFront?.plus(1) ?: behind ?: 0, entry)
    }
    return result.renumbered()
}

/**
 * The queue [now] with the entry [key] moved to its place in [order].
 *
 * By neighbour and not by index: an entry can finish and leave, or a new one can arrive,
 * between the drop on the screen and this write, and an index would then name another row.
 * The entry goes after the nearest one that is in front of it in [order], or else before
 * the nearest one behind it. No other entry changes its place against the rest.
 */
internal fun withPlaced(now: List<QueueEntity>, key: String, order: List<String>): List<QueueEntity> {
    val entry = now.firstOrNull { it.key == key } ?: return now
    val at = order.indexOf(key)
    if (at < 0) return now
    val rest = now.filterNot { it.key == key }
    val places = rest.withIndex().associate { (place, queued) -> queued.key to place }
    val inFront = order.subList(0, at).asReversed().firstNotNullOfOrNull { places[it] }
    val behind = order.subList(at + 1, order.size).firstNotNullOfOrNull { places[it] }
    val target = inFront?.plus(1) ?: behind ?: return now
    return rest.toMutableList().apply { add(target, entry) }.renumbered()
}

/**
 * Positions are kept contiguous from zero after every mutation, so that a position is
 * also the index of the row.
 *
 * List order is taken as the truth and never re-derived from the old positions — a
 * reorder is precisely a list whose order disagrees with them, so sorting here would
 * undo every move.
 */
private fun List<QueueEntity>.renumbered(from: Int = 0): List<QueueEntity> =
    mapIndexed { index, entry -> entry.copy(position = from + index) }

@Dao
interface PositionHistoryDao {
    @Query(
        """
        SELECT * FROM position_history
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
        ORDER BY atMs DESC LIMIT :limit
        """,
    )
    fun observeForItem(
        serverId: String,
        userId: String,
        itemId: String,
        limit: Int = 200,
    ): Flow<List<PositionHistoryEntity>>

    @Query(
        """
        SELECT * FROM position_history
        WHERE serverId = :serverId AND userId = :userId
        ORDER BY atMs DESC LIMIT :limit
        """,
    )
    fun observeRecent(serverId: String, userId: String, limit: Int = 50): Flow<List<PositionHistoryEntity>>

    /** The newest jump. A play or a pause stays where it is, so it is not one. */
    @Query(
        """
        SELECT * FROM position_history
        WHERE serverId = :serverId AND userId = :userId AND libraryItemId = :itemId
            AND fromSec != toSec
        ORDER BY atMs DESC LIMIT 1
        """,
    )
    suspend fun mostRecentForItem(serverId: String, userId: String, itemId: String): PositionHistoryEntity?

    @Insert
    suspend fun insert(entry: PositionHistoryEntity)

    /** Keeps the history bounded; recovery only ever needs the recent past. */
    @Query(
        """
        DELETE FROM position_history
        WHERE serverId = :serverId AND userId = :userId AND atMs < :before
        """,
    )
    suspend fun trimOlderThan(serverId: String, userId: String, before: Long)
}

/** One downloaded book's series and its number in it. See [DownloadDao.observeSeriesPlaces]. */
data class DownloadSeriesPlace(
    val libraryItemId: String,
    val seriesTitle: String,
    val seriesSequence: Double?,
)

/** One item's stored server payload. See [LibraryItemDao.payloadsWithAudioFiles]. */
data class ItemPayloadRow(
    val id: String,
    val rawJson: String,
)

/** Who reads one downloaded book. See [DownloadDao.observeNarrators]. */
data class DownloadNarrator(
    val libraryItemId: String,
    val narratorName: String,
)

/** One item's cover facts: see [LibraryItemDao.observeCoverStamps]. */
data class CoverStampRow(
    val id: String,
    val coverPath: String?,
    val updatedAtMs: Long,
)
