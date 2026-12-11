package com.mirsad.btc.engine

import com.mirsad.btc.data.local.MarketCandleEntity
import java.math.BigDecimal

/**
 * E2 input-integrity diagnostics only.
 * This does not calculate a market-structure vote, trend, BOS/CHOCH, or a trade signal.
 */
data class E2CandleQualityReport(
    val symbol: String,
    val interval: String,
    val sourceId: String,
    val candleCount: Int,
    val closedCount: Int,
    val openCount: Int,
    val invalidOhlcCount: Int,
    val invalidVolumeCount: Int,
    val incompleteVolumeMetadataCount: Int,
    val gapCount: Int,
    val latestClosedAtEpochMs: Long?,
    val ageSinceLatestCloseMs: Long?
)

object E2CandleQualityAnalyzer {
    fun analyze(
        candles: List<MarketCandleEntity>,
        symbol: String,
        interval: String,
        sourceId: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): E2CandleQualityReport {
        val ordered = candles.sortedBy { it.openTimeEpochMs }
        val closed = ordered.filter { it.isClosed }
        val open = ordered.size - closed.size

        val invalidOhlc = ordered.count { candle ->
            try {
                val o = candle.open.toBigDecimal()
                val h = candle.high.toBigDecimal()
                val l = candle.low.toBigDecimal()
                val c = candle.close.toBigDecimal()
                candle.openTimeEpochMs <= 0L || candle.closeTimeEpochMs < candle.openTimeEpochMs ||
                    o <= BigDecimal.ZERO || h < o || h < c || h < l ||
                    l <= BigDecimal.ZERO || l > o || l > c
            } catch (_: Exception) {
                true
            }
        }

        val invalidVolume = ordered.count { candle ->
            try {
                val base = candle.baseVolume.toBigDecimalOrNull()
                val quote = candle.quoteVolume?.toBigDecimalOrNull()
                base == null || base < BigDecimal.ZERO ||
                    (candle.quoteVolume != null && (quote == null || quote < BigDecimal.ZERO)) ||
                    (candle.tradeCount?.let { it < 0L } == true)
            } catch (_: Exception) {
                true
            }
        }

        val incompleteVolume = ordered.count { candle ->
            candle.quoteVolume == null || candle.tradeCount == null
        }

        val intervalMs = intervalDurationMs(interval)
        val gaps = if (intervalMs == null) {
            0
        } else {
            ordered.zipWithNext().count { (previous, next) ->
                next.openTimeEpochMs - previous.openTimeEpochMs > intervalMs
            }
        }

        val latestClosedAt = closed.maxOfOrNull { it.closeTimeEpochMs }
        val age = latestClosedAt?.let { nowEpochMs - it }?.takeIf { it >= 0L }

        return E2CandleQualityReport(
            symbol = symbol,
            interval = interval,
            sourceId = sourceId,
            candleCount = ordered.size,
            closedCount = closed.size,
            openCount = open,
            invalidOhlcCount = invalidOhlc,
            invalidVolumeCount = invalidVolume,
            incompleteVolumeMetadataCount = incompleteVolume,
            gapCount = gaps,
            latestClosedAtEpochMs = latestClosedAt,
            ageSinceLatestCloseMs = age
        )
    }

    private fun intervalDurationMs(interval: String): Long? = when (interval) {
        "1m" -> 60_000L
        "3m" -> 180_000L
        "5m" -> 300_000L
        "15m" -> 900_000L
        "30m" -> 1_800_000L
        "1h" -> 3_600_000L
        "2h" -> 7_200_000L
        "4h" -> 14_400_000L
        "6h" -> 21_600_000L
        "8h" -> 28_800_000L
        "12h" -> 43_200_000L
        "1d" -> 86_400_000L
        "3d" -> 259_200_000L
        "1w" -> 604_800_000L
        // Calendar month length varies; do not infer a fixed gap interval.
        "1M" -> null
        else -> null
    }
}
