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

@Dao
interface MirsadDao {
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
        SystemEventEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MirsadDatabase : RoomDatabase() {
    abstract fun mirsadDao(): MirsadDao
}
