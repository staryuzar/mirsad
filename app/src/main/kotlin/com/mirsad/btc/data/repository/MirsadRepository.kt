package com.mirsad.btc.data.repository

import com.mirsad.btc.data.local.EngineCycleEntity
import com.mirsad.btc.data.local.ExternalEvidenceEntity
import com.mirsad.btc.data.local.EngineVoteEntity
import com.mirsad.btc.data.local.FinalDecisionEntity
import com.mirsad.btc.data.local.MirsadDao
import com.mirsad.btc.data.local.MarketCandleEntity
import com.mirsad.btc.data.local.MarketSourceStatusEntity
import com.mirsad.btc.data.local.TradeRecordEntity
import com.mirsad.btc.engine.E2CandleQualityAnalyzer
import com.mirsad.btc.engine.E2CandleQualityReport
import com.mirsad.btc.data.local.SystemEventEntity
import com.mirsad.btc.data.local.VoteAllocationEntity
import com.mirsad.btc.data.market.MarketDataSource
import com.mirsad.btc.data.market.MarketCandleCsvImporter
import com.mirsad.btc.data.market.CandleCsvImportResult
import com.mirsad.btc.data.market.MarketFetchResult
import com.mirsad.btc.data.market.E1MarketIntelligenceSource
import com.mirsad.btc.data.market.E1FetchResult

/**
 * Local data boundary for MIRSAD.
 *
 * This repository deliberately stores the engine result state separately from
 * allocation state. It does not calculate weights or make trading decisions.
 */
class MirsadRepository(
    private val dao: MirsadDao
) {
    suspend fun refreshMarketCandles(
        source: MarketDataSource,
        symbol: String = "BTCUSDT",
        interval: String = "1m",
        limit: Int = DEFAULT_CANDLE_LIMIT
    ): MarketFetchResult {
        val attemptedAt = System.currentTimeMillis()
        val statusKey = marketStatusKey(source.sourceId, symbol, interval)
        val previous = dao.getSourceStatus(statusKey)
            ?: if (interval == "1m") dao.getSourceStatus(source.sourceId) else null
        val result = source.fetchCandles(symbol, interval, limit)
        when (result) {
            is MarketFetchResult.Success -> {
                dao.upsertCandles(result.candles)
                dao.upsertSourceStatus(
                    MarketSourceStatusEntity(
                        sourceId = statusKey,
                        lastAttemptAtEpochMs = attemptedAt,
                        lastSuccessAtEpochMs = result.receivedAtEpochMs,
                        lastCandleOpenTimeEpochMs = result.candles.maxOfOrNull { it.openTimeEpochMs },
                        status = if (result.candles.all { it.isClosed }) "SUCCESS_CLOSED" else "SUCCESS_WITH_OPEN_CANDLE",
                        detail = "تم استلام ${result.candles.size} شمعة من $symbol ($interval)."
                    )
                )
            }
            is MarketFetchResult.Failure -> {
                dao.upsertSourceStatus(
                    MarketSourceStatusEntity(
                        sourceId = statusKey,
                        lastAttemptAtEpochMs = attemptedAt,
                        lastSuccessAtEpochMs = previous?.lastSuccessAtEpochMs,
                        lastCandleOpenTimeEpochMs = previous?.lastCandleOpenTimeEpochMs,
                        status = result.category,
                        detail = result.detail
                    )
                )
            }
        }
        return result
    }

    suspend fun saveMarketCandles(candles: List<MarketCandleEntity>) {
        if (candles.isNotEmpty()) dao.upsertCandles(candles)
    }

    suspend fun importMarketCandles(csv: String): CandleCsvImportResult {
        val result = MarketCandleCsvImporter.parse(csv)
        if (result.candles.isNotEmpty()) dao.upsertCandles(result.candles)
        return result
    }

    suspend fun recentMarketCandles(
        symbol: String,
        interval: String,
        limit: Int = DEFAULT_CANDLE_LIMIT,
        sourceId: String = BINANCE_SPOT_SOURCE_ID
    ) = dao.getRecentCandles(symbol, interval, sourceId, limit.coerceIn(1, MAX_CANDLE_LIMIT))

    suspend fun e2CandleQuality(
        symbol: String,
        interval: String,
        sourceId: String = BINANCE_SPOT_SOURCE_ID
    ): E2CandleQualityReport {
        val candles = recentMarketCandles(symbol, interval, DEFAULT_CANDLE_LIMIT, sourceId)
        return E2CandleQualityAnalyzer.analyze(candles, symbol, interval, sourceId)
    }

    suspend fun saveMarketSourceStatus(status: MarketSourceStatusEntity) =
        dao.upsertSourceStatus(status)

    suspend fun marketSourceStatus(sourceId: String, symbol: String = "BTCUSDT", interval: String = "1m") =
        dao.getSourceStatus(marketStatusKey(sourceId, symbol, interval))
            ?: if (interval == "1m") dao.getSourceStatus(sourceId) else null

    private fun marketStatusKey(sourceId: String, symbol: String, interval: String) =
        "$sourceId|$symbol|$interval"

    suspend fun saveTradeRecord(record: TradeRecordEntity) = dao.upsertTradeRecord(record)

    suspend fun refreshE1Evidence(
        source: E1MarketIntelligenceSource,
        symbol: String = "BTCUSDT"
    ): E1FetchResult {
        val result = source.fetch(symbol)
        saveExternalEvidence(result.evidence)
        val statusKey = marketStatusKey(source.sourceId, symbol, "E1")
        val previous = dao.getSourceStatus(statusKey)
        dao.upsertSourceStatus(
            MarketSourceStatusEntity(
                sourceId = statusKey,
                lastAttemptAtEpochMs = result.receivedAtEpochMs,
                lastSuccessAtEpochMs = if (result.evidence.isNotEmpty()) result.receivedAtEpochMs else previous?.lastSuccessAtEpochMs,
                lastCandleOpenTimeEpochMs = null,
                status = when {
                    result.evidence.isNotEmpty() && result.failures.isEmpty() -> "SUCCESS"
                    result.evidence.isNotEmpty() -> "PARTIAL_SUCCESS"
                    else -> "FAILED"
                },
                detail = result.failures.joinToString(" • ").ifBlank {
                    "تم حفظ ${result.evidence.size} دليل من E1."
                }
            )
        )
        return result
    }

    suspend fun saveExternalEvidence(items: List<ExternalEvidenceEntity>) {
        if (items.isNotEmpty()) dao.upsertExternalEvidence(items)
    }

    suspend fun recentExternalEvidence(limit: Int = DEFAULT_HISTORY_LIMIT) =
        dao.getRecentExternalEvidence(limit.coerceAtLeast(1))

    suspend fun recentNewsEvidence(limit: Int = 10) =
        dao.getRecentNewsEvidence(limit.coerceAtLeast(1))

    suspend fun recentTradeRecords(limit: Int = DEFAULT_HISTORY_LIMIT) =
        dao.getRecentTradeRecords(limit.coerceAtLeast(1))

    suspend fun openTradeRecords() = dao.getOpenTradeRecords()

    suspend fun closeTradeRecord(id: String, exitPrice: String, closedAtEpochMs: Long) =
        dao.closeTradeRecord(id, exitPrice, closedAtEpochMs)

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
        const val BINANCE_SPOT_SOURCE_ID = "BINANCE_SPOT_PUBLIC"
        const val DEFAULT_HISTORY_LIMIT = 50
        const val DEFAULT_CANDLE_LIMIT = 300
        const val MAX_CANDLE_LIMIT = 1000
    }
}
