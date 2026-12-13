package io.github.lightheaded.lugu.core.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A hand-written migration whose DDL disagrees with the entity crashes the app on
 * upgrade — Room validates the schema when it opens the database, and by then the user
 * has already installed the new version over a working one. So the migration's output
 * is compared against the schema Room generates for the same entity, rather than
 * assumed to match.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {

    private fun schemaOf(db: SupportSQLiteDatabase, table: String): String? =
        db.query("SELECT sql FROM sqlite_master WHERE name = ?", arrayOf(table)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    /**
     * Column name, declared type, nullability and primary-key position — the same facts
     * Room compares when it validates a schema on open. Raw CREATE text is the wrong
     * thing to assert on: SQLite ignores whitespace, so a reformatted but identical
     * statement would fail while a genuinely wrong one could pass.
     */
    private fun columnsOf(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                    val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                    val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                    val pk = cursor.getInt(cursor.getColumnIndexOrThrow("pk"))
                    add("$name:$type:notnull=$notNull:pk=$pk")
                }
            }
        }.sorted()

    private fun indexedColumnsOf(db: SupportSQLiteDatabase, index: String): List<String> =
        db.query("PRAGMA index_info(`$index`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
            }
        }

    private fun indexesOf(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = ?", arrayOf(table))
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.let { if (!it.startsWith("sqlite_")) add(it) }
                    }
                }
            }

    private fun normalise(sql: String?): String =
        sql.orEmpty().replace(Regex("\\s+"), " ").replace("IF NOT EXISTS ", "").trim()

    /**
     * Rebuilds a database at an older version from the schema Room exported at the time.
     *
     * The exported JSON is the only honest record of what is actually on a user's phone;
     * hand-writing the old DDL in the test would just be a second guess that can drift
     * from the first.
     */
    private fun databaseAtVersion(version: Int): SupportSQLiteDatabase {
        val file = File("schemas/io.github.lightheaded.lugu.core.db.LuguDatabase/$version.json")
        check(file.exists()) { "No exported schema for version $version at ${file.absolutePath}" }

        val entities = JSONObject(file.readText()).getJSONObject("database").getJSONArray("entities")
        val db = blankDatabase()
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))

            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        return db
    }

    private fun blankDatabase(): SupportSQLiteDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) = Unit

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null) // in-memory
                .callback(callback)
                .build(),
        )
        return helper.writableDatabase
    }

    @Test
    fun `migration 1 to 2 creates the table Room expects`() {
        // What the migration produces, applied to a database that does not have it.
        val migrated = blankDatabase()
        LuguDatabase.MIGRATION_1_2.migrate(migrated)
        val migratedColumns = columnsOf(migrated, "position_history")
        val migratedIndexes = indexesOf(migrated, "position_history").sorted()
        val migratedIndexColumns = migratedIndexes.associateWith { indexedColumnsOf(migrated, it) }
        migrated.close()

        // What Room itself creates for the same entity.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            assertThat(migratedColumns).isEqualTo(columnsOf(db, "position_history"))
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "position_history").sorted())
            migratedIndexes.forEach { index ->
                assertThat(migratedIndexColumns[index]).isEqualTo(indexedColumnsOf(db, index))
            }
        }
        room.close()
    }

    @Test
    fun `migration is safe to run twice`() {
        val db = blankDatabase()
        LuguDatabase.MIGRATION_1_2.migrate(db)
        // Re-running must not throw; a half-applied upgrade retried should converge.
        LuguDatabase.MIGRATION_1_2.migrate(db)
        assertThat(schemaOf(db, "position_history")).isNotNull()
        db.close()
    }

    @Test
    fun `migration 2 to 3 matches the schema Room generates`() {
        val migrated = databaseAtVersion(2)
        LuguDatabase.MIGRATION_2_3.migrate(migrated)
        // The comparison is with the schema of today, and version 8 added a column to the
        // download table. That migration runs too, so this test checks only 2 to 3.
        LuguDatabase.MIGRATION_7_8.migrate(migrated)

        val tables = listOf("download", "library_item_fts", "library_item")
        val migratedColumns = tables.associateWith { columnsOf(migrated, it) }
        val migratedIndexes = indexesOf(migrated, "download").sorted()
        val migratedIndexColumns = migratedIndexes.associateWith { indexedColumnsOf(migrated, it) }
        // FTS4 declares itself; the virtual-table statement has to agree exactly or Room
        // rejects the database on open, and PRAGMA table_info cannot show that.
        val migratedFtsSql = normalise(schemaOf(migrated, "library_item_fts"))
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            tables.forEach { table ->
                assertThat(migratedColumns[table]).isEqualTo(columnsOf(db, table))
            }
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "download").sorted())
            migratedIndexes.forEach { index ->
                assertThat(migratedIndexColumns[index]).isEqualTo(indexedColumnsOf(db, index))
            }
            assertThat(migratedFtsSql).isEqualTo(normalise(schemaOf(db, "library_item_fts")))
        }
        room.close()
    }

    /**
     * The point of backfilling in the migration rather than waiting for a resync: someone
     * who upgrades on a train can still search their library.
     */
    @Test
    fun `migration 2 to 3 indexes the library that is already mirrored`() {
        val db = databaseAtVersion(2)
        db.execSQL(
            """
            INSERT INTO library_item (serverId, userId, id, libraryId, mediaType, title, subtitle,
                authorName, narratorName, seriesName, description, durationSec, sizeBytes,
                numEpisodes, addedAtMs, updatedAtMs, coverPath, rawJson, syncedAtMs)
            VALUES ('s', 'u', 'li_1', 'lib_1', 'BOOK', 'Lighthouse Wakes', NULL,
                'James T. R. Corven', 'Jefferson Vale', 'The Breakwater #1', NULL, 100.0, 0,
                0, 0, 0, NULL, NULL, 0)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_2_3.migrate(db)

        val hits = db.query(
            "SELECT itemId FROM library_item_fts WHERE library_item_fts MATCH 'corven'",
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        assertThat(hits).containsExactly("li_1")
        db.close()
    }

    @Test
    fun `migration 2 to 3 is safe to run twice`() {
        val db = databaseAtVersion(2)
        db.execSQL(
            """
            INSERT INTO library_item (serverId, userId, id, libraryId, mediaType, title, subtitle,
                authorName, narratorName, seriesName, description, durationSec, sizeBytes,
                numEpisodes, addedAtMs, updatedAtMs, coverPath, rawJson, syncedAtMs)
            VALUES ('s', 'u', 'li_1', 'lib_1', 'BOOK', 'Lighthouse Wakes', NULL, 'Corven', NULL,
                NULL, NULL, 100.0, 0, 0, 0, 0, NULL, NULL, 0)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_2_3.migrate(db)
        // ALTER TABLE ADD COLUMN has no IF NOT EXISTS form and an FTS4 table has no
        // unique constraint, so both are guarded by hand. Re-running has to converge,
        // not throw and not silently double the search index.
        LuguDatabase.MIGRATION_2_3.migrate(db)

        assertThat(columnsOf(db, "library_item").filter { it.startsWith("seriesSequence:") }).hasSize(1)
        assertThat(schemaOf(db, "download")).isNotNull()

        val indexed = db.query("SELECT COUNT(*) FROM library_item_fts").use {
            it.moveToFirst()
            it.getInt(0)
        }
        assertThat(indexed).isEqualTo(1)
        db.close()
    }

    @Test
    fun `migration 3 to 4 matches the schema Room generates`() {
        val migrated = databaseAtVersion(3)
        LuguDatabase.MIGRATION_3_4.migrate(migrated)

        val migratedColumns = columnsOf(migrated, "bookmark")
        val migratedIndexes = indexesOf(migrated, "bookmark").sorted()
        val migratedIndexColumns = migratedIndexes.associateWith { indexedColumnsOf(migrated, it) }
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            assertThat(migratedColumns).isEqualTo(columnsOf(db, "bookmark"))
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "bookmark").sorted())
            migratedIndexes.forEach { index ->
                assertThat(migratedIndexColumns[index]).isEqualTo(indexedColumnsOf(db, index))
            }
        }
        room.close()
    }

    @Test
    fun `migration 3 to 4 leaves the mirror alone`() {
        val db = databaseAtVersion(3)
        db.execSQL(
            """
            INSERT INTO library_item (serverId, userId, id, libraryId, mediaType, title, subtitle,
                authorName, narratorName, seriesName, seriesTitle, seriesSequence, description,
                durationSec, sizeBytes, numEpisodes, addedAtMs, updatedAtMs, coverPath, rawJson,
                syncedAtMs)
            VALUES ('s', 'u', 'li_1', 'lib_1', 'BOOK', 'Lighthouse Wakes', NULL, NULL, NULL, NULL,
                NULL, NULL, NULL, 100.0, 0, 0, 0, 0, NULL, NULL, 0)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_3_4.migrate(db)
        // Re-running must converge rather than throw: one bad upgrade should not turn
        // into a database that can never be opened again.
        LuguDatabase.MIGRATION_3_4.migrate(db)

        val items = db.query("SELECT COUNT(*) FROM library_item").use {
            it.moveToFirst()
            it.getInt(0)
        }
        assertThat(items).isEqualTo(1)
        assertThat(schemaOf(db, "bookmark")).isNotNull()
        db.close()
    }

    @Test
    fun `migration 4 to 5 matches the schema Room generates`() {
        val migrated = databaseAtVersion(4)
        LuguDatabase.MIGRATION_4_5.migrate(migrated)

        val tables = listOf("collection", "collection_item", "server")
        val migratedColumns = tables.associateWith { columnsOf(migrated, it) }
        val migratedIndexes = tables.associateWith { indexesOf(migrated, it).sorted() }
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            tables.forEach { table ->
                assertThat(migratedColumns[table]).isEqualTo(columnsOf(db, table))
                assertThat(migratedIndexes[table]).isEqualTo(indexesOf(db, table).sorted())
            }
        }
        room.close()
    }

    /**
     * The one column an upgrade could get wrong in a way nobody notices: a second server
     * address that came back as anything other than null would have the app quietly trying
     * to reach a host that was never configured.
     */
    @Test
    fun `migration 4 to 5 leaves existing servers alone and unconfigured`() {
        val db = databaseAtVersion(4)
        db.execSQL(
            """
            INSERT INTO server (serverId, baseUrl, userId, username, defaultLibraryId,
                serverVersion, isActive)
            VALUES ('srv_1', 'https://example.invalid', 'usr_1', 'someone', NULL, '2.26.0', 1)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_4_5.migrate(db)
        // Converging on a re-run matters as much here as in the earlier migrations.
        LuguDatabase.MIGRATION_4_5.migrate(db)

        val lan = db.query("SELECT lanBaseUrl FROM server WHERE serverId = 'srv_1'").use {
            it.moveToFirst()
            if (it.isNull(0)) null else it.getString(0)
        }
        assertThat(lan).isNull()
        assertThat(schemaOf(db, "collection")).isNotNull()
        assertThat(schemaOf(db, "collection_item")).isNotNull()
        db.close()
    }

    @Test
    fun `migration 5 to 6 matches the schema Room generates`() {
        val migrated = databaseAtVersion(5)
        LuguDatabase.MIGRATION_5_6.migrate(migrated)

        val migratedColumns = columnsOf(migrated, "item_series")
        val migratedIndexes = indexesOf(migrated, "item_series").sorted()
        val migratedIndexColumns = migratedIndexes.associateWith { indexedColumnsOf(migrated, it) }
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            assertThat(migratedColumns).isEqualTo(columnsOf(db, "item_series"))
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "item_series").sorted())
            migratedIndexes.forEach { index ->
                assertThat(migratedIndexColumns[index]).isEqualTo(indexedColumnsOf(db, index))
            }
        }
        room.close()
    }

    @Test
    fun `migration 6 to 7 matches the schema Room generates`() {
        val migrated = databaseAtVersion(6)
        LuguDatabase.MIGRATION_6_7.migrate(migrated)

        val migratedColumns = columnsOf(migrated, "progress")
        val migratedIndexes = indexesOf(migrated, "progress").sorted()
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            assertThat(migratedColumns).isEqualTo(columnsOf(db, "progress"))
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "progress").sorted())
        }
        room.close()
    }

    /**
     * The upgrade keeps every position and forgets only what it cannot attribute.
     *
     * `serverLastUpdateMs` held whichever clock last wrote the row — the server's own
     * `lastUpdate` after an adoption, and `System.currentTimeMillis()` after a push. No
     * SQL can tell those apart after the fact, and a wrong answer here is worse than
     * none: a device timestamp read as a server one is what made a stale server position
     * win a conflict, which is what put a resumed book thirty seconds behind. So it is
     * cleared, and 0 reads as "no copy of this row has been seen".
     *
     * The position, the duration, the finished flag and the dirty flag are all untouched,
     * which is the part that matters to a listener: an upgrade must not move anybody's
     * place in a book.
     */
    @Test
    fun `migration 6 to 7 keeps every position and clears the clock it cannot attribute`() {
        val db = databaseAtVersion(6)
        db.execSQL(
            """
            INSERT INTO progress (serverId, userId, libraryItemId, episodeKey, currentTimeSec,
                durationSec, progress, isFinished, lastUpdateMs, startedAtMs,
                serverLastUpdateMs, isDirty)
            VALUES ('s', 'u', 'li_1', '', 1234.5, 41400.0, 0.03, 0, 1700000000000, 1699000000000,
                1700003600000, 1),
            ('s', 'u', 'li_2', 'ep_1', 60.0, 1800.0, 0.03, 1, 1700000000001, 1699000000001, 0, 0)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_6_7.migrate(db)
        // Converging on a re-run matters here as much as in the earlier migrations: an
        // upgrade retried after a bad one must not fail on a column that already exists.
        LuguDatabase.MIGRATION_6_7.migrate(db)

        val rows = db.query(
            """
            SELECT libraryItemId, currentTimeSec, isFinished, isDirty, lastUpdateMs,
                   serverLastUpdateMs, pushedTimeSec, pushedFinished
            FROM progress ORDER BY libraryItemId
            """.trimIndent(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        listOf(
                            cursor.getString(0),
                            cursor.getDouble(1),
                            cursor.getInt(2),
                            cursor.getInt(3),
                            cursor.getLong(4),
                            cursor.getLong(5),
                            cursor.getDouble(6),
                            cursor.getInt(7),
                        ),
                    )
                }
            }
        }

        assertThat(rows).containsExactly(
            // Position, flags and the local stamp survive; the unattributable clock is 0
            // and no push is claimed.
            listOf("li_1", 1234.5, 0, 1, 1700000000000L, 0L, NOTHING_PUSHED_SEC, 0),
            listOf("li_2", 60.0, 1, 0, 1700000000001L, 0L, NOTHING_PUSHED_SEC, 0),
        ).inOrder()
        db.close()
    }

    @Test
    fun `migration 7 to 8 matches the schema Room generates`() {
        val migrated = databaseAtVersion(7)
        LuguDatabase.MIGRATION_7_8.migrate(migrated)

        val migratedColumns = columnsOf(migrated, "download")
        val migratedIndexes = indexesOf(migrated, "download").sorted()
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        room.openHelper.writableDatabase.let { db ->
            assertThat(migratedColumns).isEqualTo(columnsOf(db, "download"))
            assertThat(migratedIndexes).isEqualTo(indexesOf(db, "download").sorted())
        }
        room.close()
    }

    /**
     * The downloads that exist at the upgrade keep the order in which they were asked for.
     *
     * The queue starts the lowest position first, so a position of 0 for every old row
     * would give a tie that only the request time could break, and a new row would go
     * ahead of every old one. The request time as the position avoids both.
     */
    @Test
    fun `migration 7 to 8 queues the existing downloads in the order they were asked for`() {
        val db = databaseAtVersion(7)
        db.execSQL(
            """
            INSERT INTO download (serverId, userId, libraryItemId, episodeKey, title, author,
                mediaType, state, tracksJson, durationSec, bytesTotal, bytesDownloaded, percent,
                requestedAtMs, completedAtMs, error)
            VALUES ('s', 'u', 'li_1', '', 'Lighthouse Wakes', NULL, 'BOOK', 'queued', '{}', 60.0,
                100, 0, 0.0, 1700000000002, 0, NULL),
            ('s', 'u', 'li_2', '', 'Lighthouse Falls', NULL, 'BOOK', 'downloading', '{}', 60.0,
                100, 50, 0.5, 1700000000001, 0, NULL)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_7_8.migrate(db)
        LuguDatabase.MIGRATION_7_8.migrate(db)

        val rows = db.query("SELECT libraryItemId, queuePosition, state FROM download ORDER BY queuePosition")
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(listOf(cursor.getString(0), cursor.getLong(1), cursor.getString(2)))
                }
            }
        assertThat(rows).containsExactly(
            listOf("li_2", 1700000000001L, "downloading"),
            listOf("li_1", 1700000000002L, "queued"),
        ).inOrder()
        db.close()
    }

    /**
     * The reason the migration backfills instead of waiting for a sync.
     *
     * Every query behind "Next in series" and the series pages moved to the new table in
     * this version. An upgrade that left it empty would therefore not degrade gracefully —
     * it would empty the series shelf and every series page until a sync finished, which on
     * a train is never. Copying what the mirror already parsed means the app looks
     * unchanged through the upgrade and only improves afterwards.
     */
    @Test
    fun `migration 5 to 6 carries the series the mirror already knew`() {
        val db = databaseAtVersion(5)
        db.execSQL(
            """
            INSERT INTO library_item (serverId, userId, id, libraryId, mediaType, title, subtitle,
                authorName, narratorName, seriesName, seriesTitle, seriesSequence, description,
                durationSec, sizeBytes, numEpisodes, addedAtMs, updatedAtMs, coverPath, rawJson,
                syncedAtMs)
            VALUES ('s', 'u', 'li_1', 'lib_1', 'BOOK', 'Lighthouse Wakes', NULL,
                'James T. R. Corven', 'Jefferson Vale', 'The Breakwater #1', 'The Breakwater',
                1.0, NULL, 41400.0, 0, 0, 0, 0, NULL, NULL, 0),
            ('s', 'u', 'li_2', 'lib_1', 'BOOK', 'A standalone', NULL, 'Ingrid Salla', NULL,
                NULL, NULL, NULL, NULL, 41400.0, 0, 0, 0, 0, NULL, NULL, 0)
            """.trimIndent(),
        )

        LuguDatabase.MIGRATION_5_6.migrate(db)
        // Converging on a re-run matters as much here as in the earlier migrations, and the
        // backfill is an INSERT — without the primary key doing the work, a retry would
        // either throw or double every membership.
        LuguDatabase.MIGRATION_5_6.migrate(db)

        val rows = db.query(
            "SELECT libraryItemId, libraryId, seriesName, sequence, serverRank, origin FROM item_series",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        listOf(
                            cursor.getString(0),
                            cursor.getString(1),
                            cursor.getString(2),
                            cursor.getDouble(3),
                            if (cursor.isNull(4)) null else cursor.getInt(4),
                            cursor.getInt(5),
                        ),
                    )
                }
            }
        }

        // The book with a series, exactly as it was parsed; the one without, not invented.
        assertThat(rows).containsExactly(
            listOf("li_1", "lib_1", "The Breakwater", 1.0, null, SeriesOrigin.PARSED),
        )
        db.close()
    }

    @Test
    fun `history rows round-trip and come back newest first`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LuguDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val dao = db.positionHistoryDao()
        fun entry(to: Double, at: Long) = PositionHistoryEntity(
            serverId = "s",
            userId = "u",
            libraryItemId = "li_1",
            episodeKey = "",
            fromSec = 1_000.0,
            toSec = to,
            atMs = at,
            reason = "seek",
        )
        dao.insert(entry(to = 0.0, at = 100))
        dao.insert(entry(to = 500.0, at = 200))

        val rows = dao.observeForItem("s", "u", "li_1").first()

        assertThat(rows).hasSize(2)
        assertThat(rows.first().atMs).isEqualTo(200)
        assertThat(dao.mostRecentForItem("s", "u", "li_1")?.toSec).isEqualTo(500.0)

        // A pause stays where it is. It shows in the history, but it is not a jump.
        dao.insert(entry(to = 1_000.0, at = 300).copy(reason = "pause"))
        assertThat(dao.observeForItem("s", "u", "li_1").first()).hasSize(3)
        assertThat(dao.mostRecentForItem("s", "u", "li_1")?.toSec).isEqualTo(500.0)
        db.close()
    }
}
