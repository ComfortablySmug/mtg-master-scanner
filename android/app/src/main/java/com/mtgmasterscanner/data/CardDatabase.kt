package com.mtgmasterscanner.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * On-device database for scanned cards.
 *
 * A [DeckSession] is one deck being digitized (or one scanning session).
 * Each [CardEntry] is one physical printing in that deck — identified by
 * its Scryfall id, which pins set + collector number + art — with the
 * finish the user confirmed and the latest TCGplayer market price
 * (via Scryfall) for that finish. [PricePoint] keeps one row per printing
 * per day so price movement is visible over time; prices are refreshed
 * in batches from Scryfall's /cards/collection endpoint.
 */

@Entity(tableName = "deck_sessions")
data class DeckSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val exportedAt: Long? = null,
    /** "deck" for a scanned deck, "collection" for the binder collection. */
    val kind: String = "deck",
)

@Entity(
    tableName = "card_entries",
    indices = [Index("sessionId"), Index("scryfallId")],
)
data class CardEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val scryfallId: String,
    val name: String,
    val setCode: String,
    val setName: String,
    val collectorNumber: String,
    /** "nonfoil" | "foil" | "etched" — the finish of the physical copy. */
    val finish: String,
    val rarity: String,
    val imageUrl: String?,
    /** Latest market price for [finish]; null when Scryfall has none. */
    val priceUsd: Double?,
    val priceUpdatedAt: Long?,
    val quantity: Int = 1,
    val isCommander: Boolean = false,
    /** Binder location for collection entries: page number and the
     *  row-major slot on that page (1-based). Null for deck entries. */
    val binderPage: Int? = null,
    val binderSlot: Int? = null,
    /** True when the printing was guessed from the name alone (the info
     *  line was not read) and the user should confirm it in review. */
    val needsReview: Boolean = false,
    val addedAt: Long,
)

@Entity(tableName = "price_history", primaryKeys = ["scryfallId", "finish", "day"])
data class PricePoint(
    val scryfallId: String,
    val finish: String,
    /** yyyy-MM-dd, local date of the price observation. */
    val day: String,
    val priceUsd: Double?,
)

@Dao
interface CardDao {

    @Insert
    suspend fun insertSession(session: DeckSession): Long

    @Query("SELECT * FROM deck_sessions ORDER BY createdAt DESC")
    fun observeSessions(): Flow<List<DeckSession>>

    @Query("SELECT * FROM deck_sessions ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestSession(): DeckSession?

    @Query("SELECT * FROM deck_sessions WHERE kind = 'collection' LIMIT 1")
    suspend fun collectionSession(): DeckSession?

    @Query("SELECT * FROM deck_sessions WHERE kind = 'deck' ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestDeckSession(): DeckSession?

    @Query("SELECT MAX(binderPage) FROM card_entries WHERE sessionId = :sessionId")
    suspend fun maxBinderPage(sessionId: Long): Int?

    @Query("UPDATE deck_sessions SET exportedAt = :at WHERE id = :sessionId")
    suspend fun markExported(sessionId: Long, at: Long)

    @Insert
    suspend fun insertEntry(entry: CardEntry): Long

    @Update
    suspend fun updateEntry(entry: CardEntry)

    @Delete
    suspend fun deleteEntry(entry: CardEntry)

    @Query("SELECT * FROM card_entries WHERE sessionId = :sessionId ORDER BY addedAt ASC")
    fun observeEntries(sessionId: Long): Flow<List<CardEntry>>

    @Query("SELECT * FROM card_entries WHERE sessionId = :sessionId ORDER BY addedAt DESC LIMIT 1")
    suspend fun lastEntry(sessionId: Long): CardEntry?

    @Query("SELECT * FROM card_entries WHERE sessionId = :sessionId ORDER BY addedAt ASC")
    suspend fun entriesSnapshot(sessionId: Long): List<CardEntry>

    /** Every distinct printing held, for batch price refresh. */
    @Query("SELECT * FROM card_entries GROUP BY scryfallId, finish")
    suspend fun distinctPrintings(): List<CardEntry>

    @Query(
        "UPDATE card_entries SET priceUsd = :price, priceUpdatedAt = :at " +
            "WHERE scryfallId = :scryfallId AND finish = :finish"
    )
    suspend fun updatePrice(scryfallId: String, finish: String, price: Double?, at: Long)

    @Upsert
    suspend fun upsertPricePoint(point: PricePoint)

    @Query("SELECT * FROM price_history WHERE scryfallId = :scryfallId AND finish = :finish ORDER BY day ASC")
    suspend fun priceHistory(scryfallId: String, finish: String): List<PricePoint>
}

@Database(
    entities = [DeckSession::class, CardEntry::class, PricePoint::class],
    version = 2,
    exportSchema = false,
)
abstract class CardDatabase : RoomDatabase() {
    abstract fun cardDao(): CardDao

    companion object {
        @Volatile
        private var instance: CardDatabase? = null

        fun get(context: Context): CardDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CardDatabase::class.java,
                    "master-scanner.db",
                )
                    // v0.1 was never installed anywhere; if a database
                    // from it ever exists, recreating is safe.
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { instance = it }
            }
    }
}
