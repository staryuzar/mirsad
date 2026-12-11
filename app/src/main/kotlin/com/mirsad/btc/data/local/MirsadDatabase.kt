package com.mirsad.btc.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "engine_cycles")
data class EngineCycleEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    val startedAtEpochMs: Long,
    val completedAtEpochMs: Long?,
    val status: String
)

@Entity(
    tableName = "engine_votes",
    foreignKeys = [
        ForeignKey(
            entity = EngineCycleEntity::class,
            parentColumns = ["id"],
            childColumns = ["cycleId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("cycleId"), Index(value = ["cycleId", "engineId"], unique = true)]
)
data class EngineVoteEntity(
    @PrimaryKey val id: String,
    val cycleId: String,
    val engineId: String,
    // Examples: OPINION, ABSTENTION, UNAVAILABLE. Values are validated by the domain layer.
    val resultState: String,
    val abstentionReason: String?,
    val evidenceJson: String,
    val recordedAtEpochMs: Long
)

@Entity(
    tableName = "vote_allocations",
    foreignKeys = [
        ForeignKey(
            entity = EngineCycleEntity::class,
            parentColumns = ["id"],
            childColumns = ["cycleId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("cycleId"), Index(value = ["cycleId", "engineId"], unique = true)]
)
data class VoteAllocationEntity(
    @PrimaryKey val id: String,
    val cycleId: String,
    val engineId: String,
    // ALLOCATED and UNALLOCATED are allocation states, not engine vote outcomes.
    val allocationState: String,
    // Nullable until an approved coordinator policy supplies an allocation.
    val allocatedWeight: Double?,
    val explanation: String?
)

@Entity(
    tableName = "final_decisions",
    foreignKeys = [
        ForeignKey(
            entity = EngineCycleEntity::class,
            parentColumns = ["id"],
            childColumns = ["cycleId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["cycleId"], unique = true)]
)
data class FinalDecisionEntity(
    @PrimaryKey val id: String,
    val cycleId: String,
    val outcome: String,
    val rationale: String,
    val rulesetVersion: String?,
    val createdAtEpochMs: Long
)

@Entity(tableName = "system_events", indices = [Index("recordedAtEpochMs")])
data class SystemEventEntity(
    @PrimaryKey val id: String,
    val component: String,
    val severity: String,
    val message: String,
    val correlationId: String?,
    val recordedAtEpochMs: Long
)

@Entity(
    tableName = "market_candles",
    primaryKeys = ["symbol", "interval", "openTimeEpochMs", "sourceId"],
    indices = [Index(value = ["symbol", "interval", "sourceId", "openTimeEpochMs"])]
)
data class MarketCandleEntity(
    val symbol: String,
    val interval: String,
    val openTimeEpochMs: Long,
    val closeTimeEpochMs: Long,
    val open: String,
    val high: String,
    val low: String,
    val close: String,
    val baseVolume: String,
    val quoteVolume: String?,
    val tradeCount: Long?,
    val sourceId: String,
    val receivedAtEpochMs: Long,
    val isClosed: Boolean
)

@Entity(tableName = "market_source_status")
data class MarketSourceStatusEntity(
    @PrimaryKey val sourceId: String,
    val lastAttemptAtEpochMs: Long?,
    val lastSuccessAtEpochMs: Long?,
    val lastCandleOpenTimeEpochMs: Long?,
    val status: String,
    val detail: String?
)

@Entity(tableName = "trade_records", indices = [Index(value = ["status", "openedAtEpochMs"])])
data class TradeRecordEntity(
    @PrimaryKey val id: String,
    val symbol: String,
    // User-entered side label; the app does not infer or recommend a direction.
    val side: String,
    val quantityText: String,
    val entryPriceText: String,
    val exitPriceText: String?,
    val openedAtEpochMs: Long,
    val closedAtEpochMs: Long?,
    // OPEN or CLOSED are record states, not trading instructions.
    val status: String,
    val brokerLabel: String?,
    val notes: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

@Entity(
    tableName = "external_evidence",
    indices = [Index(value = ["engineId", "category", "sourceTimestampEpochMs"]), Index(value = ["storyFingerprint"])]
)
data class ExternalEvidenceEntity(
    @PrimaryKey val id: String,
    val engineId: String,
    val category: String,
    val symbol: String?,
    val venue: String,
    val sourceId: String,
    val valueText: String,
    val secondaryValueText: String?,
    val unit: String,
    val sourceTimestampEpochMs: Long,
    val receivedAtEpochMs: Long,
    val sourceEndpoint: String,
    val qualityStatus: String,
    val rawPayloadJson: String,
    val articleUrl: String? = null,
    val publisher: String? = null,
    val publishedAtEpochMs: Long? = null,
    val storyFingerprint: String? = null
)

@Dao
interface MirsadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandles(candles: List<MarketCandleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSourceStatus(status: MarketSourceStatusEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTradeRecord(record: TradeRecordEntity)

    @Query("SELECT * FROM trade_records ORDER BY openedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentTradeRecords(limit: Int): List<TradeRecordEntity>

    @Query("SELECT * FROM trade_records WHERE status = 'OPEN' ORDER BY openedAtEpochMs DESC")
    suspend fun getOpenTradeRecords(): List<TradeRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExternalEvidence(items: List<ExternalEvidenceEntity>)

    @Query("SELECT * FROM external_evidence ORDER BY receivedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentExternalEvidence(limit: Int): List<ExternalEvidenceEntity>

    @Query("SELECT * FROM external_evidence WHERE category = 'NEWS_HEADLINE' ORDER BY publishedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentNewsEvidence(limit: Int): List<ExternalEvidenceEntity>

    @Query("UPDATE trade_records SET exitPriceText = :exitPrice, closedAtEpochMs = :closedAt, status = 'CLOSED', updatedAtEpochMs = :closedAt WHERE id = :id AND status = 'OPEN'")
    suspend fun closeTradeRecord(id: String, exitPrice: String, closedAt: Long): Int

    @Query("SELECT * FROM market_candles WHERE symbol = :symbol AND interval = :interval AND sourceId = :sourceId ORDER BY openTimeEpochMs DESC LIMIT :limit")
    suspend fun getRecentCandles(symbol: String, interval: String, sourceId: String, limit: Int): List<MarketCandleEntity>

    @Query("SELECT * FROM market_source_status WHERE sourceId = :sourceId LIMIT 1")
    suspend fun getSourceStatus(sourceId: String): MarketSourceStatusEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCycle(cycle: EngineCycleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertVote(vote: EngineVoteEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllocation(allocation: VoteAllocationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDecision(decision: FinalDecisionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvent(event: SystemEventEntity)

    @Query("SELECT * FROM engine_cycles ORDER BY startedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentCycles(limit: Int): List<EngineCycleEntity>

    @Query("SELECT * FROM engine_votes WHERE cycleId = :cycleId ORDER BY engineId")
    suspend fun getVotesForCycle(cycleId: String): List<EngineVoteEntity>

    @Query("SELECT * FROM vote_allocations WHERE cycleId = :cycleId ORDER BY engineId")
    suspend fun getAllocationsForCycle(cycleId: String): List<VoteAllocationEntity>

    @Query("SELECT * FROM final_decisions WHERE cycleId = :cycleId LIMIT 1")
    suspend fun getDecisionForCycle(cycleId: String): FinalDecisionEntity?

    @Query("SELECT * FROM system_events ORDER BY recordedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecentEvents(limit: Int): List<SystemEventEntity>
}

@Database(
    entities = [
        EngineCycleEntity::class,
        EngineVoteEntity::class,
        VoteAllocationEntity::class,
        FinalDecisionEntity::class,
        SystemEventEntity::class,
        MarketCandleEntity::class,
        MarketSourceStatusEntity::class,
        TradeRecordEntity::class,
        ExternalEvidenceEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class MirsadDatabase : RoomDatabase() {
    abstract fun mirsadDao(): MirsadDao

    companion object {
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE market_candles RENAME TO market_candles_v5")
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS market_candles (
                        symbol TEXT NOT NULL,
                        `interval` TEXT NOT NULL,
                        openTimeEpochMs INTEGER NOT NULL,
                        closeTimeEpochMs INTEGER NOT NULL,
                        open TEXT NOT NULL,
                        high TEXT NOT NULL,
                        low TEXT NOT NULL,
                        close TEXT NOT NULL,
                        baseVolume TEXT NOT NULL,
                        quoteVolume TEXT,
                        tradeCount INTEGER,
                        sourceId TEXT NOT NULL,
                        receivedAtEpochMs INTEGER NOT NULL,
                        isClosed INTEGER NOT NULL,
                        PRIMARY KEY(symbol, `interval`, openTimeEpochMs, sourceId)
                    )
                """.trimIndent())
                database.execSQL("""
                    INSERT INTO market_candles (
                        symbol, `interval`, openTimeEpochMs, closeTimeEpochMs,
                        open, high, low, close, baseVolume, quoteVolume, tradeCount,
                        sourceId, receivedAtEpochMs, isClosed
                    )
                    SELECT
                        symbol, `interval`, openTimeEpochMs, closeTimeEpochMs,
                        open, high, low, close, baseVolume, quoteVolume, tradeCount,
                        sourceId, receivedAtEpochMs, isClosed
                    FROM market_candles_v5
                """.trimIndent())
                database.execSQL("DROP TABLE market_candles_v5")
                database.execSQL("""
                    CREATE INDEX IF NOT EXISTS index_market_candles_symbol_interval_sourceId_openTimeEpochMs
                    ON market_candles(symbol, `interval`, sourceId, openTimeEpochMs)
                """.trimIndent())
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE external_evidence ADD COLUMN articleUrl TEXT")
                database.execSQL("ALTER TABLE external_evidence ADD COLUMN publisher TEXT")
                database.execSQL("ALTER TABLE external_evidence ADD COLUMN publishedAtEpochMs INTEGER")
                database.execSQL("ALTER TABLE external_evidence ADD COLUMN storyFingerprint TEXT")
                database.execSQL("""
                    CREATE INDEX IF NOT EXISTS index_external_evidence_storyFingerprint
                    ON external_evidence(storyFingerprint)
                """.trimIndent())
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS external_evidence (
                        id TEXT NOT NULL PRIMARY KEY,
                        engineId TEXT NOT NULL,
                        category TEXT NOT NULL,
                        symbol TEXT,
                        venue TEXT NOT NULL,
                        sourceId TEXT NOT NULL,
                        valueText TEXT NOT NULL,
                        secondaryValueText TEXT,
                        unit TEXT NOT NULL,
                        sourceTimestampEpochMs INTEGER NOT NULL,
                        receivedAtEpochMs INTEGER NOT NULL,
                        sourceEndpoint TEXT NOT NULL,
                        qualityStatus TEXT NOT NULL,
                        rawPayloadJson TEXT NOT NULL
                    )
                """.trimIndent())
                database.execSQL("""
                    CREATE INDEX IF NOT EXISTS index_external_evidence_engineId_category_sourceTimestampEpochMs
                    ON external_evidence(engineId, category, sourceTimestampEpochMs)
                """.trimIndent())
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS trade_records (
                        id TEXT NOT NULL PRIMARY KEY,
                        symbol TEXT NOT NULL,
                        side TEXT NOT NULL,
                        quantityText TEXT NOT NULL,
                        entryPriceText TEXT NOT NULL,
                        exitPriceText TEXT,
                        openedAtEpochMs INTEGER NOT NULL,
                        closedAtEpochMs INTEGER,
                        status TEXT NOT NULL,
                        brokerLabel TEXT,
                        notes TEXT,
                        createdAtEpochMs INTEGER NOT NULL,
                        updatedAtEpochMs INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("""
                    CREATE INDEX IF NOT EXISTS index_trade_records_status_openedAtEpochMs
                    ON trade_records(status, openedAtEpochMs)
                """.trimIndent())
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS market_candles (
                        symbol TEXT NOT NULL,
                        `interval` TEXT NOT NULL,
                        openTimeEpochMs INTEGER NOT NULL,
                        closeTimeEpochMs INTEGER NOT NULL,
                        open TEXT NOT NULL,
                        high TEXT NOT NULL,
                        low TEXT NOT NULL,
                        close TEXT NOT NULL,
                        baseVolume TEXT NOT NULL,
                        quoteVolume TEXT,
                        tradeCount INTEGER,
                        sourceId TEXT NOT NULL,
                        receivedAtEpochMs INTEGER NOT NULL,
                        isClosed INTEGER NOT NULL,
                        PRIMARY KEY(symbol, `interval`, openTimeEpochMs)
                    )
                """.trimIndent())
                database.execSQL("""
                    CREATE INDEX IF NOT EXISTS index_market_candles_symbol_interval_openTimeEpochMs
                    ON market_candles(symbol, `interval`, openTimeEpochMs)
                """.trimIndent())
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS market_source_status (
                        sourceId TEXT NOT NULL PRIMARY KEY,
                        lastAttemptAtEpochMs INTEGER,
                        lastSuccessAtEpochMs INTEGER,
                        lastCandleOpenTimeEpochMs INTEGER,
                        status TEXT NOT NULL,
                        detail TEXT
                    )
                """.trimIndent())
            }
        }
    }
}
