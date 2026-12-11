package com.mirsad.btc.data.repository

import com.mirsad.btc.data.local.EngineCycleEntity
import com.mirsad.btc.data.local.EngineVoteEntity
import com.mirsad.btc.data.local.FinalDecisionEntity
import com.mirsad.btc.data.local.MirsadDao
import com.mirsad.btc.data.local.MarketCandleEntity
import com.mirsad.btc.data.local.MarketSourceStatusEntity
import com.mirsad.btc.data.local.SystemEventEntity
import com.mirsad.btc.data.local.VoteAllocationEntity

/**
 * Local data boundary for MIRSAD.
 *
 * This repository deliberately stores the engine result state separately from
 * allocation state. It does not calculate weights or make trading decisions.
 */
class MirsadRepository(
    private val dao: MirsadDao
) {
    suspend fun saveMarketCandles(candles: List<MarketCandleEntity>) {
        if (candles.isNotEmpty()) dao.upsertCandles(candles)
    }

    suspend fun recentMarketCandles(
        symbol: String,
        interval: String,
        limit: Int = DEFAULT_CANDLE_LIMIT
    ) = dao.getRecentCandles(symbol, interval, limit.coerceIn(1, MAX_CANDLE_LIMIT))

    suspend fun saveMarketSourceStatus(status: MarketSourceStatusEntity) =
        dao.upsertSourceStatus(status)

    suspend fun marketSourceStatus(sourceId: String) = dao.getSourceStatus(sourceId)

    suspend fun recordCycle(cycle: EngineCycleEntity) = dao.insertCycle(cycle)

    suspend fun recordVote(vote: EngineVoteEntity) = dao.insertVote(vote)

    suspend fun recordAllocation(allocation: VoteAllocationEntity) =
        dao.insertAllocation(allocation)

    suspend fun recordDecision(decision: FinalDecisionEntity) =
        dao.insertDecision(decision)

    suspend fun recordEvent(event: SystemEventEntity) = dao.insertEvent(event)

    suspend fun recentCycles(limit: Int = DEFAULT_HISTORY_LIMIT) =
        dao.getRecentCycles(limit.coerceAtLeast(1))

    suspend fun votesForCycle(cycleId: String) = dao.getVotesForCycle(cycleId)

    suspend fun allocationsForCycle(cycleId: String) =
        dao.getAllocationsForCycle(cycleId)

    suspend fun decisionForCycle(cycleId: String) = dao.getDecisionForCycle(cycleId)

    suspend fun recentEvents(limit: Int = DEFAULT_HISTORY_LIMIT) =
        dao.getRecentEvents(limit.coerceAtLeast(1))

    private companion object {
        const val DEFAULT_HISTORY_LIMIT = 50
        const val DEFAULT_CANDLE_LIMIT = 300
        const val MAX_CANDLE_LIMIT = 1000
    }
}
